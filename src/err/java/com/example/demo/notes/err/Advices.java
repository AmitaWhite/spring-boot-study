package com.example.demo.notes.err;

import com.example.demo.notes.err.ErrApp.BusinessException;
import com.example.demo.notes.err.ErrApp.CheckedBusinessException;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolationException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** 시나리오별 @RestControllerAdvice. 프로필로 하나씩 켠다. */
final class Advices {

    // ---- 4절 (1): 흔한 첫 시도 — 모든 예외를 잡아 메시지를 그대로 ----------------------

    @RestControllerAdvice
    @Profile("naive")
    static class NaiveAdvice {
        @ExceptionHandler(BusinessException.class)
        ResponseEntity<Map<String, Object>> business(BusinessException e) {
            return ResponseEntity.badRequest().body(Map.of("code", e.code, "message", e.getMessage()));
        }

        @ExceptionHandler(MethodArgumentNotValidException.class)
        ResponseEntity<Map<String, Object>> invalid(MethodArgumentNotValidException e) {
            List<String> fields =
                    e.getFieldErrors().stream().map(f -> f.getField()).sorted().toList();
            return ResponseEntity.badRequest().body(Map.of("code", "INVALID", "fields", fields));
        }

        @ExceptionHandler(Exception.class)
        ResponseEntity<Map<String, Object>> all(Exception e) {
            return ResponseEntity.status(500).body(Map.of("code", "ERROR", "message", String.valueOf(e.getMessage())));
        }
    }

    // ---- 4절 (2): ResponseEntityExceptionHandler 상속 + 업무 / 시스템 예외 나누기 ---------

    /** 검증 실패 한 칸. 프런트가 입력칸에 붙일 수 있게 필드와 메시지를 나눠 준다 */
    record FieldErr(String field, String message) {}

    @RestControllerAdvice
    @Profile("handler")
    static class ApiErrors extends ResponseEntityExceptionHandler {
        private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);
        private final Environment env;

        ApiErrors(Environment env) {
            this.env = env;
        }

        /** 업무 예외: 사용자에게 보여도 되는 메시지와 code. 로그는 남기지 않는다(정상 흐름의 거절) */
        @ExceptionHandler(BusinessException.class)
        ProblemDetail business(BusinessException e) {
            return problem(HttpStatus.CONFLICT, e.code, e.getMessage());
        }

        @ExceptionHandler(CheckedBusinessException.class)
        ProblemDetail checkedBusiness(CheckedBusinessException e) {
            return problem(HttpStatus.CONFLICT, e.code, e.getMessage());
        }

        /** @Validated 클래스의 메서드 검증(AOP)이 던지는 것 */
        @ExceptionHandler(ConstraintViolationException.class)
        ProblemDetail violation(ConstraintViolationException e) {
            ProblemDetail p = problem(HttpStatus.BAD_REQUEST, "INVALID", "입력값을 확인한다");
            p.setProperty(
                    "errors",
                    e.getConstraintViolations().stream()
                            .map(v -> new FieldErr(lastNode(v.getPropertyPath().toString()), v.getMessage()))
                            .sorted(java.util.Comparator.comparing(FieldErr::field))
                            .toList());
            return p;
        }

        /**
         * Spring Security 의 거부 · 인증 실패는 Security 에 돌려준다(다시 던지면 ExceptionTranslationFilter 가 403 · 401 을 쓴다).
         * 안 그러면 아래 unknown 이 먼저 잡아 500 이 된다. err.sec-rethrow=off 면 그 모습을 본다(-Pscenario=sec).
         */
        @ExceptionHandler({AccessDeniedException.class, AuthenticationException.class})
        ProblemDetail security(Exception e, HttpServletResponse res) throws Exception {
            if ("off".equals(env.getProperty("err.sec-rethrow"))) return unknown(e, res);
            throw e;
        }

        /** 시스템 예외: 내부 메시지는 응답에 싣지 않는다. 로그에 원인째 한 번, errorId 로 묶는다 */
        @ExceptionHandler(Exception.class)
        ProblemDetail unknown(Exception e, HttpServletResponse res) throws Exception {
            // @ResponseStatus 를 단 예외는 그 상태로 (안 그러면 여기서 500 이 된다)
            ResponseStatus rs = AnnotatedElementUtils.findMergedAnnotation(e.getClass(), ResponseStatus.class);
            if (rs != null) {
                HttpStatus st = rs.code();
                return problem(st, st.name(), rs.reason().isEmpty() ? st.getReasonPhrase() : rs.reason());
            }
            // 응답이 이미 나가기 시작했으면(응답 커밋) 오류 본문을 덧붙이지 않는다. 다시 던져 Tomcat 이 연결을 끊게 한다
            if (res.isCommitted() && !"off".equals(env.getProperty("err.commit-check"))) throw e;
            String errorId = newErrorId();
            log.error("처리하지 못한 예외 errorId={}", errorId, e);
            ProblemDetail p = problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL", "서버 오류. 문의할 때 errorId를 알려 준다");
            p.setProperty("errorId", errorId);
            return p;
        }

