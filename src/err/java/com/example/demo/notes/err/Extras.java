package com.example.demo.notes.err;

import com.example.demo.notes.err.ErrApp.BusinessException;
import com.example.demo.notes.err.ErrApp.CheckedBusinessException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.filter.OncePerRequestFilter;

/** 5 · 6 · 7절에서 쓰는 필터 · 비동기 · 트랜잭션 서비스 · 로그 서비스 */
final class Extras {

    // ---- 5절: 필터에서 던지면 · @Async ---------------------------------------------------

    @Configuration
    @Profile("outside")
    @EnableAsync
    static class OutsideConfig {
        /** /filtered/* 요청에서 디스패처 서블릿에 닿기 전에 던진다 */
        @Bean
        FilterRegistrationBean<OncePerRequestFilter> throwingFilter() {
            var f = new OncePerRequestFilter() {
                @Override
                protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) {
                    throw new IllegalStateException("필터에서 실패 (토큰 해석 등)");
                }
            };
            var reg = new FilterRegistrationBean<OncePerRequestFilter>(f);
            reg.addUrlPatterns("/filtered/*");
            return reg;
        }
    }

    // ---- 6절: @Transactional 서비스에서 업무 예외 → advice 가 409 로 -----------------------

    @Service
    static class OrderService {
        private final JdbcTemplate jdbc;
        OrderService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

        @Transactional
        public void placeUnchecked(String item) {
            jdbc.update("INSERT INTO orders(item) VALUES (?)", item);
            throw new BusinessException("SOLD_OUT", "재고가 없다");
        }

        @Transactional
        public void placeChecked(String item) throws CheckedBusinessException {
            jdbc.update("INSERT INTO orders(item) VALUES (?)", item);
            throw new CheckedBusinessException("SOLD_OUT", "재고가 없다");
        }

        @Transactional(rollbackFor = Exception.class)
        public void placeCheckedRollbackFor(String item) throws CheckedBusinessException {
            jdbc.update("INSERT INTO orders(item) VALUES (?)", item);
            throw new CheckedBusinessException("SOLD_OUT", "재고가 없다");
        }

        public int count() { return jdbc.queryForObject("SELECT COUNT(*) FROM orders", Integer.class); }
    }

    @RestController
    static class OrderApi {
        private final OrderService orders;
        OrderApi(OrderService orders) { this.orders = orders; }

        @PostMapping("/orders/unchecked")
        String unchecked() { orders.placeUnchecked("A"); return "ok"; }

        @PostMapping("/orders/checked")
        String checked() throws CheckedBusinessException { orders.placeChecked("B"); return "ok"; }

        @PostMapping("/orders/checked-rollback-for")
        String checkedRollbackFor() throws CheckedBusinessException { orders.placeCheckedRollbackFor("C"); return "ok"; }

        @GetMapping("/orders/count")
        int count() { return orders.count(); }
    }

    // ---- 7절: 서비스가 찍고 다시 던지면 ----------------------------------------------------

    @Service
    static class PayService {
        private static final Logger log = LoggerFactory.getLogger(PayService.class);

        public void pay() {
            try {
                throw new IllegalStateException("결제 서버 응답 없음");
            } catch (IllegalStateException e) {
                log.error("결제 실패", e);
                throw e;
            }
        }
    }

    @RestController
    static class PayApi {
        private final PayService pay;
        PayApi(PayService pay) { this.pay = pay; }

        @PostMapping("/pay")
        String pay() { pay.pay(); return "ok"; }
    }

    private Extras() {}
}
