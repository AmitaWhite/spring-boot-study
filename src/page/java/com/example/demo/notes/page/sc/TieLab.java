package com.example.demo.notes.page.sc;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.demo.notes.page.common.Box;
import com.example.demo.notes.page.common.Q;
import com.example.demo.notes.page.common.Text;

/**
 * 6절: 정렬 키가 유일하지 않으면 — 동률(같은 created_at)이 많은 키로만 정렬해 앞 1000행을 페이지로 넘긴다.
 * 모은 id 에서 중복 · 누락을 센다. 정답 집합은 (created_at DESC, id DESC) 상위 1000행이다.
 */
public final class TieLab {

    private TieLab() {
    }

    record Plan(String name, String where, String order) {
        String sql(int size, long offset) {
            return "SELECT * FROM posts " + where + "ORDER BY " + order + " LIMIT " + size + " OFFSET " + offset;
        }
    }

    static final int TOTAL = 1000;

    public static void run() {
        Plan idx = new Plan("게시판 1, created_at 만", "WHERE board_id = 1 ", "created_at DESC");
        Plan noIdx = new Plan("게시판 1, 인덱스 끔", "IGNORE INDEX (idx_board_created) WHERE board_id = 1 ",
                "created_at DESC");
        Plan noIdxId = new Plan("게시판 1, 인덱스 끔, + id", "IGNORE INDEX (idx_board_created) WHERE board_id = 1 ",
                "created_at DESC, id DESC");
        Plan all = new Plan("전체, created_at 만", "", "created_at DESC");
        Plan allId = new Plan("전체, + id", "", "created_at DESC, id DESC");
        List<Plan> plans = List.of(idx, noIdx, noIdxId, all, allId);
        // (계획, size) 쌍. 인덱스를 못 쓰는 계획은 페이지마다 100만 행을 정렬해서 느리므로 경우를 줄였다
        Object[][] cases = {{idx, 10}, {idx, 20}, {idx, 50}, {noIdx, 10}, {noIdx, 20}, {noIdx, 50}, {noIdxId, 20},
                {all, 20}, {all, 25}, {allId, 25}};
        try (Connection c = Box.connect()) {
            System.out.println();
            System.out.println("## 쿼리 꼴: SELECT * FROM posts [WHERE …] ORDER BY … LIMIT size OFFSET k");
            System.out.println("앞 " + TOTAL + "행을 size 씩 넘기며 id 를 모은다(size 20 이면 50페이지).");
            System.out.println();
            System.out.println("## 계획 (size=20, k=20, EXPLAIN type | key | Extra)");
            for (Plan p : plans) {
                String[] f = Q.explain(c, p.sql(20, 20)).get(0).split(" \\| ");
                System.out.println(Text.l(p.name, 28) + f[1] + " | " + f[2] + " | " + f[4]);
            }
            System.out.println();
            System.out.println("## 중복 · 누락 (앞 " + TOTAL + "행 기준)");
            System.out.println(Text.l("계획", 28) + Text.l("size", 6) + Text.l("중복", 6) + Text.l("누락", 6) + "예");
            for (Object[] cs : cases) {
                Plan p = (Plan) cs[0];
                int size = (Integer) cs[1];
                Plan exact = new Plan("", p.where, "created_at DESC, id DESC");
                Set<Long> truth = new HashSet<>(Q.ids(c, exact.sql(TOTAL, 0)));
                List<Long> got = new ArrayList<>();
                Map<Long, List<Integer>> pagesOf = new HashMap<>();
                for (int page = 0; page < TOTAL / size; page++) {
                    for (long id : Q.ids(c, p.sql(size, (long) page * size))) {
                        got.add(id);
                        pagesOf.computeIfAbsent(id, k -> new ArrayList<>()).add(page + 1);
                    }
                }
                Set<Long> distinct = new HashSet<>(got);
                long dup = got.size() - distinct.size();
                long missing = truth.stream().filter(id -> !distinct.contains(id)).count();
                String ex = pagesOf.entrySet().stream().filter(e -> e.getValue().size() > 1).findFirst()
                        .map(e -> "id " + e.getKey() + " → " + e.getValue() + "페이지").orElse("");
                System.out.println(Text.l(p.name, 28) + Text.l(size, 6) + Text.l(dup, 6) + Text.l(missing, 6) + ex);
            }
            String[] edge = Q.row(c, "SELECT (SELECT created_at FROM posts WHERE board_id = 1 "
                    + "ORDER BY created_at DESC, id DESC LIMIT 1 OFFSET 999) = (SELECT created_at FROM posts "
                    + "WHERE board_id = 1 ORDER BY created_at DESC, id DESC LIMIT 1 OFFSET 1000)");
            System.out.println("(게시판 1의 1000번째와 1001번째 행이 같은 created_at 인가: " + ("1".equals(edge[0]) ? "같다" : "다르다")
                    + ". 같으면 그 묶음은 정답 집합 경계에 걸쳐 누락이 중복보다 클 수 있다)");

            System.out.println();
            System.out.println("## 같은 페이지를 두 번 요청하면 (전체, created_at 만, size=20)");
            Plan p0 = all;
            int sameCount = 0;
            for (int page = 0; page < 10; page++) {
                if (Q.ids(c, p0.sql(20, page * 20L)).equals(Q.ids(c, p0.sql(20, page * 20L)))) {
                    sameCount++;
                }
            }
            System.out.println("1 ~ 10페이지를 두 번씩: " + sameCount + "/10 페이지가 두 번 다 같은 id 순서");

            System.out.println();
            System.out.println("## 2페이지(size=20, OFFSET 20)의 id, LIMIT 만 다르게 (전체, created_at 만)");
            System.out.println("LIMIT 20 OFFSET 20      : " + Q.ids(c, p0.sql(20, 20)).subList(0, 10) + " …");
            List<Long> big = Q.ids(c, p0.sql(1000, 0));
            System.out.println("LIMIT 1000 의 21 ~ 30번째: " + big.subList(20, 30) + " …");

            System.out.println();
            System.out.println("## 옵티마이저 트레이스: filesort 가 우선순위 큐(힙)를 골랐나 (전체, created_at 만, size=20, k=20)");
            Q.exec(c, "SET optimizer_trace = 'enabled=on'");
            Q.run(c, p0.sql(20, 20));
            try (ResultSet rs = c.createStatement().executeQuery(
                    "SELECT JSON_PRETTY(JSON_EXTRACT(trace, '$**.filesort_priority_queue_optimization')) "
                            + "FROM information_schema.OPTIMIZER_TRACE")) {
                rs.next();
                System.out.println(rs.getString(1));
            }
            Q.exec(c, "SET optimizer_trace = 'enabled=off'");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void run(int reps) {
        run();
    }
}
