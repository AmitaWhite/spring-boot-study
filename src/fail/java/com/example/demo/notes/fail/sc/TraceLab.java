package com.example.demo.notes.fail.sc;

import com.example.demo.notes.fail.CatchingFacade;
import com.example.demo.notes.fail.Db;
import com.example.demo.notes.fail.Order;
import com.example.demo.notes.fail.OrderSaveException;
import com.example.demo.notes.fail.Out;
import com.example.demo.notes.fail.mapper.ItemMapper;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;

/** trace — 실패 위치가 로그에 남나. 처리 방식 넷, 그리고 트랜잭션 DEBUG 로그 */
public final class TraceLab {

    private TraceLab() {}

    public static void run(ApplicationContext ctx) {
        Db db = ctx.getBean(Db.class);
        ItemMapper mapper = ctx.getBean(ItemMapper.class);
        TransactionTemplate tx = ctx.getBean(TransactionTemplate.class);
        List<String> skus = List.of("A", "B", "A", "C", "D");

        System.out.println("## (1) 상품 5건 중 3번째가 중복. 같은 실패를 네 가지로 다룬다");
        for (int way = 0; way < 4; way++) {
            db.reset();
            final int w = way;
            System.out.println("   --- " + "ⓐⓑⓒⓓ".charAt(way) + " "
                    + List.of(
                                    "catch → return false",
                                    "catch → log.error(e.getMessage())",
                                    "그대로 던짐 → 경계에서 log.error(\"…\", e)",
                                    "단계 · 몇 번째 · 값을 붙여 cause 와 함께 감싸 던짐")
                            .get(way));
            try {
                tx.executeWithoutResult(s -> saveWith(mapper, skus, w));
                System.out.println("      (경계까지 예외가 안 왔다. 경계 로그 없음)");
            } catch (RuntimeException e) {
                System.out.println("      [경계 로그]");
                printShort(e);
            }
        }

        System.out.println();
        System.out.println("## (2) 트랜잭션 로그 — 바깥이 @Transactional 안쪽의 실패를 잡는 경우 (catch 실험 b)");
        CatchingFacade f = ctx.getBean(CatchingFacade.class);
        Order o = Order.normal(1).withSkus(List.of("A", "B", "A"));
        LoggingSystem logs = LoggingSystem.get(TraceLab.class.getClassLoader());

        System.out.println("   (2-1) logging.level.org.springframework.transaction=DEBUG 만 켰을 때");
        logs.setLogLevel("org.springframework.transaction", LogLevel.DEBUG);
        db.reset();
        System.out.println("      → " + Out.result(() -> f.tx(o)));
        logs.setLogLevel("org.springframework.transaction", LogLevel.WARN);

        System.out.println("   (2-2) org.springframework.jdbc.support.JdbcTransactionManager=DEBUG");
        System.out.println("         + org.springframework.transaction.interceptor=TRACE");
        logs.setLogLevel("org.springframework.jdbc.support.JdbcTransactionManager", LogLevel.DEBUG);
        logs.setLogLevel("org.springframework.transaction.interceptor", LogLevel.TRACE);
        db.reset();
        System.out.println("      → " + Out.result(() -> f.tx(o)));
        logs.setLogLevel("org.springframework.jdbc.support.JdbcTransactionManager", LogLevel.WARN);
        logs.setLogLevel("org.springframework.transaction.interceptor", LogLevel.WARN);
    }

    static boolean saveWith(ItemMapper mapper, List<String> skus, int way) {
        for (int i = 0; i < skus.size(); i++) {
            String sku = skus.get(i);
            try {
                mapper.insert(1, sku);
            } catch (RuntimeException e) {
                switch (way) {
                    case 0 -> {
                        return false;
                    }
                    case 1 -> {
                        System.out.println("      [서비스 로그] " + indent(e.getMessage()));
                        return false;
                    }
                    case 2 -> throw e;
                    default -> throw new OrderSaveException("상품", (i + 1) + "번째 sku=" + sku, e);
                }
            }
        }
        return true;
    }

    /** 스택 트레이스에서 예외 줄 · Caused by 줄 · 이 실험 패키지의 줄만 남긴다 */
    static void printShort(Throwable e) {
        StringWriter sw = new StringWriter();
        e.printStackTrace(new PrintWriter(sw));
        List<String> lines = sw.toString().lines().toList();
        int shown = 0;
        boolean inMessage = true;
        for (String line : lines) {
            boolean frame = line.startsWith("\tat ");
            boolean keep = !frame && (inMessage || line.startsWith("Caused by"))
                    || frame && line.contains("notes.fail.") && !line.contains("$$");
            if (line.startsWith("Caused by")) {
                inMessage = true;
            } else if (frame) {
                inMessage = false;
            }
            if (keep && !line.startsWith("\t...")) {
                System.out.println("      " + line.replace("\t", "  "));
                shown++;
            }
        }
        System.out.println("      (전체 " + lines.size() + "줄 중 " + shown + "줄만 보였다)");
    }

    static String indent(String s) {
        return s.strip().replace("\n", "\n                    ");
    }
}
