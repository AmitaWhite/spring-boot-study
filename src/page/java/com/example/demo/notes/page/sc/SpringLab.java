package com.example.demo.notes.page.sc;

import com.example.demo.notes.page.app.PageApp;
import com.example.demo.notes.page.app.Post;
import com.example.demo.notes.page.app.PostRepository;
import com.example.demo.notes.page.common.Box;
import com.example.demo.notes.page.common.Q;
import com.example.demo.notes.page.common.Text;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Sort;

/**
 * 8절 뒷부분: Spring Data JPA 의 Page 와 Slice 는 서버에 무엇을 보내나.
 * 서버가 받은 문장은 general log 로 본다(서버 전체 값이다. 이 실험 동안 다른 연결이 posts 를 읽지 않아야 한다).
 */
public final class SpringLab {

    private SpringLab() {}

    static Pageable newest(int page, int size) {
        return PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
    }

    public static void run(int reps) {
        try (ConfigurableApplicationContext ctx = PageApp.start()) {
            PostRepository repo = ctx.getBean(PostRepository.class);
            System.out.println();
            System.out.println("정렬 = Sort.by(Sort.Order.desc(\"createdAt\"), Sort.Order.desc(\"id\"))");
            repo.findByBoardId(1, newest(0, 20)); // 예열: Hibernate 가 쿼리를 처음 만드는 일을 빼려고

            one("(1) Page — findByBoardId(1, PageRequest.of(0, 20, 정렬))", () -> repo.findByBoardId(1, newest(0, 20)));
            one(
                    "(2) Slice — findSliceByBoardId(1, PageRequest.of(0, 20, 정렬))",
                    () -> repo.findSliceByBoardId(1, newest(0, 20)));
            one(
                    "(3) Page, 마지막 페이지가 덜 찼을 때 — 게시판 5(1000행), PageRequest.of(33, 30)",
                    () -> repo.findByBoardId(5, newest(33, 30)));
            one(
                    "(4) Page, 첫 페이지가 덜 찼을 때 — 글이 없는 게시판 9, PageRequest.of(0, 20)",
                    () -> repo.findByBoardId(9, newest(0, 20)));
            one(
                    "(5) Page, 끝을 넘은 페이지 — 게시판 5(1000행), PageRequest.of(60, 20)",
                    () -> repo.findByBoardId(5, newest(60, 20)));

            System.out.println();
            System.out.println("## (6) 시간: Page 와 Slice, 게시판 1(60만 행) (general log 끔, 예열 1회 뒤 " + reps + "회)");
            System.out.println(Text.l("페이지", 22) + Text.l("Page ms", 22) + "Slice ms");
            for (int page : new int[] {0, 5_000, 25_000}) {
                double[] tp = time(() -> repo.findByBoardId(1, newest(page, 20)), reps);
                double[] ts = time(() -> repo.findSliceByBoardId(1, newest(page, 20)), reps);
                System.out.println(Text.l(page + " (OFFSET " + page * 20 + ")", 22) + Text.l(Q.ms(tp), 22) + Q.ms(ts));
            }
        }
    }

    static void one(String title, Supplier<Slice<Post>> call) {
        System.out.println();
        System.out.println("## " + title);
        Box.logOn();
        Slice<Post> r = call.get();
        Box.logOff();
        List<String> sqls = Box.logged("posts");
        if (r instanceof Page<Post> p) {
            System.out.println("결과: 내용 " + p.getNumberOfElements() + "행 · getTotalElements()=" + p.getTotalElements()
                    + " · getTotalPages()=" + p.getTotalPages() + " · hasNext()=" + p.hasNext());
        } else {
            System.out.println(
                    "결과: 내용 " + r.getNumberOfElements() + "행 · hasNext()=" + r.hasNext() + " (Slice 에는 전체 건수가 없다)");
        }
        System.out.println("서버가 받은 문장 " + sqls.size() + "개 (general log, posts 가 든 것만):");
        for (String s : sqls) {
            System.out.println("  " + Text.wrap(shorten(s), 74, "    "));
        }
    }

    /** select 목록의 열 이름 여섯 개는 길기만 해서 줄인다 */
    static String shorten(String sql) {
        return sql.replaceAll(
                "select p1_0\\.id,p1_0\\.author_id,p1_0\\.board_id,p1_0\\.content,p1_0\\.created_at," + "p1_0\\.title",
                "select p1_0.id, …(열 6개)");
    }

    static double[] time(Supplier<?> s, int reps) {
        s.get();
        double[] out = new double[reps];
        for (int i = 0; i < reps; i++) {
            long t0 = System.nanoTime();
            s.get();
            out[i] = (System.nanoTime() - t0) / 1e6;
        }
        return out;
    }

    public static void run() {
        run(3);
    }
}
