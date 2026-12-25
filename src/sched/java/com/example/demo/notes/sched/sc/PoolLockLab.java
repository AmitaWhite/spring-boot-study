package com.example.demo.notes.sched.sc;

import com.example.demo.notes.sched.common.Box;
import com.example.demo.notes.sched.common.Proc;
import com.example.demo.notes.sched.common.Text;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 5절 — GET_LOCK 을 커넥션 풀(Hikari 10개)로 잡고 놓는다. 서버는 하나, 락 이름 pjob.
 * 변형: JdbcTemplate 으로 따로(다른 일 없음) · JdbcTemplate 으로 따로(웹 스레드 12) · 같은 연결(웹 스레드 12)
 */
public final class PoolLockLab {

    static final Pattern P =
            Pattern.compile("GET_LOCK=(-?\\d+) conn=(\\d+) \\| RELEASE_LOCK=(-?\\d+) conn=(\\d+) \\| 놓은 뒤 쥔 연결=(\\d+)");

    private PoolLockLab() {}

    public static void run(Lab lab) {
        String[][] variants = {
            {"JdbcTemplate 으로 따로 · 다른 일 없음", "jdbc", "0"},
            {"JdbcTemplate 으로 따로 · 웹 스레드 12 (풀 10)", "jdbc", "12"},
            {"같은 연결(ConnectionCallback) · 웹 스레드 12 (풀 10)", "conn", "12"}
        };
        System.out.println("한 회 = GET_LOCK('pjob', 0) → 200ms 일 → RELEASE_LOCK → 풀 밖 연결에서 IS_USED_LOCK. 20회");
        System.out.println("conn = 그 문장이 돈 연결 번호(CONNECTION_ID). 놓은 뒤 쥔 연결 0 = 아무도 안 쥠");
        for (String[] v : variants) {
            if (lab.skip(v[0])) {
                continue;
            }
            for (int rep = 1; rep <= lab.reps; rep++) {
                Box.exec("DO RELEASE_ALL_LOCKS()");
                // 풀 크기 3(Lab.db 기본)을 10 으로 바꾼다. 같은 이름을 두 번 주면 쉼표로 이어 붙어 오류다
                List<String> args = new java.util.ArrayList<>(Lab.db("poollock").stream()
                        .filter(a -> !a.startsWith("--spring.datasource.hikari.maximum-pool-size"))
                        .toList());
                args.addAll(List.of(
                        "--logging.level.root=WARN",
                        "--spring.datasource.hikari.maximum-pool-size=10",
                        "--spring.datasource.hikari.minimum-idle=10",
                        "--sched.getlockMode=" + v[1],
                        "--sched.web=" + v[2]));
                Proc p = Proc.start(v[0], lab.log(v[0], rep, "app"), args);
                long afterExit;
                try {
                    if (!p.await(evs -> evs.stream().anyMatch(e -> e.what().equals("끝")), 60_000)) {
                        throw new IllegalStateException("20회가 끝나지 않았다:\n" + p.raw());
                    }
                } finally {
                    p.kill();
                    p.waitExit(10_000);
                }
                Box.sleep(300);
                afterExit = Box.num("SELECT IFNULL(IS_USED_LOCK('pjob'), 0)");
                int same = 0;
                int relOk = 0;
                int left = 0;
                int shown = 0;
                for (Proc.Ev e : Lab.pick(p.events(), "락", "GET_LOCK")) {
                    Matcher m = P.matcher(e.what());
                    if (!m.find()) {
                        continue;
                    }
                    boolean s = m.group(2).equals(m.group(4));
                    boolean ok = m.group(3).equals("1");
                    boolean l = !m.group(5).equals("0");
                    same += s ? 1 : 0;
                    relOk += ok ? 1 : 0;
                    left += l ? 1 : 0;
                    if (rep == 1 && (e.round() <= 2 || ((!ok || l) && shown < 4))) {
                        if (e.round() > 2) {
                            shown++;
                        }
                        System.out.println("   " + Text.lpad(e.round() + "회", 4) + "  " + e.what());
                    }
                }
                System.out.println("   " + rep + "회: 20회 중 같은 연결로 놓음 " + same + " · RELEASE_LOCK=1 " + relOk
                        + " · 놓은 뒤에도 락이 남음 " + left + " · 앱을 끝낸 뒤 IS_USED_LOCK "
                        + (afterExit == 0 ? "NULL(풀림)" : afterExit));
            }
        }
    }
}
