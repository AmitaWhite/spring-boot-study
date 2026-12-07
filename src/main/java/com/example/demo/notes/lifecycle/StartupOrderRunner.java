package com.example.demo.notes.lifecycle;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.example.demo.coffee.CoffeeRepository;

import jakarta.annotation.PostConstruct;

/**
 * 초기화 훅 3종의 실행 시점 차이를 드러내는 빈.
 *
 * 콘솔에서 실제로 확인되는 순서:
 *   @PostConstruct        → 이 빈 하나가 준비된 직후. 다른 빈들은 아직 준비 전일 수 있다.
 *   ApplicationRunner     → 모든 빈 준비 + 내장 Tomcat 기동 완료 후.
 *   ApplicationReadyEvent → 러너들까지 전부 끝난, 애플리케이션의 진짜 마지막 지점.
 *
 * DataLoader가 쓰는 @PostConstruct는 "나 자신을 준비하는" 용도이고,
 * 초기 데이터 적재처럼 "애플리케이션 전체가 준비된 뒤 해야 하는 일"에는
 * ApplicationRunner 쪽이 안전하다.
 */
@Component
public class StartupOrderRunner implements ApplicationRunner {

    private static final String TAG = "[STARTUP]";

    private final CoffeeRepository coffeeRepository;

    public StartupOrderRunner(CoffeeRepository coffeeRepository) {
        this.coffeeRepository = coffeeRepository;
    }

    @PostConstruct
    public void onPostConstruct() {
        System.out.println(TAG + " (A) @PostConstruct — 컨텍스트 준비 중, 웹 서버 아직 없음");
    }

    @Override
    public void run(ApplicationArguments args) {
        long count = coffeeRepository.count();
        System.out.println(TAG + " (B) ApplicationRunner — 웹 서버 기동 완료. "
                + "DataLoader가 넣은 커피 = " + count + "건");
        System.out.println(TAG + "     전달된 실행 인자 = " + args.getSourceArgs().length + "개");
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        System.out.println(TAG + " (C) ApplicationReadyEvent — 모든 준비 완료, 요청 받을 수 있음");
    }
}
