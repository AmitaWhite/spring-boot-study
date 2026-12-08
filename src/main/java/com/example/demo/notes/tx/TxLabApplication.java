package com.example.demo.notes.tx;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Profile;

/**
 * docs/notes/transactions 실습 전용 앱.
 *
 * DemoApplication 은 com.example.demo 전체를 스캔해서 커피 DataLoader, 생명주기 예제 등이 같이 뜬다.
 * 실험 출력이 묻히지 않도록 이 패키지(notes.tx)만 스캔하는 별도 진입점을 둔다.
 *
 * @Profile("tx"): DemoApplication 의 컴포넌트 스캔이 이 클래스를 설정 클래스로 주워 가지 않게 막는다.
 *
 *   ./gradlew -q txLab -Pscenario=stock
 */
@Profile("tx")
@SpringBootApplication
public class TxLabApplication {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(TxLabApplication.class);
        app.setAdditionalProfiles("tx");
        app.run(args);
    }
}
