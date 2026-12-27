import java.net.InetAddress;
import java.net.UnknownHostException;
import java.security.Security;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import sun.net.InetAddressCachePolicy;

/**
 * 1초마다 이름 하나를 InetAddress로 조회해 찍는다.
 *
 * <p>java --add-exports java.base/sun.net=ALL-UNNAMED Lookup.java 이름 초 [--security-ttl=N]
 * [--security-stale=N] [--security-negative=N]
 *
 * [--late-security-ttl=N]
 *
 * <p>--security-* 는 첫 조회 전에 Security.setProperty로 보안 속성을 바꾼다. --late-security-ttl은
 * 첫 조회 "뒤"에 바꾼다(정책은 이미 읽힌 뒤다).
 */
public class Lookup {
    static final DateTimeFormatter HMS = DateTimeFormatter.ofPattern("HH:mm:ss");

    public static void main(String[] args) throws Exception {
        String name = args[0];
        int seconds = Integer.parseInt(args[1]);
        String late = null;
        for (String a : args) {
            if (a.startsWith("--security-ttl=")) {
                Security.setProperty("networkaddress.cache.ttl", a.split("=")[1]);
            } else if (a.startsWith("--security-stale=")) {
                Security.setProperty("networkaddress.cache.stale.ttl", a.split("=")[1]);
            } else if (a.startsWith("--security-negative=")) {
                Security.setProperty("networkaddress.cache.negative.ttl", a.split("=")[1]);
            } else if (a.startsWith("--late-security-ttl=")) {
                late = a.split("=")[1];
            }
        }
        System.out.printf(
                "JVM 캐시 정책: 성공 %d초 · 실패 %d초 · stale %d초 (-1은 영원히)%n",
                InetAddressCachePolicy.get(),
                InetAddressCachePolicy.getNegative(),
                InetAddressCachePolicy.getStale());

        long t0 = System.nanoTime();
        for (int i = 0; i <= seconds; i++) {
            long wait = t0 + i * 1_000_000_000L - System.nanoTime();
            if (wait > 0) {
                Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
            }
            long s = System.nanoTime();
            String r;
            try {
                r = InetAddress.getByName(name).getHostAddress();
            } catch (UnknownHostException e) {
                r = "UnknownHostException";
            }
            long ms = (System.nanoTime() - s) / 1_000_000;
            System.out.printf(
                    "%s %5.1fs  %-20s (%d ms)%n",
                    LocalTime.now().format(HMS), i * 1.0, r, ms);
            if (i == 0 && late != null) {
                Security.setProperty("networkaddress.cache.ttl", late);
                System.out.printf(
                        "첫 조회 뒤 Security.setProperty(ttl=%s) → 보안 속성 %s · 정책 성공 %d초%n",
                        late,
                        Security.getProperty("networkaddress.cache.ttl"),
                        InetAddressCachePolicy.get());
            }
        }
    }
}
