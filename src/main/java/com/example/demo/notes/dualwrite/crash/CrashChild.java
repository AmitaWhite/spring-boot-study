package com.example.demo.notes.dualwrite.crash;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Profile;

/**
 * crash 실험의 자식 프로세스: 주문을 끝없이 만들고, 부모가 아무 때나 kill -9 한다.
 *
 * 부모(DualWriteLab)가 이 클래스를 java -cp … 로 직접 띄운다. 사람이 실행할 일은 없다.
 * 역할(dw.role):
 *   produce  주문을 만든다. dw.strategy = inside | aftercommit | outbox
 *   drain    (재시작 흉내) outbox 에 남은 메시지를 다 보내고 끝난다
 */
@Profile("dwchild")
@SpringBootApplication
public class CrashChild {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(CrashChild.class);
        app.setAdditionalProfiles("dwchild");
        app.run(args);
    }
}
