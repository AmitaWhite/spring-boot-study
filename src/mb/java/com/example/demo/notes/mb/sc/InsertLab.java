package com.example.demo.notes.mb.sc;

import com.example.demo.notes.mb.app.InsertService;
import com.example.demo.notes.mb.app.Item;
import com.example.demo.notes.mb.app.MbApp;
import com.example.demo.notes.mb.common.Box;
import com.example.demo.notes.mb.common.Counter;
import com.example.demo.notes.mb.common.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 3절: 1만 행 넣기 — 반복문 · foreach · BATCH · BATCH + rewriteBatchedStatements.
 * 방식마다 예열 1회 뒤 reps 회. 회마다 테이블을 비우고(TRUNCATE) 새 객체 목록으로 넣는다.
 */
public final class InsertLab {

    private InsertLab() {}

    static void table() {
        Box.exec(
                "DROP TABLE IF EXISTS bulk_item",
                "CREATE TABLE bulk_item (id BIGINT PRIMARY KEY AUTO_INCREMENT, order_no BIGINT NOT NULL, "
                        + "name VARCHAR(50) NOT NULL, price INT NOT NULL, qty INT NOT NULL)");
    }

    static List<Item> items(int n) {
        List<Item> l = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            l.add(new Item(1000 + i / 5, "item-" + i, 1000 + i % 9000, 1 + i % 3));
        }
        return l;
    }

    /** --mb.only=a,d 처럼 몇 개만 (기본: 전부) */
    static java.util.Set<String> only = java.util.Set.of();

    public static void run(int reps, int rows, String onlyOpt) {
        only = onlyOpt == null ? java.util.Set.of() : java.util.Set.of(onlyOpt.split(","));
        table();
        System.out.println("# bulk_item 에 " + rows + "행. 열 4개(+ AUTO_INCREMENT id). 트랜잭션 하나");
        System.out.println("# 방식마다 예열 1회 뒤 " + reps + "회. general log 는 끔");
        System.out.println();
        System.out.println(header());
        try (Counter cnt = new Counter()) {
            try (ConfigurableApplicationContext ctx = MbApp.start(null)) {
                InsertService s = ctx.getBean(InsertService.class);
                measure("(a) 반복문 insert", reps, rows, cnt, s::loop);
                measure("(b) foreach 한 문장", reps, rows, cnt, l -> s.foreach(l, l.size()));
                measure("(b') foreach 1000씩", reps, rows, cnt, l -> s.foreach(l, 1000));
                measure("(c) BATCH", reps, rows, cnt, s::batch);
            }
            try (ConfigurableApplicationContext ctx = MbApp.start("rewriteBatchedStatements=true")) {
                InsertService s = ctx.getBean(InsertService.class);
                measure("(d) BATCH+rewrite", reps, rows, cnt, s::batch);
                measure("(a) 반복문+rewrite", reps, rows, cnt, s::loop);
            }
            try (ConfigurableApplicationContext ctx = MbApp.start("useLocalSessionState=true")) {
                InsertService s = ctx.getBean(InsertService.class);
                measure("(e) 반복문+localState", reps, rows, cnt, s::loop);
            }
        }
        System.out.println();
        System.out.println("INSERT = 서버가 실행한 INSERT 문 수 (Com_insert 증가분)");
        System.out.println("문장 = 서버가 받은 문장 전부 (Questions 증가분. SET · COMMIT 포함)");
        System.out.println("키 = 넣은 뒤 객체의 id: 첫 행/끝 행, 빈 것(null) 개수,");
        System.out.println("     연속 = 모든 행이 첫 id + 순번");
    }

    static String header() {
        return Text.l("방식", 22) + Text.r("회", 3) + Text.r("ms", 8) + Text.r("INSERT", 8) + Text.r("문장", 7)
                + "  키(첫/끝, 빈 것)";
    }

    static void measure(String name, int reps, int rows, Counter cnt, Consumer<List<Item>> call) {
        String key =
                name.substring(1, name.indexOf(')')) + (name.contains("rewrite") && !name.startsWith("(d") ? "r" : "");
        if (!only.isEmpty() && !only.contains(key)) {
            return;
        }
        for (int i = 0; i <= reps; i++) {
            Box.exec("TRUNCATE TABLE bulk_item");
            List<Item> list = items(rows);
            cnt.start();
            long t0 = System.nanoTime();
            String err = null;
            try {
                call.accept(list);
            } catch (RuntimeException e) {
                err = Text.root(e);
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            long[] d = cnt.stop();
            if (i == 0) {
                continue; // 예열
            }
            long nulls = list.stream().filter(it -> it.getId() == null).count();
            long inTable = Box.longValue("SELECT COUNT(*) FROM bulk_item");
            long first = list.get(0).getId() == null ? -1 : list.get(0).getId();
            boolean seq = true;
            for (int k = 0; k < rows; k++) {
                seq &= list.get(k).getId() != null && list.get(k).getId() == first + k;
            }
            String keys = list.get(0).getId() + "/" + list.get(rows - 1).getId() + ", " + nulls + (seq ? ", 연속" : "");
            System.out.println(Text.l(name, 22) + Text.r(i, 3) + Text.r(ms, 8) + Text.r(d[1], 8) + Text.r(d[2], 7)
                    + "  " + keys + (inTable != rows ? "  (테이블 " + inTable + "행)" : "")
                    + (err != null ? "\n   예외 " + err : ""));
        }
    }
}
