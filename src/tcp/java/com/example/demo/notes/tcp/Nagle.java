package com.example.demo.notes.tcp;

import java.io.*;
import java.net.*;
import java.util.Arrays;

// 요청을 "머리 100바이트 + 몸 100바이트"로 나눠 쓰고 1바이트 답을 기다린다. 한 번 왕복에 몇 ms?
//   split   : write 두 번 (기본 설정 = Nagle 켜짐)
//   nodelay : write 두 번 + setTcpNoDelay(true)
//   one     : 머리와 몸을 한 배열로 합쳐 write 한 번
//   buffered: BufferedOutputStream 에 두 번 쓰고 flush 한 번
public class Nagle {
    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "split";
        int rounds = 200;
        try (ServerSocket ss = new ServerSocket(0)) {
            Thread server = new Thread(() -> serve(ss, rounds));
            server.start();
            try (Socket c = new Socket("127.0.0.1", ss.getLocalPort())) {
                c.setTcpNoDelay(mode.equals("nodelay"));
                OutputStream out = mode.equals("buffered")
                        ? new BufferedOutputStream(c.getOutputStream())
                        : c.getOutputStream();
                InputStream in = c.getInputStream();
                byte[] head = new byte[100], body = new byte[100], both = new byte[200];
                long[] t = new long[rounds];
                for (int i = 0; i < rounds; i++) {
                    long s = System.nanoTime();
                    if (mode.equals("one")) {
                        out.write(both);
                    } else {
                        out.write(head);
                        out.write(body);
                    }
                    out.flush();
                    if (in.read() < 0) throw new EOFException();
                    t[i] = System.nanoTime() - s;
                }
                Arrays.sort(t);
                System.out.printf("%-8s 왕복 %d번  p50 %6.2fms  p90 %6.2fms  최대 %6.2fms%n",
                        mode, rounds, t[rounds / 2] / 1e6, t[rounds * 9 / 10] / 1e6,
                        t[rounds - 1] / 1e6);
            }
            server.join();
        }
    }

    // 200바이트를 다 받아야 답한다 (머리만 보고는 답할 수 없는 서버)
    static void serve(ServerSocket ss, int rounds) {
        try (Socket s = ss.accept()) {
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            byte[] buf = new byte[200];
            for (int i = 0; i < rounds; i++) {
                int got = 0;
                while (got < 200) {
                    int r = in.read(buf, got, 200 - got);
                    if (r < 0) return;
                    got += r;
                }
                out.write(1);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
