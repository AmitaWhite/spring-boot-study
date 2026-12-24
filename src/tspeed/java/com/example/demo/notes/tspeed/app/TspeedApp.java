package com.example.demo.notes.tspeed.app;

import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 테스트 대상 앱. 회원 · 팀(JPA, H2) · REST 컨트롤러 · 바깥 호출 둘(가격 · 메일).
 * 테스트 클래스는 이 패키지 아래(s1same …)에 있어 {@code @SpringBootTest}가 이 클래스를 찾는다.
 */
@SpringBootApplication
public class TspeedApp {
}
