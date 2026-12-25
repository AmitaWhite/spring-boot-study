package com.example.demo.notes.commit;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 3절 — 같은 1,000행, 커밋 횟수만 다르게.
 *
 *   ① 트랜잭션 없이 (autocommit) — 문장마다 커밋
 *   ② 한 트랜잭션 — 끝에 커밋 1번
 *   ③ 100행마다 커밋 — 10번
 *   ④ 한 트랜잭션 + JDBC 배치 — 커밋 1번, 왕복도 줄인다
 */
final class LoopLab {

    private LoopLab() {}

    static void run(Lab lab, int rows) {
        // 예열: JIT 와 커넥션 풀을 데운다. 숫자는 버린다.
        for (int w = 0; w < 2; w++) {
            for (int v = 1; v <= 4; v++) {
                once(lab, v, 200);
            }
        }
        System.out.printf("## 3절 · 같은 %,d행 넣기 (예열 뒤, 각 1번)%n", rows);
        System.out.println("  " + Lab.pad("방법", 22) + "걸린 ms  INSERT 문(왕복)  커밋(binlog sync)  행 수");
        for (int v = 1; v <= 4; v++) {
            lab.truncate();
            Map<String, Long> before = lab.counters();
            long t = once(lab, v, rows);
            Map<String, Long> d = Lab.diff(before, lab.counters());
            System.out.printf(
                    "  %s%7s %16s %18s %6s%n",
                    Lab.pad(NAMES[v - 1], 22),
                    Lab.ms(t),
                    String.format("%,d", d.get("Com_insert")),
                    String.format("%,d", d.get("binlog_sync")),
                    String.format("%,d", lab.count()));
        }
    }

    static final String[] NAMES = {"① 트랜잭션 없이", "② 한 트랜잭션", "③ 100행마다 커밋", "④ 한 트랜잭션 + 배치"};

    static long once(Lab lab, int variant, int rows) {
        long t0 = System.nanoTime();
        switch (variant) {
            case 1 -> {
                for (int i = 0; i < rows; i++) {
                    lab.insert(i);
                }
            }
            case 2 ->
                lab.tx.executeWithoutResult(s -> {
                    for (int i = 0; i < rows; i++) {
                        lab.insert(i);
                    }
                });
            case 3 -> {
                for (int from = 0; from < rows; from += 100) {
                    int f = from;
                    lab.tx.executeWithoutResult(s -> {
                        for (int i = f; i < Math.min(f + 100, rows); i++) {
                            lab.insert(i);
                        }
                    });
                }
            }
            default ->
                lab.tx.executeWithoutResult(s -> {
                    List<Object[]> args = new ArrayList<>();
                    for (int i = 0; i < rows; i++) {
                        args.add(new Object[] {"item-" + i, i % 10 + 1, Lab.NOTE});
                    }
                    lab.jdbc.batchUpdate("INSERT INTO orders (item, qty, note) VALUES (?, ?, ?)", args);
                });
        }
        return System.nanoTime() - t0;
    }
}
