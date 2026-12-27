import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.Security;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * DB 커넥션 풀 흉내. 처음에 db.lab.test:8000으로 연결 N개를 열고, 요청마다 돌아가며 쓴다.
 *
 * <p>HikariCP처럼 연결은 깨지거나(예외) 수명(--max-life)이 다 됐을 때만 새로 연다. 새로 열 때만 이름을 조회한다.
 *
 * <p>java DbPool.java [--size=N] [--interval=ms] [--seconds=N] [--timeout=ms] [--max-life=초]
 */
public class DbPool {
    static final DateTimeFormatter HMS = DateTimeFormatter.ofPattern("HH:mm:ss");

    static int timeout = 0;

    static final class Conn {
        Socket socket;
        BufferedReader in;
        OutputStream out;
        long born;
    }

    public static void main(String[] args) throws Exception {
        int size = 2;
        int interval = 200;
        int seconds = 40;
        int maxLife = 0;
        for (String a : args) {
            String v = a.contains("=") ? a.split("=")[1] : "";
            if (a.startsWith("--size=")) size = Integer.parseInt(v);
            else if (a.startsWith("--interval=")) interval = Integer.parseInt(v);
            else if (a.startsWith("--seconds=")) seconds = Integer.parseInt(v);
            else if (a.startsWith("--timeout=")) timeout = Integer.parseInt(v);
            else if (a.startsWith("--max-life=")) maxLife = Integer.parseInt(v);
        }
        // DNS 캐시가 원인이 아니게: JVM은 이름을 1초만 기억한다.
        Security.setProperty("networkaddress.cache.ttl", "1");
        System.out.printf(
                "연결 %d개 · 간격 %dms · %d초 · 타임아웃 %s · 수명 %s · JVM DNS 캐시 1초%n",
                size,
                interval,
                seconds,
                timeout == 0 ? "없음" : timeout + "ms",
                maxLife == 0 ? "없음" : maxLife + "초");

        Conn[] pool = new Conn[size];
        long t0 = System.nanoTime();
        int sec = 0;
        Map<String, Integer> count = new TreeMap<>();
        TreeSet<String> ports = new TreeSet<>();
        List<String> errors = new ArrayList<>();
        for (long n = 0; ; n++) {
            long wait = t0 + n * interval * 1_000_000L - System.nanoTime();
            if (wait > 0) Thread.sleep(wait / 1_000_000);
            else if (-wait > interval * 1_000_000L) { // 멈춘 동안 놓친 차례는 건너뛴다
                n = (System.nanoTime() - t0) / (interval * 1_000_000L);
                continue;
            }
            int now = (int) ((System.nanoTime() - t0) / 1_000_000_000L);
            while (now > sec) {
                print(sec, count, ports, errors);
                sec++;
                count.clear();
                ports.clear();
                errors.clear();
            }
            if (now >= seconds) break;
            int i = (int) (n % size);
            long s = System.nanoTime();
            try {
                if (pool[i] != null && maxLife > 0 && s - pool[i].born > maxLife * 1_000_000_000L) {
                    pool[i].socket.close(); // 수명이 다 된 연결은 닫고 새로 연다
                    pool[i] = null;
                }
                if (pool[i] == null) pool[i] = open();
                String[] p = call(pool[i]).split(" ");
                count.merge(p[0], 1, Integer::sum);
                ports.add(p[1].substring(p[1].lastIndexOf(':') + 1));
            } catch (IOException e) {
                long ms = (System.nanoTime() - s) / 1_000_000;
                errors.add(e.getClass().getSimpleName() + "(" + e.getMessage() + ") " + ms + "ms");
                if (pool[i] != null) pool[i].socket.close();
                pool[i] = null; // 깨진 연결은 버린다. 다음 차례에 새로 연다
            }
        }
    }

    static Conn open() throws IOException {
        Conn c = new Conn();
        c.socket = new Socket();
        // 이름은 여기서만 조회한다(JVM 캐시를 거친다).
        c.socket.connect(new InetSocketAddress("db.lab.test", 8000), timeout == 0 ? 2000 : timeout);
        c.socket.setSoTimeout(timeout);
        c.in = new BufferedReader(new InputStreamReader(c.socket.getInputStream(), StandardCharsets.UTF_8));
        c.out = c.socket.getOutputStream();
        c.born = System.nanoTime();
        return c;
    }

    static String call(Conn c) throws IOException {
        c.out.write("GET / HTTP/1.1\r\nHost: db.lab.test\r\n\r\n".getBytes(StandardCharsets.UTF_8));
        c.out.flush();
        int len = -1;
        String line;
        while (true) {
            line = c.in.readLine();
            if (line == null) throw new IOException("연결이 닫혔다");
            if (line.isEmpty()) break;
            if (line.toLowerCase().startsWith("content-length:")) {
                len = Integer.parseInt(line.substring(15).trim());
            }
        }
        char[] body = new char[len];
        int got = 0;
        while (got < len) {
            int r = c.in.read(body, got, len - got);
            if (r < 0) throw new IOException("연결이 닫혔다");
            got += r;
        }
        return new String(body).trim();
    }

    static void print(int sec, Map<String, Integer> count, TreeSet<String> ports, List<String> errors) {
        StringBuilder sb = new StringBuilder();
        count.forEach((k, v) -> sb.append(k).append("×").append(v).append(' '));
        if (!ports.isEmpty()) sb.append("(손님 포트 ").append(String.join(",", ports)).append(") ");
        if (!errors.isEmpty()) sb.append("오류 ").append(errors);
        System.out.printf("%s %3ds  %s%n", LocalTime.now().format(HMS), sec, sb.toString().trim());
    }
}
