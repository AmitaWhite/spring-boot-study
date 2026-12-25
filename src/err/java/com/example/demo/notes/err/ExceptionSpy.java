package com.example.demo.notes.err;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * 관찰용. 디스패처 서블릿 안에서 난 예외의 이름만 적고 아무것도 처리하지 않는다(null 을 돌려준다).
 * 실험 출력의 "MVC 예외:" 줄이 여기서 온다. 응답 · 로그에는 영향이 없다.
 */
@Component
class ExceptionSpy implements HandlerExceptionResolver, Ordered {

    static final Queue<String> SEEN = new ConcurrentLinkedQueue<>();

    @Override
    public ModelAndView resolveException(
            HttpServletRequest req, HttpServletResponse res, Object handler, Exception ex) {
        SEEN.add(ex.getClass().getSimpleName());
        return null;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
