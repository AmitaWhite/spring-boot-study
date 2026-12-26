package com.example.demo.notes.shard.sc;

import com.example.demo.notes.shard.common.Db;
import com.example.demo.notes.shard.common.Gen;
import com.example.demo.notes.shard.common.Text;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntUnaryOperator;

/** 4절 — 다시 나누기: 샤드 둘에 든 주문 20만 행 중 옮겨야 하는 행. */
public final class ReshardLab {

    private ReshardLab() {}

    public static void run() throws SQLException {
        Gen.ensureOrders();
        // 두 샤드의 사용자별 주문 수 (실제 행에서)
        Map<Integer, Long> perUser = new HashMap<>();
        long total = 0;
        for (int s = 0; s < 2; s++) {
            try (Connection c = Db.connect(s)) {
                for (String[] r : Db.rows(c, "SELECT user_id, COUNT(*) FROM orders GROUP BY user_id")) {
                    int u = Integer.parseInt(r[0]);
                    if (u % 2 != s) {
                        throw new IllegalStateException("사용자 " + u + " 가 샤드 " + s + " 에 있다");
                    }
                    perUser.put(u, Long.parseLong(r[1]));
                    total += Long.parseLong(r[1]);
                }
            }
        }
        System.out.printf("## 4 지금: user_id %% 2 로 샤드 둘에 주문 %,d행 · 사용자 %,d명%n", total, perUser.size());
        System.out.println("  바꾸는 법                   옮길 행    비율   최소  옮긴 뒤 서버별 몫(%)");
        line("user_id % 2 → % 3", perUser, total, u -> u % 2, u -> u % 3, 1.0 / 3);
        line("user_id % 2 → % 4", perUser, total, u -> u % 2, u -> u % 4, 1.0 / 2);
        // 논리 샤드(슬롯) 16개를 서버에 매핑해 두고, 슬롯 통째로 옮긴다
        int[] two = new int[16];
        int[] three = new int[16];
        for (int slot = 0; slot < 16; slot++) {
            two[slot] = slot < 8 ? 0 : 1;
        }
        // 서버 셋: 0-4 → 0, 8-12 → 1, 5-7 · 13-15 → 2(새 서버). 새 서버에 슬롯 6개를 준 것은 고른 것이다(5개면 31.3%)
        for (int slot = 0; slot < 16; slot++) {
            three[slot] = slot <= 4 ? 0 : slot <= 7 ? 2 : slot <= 12 ? 1 : 2;
        }
        // 서버 넷: 0-3 → 0, 8-11 → 1(그대로), 4-7 → 2, 12-15 → 3(새 서버 둘)
        int[] fourKeep = {0, 0, 0, 0, 2, 2, 2, 2, 1, 1, 1, 1, 3, 3, 3, 3};
        line("슬롯 16개, 서버 2 → 3", perUser, total, u -> two[u % 16], u -> three[u % 16], 1.0 / 3);
        line("슬롯 16개, 서버 2 → 4", perUser, total, u -> two[u % 16], u -> fourKeep[u % 16], 1.0 / 2);
        System.out.println("  (최소 = 서버마다 고르게 나눴다면 새 서버 몫만큼은 어차피 옮겨야 하는 비율)");
        System.out.println("  (슬롯 = 처음부터 user_id % 16 으로 나눠 슬롯 0-7 은 서버 0, 8-15 는 서버 1)");
        System.out.println("  슬롯으로 서버 셋: 서버 0 = 슬롯 0-4, 서버 1 = 8-12, 새 서버 = 5-7 · 13-15");
        System.out.println();
    }

    static void line(
            String label,
            Map<Integer, Long> perUser,
            long total,
            IntUnaryOperator from,
            IntUnaryOperator to,
            double min) {
        long moved = 0;
        long[] after = new long[16]; // 서버 16대까지
        for (Map.Entry<Integer, Long> e : perUser.entrySet()) {
            int u = e.getKey();
            if (from.applyAsInt(u) != to.applyAsInt(u)) {
                moved += e.getValue();
            }
            after[to.applyAsInt(u)] += e.getValue();
        }
        StringBuilder share = new StringBuilder();
        for (long a : after) {
            if (a > 0) {
                share.append(share.length() == 0 ? "" : " · ").append(Math.round(100.0 * a / total));
            }
        }
        System.out.printf(
                "  %s %,9d %6.1f%% %5.1f%%  %s%n", Text.pad(label, 24), moved, 100.0 * moved / total, 100 * min, share);
    }
}
