package com.example.demo.notes.threads.basics;

/**
 * 스레드를 만드는 세 가지 방법과 start() vs run() 의 차이.
 *
 * <pre>
 * ./gradlew -q runMain -Pmain=com.example.demo.notes.threads.basics.ThreadCreationDemo
 * </pre>
 *
 * 확인할 것: run() 을 직접 부르면 새 스레드가 생기지 않고 main 스레드에서 그냥 메서드가 실행된다.
 */
public class ThreadCreationDemo {

    // 1) Thread 를 상속 — "작업"과 "실행 수단"이 한 클래스에 묶인다 (자바는 단일 상속이라 잘 안 씀)
    static class MyThread extends Thread {
        MyThread() {
            super("extends-Thread");
        }

        @Override
        public void run() {
            log("Thread 상속");
        }
    }

    // 2) Runnable 구현 — "할 일"만 정의하고, 실행은 Thread(또는 스레드 풀)에 맡긴다
    static class MyTask implements Runnable {
        @Override
        public void run() {
            log("Runnable 구현");
        }
    }

    public static void main(String[] args) throws InterruptedException {
        log("main 시작");

        Thread t1 = new MyThread();
        Thread t2 = new Thread(new MyTask(), "implements-Runnable");
        Thread t3 = new Thread(() -> log("람다(Runnable 은 함수형 인터페이스)"), "lambda");

        t1.start();
        t2.start();
        t3.start();
        t1.join();
        t2.join();
        t3.join();

        System.out.println("---- start() 대신 run() 을 직접 호출하면? ----");
        Thread wrong = new Thread(() -> log("run() 직접 호출"), "never-started");
        wrong.run(); // 새 스레드 없음 — 그냥 메서드 호출
        System.out.println("wrong.getState() = " + wrong.getState() + "  (start() 한 적이 없으니 여전히 NEW)");

        System.out.println("---- 같은 Thread 를 두 번 start() 하면? ----");
        try {
            t1.start();
        } catch (IllegalThreadStateException e) {
            System.out.println("IllegalThreadStateException — 스레드는 한 번만 시작할 수 있다 (t1 상태: " + t1.getState() + ")");
        }
    }

    static void log(String what) {
        System.out.printf("%-38s → 실행 스레드: %s%n", what, Thread.currentThread().getName());
    }
}
