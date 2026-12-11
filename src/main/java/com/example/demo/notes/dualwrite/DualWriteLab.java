package com.example.demo.notes.dualwrite;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Profile;

/**
 * docs/notes/dual-write 실습 전용 앱 (부모 프로세스).
 *
 * - 가짜 메시지 브로커(HTTP)를 띄우고, H2 파일 DB 를 AUTO_SERVER 로 연다.
 *   그래서 이 프로세스가 DB 서버 노릇을 하고, crash 실험의 자식 JVM 은 TCP 로 붙는다.
 *   자식을 kill -9 해도 DB 는 멀쩡하다 (실제 서비스에서 앱 서버만 죽는 상황과 같다).
 * - 시나리오: crash · relay · consumer · idem · version
 *
 * @Profile("dualwrite"): DemoApplication 의 컴포넌트 스캔이 이 클래스를 주워 가지 않게 막는다.
 *
 *   ./gradlew -q dualWriteLab -Pscenario=crash
 */
@Profile("dualwrite")
@SpringBootApplication
public class DualWriteLab {

    /** H2 파일이 놓이는 곳. 실행할 때마다 지우고 새로 만든다. */
    public static final Path H2_DIR = Path.of("build", "dualwrite", "h2");

    public static void main(String[] args) throws IOException {
        deleteRecursively(H2_DIR);
        SpringApplication app = new SpringApplication(DualWriteLab.class);
        app.setAdditionalProfiles("dualwrite");
        app.run(args);
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        }
    }
}
