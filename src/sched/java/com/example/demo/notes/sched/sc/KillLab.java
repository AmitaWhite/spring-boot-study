package com.example.demo.notes.sched.sc;

import com.example.demo.notes.sched.common.Box;
import com.example.demo.notes.sched.common.Proc;
import com.example.demo.notes.sched.common.Text;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 6절 — 서버 A · B 가 1초마다(cron "* * * * * *") 정산을 시도한다. 한 건 50ms 라 100건이면 5초다.
 * 일을 하던 서버가 30건쯤(SKIP LOCKED 는 20건쯤) 처리했을 때 kill -9 로 죽이고,
 * 락이 언제 풀리는지 · 남은 서버가 언제 이어 받는지 · 끝난 뒤 지급 행이 맞는지 본다.
 */
public final class KillLab {

    private static final Pattern CONN = Pattern.compile("conn=(\\d+)");

    private KillLab() {}

    public static void run(Lab lab) throws SQLException {
        String[][] variants = {
            {"GET_LOCK", "getlock", "30"},
            {"SKIP LOCKED", "skiplocked", "20"},
            {"ShedLock lockAtMostFor=30s", "shedlock", "30"}
        };
        System.out.println("일: 정산 — 주문 100건, 한 건 = 트랜잭션 하나 + 50ms. 두 서버 모두 cron \"* * * * * *\"");
        System.out.println("일하던 서버가 N건째를 찍으면 SIGKILL. 시각은 SIGKILL 을 보낸 순간부터(음수는 그 전)");
        for (String[] v : variants) {
            if (lab.skip(v[0] + " — " + v[2] + "건째에서 죽임")) {
                continue;
            }
            for (int rep = 1; rep <= lab.reps; rep++) {
                TwiceLab.reset(false, false);
                long t0 = System.currentTimeMillis();
                List<Proc> ps = new ArrayList<>();
                for (String s : List.of("A", "B")) {
                    List<String> args = Lab.db("lock");
                    args.addAll(List.of(
                            "--logging.level.root=WARN",
                            "--sched.server=" + s,
                            "--sched.lock=" + v[1],
                            "--sched.work=settle",
                            "--sched.cron=* * * * * *",
                            "--sched.t0=" + t0,
                            "--sched.rowMs=50",
                            "--sched.atMost=30s"));
                    ps.add(Proc.start(s, lab.log(v[0], rep, s), args));
                }
                try {
                    String mark = v[2] + "건째";
                    Proc victim = null;
                    long until = System.currentTimeMillis() + 60_000;
                    while (victim == null && System.currentTimeMillis() < until) {
                        for (Proc p : ps) {
                            if (p.has("정산", mark)) {
                                victim = p;
                                break;
                            }
                        }
                        Box.sleep(5);
                    }
                    if (victim == null) {
                        throw new IllegalStateException("아무도 " + mark + "를 찍지 않았다");
                    }
                    Proc survivor = ps.get(0) == victim ? ps.get(1) : ps.get(0);
                    List<Long> conns = conns(victim);
                    // 죽이기 직전의 ShedLock 표
                    long lockLeftMs = v[1].equals("shedlock")
                            ? Box.num(
                                    "SELECT TIMESTAMPDIFF(MICROSECOND, UTC_TIMESTAMP(3), lock_until) DIV 1000 FROM shedlock")
                            : 0;
                    victim.kill();
                    long kill = System.currentTimeMillis();
                    long connGone = conns.isEmpty() ? -2 : -1;
                    long free = -1;
                    try (Connection c = Box.connect();
                            Statement st = c.createStatement()) {
                        while (System.currentTimeMillis() - kill < 60_000 && (connGone == -1 || free < 0)) {
                            long now = System.currentTimeMillis();
                            if (connGone < 0
                                    && !conns.isEmpty()
                                    && count(
                                                    st,
                                                    "SELECT COUNT(*) FROM information_schema.processlist WHERE id IN ("
                                                            + String.join(
                                                                    ",",
                                                                    conns.stream()
                                                                            .map(String::valueOf)
                                                                            .toList())
                                                            + ")")
                                            == 0) {
                                connGone = now - kill;
                            }
                            if (free < 0) {
                                boolean f = switch (v[1]) {
                                    case "getlock" -> count(st, "SELECT IS_FREE_LOCK('job')") == 1;
                                    case "shedlock" ->
                                        count(st, "SELECT COUNT(*) FROM shedlock WHERE lock_until > UTC_TIMESTAMP(3)")
                                                == 0;
                                    default -> true;
                                };
                                if (f) {
                                    free = now - kill;
                                }
                            }
                            Box.sleep(10);
                        }
                    }
                    // 남은 서버가 다 끝낼 때까지
                    long waitUntil = System.currentTimeMillis() + 70_000;
                    while (Box.num("SELECT COUNT(*) FROM orders WHERE settled = 0") > 0
                            && System.currentTimeMillis() < waitUntil) {
                        Box.sleep(50);
                    }
                    Box.sleep(1500);
                    long resume = survivor.events().stream()
                            .filter(e -> e.epoch() > kill
                                    && (e.what().startsWith("락 잡음") || e.what().startsWith("묶음")))
                            .mapToLong(e -> e.epoch() - kill)
                            .min()
                            .orElse(-1);
                    if (rep == 1) {
                        System.out.println("   죽인 서버 " + victim.name + " · 그 서버의 MySQL 연결 " + conns
                                + (v[1].equals("shedlock") ? " · 죽이기 직전 lock_until 까지 " + lockLeftMs + "ms" : ""));
                        print(ps, kill, survivor);
                    }
                    long total = Box.num("SELECT COUNT(*) FROM payout");
                    System.out.println("   " + rep + "회: 죽인 서버 " + victim.name
                            + (connGone >= 0 ? " · 연결 정리 +" + connGone + "ms" : "") + " · 락 풀림 "
                            + (v[1].equals("skiplocked") ? "(행 락, 연결과 함께)" : "+" + free + "ms")
                            + " · 남은 서버가 이어 받음 +" + resume + "ms · 지급 행 " + total + " (" + victim.name + " "
                            + Box.num("SELECT COUNT(*) FROM payout WHERE server='" + victim.name + "'") + " · "
                            + survivor.name + " "
                            + Box.num("SELECT COUNT(*) FROM payout WHERE server='" + survivor.name + "'")
                            + ") · 두 번 지급 "
                            + Box.num("SELECT COUNT(*) FROM (SELECT order_id FROM payout GROUP BY order_id "
                                    + "HAVING COUNT(*) > 1) d")
                            + " · 안 끝난 주문 " + Box.num("SELECT COUNT(*) FROM orders WHERE settled = 0"));
                } finally {
                    ps.forEach(Proc::ensureDead);
                }
            }
        }
    }

