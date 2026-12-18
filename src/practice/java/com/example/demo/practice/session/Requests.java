package com.example.demo.practice.session;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * (주어진 것) 테스트용 요청 흉내. 실제 서버라면 Tomcat 과 Spring 이 해 주는 일이다.
 *  - login: 사용자 id 가 든 세션 (브라우저 쿠키 JSESSIONID 하나에 해당)
 *  - bind / end: "지금 이 스레드가 이 세션의 요청을 처리 중" — Spring 이 요청마다 하는 일
 *  - Worker: Tomcat 풀의 스레드 하나. 미리 떠 있고, 요청을 차례로 받아 처리한다
 */
final class Requests {

    private Requests() {}

    /** 세션에 쓴 횟수를 센다. login 이 넣은 처음 값은 세지 않는다. */
    static final class CountingSession extends MockHttpSession {
        int writes;

        @Override
        public void setAttribute(String name, Object value) {
            super.setAttribute(name, value);
            writes++;
        }
    }

    static CountingSession login(long userId) {
        CountingSession session = new CountingSession();
        session.setAttribute(SessionUtility.USER_ID, userId);
        session.writes = 0;
        return session;
    }

    static void bind(MockHttpSession session) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(session);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    static void end() {
        RequestContextHolder.resetRequestAttributes();
    }

    /** 풀 스레드 하나. 만들 때 스레드를 미리 띄워 둔다 (Tomcat 의 exec-N 처럼). */
    static final class Worker implements AutoCloseable {
        private final ExecutorService thread;

        Worker(String name) {
            thread = Executors.newSingleThreadExecutor(r -> new Thread(r, name));
            await(thread.submit(() -> null));             // 지금 띄운다
        }

        /** 이 스레드가 session 의 요청 하나를 처리한다. 끝나면 요청을 비운다. */
        <T> T handle(MockHttpSession session, Supplier<T> work) {
            return await(thread.submit(() -> {
                bind(session);
                try {
                    return work.get();
                } finally {
                    end();
                }
            }));
        }

        /** 요청 없이 일한다 (@Async · 배치처럼). */
        <T> T withoutRequest(Supplier<T> work) {
            return await(thread.submit(work::get));
        }

        @Override
        public void close() {
            thread.shutdownNow();
        }

        private static <T> T await(java.util.concurrent.Future<T> f) {
            try {
                return f.get();
            } catch (ExecutionException e) {
                throw new IllegalStateException("다른 스레드에서 실패: " + e.getCause(), e.getCause());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }
}
