package com.example.demo.notes.sec;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.web.filter.GenericFilterBean;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 시나리오별 보안 설정. 프로필 이름 = 시나리오.
 * chain 시나리오는 아무 설정도 없이 Spring Boot 기본값만 쓴다(그래서 여기 없다).
 */
public final class Chains {

    private Chains() {}

    /** 비밀번호를 몇 번 대조했나 세는 PasswordEncoder. bcrypt 비용은 sec.bcrypt (기본 10). */
    public static final class CountingEncoder implements PasswordEncoder {
        public static final AtomicInteger MATCHES = new AtomicInteger();
        private final BCryptPasswordEncoder bcrypt;

        CountingEncoder(int cost) {
            this.bcrypt = new BCryptPasswordEncoder(cost);
        }

        @Override
        public String encode(CharSequence raw) {
            return bcrypt.encode(raw);
        }

        @Override
        public boolean matches(CharSequence raw, String encoded) {
            MATCHES.incrementAndGet();
            return bcrypt.matches(raw, encoded);
        }
    }

    /** chain 시나리오를 뺀 모든 시나리오가 쓰는 사용자 둘. */
    @Configuration
    @Profile("!chain")
    static class Users {
        @Bean
        PasswordEncoder passwordEncoder(@Value("${sec.bcrypt:10}") int cost) {
            return new CountingEncoder(cost);
        }

        @Bean
        UserDetailsService users(PasswordEncoder enc) {
            return new InMemoryUserDetailsManager(
                    User.withUsername("user")
                            .password(enc.encode("pw"))
                            .roles("USER")
                            .build(),
                    User.withUsername("admin")
                            .password(enc.encode("pw"))
                            .roles("USER", "ADMIN")
                            .build());
        }
    }

    /** deny · thread · inherit · hash — 흔한 API 설정: /public 은 누구나, /admin 은 ADMIN, 나머지는 로그인. */
    @Configuration
    @Profile({"deny", "thread", "inherit", "hash"})
    static class Api {
        @Bean
        SecurityFilterChain api(HttpSecurity http, @Value("${sec.stateless:off}") String stateless) throws Exception {
            http.authorizeHttpRequests(a -> a.requestMatchers("/public")
                            .permitAll()
                            .requestMatchers("/admin")
                            .hasRole("ADMIN") // 일부러 /admin 하나만 — 3-2절
                            .anyRequest()
                            .authenticated())
                    .httpBasic(Customizer.withDefaults())
                    .csrf(c -> c.disable()); // 이 시나리오들의 관심사가 아니다. csrf 시나리오에서 따로 본다
            if (stateless.equals("on"))
                http.sessionManagement(m -> m.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
            return http.build();
        }
    }

    /** csrf — CSRF 보호는 켜 둔 채(기본) 로그인한 POST. sec.csrf=off 면 끈다. */
    @Configuration
    @Profile("csrf")
    static class Csrf {
        @Bean
        SecurityFilterChain api(
                HttpSecurity http, @Value("${sec.csrf:on}") String csrf, @Value("${sec.error:closed}") String error)
                throws Exception {
            http.authorizeHttpRequests(a -> {
                        if (error.equals("open")) a.requestMatchers("/error").permitAll(); // 오류 페이지는 누구나
                        if (error.equals("dispatch"))
                            a.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll(); // 오류 디스패치만
                        a.anyRequest().authenticated();
                    })
                    .httpBasic(Customizer.withDefaults());
            if (csrf.equals("off")) http.csrf(c -> c.disable());
            return http.build();
        }
    }

    /** form — 폼 로그인(세션 쿠키) + CSRF 켬. 4-1의 비교, 7-2의 "로그인할 때 한 번". */
    @Configuration
    @Profile("form")
    static class Form {
        @Bean
        SecurityFilterChain web(HttpSecurity http) throws Exception {
            return http.authorizeHttpRequests(a -> a.anyRequest().authenticated())
                    .formLogin(Customizer.withDefaults())
                    .build();
        }
    }

    // ---- filter 시나리오 ------------------------------------------------------------

    /** 요청마다 몇 번 불렸나, 그때 로그인 정보가 보였나를 적는 필터. */
    public static final class Trace {
        public static final StringBuilder LOG = new StringBuilder();

        static synchronized void hit(String who) {
            LOG.append(who).append('(').append(SecApp.who()).append(") ");
        }
    }

