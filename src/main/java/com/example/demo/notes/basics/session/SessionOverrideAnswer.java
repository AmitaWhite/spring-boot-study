package com.example.demo.notes.basics.session;

import java.util.List;
import java.util.function.Supplier;

/**
 * 정답지 — src/practice/.../practice/session 의 TODO.
 * 1 · 2단계가 다 초록이 된 뒤에, 또는 10분 넘게 막혔을 때 연다. 볼 곳은 07-web.md 8절 "답지와 비교하기".
 * (세션에서 꺼내는 부분은 연습 파일과 같아서 줄였다. readSession() 자리에 원래 한 줄이 있다.)
 */
public final class SessionOverrideAnswer {

    private SessionOverrideAnswer() {}

    /** TODO 1-1 · 1-2 */
    public static final class SessionUtility {

        private static final ThreadLocal<Long> OVERRIDE = new ThreadLocal<>();   // 1-1

        public static Long getUserId() {
            Long override = OVERRIDE.get();                                       // 1-1
            if (override != null) return override;
            return readSession();
        }

        public static <T> T runAs(Long userId, Supplier<T> work) {                // 1-2
            Long previous = OVERRIDE.get();       // 겹쳐 부를 때 바깥 값
            OVERRIDE.set(userId);
            try {
                return work.get();
            } finally {                           // 예외가 나도
                if (previous == null) {
                    OVERRIDE.remove();            // 스레드를 돌려 쓰니 남기지 않는다
                } else {
                    OVERRIDE.set(previous);       // 바깥 값으로
                }
            }
        }

        private static Long readSession() {
            return 1L;   // 연습 파일: (Long) session().getAttribute(USER_ID)
        }
    }

    /** TODO 2 — BatchSaveService.saveAll */
    static List<String> saveAll(Long asUser) {
        return SessionUtility.runAs(asUser, SessionOverrideAnswer::saveBoth);
    }

    private static List<String> saveBoth() {
        return List.of();   // 연습 파일의 saveBoth()
    }
}
