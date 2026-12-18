package com.example.demo.practice.session;

import jakarta.servlet.http.HttpSession;
import java.util.function.Supplier;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 세션 유틸 — 레거시 코드에 흔한 모양. 저장 서비스 수백 곳이 static 으로 부른다.
 *
 * (주어진 것) session(), getUserId 의 "세션에서 꺼내는" 한 줄. 지금까지의 동작이다.
 * TODO 1-1: 덮어쓴 값이 있으면 그것을 먼저 돌려준다.
 * TODO 1-2: runAs — work 를 실행하는 동안만 사용자 id 를 덮어쓴다.
 *
 * 힌트
 *  - 덮어쓴 값은 "지금 이 스레드(= 지금 이 요청)"만 봐야 한다. static 필드 하나면 모든 요청이 본다.
 *  - work 안에서 예외가 나도 원래대로 돌아와야 한다.
 *  - runAs 안에서 runAs 를 또 부를 수 있다. 안쪽이 끝나면 바깥 값으로 돌아와야 한다.
 *  - 스레드는 풀에서 돌려 쓴다. 값을 남겨 두면 다음 요청이 받는다.
 *  - 요청이 없는 스레드(배치 · @Async)에서 runAs 를 부를 수도 있다. 덮어쓴 값이 있으면 세션을 보지 않는다.
 */
public final class SessionUtility {

    public static final String USER_ID = "userId";

    // TODO 1-1: 스레드마다 따로 갖는 "덮어쓴 사용자 id" 보관함

    private SessionUtility() {}

    public static Long getUserId() {
        // TODO 1-1: 덮어쓴 값이 있으면 그것을 돌려준다
        return (Long) session().getAttribute(USER_ID);
    }

    public static <T> T runAs(Long userId, Supplier<T> work) {
        throw new UnsupportedOperationException("TODO 1-2: SessionUtility.runAs 를 채우세요");
    }

    /** 지금 요청의 세션. Spring 이 요청마다 RequestContextHolder(ThreadLocal)에 넣어 둔다. */
    static HttpSession session() {
        var attrs = (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
        return attrs.getRequest().getSession();
    }
}
