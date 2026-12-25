package com.example.demo.notes.sched.app;

/**
 * 실험 대상 앱이 찍는 사건 한 줄. 지휘자(SchedLab)가 이 줄만 골라 읽는다.
 *
 *   EV|에포크ms|기준부터ms|스레드|서버|작업|회차|무엇
 *
 * 기준(t0)은 지휘자가 --sched.t0 로 주면 그 값(서버 둘이 같은 시간 축을 쓰게),
 * 아니면 컨텍스트 refresh 가 끝난 순간이다(스케줄 등록 직전).
 */
public final class Ev {

    static volatile long t0;
    static volatile String server = "-";

    private Ev() {}

    public static void ev(String job, int round, String what) {
        long now = System.currentTimeMillis();
        System.out.println(
                "EV|" + now + "|" + (now - t0) + "|" + Thread.currentThread().getName()
                        + (Thread.currentThread().isVirtual() ? "(가상)" : "") + "|" + server + "|"
                        + job + "|" + round + "|" + what);
    }

    public static void info(String what) {
        System.out.println("INFO|" + what);
    }

    /** 잠든 중 인터럽트면 플래그를 되살리고 true. */
    public static boolean sleep(long ms) {
        try {
            Thread.sleep(ms);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        }
    }
}
