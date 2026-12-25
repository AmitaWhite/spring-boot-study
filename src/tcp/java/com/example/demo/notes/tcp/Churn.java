package com.example.demo.notes.tcp;

import java.io.*;
import java.net.*;
import java.nio.file.*;

// 짧은 요청을 n번 보낸다. 요청마다 연결을 새로 열고 닫으면 무엇이 쌓이나
//   args: n  [new|keep]  [client|server]  [지켜볼 초]  [초당 요청 수(0 = 최대한 빨리)]
//   new    : 요청마다 연결을 열고 닫는다     keep : 연결 하나로 n번
//   client : 클라이언트가 먼저 닫는다         server : 서버가 먼저 닫는다
public class Churn {
    public static void main(String[] args) throws Exception {
        int n = Integer.parseInt(args[0]);
        boolean keep = args.length > 1 && args[1].equals("keep");
        boolean serverCloses = args.length > 2 && args[2].equals("server");
        try (ServerSocket ss = new ServerSocket(9090, 4096)) {
            Thread server = new Thread(() -> serve(ss, keep, serverCloses));
            server.setDaemon(true);
            server.start();
            int perSec = args.length > 4 ? Integer.parseInt(args[4]) : 0;
            long t0 = System.nanoTime();
            int ok = 0;
            String stop = null;
            Socket c = null;
            try {
                for (int i = 0; i < n; i++) {
                    if (perSec > 0) { // 초당 perSec번 속도로 맞춘다
                        long due = t0 + i * 1_000_000_000L / perSec;
                        while (System.nanoTime() < due) Thread.onSpinWait();
                    }
                    if (c == null) c = new Socket("127.0.0.1", 9090);
                    c.getOutputStream().write(1);
                    if (c.getInputStream().read() < 0) throw new EOFException();
                    ok++;
                    if (!keep) {
                        if (serverCloses) c.getInputStream().read(); // 서버가 닫기를 기다린다
                        c.close();
                        c = null;
                    }
                }
            } catch (IOException e) {
                stop = e.toString();
            } finally {
                if (c != null) c.close();
            }
            double sec = (System.nanoTime() - t0) / 1e9;
            Thread.sleep(200);
            System.out.printf(
                    "요청 %,d번 성공 · %.2f초 · 초당 %,.0f번 (%s, %s 먼저 닫음)%n",
                    ok, sec, ok / sec, keep ? "연결 하나" : "요청마다 새 연결", serverCloses ? "서버" : "클라이언트");
            if (stop != null) System.out.println("멈춘 이유: " + stop);
            System.out.println("TIME_WAIT 소켓: " + timeWait());
            int watch = args.length > 3 ? Integer.parseInt(args[3]) : 0;
            for (int t = 10; t <= watch; t += 10) { // 10초마다 다시 센다
                Thread.sleep(10_000);
                System.out.printf("  %3d초 뒤 TIME_WAIT: %s%n", t, timeWait());
            }
        }
    }

    static void serve(ServerSocket ss, boolean keep, boolean serverCloses) {
        while (true) {
            try (Socket s = ss.accept()) {
                InputStream in = s.getInputStream();
                OutputStream out = s.getOutputStream();
                while (in.read() >= 0) {
                    out.write(1);
                    if (!keep && serverCloses) break; // 답하고 서버가 먼저 닫는다
                }
            } catch (IOException e) {
                if (ss.isClosed()) return;
            }
        }
    }

    // /proc/net/tcp · tcp6 의 상태 칸(4번째)이 06 이면 TIME_WAIT (Linux 에서만 셀 수 있다)
    // 2번째 칸(내 주소:포트)의 포트가 9090(16진수 2382)이면 서버 쪽 소켓이다
    static String timeWait() throws IOException {
        long server = 0, client = 0;
        boolean found = false;
        for (String f : new String[] {"/proc/net/tcp", "/proc/net/tcp6"}) {
            Path p = Path.of(f);
            if (!Files.exists(p)) continue;
            found = true;
            for (String line :
                    Files.readAllLines(p).subList(1, Files.readAllLines(p).size())) {
                String[] c = line.trim().split("\\s+");
                if (!c[3].equals("06")) continue;
                if (c[1].endsWith(":2382")) server++;
                else client++;
            }
        }
        if (!found) return "(Linux가 아니라 셀 수 없음)";
        return String.format("%,d개 (서버 쪽 %,d · 클라이언트 쪽 %,d)", server + client, server, client);
    }
}
