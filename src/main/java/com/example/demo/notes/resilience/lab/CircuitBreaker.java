package com.example.demo.notes.resilience.lab;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 손으로 만든 최소한의 서킷 브레이커 (실습용 — 실무에서는 Resilience4j 같은 라이브러리를 쓴다).
 *
 * 전기 차단기처럼 세 상태를 오간다.
 *
 *   CLOSED ──(최근 window 개 중 실패율 ≥ threshold)──▶ OPEN
 *     ▲                                                 │ openMs 가 지나면
 *     │ 시험 호출 probes 개가 전부 성공                  ▼
 *     └──────────────────────────────────────────── HALF_OPEN
 *                     시험 호출이 하나라도 실패하면 다시 OPEN
 *
 *  - CLOSED    : 평소. 모든 호출을 통과시키고 결과를 기록한다
 *  - OPEN      : 차단. 외부 서버를 부르지 않고 바로 실패시킨다 (빠른 실패)
 *  - HALF_OPEN : 시험. 몇 개만 통과시켜서 외부 서버가 살아났는지 본다
 */
public final class CircuitBreaker {

    public enum State {
        CLOSED,
        OPEN,
        HALF_OPEN
    }

    private final int window;
    private final int minCalls;
    private final double threshold;
    private final long openMs;
    private final int probes;

    private State state = State.CLOSED;
    private final Deque<Boolean> recent = new ArrayDeque<>();
    private long openedAt;
    private int probesIssued;
    private int probesSucceeded;

    public CircuitBreaker(int window, int minCalls, double threshold, long openMs, int probes) {
        this.window = window;
        this.minCalls = minCalls;
        this.threshold = threshold;
        this.openMs = openMs;
        this.probes = probes;
    }

    /** 호출해도 되나? false 면 외부 서버를 부르지 말고 바로 실패(또는 대체 응답)한다 */
    public synchronized boolean tryAcquire() {
        long now = System.currentTimeMillis();
        if (state == State.OPEN && now - openedAt >= openMs) {
            state = State.HALF_OPEN;
            probesIssued = 0;
            probesSucceeded = 0;
        }
        return switch (state) {
            case CLOSED -> true;
            case OPEN -> false;
            case HALF_OPEN -> {
                if (probesIssued < probes) {
                    probesIssued++;
                    yield true;
                }
                yield false;
            }
        };
    }

    public synchronized void onResult(boolean success) {
        if (state == State.HALF_OPEN) {
            // 주의: 여기서는 들어온 결과를 모두 시험 호출의 결과로 센다.
            // 열리기 전에 출발한 호출이 늦게 끝나도 섞일 수 있지만, 이 실험은
            // 호출 타임아웃(500ms)이 열림 시간(1000ms)보다 짧아서 그런 결과가 없다.
            if (!success) {
                open();
            } else if (++probesSucceeded >= probes) {
                state = State.CLOSED;
                recent.clear();
            }
            return;
        }
        if (state == State.OPEN) {
            return; // 열리기 전에 출발했던 호출의 결과 — 무시
        }
        recent.addLast(success);
        if (recent.size() > window) {
            recent.removeFirst();
        }
        if (recent.size() >= minCalls) {
            long fails = recent.stream().filter(ok -> !ok).count();
            if ((double) fails / recent.size() >= threshold) {
                open();
            }
        }
    }

    public synchronized State state() {
        return state;
    }

    private void open() {
        state = State.OPEN;
        openedAt = System.currentTimeMillis();
        recent.clear();
    }
}
