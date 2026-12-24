package com.example.demo.notes.dt.common;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 같은 실험을 reps 번 돌려 1회의 출력만 찍고, 2회부터는 1회와 글자까지 같은지만 적는다.
 * 결과가 실행마다 같은 실험(시간이 아니라 값을 보는 실험)에 쓴다.
 */
public final class Reps {

    private Reps() {
    }

    public static void run(int reps, Consumer<List<String>> body) {
        List<String> first = null;
        List<String> same = new ArrayList<>();
        for (int r = 1; r <= reps; r++) {
            List<String> out = new ArrayList<>();
            body.accept(out);
            if (first == null) {
                first = out;
                out.forEach(System.out::println);
            } else {
                same.add(r + "회 " + (out.equals(first) ? "같음" : "다름"));
                if (!out.equals(first)) {
                    System.out.println("## " + r + "회 출력 (1회와 다르다)");
                    out.forEach(System.out::println);
                }
            }
        }
        System.out.println();
        System.out.println("(" + reps + "회 돌림. 1회 출력만 찍었다. 1회와 비교: "
                + (same.isEmpty() ? "-" : String.join(" · ", same)) + ")");
    }
}
