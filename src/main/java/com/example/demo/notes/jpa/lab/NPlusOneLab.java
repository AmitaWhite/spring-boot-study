package com.example.demo.notes.jpa.lab;

import static com.example.demo.notes.jpa.lab.Out.line;
import static com.example.demo.notes.jpa.lab.Out.lpad;
import static com.example.demo.notes.jpa.lab.Out.pad;

import com.example.demo.notes.jpa.domain.OrderCustomerName;
import com.example.demo.notes.jpa.domain.OrderLineCount;
import com.example.demo.notes.jpa.domain.PurchaseOrder;
import com.example.demo.notes.jpa.domain.PurchaseOrderRepository;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * nplus1 — 주문 200건을 읽고 (A) 주문마다 고객 이름 (B) 주문마다 상품 줄 수를 읽는다.
 *
 * 방식마다 한 번 예열한 뒤 5번 재서 중앙값을 찍는다. 매번 새 트랜잭션(= 빈 영속성 컨텍스트)이라
 * 앞선 실행이 캐시해 둔 엔티티 덕을 보지 않는다.
 */
@Component
@Profile("jpa")
public class NPlusOneLab {

    private static final String ORDERS = "select o from PurchaseOrder o";

    private final LabSupport lab;
    private final PurchaseOrderRepository orders;
    private final int runs;

    public NPlusOneLab(LabSupport lab, PurchaseOrderRepository orders, Environment env) {
        this.lab = lab;
        this.orders = orders;
        this.runs = env.getProperty("jpa.runs", Integer.class, 5);
    }

    void run() {
        Out.title("nplus1 — 주문 200건 + 연관 읽기 (중앙값 " + runs + "회)");

        Map<String, Supplier<Integer>> a = new LinkedHashMap<>();
        a.put("① LAZY 그대로", () -> customerNames(query(ORDERS)));
        a.put("② EAGER 효과(fetch profile)", () -> {
            lab.session().enableFetchProfile(PurchaseOrder.EAGER_CUSTOMER);
            return customerNames(query(ORDERS));
        });
        a.put("③ join fetch", () -> customerNames(query("select o from PurchaseOrder o join fetch o.customer")));
        a.put("④ @EntityGraph", () -> customerNames(orders.findAllWithCustomer()));
        a.put("⑤ 배치 페치 100", () -> {
            lab.session().setFetchBatchSize(100);
            return customerNames(query(ORDERS));
        });
        a.put(
                "⑥ DTO 프로젝션",
                () -> lab.em
                        .createQuery(
                                "select new " + OrderCustomerName.class.getName()
                                        + "(o.id, c.name) from PurchaseOrder o join o.customer c",
                                OrderCustomerName.class)
                        .getResultList()
                        .size());

        Map<String, Supplier<Integer>> b = new LinkedHashMap<>();
        b.put("① LAZY 그대로", () -> lineCount(query(ORDERS)));
        b.put("② EAGER 효과(fetch profile)", () -> {
            lab.session().enableFetchProfile(PurchaseOrder.EAGER_LINES);
            return lineCount(query(ORDERS));
        });
        b.put("③ join fetch", () -> lineCount(query("select o from PurchaseOrder o join fetch o.lines")));
        b.put("④ @EntityGraph", () -> lineCount(orders.findAllWithLines()));
        b.put("⑤ 배치 페치 100", () -> {
            lab.session().setFetchBatchSize(100);
            return lineCount(query(ORDERS));
        });
        b.put(
                "⑥ DTO 프로젝션",
                () -> lab
                        .em
                        .createQuery(
                                "select new " + OrderLineCount.class.getName()
                                        + "(o.id, count(l)) from PurchaseOrder o left join o.lines l group by o.id",
                                OrderLineCount.class)
                        .getResultList()
                        .stream()
                        .mapToInt(r -> r.lineCount().intValue())
                        .sum());

        var ra = table("(A) 주문마다 고객 이름 읽기 — 결과: 읽은 이름 수", a);
        line("  +N = 서로 다른 고객 수(100). 같은 고객의 두 번째 주문은 1차 캐시에서 꺼낸다");
        queryOnly(PurchaseOrder.EAGER_CUSTOMER);
        batchSql(ra.get("⑤ 배치 페치 100"));
        Out.blank();
        var rb = table("(B) 주문마다 상품 줄 수 읽기 — 결과: 상품 줄 합계", b);
        line("  +N = 주문 수(200). 컬렉션은 주문마다 따로라 캐시 덕을 못 본다");
        queryOnly(PurchaseOrder.EAGER_LINES);
        batchSql(rb.get("⑤ 배치 페치 100"));
    }

