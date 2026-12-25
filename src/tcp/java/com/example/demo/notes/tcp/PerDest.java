package com.example.demo.notes.tcp;

import java.io.*;
import java.net.*;

// 임시 포트 한도는 기계에 하나일까, 목적지(IP:포트)마다 따로일까
//   서버 소켓 둘(9090 · 9091)을 띄우고 9090 → 9091 → 9090 순서로
//   "연결 열고 바로 닫기(클라이언트가 먼저 닫음)"를 실패할 때까지 되풀이한다.
//   -Psysctl 로 임시 포트 범위를 좁혀서 돌린다.
//   args: [목적지마다 최대 시도 수(기본 300)]
public class PerDest {
    public static void main(String[] args) throws Exception {
        int max = args.length > 0 ? Integer.parseInt(args[0]) : 300;
        try (ServerSocket a = new ServerSocket(9090, 4096);
                ServerSocket b = new ServerSocket(9091, 4096)) {
            drain(a);
            drain(b);
            for (int port : new int[] {9090, 9091, 9090}) {
                int ok = 0;
                String stop = null;
                for (int i = 0; i < max; i++) {
                    try (Socket c = new Socket("127.0.0.1", port)) {
                        ok++;
                    } catch (IOException e) {
                        stop = e.getClass().getSimpleName() + ": " + e.getMessage();
                        break;
                    }
                }
                if (stop == null) {
                    System.out.printf("%d: %,d번 모두 성공%n", port, ok);
                } else {
                    System.out.printf("%d: %,d번 성공, %,d번째 %s%n", port, ok, ok + 1, stop);
                }
            }
        }
    }

    // 연결을 받아 상대가 닫을 때까지 읽고 닫는다
    static void drain(ServerSocket ss) {
        Thread t = new Thread(() -> {
            while (true) {
                try (Socket s = ss.accept()) {
                    s.getInputStream().read();
                } catch (IOException e) {
                    if (ss.isClosed()) return;
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }
}
