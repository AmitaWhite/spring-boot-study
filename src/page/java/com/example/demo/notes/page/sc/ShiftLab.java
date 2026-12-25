package com.example.demo.notes.page.sc;

import com.example.demo.notes.page.common.Box;
import com.example.demo.notes.page.common.Q;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/**
 * 7절: 넘기는 사이에 글이 들어오거나 지워지면. 연결 A(읽는 사용자)와 연결 B(다른 사용자의 쓰기, 자동 커밋).
 * 정렬은 (created_at DESC, id DESC)로 고정해 6절의 동률 문제와 섞이지 않게 한다. 끝나면 데이터를 되돌린다.
 */
public final class ShiftLab {

    private ShiftLab() {}

    static final String ORDER = " ORDER BY created_at DESC, id DESC LIMIT 20";

    static String offsetPage(int page) {
        return "SELECT id FROM posts WHERE board_id = 1" + ORDER + " OFFSET " + (page - 1) * 20;
    }

    /** keyset 은 커서를 앱이 들고 있다: 1페이지 마지막 행의 값을 미리 받아 둔다 */
    static String keysetAfter(String ts, long lastId) {
        return "SELECT id FROM posts WHERE board_id = 1 AND created_at <= '" + ts + "' AND (created_at < '" + ts
                + "' OR id < " + lastId + ")" + ORDER;
    }

    public static void run() {
        try (Connection a = Box.connect();
                Connection b = Box.connect()) {
            List<Long> p2Before = Q.ids(a, offsetPage(2));
            System.out.println();
            System.out.println("정렬: WHERE board_id = 1 ORDER BY created_at DESC, id DESC, 한 페이지 20행");
            System.out.println("아무 일 없을 때의 2페이지 앞 5개: " + p2Before.subList(0, 5));

            for (String way : List.of("OFFSET", "keyset")) {
                System.out.println();
                System.out.println("## " + way + " — 1페이지를 본 뒤 B가 새 글 3개를 쓴다");
                List<Long> p1 = Q.ids(a, offsetPage(1));
                String[] cur = Q.row(
                        a,
                        "SELECT DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f'), id FROM posts " + "WHERE id = "
                                + p1.get(19));
                System.out.println("A 1페이지 끝 3개 : " + p1.subList(17, 20));
                Q.exec(
                        b,
                        "INSERT INTO posts (board_id, author_id, title, content, created_at) VALUES "
                                + "(1, 1, '새 글 a', 'x', NOW(6)), (1, 1, '새 글 b', 'x', NOW(6)), (1, 1, '새 글 c', 'x', NOW(6))");
                System.out.println(
                        "B 새 글 id       : " + Q.ids(b, "SELECT id FROM posts WHERE id > 1000000 ORDER BY id"));
                List<Long> p2 =
                        way.equals("OFFSET") ? Q.ids(a, offsetPage(2)) : Q.ids(a, keysetAfter(cur[0], p1.get(19)));
                System.out.println("A 2페이지 앞 5개 : " + p2.subList(0, 5));
                report(p1, p2, p2Before);
                Q.exec(b, "DELETE FROM posts WHERE id > 1000000");

                System.out.println();
                System.out.println("## " + way + " — 1페이지를 본 뒤 B가 1페이지의 5번째 글을 지운다");
                p1 = Q.ids(a, offsetPage(1));
                cur = Q.row(
                        a,
                        "SELECT DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f'), id FROM posts WHERE id = "
                                + p1.get(19));
                long victim = p1.get(4);
                String[] saved = Q.row(
                        b,
                        "SELECT board_id, author_id, title, content, "
                                + "DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f') FROM posts WHERE id = " + victim);
                System.out.println("A 1페이지 끝 3개 : " + p1.subList(17, 20));
                Q.exec(b, "DELETE FROM posts WHERE id = " + victim);
                System.out.println("B 지운 id        : " + victim);
                p2 = way.equals("OFFSET") ? Q.ids(a, offsetPage(2)) : Q.ids(a, keysetAfter(cur[0], p1.get(19)));
                System.out.println("A 2페이지 앞 5개 : " + p2.subList(0, 5));
                report(p1, p2, p2Before);
                Q.exec(
                        b,
                        "INSERT INTO posts (id, board_id, author_id, title, content, created_at) VALUES (" + victim
                                + ", " + saved[0] + ", " + saved[1] + ", '" + saved[2] + "', '" + saved[3] + "', '"
                                + saved[4]
                                + "')");
            }

            System.out.println();
            System.out.println("## keyset — B가 1페이지의 마지막 글(커서로 쓴 행)을 지우면");
            List<Long> p1 = Q.ids(a, offsetPage(1));
            String[] cur = Q.row(
                    a,
                    "SELECT DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f'), id FROM posts WHERE id = " + p1.get(19));
            long victim = p1.get(19);
            String[] saved = Q.row(
                    b,
                    "SELECT board_id, author_id, title, content, "
                            + "DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f') FROM posts WHERE id = " + victim);
            Q.exec(b, "DELETE FROM posts WHERE id = " + victim);
            System.out.println("B 지운 id        : " + victim);
            List<Long> p2 = Q.ids(a, keysetAfter(cur[0], victim));
            System.out.println("A 2페이지 앞 5개 : " + p2.subList(0, 5));
            report(p1, p2, p2Before);
            Q.exec(
                    b,
                    "INSERT INTO posts (id, board_id, author_id, title, content, created_at) VALUES (" + victim + ", "
                            + saved[0] + ", " + saved[1] + ", '" + saved[2] + "', '" + saved[3] + "', '" + saved[4]
                            + "')");

            Q.exec(b, "ALTER TABLE posts AUTO_INCREMENT = 1000001");
            System.out.println();
            System.out.println("(데이터를 되돌렸다: 행 수 " + Q.row(a, "SELECT COUNT(*) FROM posts")[0] + ", 2페이지 앞 5개 "
                    + Q.ids(a, offsetPage(2)).subList(0, 5) + ")");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    static void report(List<Long> p1, List<Long> p2, List<Long> p2Before) {
        long again = p2.stream().filter(p1::contains).count();
        long skipped = p2Before.isEmpty()
                ? 0
                : p2Before.stream()
                        .limit(1)
                        .filter(id -> !p1.contains(id) && !p2.contains(id))
                        .count();
        System.out.println("→ 1페이지에서 본 글이 2페이지에 또: " + again + "개 · 원래 2페이지 첫 글("
                + p2Before.get(0) + ")을 못 봄: " + (skipped > 0 ? "예" : "아니오") + " · 원래 2페이지와 같다: "
                + (p2.equals(p2Before) ? "예" : "아니오"));
    }

    public static void run(int reps) {
        run();
    }
}
