package com.example.demo.notes.threads.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * nginx 뒤에 있을 때 "누가 · 어떤 프로토콜로 · 몇 번 인스턴스에" 왔는지 보여 준다.
 * 로드밸런싱(어느 포트가 받았나)과 SSL 종료(Tomcat 은 http 로 받는데 원래는 https) 확인용.
 */
@Profile("threads")
@RestController
public class ProxyEchoController {

    @Value("${server.port}")
    private int port;

    @GetMapping("/threads/whoami")
    public String whoami(HttpServletRequest request) {
        return String.format(
                "instance=:%d  tomcatSaw=%s://%s  remoteAddr=%s  X-Forwarded-For=%s  X-Forwarded-Proto=%s%n",
                port,
                request.getScheme(),
                request.getHeader("Host"),
                request.getRemoteAddr(),
                request.getHeader("X-Forwarded-For"),
                request.getHeader("X-Forwarded-Proto"));
    }
}
