package com.example.demo.notes.deploy.target;

import jakarta.annotation.PreDestroy;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 종료 과정의 시각을 EV 줄로 남기고, 드레인 지연(D)을 건다. */
@Profile("deploy")
@Component
class Lifecycle implements SmartLifecycle {

    /**
     * 드레인 지연. SIGTERM 뒤 이만큼 웹 서버를 그대로 둔다(readiness 는 이미 거절 상태).
     * 쿠버네티스의 preStop sleep 을 앱 안에서 흉내 낸 것.
     * phase 가 가장 높아서(Integer.MAX_VALUE) 웹 서버의 graceful 단계(MAX − 1024)보다 먼저 멈춘다.
     */
    @Value("${deploy.drain-ms:0}")
    private long drainMs;

    private volatile boolean running;

    @Override
    public void start() {
        running = true;
    }

    @Override
    public void stop() {
        DeployTargetApp.ev("drain-start " + drainMs);
        try {
            Thread.sleep(drainMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        DeployTargetApp.ev("drain-end");
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }

    @EventListener
    void ready(ApplicationReadyEvent e) {
        DeployTargetApp.ev("app-ready");
    }

    @EventListener
    void readiness(AvailabilityChangeEvent<ReadinessState> e) {
        DeployTargetApp.ev("readiness " + e.getState());
    }

    @EventListener
    void closed(ContextClosedEvent e) {
        DeployTargetApp.ev("context-closed");
    }

    @PreDestroy
    void destroy() {
        DeployTargetApp.ev("destroy");
    }
}
