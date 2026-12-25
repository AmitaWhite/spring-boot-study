package com.example.demo.notes.basics;

import java.util.ArrayList;
import java.util.List;

/**
 * 자바 스레드 = OS 스레드인지, 그리고 아무것도 안 하는 JVM 에도 스레드가 몇 개나 있는지 본다.
 *
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ThreadCountDemo -Pargs=100
 *
 * 실행 중에 다른 터미널에서 출력된 명령(ps -M ...)을 실행해 OS 가 보는 스레드 수를 센다.
 */
public class ThreadCountDemo {

    public static void main(String[] args) throws Exception {
        int extra = args.length > 0 ? Integer.parseInt(args[0]) : 0;
        long pid = ProcessHandle.current().pid();
        System.out.println("PID = " + pid);
        System.out.println(
                "자바가 아는 살아 있는 스레드(시작 직후) = " + Thread.getAllStackTraces().size());

        List<Thread> sleepers = new ArrayList<>();
        for (int i = 0; i < extra; i++) {
            Thread t = new Thread(
                    () -> {
                        try {
                            Thread.sleep(60_000);
                        } catch (InterruptedException e) {
                            // 끝내라는 신호
                        }
                    },
                    "sleeper-" + i);
            t.setDaemon(true);
            t.start();
            sleepers.add(t);
        }
        System.out.println("잠자는 스레드 " + extra + "개를 추가로 만든 뒤 = "
                + Thread.getAllStackTraces().size());
        System.out.println();
        System.out.println("20초 동안 기다린다. 다른 터미널에서:");
        System.out.println("  ps -M " + pid + " | tail -n +2 | wc -l      # OS 가 보는 스레드 수");
        System.out.println("  ps -o pid,rss,vsz,comm -p " + pid + "          # 실제 메모리 vs 가상 메모리");
        System.out.println("  jcmd " + pid + " Thread.print | grep '^\"'   # JVM 이 만든 스레드 이름");
        Thread.sleep(20_000);
    }
}
