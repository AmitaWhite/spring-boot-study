package com.example.demo.notes.dt.sc;

import com.example.demo.notes.dt.common.Text;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;

/**
 * 2절: JVM 기본 시간대(time zone)를 바꾸면 무엇이 바뀌나.
 *
 * 같은 프로세스에서 TimeZone.setDefault 로 기본 시간대를 Asia/Seoul → UTC 로 바꿔 가며
 * 다섯 가지 "지금"을 바로 이어서 찍는다. 두 번 찍는 사이는 1ms 도 안 걸린다.
 * -Ptz=UTC(= -Duser.timezone=UTC)로 띄워도 시작 시간대만 다르고 같은 결과다.
 */
public final class NowLab {

    private static final List<String> ZONES = List.of("Asia/Seoul", "UTC");

    private NowLab() {}

    record Snap(
            String zone,
            Instant instant,
            LocalDateTime ldt,
            ZonedDateTime zdt,
            Date date,
            String dateText,
            long millis) {}

    static Snap take(String zone) {
        TimeZone.setDefault(TimeZone.getTimeZone(zone));
        Instant i = Instant.now();
        LocalDateTime l = LocalDateTime.now();
        ZonedDateTime z = ZonedDateTime.now();
        Date d = new Date();
        long m = System.currentTimeMillis();
        return new Snap(zone, i, l, z, d, d.toString(), m);
    }

    public static void run(int reps) {
        TimeZone start = TimeZone.getDefault();
        System.out.println();
        System.out.println("## (1) 같은 순간, 기본 시간대만 바꿔 다섯 가지 \"지금\"");
        take(ZONES.get(0));
        take(ZONES.get(1)); // 예열: 시간대 클래스를 처음 읽는 시간이 첫 회에 섞이지 않게
        Snap[] first = null;
        String[][] rows = new String[reps][];
        for (int r = 1; r <= reps; r++) {
            Snap a = take(ZONES.get(0));
            Snap b = take(ZONES.get(1));
            if (r == 1) {
                first = new Snap[] {a, b};
            }
            rows[r - 1] = new String[] {
                String.valueOf(r),
                diff(a.instant, b.instant),
                diff(a.ldt, b.ldt),
                diff(a.zdt.toInstant(), b.zdt.toInstant()),
                diff(a.date.toInstant(), b.date.toInstant()),
                "+" + (b.millis - a.millis) + "ms"
            };
            sleep(300);
        }
        for (Snap s : first) {
            System.out.println("기본 시간대 " + s.zone);
            System.out.println("   Instant.now()         " + s.instant.truncatedTo(ChronoUnit.MILLIS));
            System.out.println("   LocalDateTime.now()   " + s.ldt.truncatedTo(ChronoUnit.MILLIS));
            System.out.println("   ZonedDateTime.now()   " + s.zdt.truncatedTo(ChronoUnit.MILLIS));
            System.out.println("   new Date().toString() " + s.dateText);
            System.out.println("   currentTimeMillis()   " + s.millis);
        }
        System.out.println();
        System.out.println("UTC 쪽 값 - 서울 쪽 값 (예열 1회 뒤 " + reps + "회. 두 번 찍는 사이의 경과가 섞인다)");
        System.out.println(Text.l("회", 4) + Text.l("Instant", 13) + Text.l("LocalDateTime", 17) + Text.l("Zoned 순간", 13)
                + Text.l("Date 순간", 13) + "millis");
        for (String[] row : rows) {
            System.out.println(Text.l(row[0], 4)
                    + Text.l(row[1], 13)
                    + Text.l(row[2], 17)
                    + Text.l(row[3], 13)
                    + Text.l(row[4], 13)
                    + row[5]);
        }

        System.out.println();
        System.out.println("## (2) 서울 JVM 이 만든 LocalDateTime 을 UTC JVM 이 순간으로 되돌리면");
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
        Instant real = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        LocalDateTime made = LocalDateTime.ofInstant(real, ZoneId.systemDefault());
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Instant back = made.atZone(ZoneId.systemDefault()).toInstant();
        System.out.println("   실제 순간                       " + real);
        System.out.println("   서울 JVM 의 LocalDateTime       " + made + "   (오프셋 없음)");
        System.out.println("   UTC JVM 이 atZone(기본 시간대)  " + back);
        System.out.println("   차이                            " + Duration.between(real, back));
        TimeZone.setDefault(start);
    }

    /** 밀리초, 소수 셋째 자리까지 */
    static String ms(long nanos) {
        return String.format("%+.3fms", nanos / 1e6);
    }

    static String diff(Instant a, Instant b) {
        return ms(Duration.between(a, b).toNanos());
    }

    /** 시간 단위로 떨어지는 몫 + 나머지 밀리초 */
    static String diff(LocalDateTime a, LocalDateTime b) {
        long n = Duration.between(a, b).toNanos();
        long h = Math.round(n / 3.6e12);
        return String.format("%+dh %s", h, ms(n - h * 3_600_000_000_000L));
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