    /** 흔한 실수 1 — GenericFilterBean 을 @Bean 으로도 등록하고 체인에도 넣는다. */
    public static final class PlainFilter extends GenericFilterBean {
        @Override
        public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
                throws IOException, ServletException {
            Trace.hit("plain");
            chain.doFilter(req, res);
        }
    }

    /** 같은 일을 OncePerRequestFilter 로. 한 요청에 한 번만 돈다. */
    public static final class OnceFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws IOException, ServletException {
            Trace.hit("once");
            chain.doFilter(req, res);
        }
    }

    /** 체인에 넣지 않고 @Bean 으로만 둔 필터. 서블릿 컨테이너 쪽(보안 체인 바깥)에서 돈다. */
    public static final class OutsideFilter extends GenericFilterBean {
        @Override
        public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
                throws IOException, ServletException {
            Trace.hit("outside");
            chain.doFilter(req, res);
        }
    }

    /** 체인에만 넣고, Boot 의 자동 등록은 끈 필터. */
    public static final class ChainOnlyFilter extends GenericFilterBean {
        @Override
        public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
                throws IOException, ServletException {
            Trace.hit("chainOnly");
            chain.doFilter(req, res);
        }
    }

    /**
     * 5절 직접 해 보기 — 필터 하나를 @Bean 으로 만들고 보안 체인에도 넣었다. 지금은 성공 요청에서 두 번 돈다.
     * 고치는 법 둘 중 하나를 해 보고 ./gradlew -q secLab -Pscenario=filter1 로 다시 본다.
     *   ① @Bean 을 지우고 체인에는 new PlainFilter() 로 넣는다 (api 의 매개변수 PlainFilter plain 도 지운다)
     *   ② PlainFilter 대신 OnceFilter 를 쓴다 (@Bean 메서드와 매개변수의 타입 · new 를 바꾼다)
     */
    @Configuration
    @Profile("filter1")
    static class FilterExercise {
        @Bean
        PlainFilter plainFilter() {
            return new PlainFilter();
        }

        @Bean
        SecurityFilterChain api(HttpSecurity http, PlainFilter plain) throws Exception {
            return http.authorizeHttpRequests(a -> a.anyRequest().authenticated())
                    .httpBasic(Customizer.withDefaults())
                    .csrf(c -> c.disable())
                    .addFilterBefore(plain, BasicAuthenticationFilter.class)
                    .build();
        }
    }

    @Configuration
    @Profile("filter")
    static class Filters {
        @Bean
        PlainFilter plainFilter() {
            return new PlainFilter();
        }

        @Bean
        OnceFilter onceFilter() {
            return new OnceFilter();
        }

        @Bean
        OutsideFilter outsideFilter() {
            return new OutsideFilter();
        }

        /** outside 의 자리: 기본은 보안 체인 뒤(순서 값이 같은 plain 과의 차례에는 기대지 않는다). sec.outside=first 면 보안 체인 앞. */
        @Bean
        FilterRegistrationBean<OutsideFilter> outsideRegistration(
                OutsideFilter f, @Value("${sec.outside:last}") String pos) {
            FilterRegistrationBean<OutsideFilter> reg = new FilterRegistrationBean<>(f);
            reg.setOrder(pos.equals("first") ? Ordered.HIGHEST_PRECEDENCE : Ordered.LOWEST_PRECEDENCE);
            return reg;
        }

        @Bean
        FilterRegistrationBean<ChainOnlyFilter> chainOnlyRegistration(ChainOnlyFilter f) {
            FilterRegistrationBean<ChainOnlyFilter> reg = new FilterRegistrationBean<>(f);
            reg.setEnabled(false); // 서블릿 컨테이너에는 등록하지 않는다
            return reg;
        }

        @Bean
        ChainOnlyFilter chainOnlyFilter() {
            return new ChainOnlyFilter();
        }

        @Bean
        SecurityFilterChain api(HttpSecurity http, PlainFilter plain, OnceFilter once, ChainOnlyFilter chainOnly)
                throws Exception {
            return http.authorizeHttpRequests(a -> a.anyRequest().authenticated())
                    .httpBasic(Customizer.withDefaults())
                    .csrf(c -> c.disable())
                    .addFilterBefore(plain, BasicAuthenticationFilter.class)
                    .addFilterBefore(once, BasicAuthenticationFilter.class)
                    .addFilterAfter(chainOnly, BasicAuthenticationFilter.class)
                    .build();
        }
    }
}