        /** 부모가 처리하는 @Valid 본문 실패에 필드 목록을 더한다 */
        @Override
        protected ResponseEntity<Object> handleMethodArgumentNotValid(
                MethodArgumentNotValidException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
            ProblemDetail p = problem(HttpStatus.BAD_REQUEST, "INVALID", "입력값을 확인한다");
            p.setProperty(
                    "errors",
                    e.getFieldErrors().stream()
                            .map(f -> new FieldErr(f.getField(), f.getDefaultMessage()))
                            .sorted(java.util.Comparator.comparing(FieldErr::field))
                            .toList());
            return ResponseEntity.badRequest().body(p);
        }

        /** 부모가 처리한 예외도 5xx 면 원인째 한 번 찍는다(부모는 커밋된 경우의 WARN 말고는 찍지 않는다) */
        @Override
        protected ResponseEntity<Object> handleExceptionInternal(
                Exception ex, Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
            ResponseEntity<Object> res = super.handleExceptionInternal(ex, body, headers, statusCode, request);
            if (statusCode.is5xxServerError()) {
                String errorId = newErrorId();
                log.error("Spring MVC 가 {}로 처리한 예외 errorId={}", statusCode.value(), errorId, ex);
                if (res != null && res.getBody() instanceof ProblemDetail p) p.setProperty("errorId", errorId);
            }
            return res;
        }

        static ProblemDetail problem(HttpStatus status, String code, String detail) {
            ProblemDetail p = ProblemDetail.forStatusAndDetail(status, detail);
            p.setProperty("code", code);
            return p;
        }

        static String newErrorId() {
            return UUID.randomUUID().toString().substring(0, 8);
        }

        static String lastNode(String path) {
            return path.substring(path.lastIndexOf('.') + 1);
        }
    }

    // ---- 4절 (3): 같은 예외를 처리기 둘이 잡을 수 있으면 -------------------------------

    /** 한 advice 안에 두 처리기 */
    @RestControllerAdvice
    @Profile("order1")
    static class OneAdvice {
        @ExceptionHandler(RuntimeException.class)
        ResponseEntity<String> runtime(RuntimeException e) {
            return ResponseEntity.status(500).body("OneAdvice.runtime");
        }

        @ExceptionHandler(IllegalArgumentException.class)
        ResponseEntity<String> iae(IllegalArgumentException e) {
            return ResponseEntity.status(400).body("OneAdvice.iae");
        }
    }

    /** advice 둘. 순서는 설정 err.runtime-order · err.iae-order (없으면 Ordered 를 구현하지 않은 것과 같다) */
    @RestControllerAdvice
    @Profile("order2")
    static class RuntimeAdvice implements Ordered {
        private final Environment env;

        RuntimeAdvice(Environment env) {
            this.env = env;
        }

        @ExceptionHandler(RuntimeException.class)
        ResponseEntity<String> runtime(RuntimeException e) {
            return ResponseEntity.status(500).body("RuntimeAdvice.runtime");
        }

        @Override
        public int getOrder() {
            return env.getProperty("err.runtime-order", Integer.class, Ordered.LOWEST_PRECEDENCE);
        }
    }

    @RestControllerAdvice
    @Profile("order2")
    static class IaeAdvice implements Ordered {
        private final Environment env;

        IaeAdvice(Environment env) {
            this.env = env;
        }

        @ExceptionHandler(IllegalArgumentException.class)
        ResponseEntity<String> iae(IllegalArgumentException e) {
            return ResponseEntity.status(400).body("IaeAdvice.iae");
        }

        @Override
        public int getOrder() {
            return env.getProperty("err.iae-order", Integer.class, Ordered.LOWEST_PRECEDENCE);
        }
    }

    // ---- 7절: 로그가 몇 번 찍히나 --------------------------------------------------------

    /** err.log-mode=respond: 찍고 500 응답 · rethrow: 찍고 다시 던짐 */
    @RestControllerAdvice
    @Profile("log")
    static class LogAdvice {
        private static final Logger log = LoggerFactory.getLogger(LogAdvice.class);
        private final Environment env;

        LogAdvice(Environment env) {
            this.env = env;
        }

        @ExceptionHandler(Exception.class)
        ResponseEntity<Map<String, Object>> all(Exception e) throws Exception {
            log.error("advice 가 잡은 예외", e);
            if ("rethrow".equals(env.getProperty("err.log-mode"))) throw e;
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("code", "INTERNAL");
            return ResponseEntity.status(500).body(body);
        }
    }

    private Advices() {}
}
