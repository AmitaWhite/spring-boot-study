package com.example.demo.notes.basics;

/**
 * 가시성: 한 스레드가 바꾼 값을 다른 스레드가 "영원히" 못 볼 수도 있다.
 *
 * 일반 필드는 JIT 가 "이 반복문 안에서는 stop 을 아무도 안 바꾸네" 하고
 * 한 번만 읽도록 최적화해 버릴 수 있다. volatile 은 매번 메모리에서 읽게 강제한다.
 *
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.VisibilityDemo
 */
public class VisibilityDemo {

    static boolean plainStop;
    static volatile boolean volatileStop;

    public static void main(String[] args) throws Exception {
        run("일반 필드", false);
        run("volatile", true);
    }

    static void run(String label, boolean useVolatile) throws Exception {
        Thread worker = new Thread(() -> {
            long spins = 0;
            if (useVolatile) {
                while (!volatileStop) {
                    spins++;
                }
            } else {
                while (!plainStop) {
                    spins++;
                }
            }
            System.out.printf("  [%s] 작업 스레드: 멈춤 신호를 봤다 (%,d번 돌았음)%n", label, spins);
        });
        worker.setDaemon(true);                      // 안 멈춰도 프로그램은 끝나게
        worker.start();
        Thread.sleep(500);                           // 반복문이 충분히 돌아 JIT 컴파일되게
        if (useVolatile) {
            volatileStop = true;
        } else {
            plainStop = true;
        }
        System.out.printf("  [%s] main: stop = true 로 바꿨다%n", label);
        worker.join(2000);
        System.out.printf("  [%s] 2초 뒤 작업 스레드 살아 있나? %s%n%n", label, worker.isAlive());
    }
}
