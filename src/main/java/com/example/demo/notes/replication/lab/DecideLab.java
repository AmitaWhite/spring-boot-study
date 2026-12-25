package com.example.demo.notes.replication.lab;

import com.example.demo.notes.replication.common.Rig;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 7절 — 레플리카에서 읽은 값으로 "결정"하면.
 *
 * 결정된 시연이다: 레플리카 적용 스레드를 멈춰 레플리카가 확실히 옛 값을 보게 한 뒤, 흔한 코드 세 가지를 돌린다.
 *   ① 가입: 레플리카에서 "이 이메일 있나" 확인 → 없다고 하면 원본에 INSERT
 *   ② 낙관적 잠금: 레플리카에서 버전을 읽어 원본에 "WHERE version = 읽은 값" 으로 수정 (재시도 3번)
 *   ③ 재고: 레플리카에서 재고를 읽어 원본에 "읽은 값 − 1" 로 쓰기 (절대값 갱신)
 */
@Component
@Profile("replication")
public class DecideLab {

    static final int REPS = 20;

    private final Rig rig;

    public DecideLab(Rig rig) {
        this.rig = rig;
    }

    public void run() {
        JdbcTemplate src = rig.src();
        JdbcTemplate rep = rig.rep();
        src.update("INSERT INTO rp_product VALUES (2, '공책', 100, 0), (3, '지우개', 100, 0)");
        rig.awaitCaughtUp(10);
        System.out.println();
        System.out.println("== decide — 레플리카가 옛 값을 볼 때 흔한 코드 셋 (각 " + REPS + "번, 적용 멈춤)");
        rig.stopApplier();
        try {
            signup(src, rep, "member", "① 가입 (이메일 유니크 있음)");
            signup(src, rep, "member_nouniq", "① 가입 (유니크 없음)       ");
            optimistic(src, rep);
            stock(src, rep);
        } finally {
            rig.startApplier();
            rig.awaitCaughtUp(30);
        }
    }

    /** 다른 요청이 방금 같은 이메일로 가입했다(원본에는 있음). 이 요청은 레플리카에서 확인한다. */
    private void signup(JdbcTemplate src, JdbcTemplate rep, String table, String label) {
        int saidFree = 0;
        int dupError = 0;
        int inserted = 0;
        for (int i = 0; i < REPS; i++) {
            String email = table + i + "@example.com";
            src.update("INSERT INTO " + table + " (email) VALUES (?)", email);
            Integer n = rep.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE email = ?", Integer.class, email);
            if (n == 0) {
                saidFree++;
                try {
                    src.update("INSERT INTO " + table + " (email) VALUES (?)", email);
                    inserted++;
                } catch (DataAccessException e) {
                    dupError++;
                }
            }
        }
        Integer rows = src.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        System.out.printf(
                "   %s%n      레플리카가 \"없다\" %2d · 오류(1062) %2d · 두 번째 INSERT 성공 %2d · 원본 행 %2d%n",
                label.strip(), saidFree, dupError, inserted, rows);
    }

    /** 다른 요청이 방금 수정해 버전을 올렸다. 이 요청은 레플리카에서 버전을 읽고, 실패하면 레플리카에서 다시 읽어 재시도. */
    private void optimistic(JdbcTemplate src, JdbcTemplate rep) {
        int firstFail = 0;
        int gaveUp = 0;
        int fromSource = 0;
        for (int i = 0; i < REPS; i++) {
            src.update("UPDATE rp_product SET stock = stock - 1, version = version + 1 WHERE id = 2");
            boolean ok = false;
            for (int attempt = 0; attempt < 3 && !ok; attempt++) {
                long v = rep.queryForObject("SELECT version FROM rp_product WHERE id = 2", Long.class);
                ok = src.update(
                                "UPDATE rp_product SET stock = stock - 1, version = version + 1"
                                        + " WHERE id = 2 AND version = ?",
                                v)
                        == 1;
                if (!ok && attempt == 0) {
                    firstFail++;
                }
            }
            if (!ok) {
                gaveUp++;
                long v = src.queryForObject("SELECT version FROM rp_product WHERE id = 2", Long.class);
                fromSource += src.update(
                        "UPDATE rp_product SET stock = stock - 1, version = version + 1"
                                + " WHERE id = 2 AND version = ?",
                        v);
            }
        }
        System.out.printf(
                "   ② 낙관적 잠금%n      첫 시도 충돌 %2d · 레플리카로 3번 재시도해도 실패 %2d" + " · 원본 읽고 성공 %2d%n",
                firstFail, gaveUp, fromSource);
    }

    /** 주문마다 레플리카에서 재고를 읽어 "읽은 값 − 1" 을 원본에 쓴다. 상대 갱신(stock = stock − 1)과 비교. */
    private void stock(JdbcTemplate src, JdbcTemplate rep) {
        for (int i = 0; i < REPS; i++) {
            int read = rep.queryForObject("SELECT stock FROM rp_product WHERE id = 3", Integer.class);
            src.update("UPDATE rp_product SET stock = ? WHERE id = 3", read - 1);
        }
        int absolute = src.queryForObject("SELECT stock FROM rp_product WHERE id = 3", Integer.class);
        src.update("UPDATE rp_product SET stock = 100 WHERE id = 3");
        for (int i = 0; i < REPS; i++) {
            src.update("UPDATE rp_product SET stock = stock - 1 WHERE id = 3");
        }
        int relative = src.queryForObject("SELECT stock FROM rp_product WHERE id = 3", Integer.class);
        System.out.printf(
                "   ③ 재고 100 에서 주문 %d건%n      읽은 값 − 1 로 쓰면 %d · stock = stock − 1 이면 %d%n", REPS, absolute, relative);
    }
}
