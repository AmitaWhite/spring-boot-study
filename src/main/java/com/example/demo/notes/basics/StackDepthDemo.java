package com.example.demo.notes.basics;

/**
 * 스레드마다 있는 "스택"의 크기는 정해져 있다. 재귀를 끝없이 하면 몇 단계에서 넘치나.
 *
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.StackDepthDemo
 */
public class StackDepthDemo {

    static int depth;

    static void dive(long a, long b) {
        depth++;
        dive(a + 1, b + 1); // 지역 변수 · 인자가 프레임마다 쌓인다
    }

    public static void main(String[] args) throws InterruptedException {
        for (long kb : new long[] {256, 1024, 4096}) {
            depth = 0;
            Thread t = new Thread(
                    null,
                    () -> {
                        try {
                            dive(0, 0);
                        } catch (StackOverflowError e) {
                            System.out.printf("스택 %5d KB → %,8d 번째 호출에서 StackOverflowError%n", kb, depth);
                        }
                    },
                    "stack-" + kb,
                    kb * 1024);
            t.start();
            t.join();
        }
    }
}