    private Map<String, LabSupport.Result<Integer>> table(String caption, Map<String, Supplier<Integer>> cases) {
        Map<String, LabSupport.Result<Integer>> out = new LinkedHashMap<>();
        // 예열: JIT · 쿼리 계획 캐시가 첫 방식에만 불리하게 작용하지 않도록 전부 한 번씩 돌린다
        cases.values().forEach(s -> lab.call(s));
        line(caption);
        line("  " + pad("방식", 30) + lpad("SQL", 6) + lpad("ms", 8) + lpad("결과", 8) + lpad("읽은 행", 9));
        for (var e : cases.entrySet()) {
            List<LabSupport.Result<Integer>> rs = new ArrayList<>();
            for (int i = 0; i < runs; i++) {
                rs.add(lab.measure(() -> lab.call(e.getValue())));
            }
            double[] ms =
                    rs.stream().mapToDouble(LabSupport.Result::ms).sorted().toArray();
            var last = rs.get(rs.size() - 1);
            line("  " + pad(e.getKey(), 30) + lpad(last.sql(), 6) + lpad(Out.ms(median(ms)), 8) + lpad(last.value(), 8)
                    + lpad(last.jdbc().rows(), 9));
            if (last.inspected() != last.sql()) {
                line("    (StatementInspector 는 " + last.inspected() + "번 — JDBC 실행 수와 다름)");
            }
            out.put(e.getKey(), last);
        }
        return out;
    }

    /** 배치 페치 SQL 의 where 절: IN 의 ? 개수는 남은 키 수와 상관없이 배치 크기만큼이다. */
    private static void batchSql(LabSupport.Result<Integer> r) {
        List<String> sqls = r.jdbc().sqls();
        line("  ⑤ 의 SQL 끝부분 (? 개수 = 배치 크기, 빈자리는 null 바인딩):");
        for (int i = 1; i < sqls.size(); i++) {
            String sql = sqls.get(i).replaceAll("\\s+", " ");
            int where = sql.lastIndexOf(" where ");
            String tail = where < 0 ? sql : sql.substring(where + 1);
            long marks = tail.chars().filter(ch -> ch == '?').count();
            String shown = tail.replaceAll("\\?(,\\?)+", "?,?,…,?");
            line("    " + (i + 1) + ". … " + Out.shortSql(shown, 50) + "  (? " + marks + "개)");
        }
    }

    /** 연관을 하나도 안 읽고 getResultList() 만 했을 때: LAZY 는 1번, EAGER 는 이미 1+N 번. */
    private void queryOnly(String profile) {
        long lazy = lab.measure(() -> lab.call(() -> query(ORDERS).size())).sql();
        long eager = lab.measure(() -> lab.call(() -> {
                    lab.session().enableFetchProfile(profile);
                    return query(ORDERS).size();
                }))
                .sql();
        line("  연관을 안 읽고 getResultList() 만 해도: ① " + lazy + "번, ② " + eager + "번");
    }

    private List<PurchaseOrder> query(String jpql) {
        return lab.em.createQuery(jpql, PurchaseOrder.class).getResultList();
    }

    private static int customerNames(List<PurchaseOrder> list) {
        int n = 0;
        for (PurchaseOrder o : list) {
            if (o.getCustomer().getName() != null) { // LAZY 프록시는 여기서 초기화된다
                n++;
            }
        }
        return n;
    }

    private static int lineCount(List<PurchaseOrder> list) {
        int n = 0;
        for (PurchaseOrder o : list) {
            n += o.getLines().size(); // LAZY 컬렉션은 여기서 초기화된다
        }
        return n;
    }

    private static double median(double[] sorted) {
        double[] s = Arrays.copyOf(sorted, sorted.length);
        int m = s.length / 2;
        return s.length % 2 == 1 ? s[m] : (s[m - 1] + s[m]) / 2;
    }
}
