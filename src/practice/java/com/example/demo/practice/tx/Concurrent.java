package com.example.demo.practice.tx;

import java.util.function.BooleanSupplier;

/** 여러 요청이 동시에 들어오는 상황을 흉내 낸다. 1단계에서 직접 만들고 2 ~ 6단계 테스트가 쓴다. */
public final class Concurrent {

    private Concurrent() {}

    /**
     * action 을 tasks 번, threads 개 스레드로 "동시에" 실행하고 true 를 돌려준 횟수를 센다.
     * action 이 예외를 던지면 실패로 센다.
     *
     * TODO 1-1. 순서대로:
     *  1) ExecutorService 를 threads 개짜리 고정 풀로 만든다           (Executors.newFixedThreadPool)
     *  2) 출발 신호용 CountDownLatch(1), 끝 확인용 CountDownLatch(tasks)
     *  3) 성공 횟수는 여러 스레드가 올리니 AtomicInteger
     *  4) tasks 번 submit. 각 작업은
     *       출발 신호를 기다리고(await) → action 실행 → true 면 성공 +1
     *       예외는 잡아서 무시(실패로 셈) → finally 에서 끝 latch 를 countDown
     *  5) 전부 submit 한 뒤 출발 신호를 countDown — 모두가 한꺼번에 출발한다
     *  6) 끝 latch 를 기다리고(넉넉히 30초), 풀을 shutdown, 성공 횟수를 돌려준다
     *
     * 왜 출발 신호가 필요한가: 없으면 먼저 submit 한 작업이 혼자 끝나 버려서 "동시"가 덜 된다.
     */
    public static int countSuccess(int threads, int tasks, BooleanSupplier action) throws InterruptedException {
        throw new UnsupportedOperationException("TODO 1-1: Concurrent.countSuccess 를 채우세요");
    }
}
