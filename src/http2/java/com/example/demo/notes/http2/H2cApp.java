package com.example.demo.notes.http2;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * docs/notes/http2 6절: Spring Boot(Tomcat)의 server.http2.enabled 를 TLS 없이 켜면 h2c 가 되는지 본다.
 *
 * <p>127.0.0.1:18445 에 뜬다(8080 은 쓰지 않는다). 끄려면 Ctrl+C.
 *
 * <pre>
 *   ./gradlew -q --offline http2Lab                                  (server.http2.enabled=true)
 *   ./gradlew -q --offline http2Lab -Pargs='--server.http2.enabled=false'
 * </pre>
 */
@SpringBootApplication
@RestController
public class H2cApp {

    @GetMapping("/proto")
    String proto(HttpServletRequest req) {
        return "tomcat saw " + req.getProtocol() + "\n";
    }

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(H2cApp.class);
        app.setDefaultProperties(java.util.Map.of(
                "server.port", "18445",
                "server.address", "127.0.0.1",
                "server.http2.enabled", "true",
                "spring.main.banner-mode", "off"));
        app.run(args);
    }
}
