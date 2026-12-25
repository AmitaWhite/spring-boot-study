package com.example.demo.notes.page.sc;

import com.example.demo.notes.page.common.Box;
import com.example.demo.notes.page.common.Q;
import com.example.demo.notes.page.common.Text;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 6절: 정렬 키가 유일하지 않으면 — 동률(같은 created_at)이 많은 키로만 정렬해 앞 1000행을 페이지로 넘긴다.
 * 모은 id 에서 중복 · 누락을 센다. 정답 집합은 (created_at DESC, id DESC) 상위 1000행이다.
 */
public final class TieLab {

    private TieLab() {}

    record Plan(String name, String where, String order) {
        String sql(int size, long offset) {
            return "SELECT * FROM posts " + where + "ORDER BY " + order + " LIMIT " + size + " OFFSET " + offset;
        }
    }

    static final int TOTAL = 1000;

    public static void run() {
        // 같은 코드(WHERE board_id IN (:ids))에 파라미터 개수만 다르다. 값이 하나면 옵티마이저가 = 로 바꿔 인덱스를 읽는다
        Plan one = new Plan("IN (1), created_at 만", "WHERE board_id IN (1) ", "created_at DESC");
        Plan two = new Plan("IN (1, 2), created_at 만", "WHERE board_id IN (1, 2) ", "created_at DESC");
        Plan twoId = new Plan("IN (1, 2), + id", "WHERE board_id IN (1, 2) ", "created_at DESC, id DESC");
        Plan all = new Plan("전체, created_at 만", "", "created_at DESC");
        Plan allId = new Plan("전체, + id", "", "created_at DESC, id DESC");
        List<Plan> plans = List.of(one, two, twoId, all, allId);
        // (계획, size) 쌍. 인덱스 순서로 못 읽는 계획은 페이지마다 90만 ~ 100만 행을 정렬해서 느리므로 경우를 줄였다
        Object[][] cases = {
            {one, 10},
            {one, 20},
            {one, 50},
            {two, 10},
            {two, 20},
            {two, 50},
            {twoId, 20},
            {all, 20},
            {all, 25},
            {allId, 25}
        };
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
                long missing =
                        truth.stream().filter(id -> !distinct.contains(id)).count();
                String ex = pagesOf.entrySet().stream()
                        .filter(e -> e.getValue().size() > 1)
                        .findFirst()
                        .map(e -> "id " + e.getKey() + " → " + e.getValue() + "페이지")
                        .orElse("");
                System.out.println(Text.l(p.name, 28) + Text.l(size, 6) + Text.l(dup, 6) + Text.l(missing, 6) + ex);
            }
            for (Plan p : List.of(one, two, all)) {
                String q =
                        "SELECT created_at FROM posts " + p.where + "ORDER BY created_at DESC, id DESC LIMIT 1 OFFSET ";
                String[] edge = Q.row(c, "SELECT (" + q + "999) = (" + q + "1000)");
                System.out.println("(" + p.name.replace(", created_at 만", "") + ": 1000번째와 1001번째 행의 created_at 이 "
                        + ("1".equals(edge[0]) ? "같다" : "다르다") + ")");
            }
            System.out.println("(같으면 그 묶음은 정답 집합 경계에 걸쳐, 정답 밖 같은 초 행이 들어와 누락이 중복보다 클 수 있다)");

            System.out.println();
            System.out.println("## 같은 페이지를 두 번 요청하면 (IN (1, 2), created_at 만, size=20)");
            int sameCount = 0;
            for (int page = 0; page < 10; page++) {
                if (Q.ids(c, two.sql(20, page * 20L)).equals(Q.ids(c, two.sql(20, page * 20L)))) {
                    sameCount++;
                }
            }
            System.out.println("1 ~ 10페이지를 두 번씩: " + sameCount + "/10 페이지가 두 번 다 같은 id 순서");

            System.out.println();
            System.out.println("## 같은 자리를 LIMIT 만 다르게 (IN (1, 2), created_at 만)");
            List<Long> p2 = Q.ids(c, two.sql(20, 20));
            System.out.println("LIMIT 20 OFFSET 20 의 앞 6개       : " + p2.subList(0, 6));
            for (int lim : new int[] {40, 41}) {
                List<Long> big = Q.ids(c, two.sql(lim, 0)).subList(20, 40);
                System.out.println(Text.l("LIMIT " + lim + " 의 21 ~ 40번째", 34) + ": " + big.subList(0, 6) + " · 같나 "
                        + (big.equals(p2) ? "같다" : "다르다"));
            }
            List<Long> p10 = Q.ids(c, two.sql(20, 180));
            System.out.println("LIMIT 20 OFFSET 180 의 앞 6개      : " + p10.subList(0, 6));
            for (int lim : new int[] {200, 300}) {
                List<Long> big = Q.ids(c, two.sql(lim, 0)).subList(180, 200);
                System.out.println(Text.l("LIMIT " + lim + " 의 181 ~ 200번째", 34) + ": " + big.subList(0, 6) + " · 같나 "
                        + (big.equals(p10) ? "같다" : "다르다"));
            }

            System.out.println();
            System.out.println("## 옵티마이저 트레이스: 정렬을 어떻게 했나 (IN (1, 2), created_at 만, OFFSET + LIMIT 별)");
            System.out.println(Text.l("OFFSET+LIMIT", 14) + Text.l("우선순위 큐", 14) + "정렬(filesort_summary)");
            Q.exec(c, "SET optimizer_trace = 'enabled=on'");
            for (int[] ol : new int[][] {{20, 20}, {80, 20}, {100, 20}, {180, 20}, {980, 20}}) {
                Q.run(c, two.sql(ol[1], ol[0]));
                String[] t = Q.row(
                        c,
                        "SELECT JSON_EXTRACT(trace, '$**.filesort_priority_queue_optimization.chosen'), "
                                + "JSON_UNQUOTE(JSON_EXTRACT(trace, '$**.filesort_summary.sort_algorithm')), "
                                + "JSON_EXTRACT(trace, '$**.filesort_summary.num_initial_chunks_spilled_to_disk'), "
                                + "JSON_EXTRACT(trace, '$**.filesort_summary.max_rows_per_buffer') "
                                + "FROM information_schema.OPTIMIZER_TRACE");
                String chosen = t[0] != null && t[0].contains("true") ? "골랐다" : "안 골랐다";
                System.out.println(Text.l(ol[0] + ol[1], 14) + Text.l(chosen, 14) + t[1].replaceAll("[\\[\\]\"]", "")
                        + ", 디스크 조각 " + t[2].replaceAll("[\\[\\]]", "") + ", 버퍼에 든 행 "
                        + t[3].replaceAll("[\\[\\]]", ""));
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
