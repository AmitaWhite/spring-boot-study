package com.example.demo.notes.jpa.lab;

import static com.example.demo.notes.jpa.lab.Out.line;
import static com.example.demo.notes.jpa.lab.Out.lpad;
import static com.example.demo.notes.jpa.lab.Out.pad;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.example.demo.notes.jpa.domain.Customer;
import com.example.demo.notes.jpa.domain.CustomerRepository;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

/**
 * paging — 컬렉션 fetch join 에 페이징을 걸면 Hibernate 는 SQL 에 limit 을 못 붙인다.
 * (고객 10명을 원해도 조인 결과는 고객 × 주문 행이라, 행 단위 limit 은 고객 단위 페이지가 아니다.)
 * 그래서 전부 읽어 와서 메모리에서 자르고 경고(HHH90003004)를 남긴다.
 */
@Component
@Profile("jpa")
public class PagingLab {

    private static final Pattern LIMIT = Pattern.compile("(?i)\\blimit\\b|\\boffset\\b|fetch first");

    private final LabSupport lab;
    private final CustomerRepository customers;

    public PagingLab(LabSupport lab, CustomerRepository customers) {
        this.lab = lab;
        this.customers = customers;
    }

    void run() {
        Out.title("paging — 고객 100명 중 첫 페이지 10명 + 주문 (중앙값 5회)");

        Supplier<int[]> fetchJoinPaging = () -> {
            List<Customer> page = lab.em
                    .createQuery("select c from Customer c join fetch c.orders order by c.id", Customer.class)
                    .setFirstResult(0)
                    .setMaxResults(10)
                    .getResultList();
            return orders(page);
        };
        Supplier<int[]> batchFetch = () -> {
            lab.session().setFetchBatchSize(100);
            List<Customer> page = lab.em
                    .createQuery("select c from Customer c order by c.id", Customer.class)
                    .setFirstResult(0)
                    .setMaxResults(10)
                    .getResultList();
            return orders(page);
        };
        Supplier<int[]> idsFirst = () -> {
            List<Long> ids = lab.em
                    .createQuery("select c.id from Customer c order by c.id", Long.class)
                    .setFirstResult(0)
                    .setMaxResults(10)
                    .getResultList();
            List<Customer> page = lab.em
                    .createQuery(
                            "select c from Customer c join fetch c.orders where c.id in :ids order by c.id",
                            Customer.class)
                    .setParameter("ids", ids)
                    .getResultList();
            return orders(page);
        };

        Supplier<int[]> graphPage = () -> {
            Page<Customer> page = customers.findPageWithOrders(PageRequest.of(0, 10, Sort.by("id")));
            return orders(page.getContent());
        };

        // 경고는 첫 실행 한 번만 모은다 (그다음 반복은 같은 경고가 되풀이될 뿐)
        List<ILoggingEvent> warnings;
        try (WarningCapture cap = new WarningCapture()) {
            lab.call(fetchJoinPaging);
            warnings = cap.events();
        } catch (RuntimeException e) {
            // hibernate.query.fail_on_pagination_over_collection_fetch=true 로 돌린 경우
            line("① fetch join + 페이징 → 경고 대신 예외");
            Throwable t = e;
            while (t != null) {
                line("  " + (t == e ? "" : "← 원인 ") + t.getClass().getName());
                if (t.getCause() == null || t.getCause() == t) {
                    Out.wrap(Out.firstLine(t.getMessage()));
                    break;
                }
                t = t.getCause();
            }
            return;
        }
        List<ILoggingEvent> graphWarnings;
        try (WarningCapture cap = new WarningCapture()) {
            lab.call(graphPage);
            graphWarnings = cap.events();
        }
        LabSupport.Result<int[]> r1;
        LabSupport.Result<int[]> r4;
        try (WarningCapture ignored = new WarningCapture()) {
            r1 = lab.measureMedian(5, () -> lab.call(fetchJoinPaging));
            r4 = lab.measureMedian(5, () -> lab.call(graphPage));
        }
        var r2 = lab.measureMedian(5, () -> lab.call(batchFetch));
        var r3 = lab.measureMedian(5, () -> lab.call(idsFirst));

        line(pad("방식", 30) + lpad("SQL", 5) + lpad("읽은 행", 9) + lpad("결과", 10) + lpad("ms", 7));
        row("① fetch join + 페이징", r1);
        row("② 페이징 + 배치 페치 100", r2);
        row("③ id 만 페이징 → fetch join", r3);
        row("④ @EntityGraph + Pageable", r4);
        line("결과 = 고객 수/주문 수.  SQL 에 limit/offset 이 붙었나:");
        line("  ① " + hasLimit(r1.jdbc().sqls()) + "  ② " + hasLimit(r2.jdbc().sqls()) + "  ③ "
                + hasLimit(r3.jdbc().sqls()) + "  ④ " + hasLimit(r4.jdbc().sqls()));
        line("  (④ 의 두 번째 SQL 은 Page 의 전체 개수를 세는 count 쿼리)");
        line("① 의 SQL:");
        Out.sqls(r1.jdbc().sqls(), 2);

        line("① 에서 Hibernate 가 남긴 경고 (" + warnings.size() + "건):");
        for (ILoggingEvent w : warnings) {
            line("  " + w.getLevel() + " " + w.getLoggerName());
            Out.wrap(w.getFormattedMessage());
        }
        line("④ 에서 남긴 경고: " + graphWarnings.size() + "건"
                + (graphWarnings.isEmpty()
                        ? ""
                        : " — " + graphWarnings.get(0).getFormattedMessage().split(":")[0]));
    }

    private static int[] orders(List<Customer> page) {
        int n = 0;
        for (Customer c : page) {
            n += c.getOrders().size();
        }
        return new int[] {page.size(), n};
    }

    private void row(String label, LabSupport.Result<int[]> r) {
        int[] v = r.value();
        line(pad(label, 30)
                + lpad(r.sql(), 5)
                + lpad(r.jdbc().rows(), 9)
                + lpad(v[0] + "/" + v[1], 10)
                + lpad(Out.ms(r.ms()), 7));
    }

    private static String hasLimit(List<String> sqls) {
        StringBuilder b = new StringBuilder();
        for (String s : sqls) {
            if (b.length() > 0) {
                b.append(',');
            }
            b.append(LIMIT.matcher(s).find() ? "있음" : "없음");
        }
        return b.toString();
    }
}
