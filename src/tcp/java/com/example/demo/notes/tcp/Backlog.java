package com.example.demo.notes.tcp;

import java.net.*;
import java.util.*;

// 서버가 accept()를 늦게 하면, 대기열(backlog)이 찬 뒤의 연결은 어떻게 되나
//   args: backlog  connectTimeoutMs(0 = 안 걸기)  acceptEveryMs(0 = 영영 안 받기)
public class Backlog {
    public static void main(String[] args) throws Exception {
        int backlog = Integer.parseInt(args[0]);
        int timeoutMs = Integer.parseInt(args[1]);
        int acceptEveryMs = args.length > 2 ? Integer.parseInt(args[2]) : 0;
        long start = System.nanoTime();
        try (ServerSocket ss = new ServerSocket(9090, backlog)) {
            if (acceptEveryMs > 0) {
                Thread t = new Thread(() -> slowAccept(ss, acceptEveryMs, start));
                t.setDaemon(true);
                t.start();
            }
            List<Socket> keep = new ArrayList<>();
            for (int i = 1; i <= backlog + 4; i++) {
                Socket c = new Socket();
                long t0 = System.nanoTime();
                String result;
                try {
                    c.connect(new InetSocketAddress("127.0.0.1", 9090), timeoutMs);
                    keep.add(c);
                    result = "성공";
                } catch (Exception e) {
                    result = e.getClass().getSimpleName() + ": " + e.getMessage();
                }
                long t1 = System.nanoTime();
                System.out.printf(
                        "연결 %d: %,6.0fms에 시작 → connect %,6.0fms  %s%n", i, (t0 - start) / 1e6, (t1 - t0) / 1e6, result);
            }
        }
    }

    static void slowAccept(ServerSocket ss, int everyMs, long start) {
        try {
            while (true) {
                Thread.sleep(everyMs);
                ss.accept();
                System.out.printf("   (서버: %,.0fms에 accept 하나)%n", (System.nanoTime() - start) / 1e6);
            }
        } catch (Exception e) {
            // 서버 소켓이 닫히면 끝
        }
    }
}
