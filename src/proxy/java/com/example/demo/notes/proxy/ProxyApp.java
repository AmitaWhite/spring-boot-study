package com.example.demo.notes.proxy;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * 프록시 뒤에 서는 실험 앱. 127.0.0.1 에만 뜬다(컨테이너는 host.docker.internal 로 닿는다).
 * 컴포넌트 스캔을 하지 않는다 — 이 클래스 안의 빈만 쓴다.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@RestController
public class ProxyApp {

    /** 앱에 도착한 요청 수 (포트별). 프록시가 막은 요청은 0 으로 남는다 */
    static final ConcurrentHashMap<Integer, AtomicInteger> ARRIVED = new ConcurrentHashMap<>();
    /** 앱이 본 원격 포트(= 프록시가 맺은 TCP 연결). keepalive 장면에서 센다 */
    static final Set<Integer> REMOTE_PORTS = ConcurrentHashMap.newKeySet();
    /** 도착한 요청을 한 줄씩 찍을지 */
    static volatile boolean logArrivals = true;

    static ConfigurableApplicationContext start(int port, String... props) {
        String[] base = {
            "server.address=127.0.0.1",
            "server.port=" + port,
            "spring.main.banner-mode=off",
            "logging.level.root=warn",
            "logging.pattern.console=%d{HH:mm:ss.SSS} %-5level %logger{36} - %msg%n",
            "spring.mvc.log-resolved-exception=true"
        };
        String[] all = new String[base.length + props.length];
        System.arraycopy(base, 0, all, 0, base.length);
        System.arraycopy(props, 0, all, base.length, props.length);
        return new SpringApplicationBuilder(ProxyApp.class).properties(all).run();
    }

    /** 다른 JVM 으로 띄울 때(환경 변수를 바꿔 띄우는 5절 장면). 인자: 포트, 그 뒤는 key=value 설정 */
    public static void main(String[] args) throws Exception {
        logArrivals = false;
        String[] props = java.util.Arrays.copyOfRange(args, 1, args.length);
        start(Integer.parseInt(args[0]), props);
        System.out.println("app-ready");
        System.in.read(); // 부모가 끝내면(표준 입력이 닫히면) 내려간다
        System.exit(0);
    }

    static int arrived(int port) {
        return ARRIVED.computeIfAbsent(port, p -> new AtomicInteger()).get();
    }

    @Value("${server.port}")
    int port;

    final AtomicInteger count = new AtomicInteger();

    String tag() {
        return "app:" + port;
    }

    /** 도착한 요청을 센다(컨트롤러보다 먼저, 본문을 읽기 전에) */
    @Bean
    Filter arrivalFilter() {
        return (req, res, chain) -> {
            HttpServletRequest r = (HttpServletRequest) req;
            ARRIVED.computeIfAbsent(r.getLocalPort(), p -> new AtomicInteger()).incrementAndGet();
            REMOTE_PORTS.add(r.getRemotePort());
            if (logArrivals) {
                ProxyLab.log("app:" + r.getLocalPort() + " <- " + r.getMethod() + " " + r.getRequestURI()
                        + (r.getQueryString() == null ? "" : "?" + r.getQueryString())
                        + " (원격 포트 " + r.getRemotePort() + ")");
            }
            chain.doFilter(req, res);
        };
    }

    /** ms 동안 일한다. 1초(긴 일은 10초)마다 한 줄 찍고, 끝에 응답을 쓴 결과를 찍는다 */
    @GetMapping("/work")
    void work(@RequestParam long ms, HttpServletResponse res) throws Exception {
        long step = ms > 10_000 ? 10_000 : 1_000;
        ProxyLab.log(tag() + " 일 시작 (" + ms + "ms 걸리는 일)");
        for (long done = 0; done < ms; ) {
            long s = Math.min(step, ms - done);
            Thread.sleep(s);
            done += s;
            if (done < ms) ProxyLab.log(tag() + " 일하는 중 " + done / 1000 + "s");
        }
        try {
            res.setContentType("text/plain");
            res.getWriter().write("done " + ms + "ms\n");
            res.flushBuffer();
            ProxyLab.log(tag() + " 일 끝 — 응답을 썼다(예외 없음)");
        } catch (IOException e) {
            ProxyLab.log(tag() + " 일 끝 — 응답을 못 썼다: " + e.getClass().getSimpleName());
        }
    }

    @GetMapping("/whoami")
    String whoami(HttpServletRequest r) {
        return "remoteAddr=" + r.getRemoteAddr() + " scheme=" + r.getScheme() + " server=" + r.getServerName() + ":"
                + r.getServerPort() + " xff=[" + r.getHeader("X-Forwarded-For") + "]\n";
    }

    /** 201 Created 의 Location — 요청 정보로 절대 주소를 만든다 */
    @GetMapping("/created")
    ResponseEntity<Void> created() {
        URI uri = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/items/1")
                .build()
                .toUri();
        return ResponseEntity.created(uri).build();
    }

    /** 302 리다이렉트 — 상대 경로를 준다 */
    @GetMapping("/go")
    void go(HttpServletResponse res) throws IOException {
        res.sendRedirect("/done");
    }

    @RequestMapping("/count")
    String count(HttpServletRequest r) {
        int n = count.incrementAndGet();
        ProxyLab.log(tag() + " " + r.getMethod() + " /count 처리 (이 서버 " + n + "번째)");
        return tag() + " count=" + n + "\n";
    }

    int count() {
        return count.get();
    }

    @GetMapping("/port")
    String port(HttpServletRequest r) {
        return "remotePort=" + r.getRemotePort() + "\n";
    }

    /** 본문을 그대로 읽어 바이트 수를 센다(멀티파트 아님) */
    @PostMapping("/upload")
    String upload(InputStream in) throws IOException {
        long n = in.transferTo(java.io.OutputStream.nullOutputStream());
        ProxyLab.log(tag() + " /upload 본문 " + n + "바이트 읽음");
        return "read " + n + " bytes\n";
    }

    @PostMapping("/multipart")
    String multipart(@RequestParam("file") MultipartFile file) {
        ProxyLab.log(tag() + " /multipart 파일 " + file.getSize() + "바이트");
        return "file " + file.getSize() + " bytes\n";
    }
}