    /** 죽이기 1.5초 전부터 남은 서버가 일을 끝낼 때까지. 남은 서버의 "건너뜀"은 처음과 마지막만. */
    static void print(List<Proc> ps, long kill, Proc survivor) {
        long end = survivor.events().stream()
                .filter(e -> e.epoch() > kill && e.what().matches("끝 [1-9]\\d*건"))
                .mapToLong(Proc.Ev::epoch)
                .min()
                .orElse(Long.MAX_VALUE);
        List<Proc.Ev> all = new ArrayList<>();
        ps.forEach(p -> all.addAll(p.events()));
        List<Proc.Ev> shown = all.stream()
                .filter(e -> e.epoch() >= kill - 1500
                        && e.epoch() <= end
                        && !e.what().startsWith("깨어남")
                        && !e.what().endsWith("건째"))
                .sorted((a, b) -> Long.compare(a.epoch(), b.epoch()))
                .map(e ->
                        new Proc.Ev(e.epoch(), e.epoch() - kill, e.thread(), e.server(), e.job(), e.round(), e.what()))
                .toList();
        boolean killShown = false;
        int skipped = 0;
        Proc.Ev lastSkip = null;
        for (int i = 0; i < shown.size(); i++) {
            Proc.Ev e = shown.get(i);
            if (!killShown && e.ms() >= 0) {
                System.out.println("   " + Text.lpad("0ms", 9) + "  ── SIGKILL ──");
                killShown = true;
            }
            boolean skip = e.what().startsWith("건너뜀") && e.ms() > 0;
            boolean nextSkip = i + 1 < shown.size() && shown.get(i + 1).what().startsWith("건너뜀");
            if (skip && lastSkip != null && nextSkip) {
                skipped++;
                continue;
            }
            if (skip && skipped > 0) {
                System.out.println("   " + Text.lpad("", 9) + "  … 건너뜀 " + skipped + "번 더");
                skipped = 0;
            }
            lastSkip = skip ? e : null;
            System.out.println("   " + Text.ev(e, true));
        }
    }

    static List<Long> conns(Proc p) {
        List<Long> out = new ArrayList<>();
        Optional<Proc.Ev> last =
                p.events().stream().filter(e -> e.what().contains("conn=")).reduce((a, b) -> b);
        last.ifPresent(e -> {
            Matcher m = CONN.matcher(e.what());
            if (m.find()) {
                out.add(Long.parseLong(m.group(1)));
            }
        });
        return out;
    }

    static long count(Statement st, String sql) throws SQLException {
        try (ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
