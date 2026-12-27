// 요청 n번의 걸린 시간을 잰다. `java Bench.java <n> <new|keep> [읽기타임아웃ms] [경로]`
//
//   new   요청마다 연결을 새로 열고 닫는다(Connection: close)
//   keep  연결 하나로 보낸다. 타임아웃이 나면 그 연결을 버리고 새로 연다
//   읽기타임아웃ms  0이면 안 건다(기본 0)
//   경로  기본 "/" (응답 6바이트). "/big?kb=64"처럼 바꿀 수 있다
//
// 서버는 pkt-lab-srv:18410. 첫 요청 하나는 데우기라 세지 않는다.
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public class Bench {
    public static void main(String[] args) throws Exception {
        int n = Integer.parseInt(args[0]);
        boolean keep = args[1].equals("keep");
        int readTimeout = args.length > 2 ? Integer.parseInt(args[2]) : 0;
        String path = args.length > 3 ? args[3] : "/";
        InetSocketAddress addr = new InetSocketAddress("pkt-lab-srv", 18410);
        byte[] req = ("GET " + path + " HTTP/1.1\r\nHost: pkt-lab-srv\r\n" + (keep ? "" : "Connection: close\r\n")
                        + "\r\n")
                .getBytes(StandardCharsets.ISO_8859_1);

        long[] t = new long[n];
        int timeouts = 0;
        Socket s = null;
        for (int i = -1; i < n; i++) {
            long st = System.nanoTime();
            try {
                if (s == null) {
                    s = new Socket();
                    s.connect(addr, 0);
                    if (readTimeout > 0) s.setSoTimeout(readTimeout);
                }
                s.getOutputStream().write(req);
                readResponse(s.getInputStream());
                if (!keep) {
                    s.close();
                    s = null;
                }
            } catch (SocketTimeoutException e) {
                timeouts++;
                s.close();
                s = null;
            }
            if (i >= 0) t[i] = System.nanoTime() - st;
        }
        if (s != null) s.close();

        long over1s = Arrays.stream(t).filter(x -> x > 1_000_000_000L).count();
        // 50ms 넘은 요청을 100ms 단위로 반올림해 센다 (예: 207ms → 200ms 칸)
        java.util.TreeMap<Long, Integer> steps = new java.util.TreeMap<>();
        for (long x : t) if (x > 50_000_000L) steps.merge(Math.round(x / 1e8) * 100, 1, Integer::sum);
        Arrays.sort(t);
        System.out.printf(
                "%d번 %s  p50 %.1fms  p90 %.1fms  p99 %.1fms  최대 %.1fms  1초 넘음 %d  타임아웃 %d%n",
                n, keep ? "keep" : "new", ms(t, 0.50), ms(t, 0.90), ms(t, 0.99), t[n - 1] / 1e6, over1s, timeouts);
        if (!steps.isEmpty()) {
            StringBuilder sb = new StringBuilder("  50ms 넘은 요청(100ms 단위):");
            steps.forEach((k, v) -> sb.append(" ").append(k).append("ms×").append(v));
            System.out.println(sb);
        }
    }

    static double ms(long[] sorted, double q) {
        return sorted[(int) Math.ceil(q * sorted.length) - 1] / 1e6;
    }

    // 머리를 읽고 Content-Length만큼 몸을 읽는다
    static void readResponse(InputStream in) throws IOException {
        StringBuilder head = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            head.append((char) c);
            if (head.length() >= 4 && head.substring(head.length() - 4).equals("\r\n\r\n")) break;
        }
        if (c < 0) throw new EOFException("머리 도중 끝");
        int len = 0;
        for (String line : head.toString().split("\r\n")) {
            if (line.toLowerCase().startsWith("content-length:")) len = Integer.parseInt(line.substring(15).trim());
        }
        byte[] buf = new byte[8192];
        while (len > 0) {
            int r = in.read(buf, 0, Math.min(buf.length, len));
            if (r < 0) throw new EOFException("몸 도중 끝");
            len -= r;
        }
    }
}
