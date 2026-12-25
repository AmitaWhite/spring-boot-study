package com.example.demo.notes.basics;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/**
 * 기초 10. 컨테이너 — docs/notes/basics/10-container.md
 *
 * 컨테이너 안에서 돌릴 작은 프로그램. 절마다 docker 명령으로 띄운다.
 *
 *   log  <파일>          stdout 과 파일에 한 줄씩 쓴다 (1절: 무엇이 남나)
 *   serve <주소> <포트>  HTTP 서버. 주소는 127.0.0.1 또는 0.0.0.0 (2절)
 *   call <호스트> <포트> 그 주소로 HTTP 요청을 보내 본다 (2절)
 *   wait                 PID 를 찍고 기다린다. SIGTERM 이면 셧다운 훅이 돈다 (3절)
 */
public class ContainerDemo {

    private static final DateTimeFormatter T = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    public static void main(String[] args) throws Exception {
        switch (args.length == 0 ? "" : args[0]) {
            case "log" -> log(Path.of(args[1]));
            case "serve" -> serve(args[1], Integer.parseInt(args[2]));
            case "call" -> call(args[1], Integer.parseInt(args[2]));
            case "wait" -> waitForSignal();
            default -> System.out.println("사용법: log <파일> | serve <주소> <포트> | call <호스트> <포트> | wait");
        }
    }

    // 1절 — stdout 에 세 줄, 파일에 세 줄
    static void log(Path file) throws IOException {
        for (int i = 1; i <= 3; i++) {
            String line = "주문 " + i + " 처리";
            System.out.println("[stdout] " + line);
            Files.writeString(
                    file,
                    "[file] " + line + "\n",
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        }
        System.out.println("파일 " + file + " 크기 = " + Files.size(file) + " 바이트");
    }

    // 2절 — 어느 주소에 귀를 여나
    static void serve(String bind, int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(bind, port), 0);
        server.createContext("/", ex -> {
            String where = Files.exists(Path.of("/.dockerenv")) ? "컨테이너 안" : "컨테이너 밖";
            byte[] body = ("hello — " + where + "에서 답함\n").getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        System.out.println("듣는 중: " + bind + ":" + port);
    }

    // 2절 — 컨테이너 안에서 "localhost" 는 누구인가
    static void call(String host, int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 2000);
            s.setSoTimeout(2000);
            s.getOutputStream()
                    .write(("GET / HTTP/1.0\r\nHost: " + host + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            InputStream in = s.getInputStream();
            String resp = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            String last = resp.strip().lines().reduce((a, b) -> b).orElse("");
            System.out.println(host + ":" + port + " → 응답: " + last);
        } catch (IOException e) {
            System.out.println(host + ":" + port + " → " + e);
        }
    }

    // 3절 — 신호를 받는가
    static void waitForSignal() throws InterruptedException {
        long start = System.nanoTime();
        Runtime.getRuntime()
                .addShutdownHook(new Thread(() -> System.out.println(now() + " 셧다운 훅 실행 — 정리하고 끝낸다 ("
                        + (System.nanoTime() - start) / 1_000_000 / 1000.0 + "초 살았다)")));
        System.out.println(now() + " 자바 PID = " + ProcessHandle.current().pid() + ", 부모 PID = "
                + ProcessHandle.current().parent().map(p -> p.pid()).orElse(-1L));
        Thread.sleep(Long.MAX_VALUE);
    }

    static String now() {
        return LocalTime.now().format(T);
    }
}
