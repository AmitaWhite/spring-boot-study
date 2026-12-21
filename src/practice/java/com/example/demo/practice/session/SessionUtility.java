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
 * 순서와 힌트는 docs/notes/basics/07-web.md 8절 "1단계 — 한 걸음씩"에 있다.
 * 다섯 걸음마다 테스트를 돌려, 초록 · 빨강 개수가 문서의 표와 같은지 본다.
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
