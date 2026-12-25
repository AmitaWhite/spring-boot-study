package com.example.demo.notes.err;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 실험용 앱 — 레포 앱(DemoApplication)과 따로 뜬다. advice · 필터는 프로필로 켠다(Advices · Outside).
 *
 *   GET  /boom            RuntimeException (메시지에 내부 주소)
 *   GET  /bad             IllegalArgumentException
 *   GET  /sql             없는 열을 읽는 SQL → BadSqlGrammarException
 *   GET  /sold-out        업무 예외 BusinessException
 *   GET  /items/{id}      long 경로 변수
 *   GET  /search?q=       필수 쿼리 파라미터
 *   POST /items           JSON 본문
 *   POST /members         @RequestBody @Valid
 *   GET  /members/{id}    @PathVariable @Min(1)            (클래스에 @Validated 없음)
 *   GET  /members?size=   @RequestParam @Min(1) @Max(100)
 *   ... /v/members ...    위 셋과 같고, 클래스에 @Validated 가 있다
 *   GET  /rs-annot        @ResponseStatus(NOT_FOUND) 를 단 예외
 *   GET  /rs-ex           ResponseStatusException(NOT_FOUND)
 *   GET  /mpv/{id}        경로 변수 이름 오타 → MissingPathVariableException(500)
 *   GET  /rows · /flushed · /stream · /async · /async-future   5절
 */
@SpringBootApplication
public class ErrApp {

    /** 업무 예외(언체크). code 는 클라이언트가 분기할 값, 메시지는 사용자에게 보여도 되는 문장 */
    public static class BusinessException extends RuntimeException {
        public final String code;

        public BusinessException(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    /** 같은 업무 예외를 체크 예외로 만든 것(6절 트랜잭션) */
    public static class CheckedBusinessException extends Exception {
        public final String code;

        public CheckedBusinessException(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    /** @ResponseStatus 를 단 예외(옛 코드에 흔하다). advice 가 없으면 404 로 나간다 */
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NOT_FOUND)
    public static class MemberNotFound extends RuntimeException {
        public MemberNotFound() {
            super("회원 없음 id=42 (member 테이블)");
        }
    }

    public record ItemForm(String name, int qty) {}

    public record MemberForm(
            @NotBlank String name,
            @NotBlank @Email String email,
            @Min(1) int age) {}

    @Bean
    ApplicationRunner schema(JdbcTemplate jdbc) {
        return a -> {
            jdbc.execute("CREATE TABLE member (id BIGINT PRIMARY KEY, email VARCHAR(100))");
            jdbc.execute("CREATE TABLE orders (id BIGINT AUTO_INCREMENT PRIMARY KEY, item VARCHAR(50))");
        };
    }

    @RestController
    static class Api {
        private final JdbcTemplate jdbc;

        Api(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @GetMapping("/boom")
        String boom() {
            throw new RuntimeException("결제 서버 10.0.3.7:9000 연결 실패");
        }

        @GetMapping("/bad")
        String bad() {
            throw new IllegalArgumentException("수량은 1 이상이어야 한다");
        }

        @GetMapping("/sql")
        Object sql() {
            return jdbc.queryForList("SELECT secret FROM member WHERE email = ?", "a@b.c");
        }

        @GetMapping("/sold-out")
        String soldOut() {
            throw new BusinessException("SOLD_OUT", "재고가 없다");
        }

        @GetMapping("/items/{id}")
        String item(@PathVariable long id) {
            return "item " + id;
        }

        @GetMapping("/search")
        String search(@RequestParam String q) {
            return "search " + q;
        }

        @PostMapping("/items")
        String create(@RequestBody ItemForm f) {
            return "created " + f.name();
        }

        @GetMapping("/rs-annot")
        String rsAnnot() {
            throw new MemberNotFound();
        }

        @GetMapping("/rs-ex")
        String rsEx() {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.NOT_FOUND, "회원 없음");
        }

        /** 매핑 오타: 경로에는 {id}, 인자는 other — Spring 이 500 으로 처리한다 */
        @GetMapping("/mpv/{id}")
        String mpv(@PathVariable("other") long other) {
            return "x";
        }
    }

    @RestController
    static class MemberApi {
        @PostMapping("/members")
        String join(@RequestBody @Valid MemberForm f) {
            return "joined " + f.name();
        }

        @GetMapping("/members/{id}")
        String get(@PathVariable @Min(1) long id) {
            return "member " + id;
        }

        @GetMapping("/members")
        String list(@RequestParam(defaultValue = "10") @Min(1) @Max(100) int size) {
            return "size " + size;
        }
    }

    @RestController
    @Validated
    @RequestMapping("/v")
    static class ValidatedMemberApi {
        @PostMapping("/members")
        String join(@RequestBody @Valid MemberForm f) {
            return "joined " + f.name();
        }

        @GetMapping("/members/{id}")
        String get(@PathVariable @Min(1) long id) {
            return "member " + id;
        }

        @GetMapping("/members")
        String list(@RequestParam(defaultValue = "10") @Min(1) @Max(100) int size) {
            return "size " + size;
        }
    }

    // ---- 5절: advice 가 못 잡는 곳 --------------------------------------------------

    public record Row(int no) {
        static int failAt = -1;

        public String getName() {
            if (no == failAt) throw new IllegalStateException(no + "번째 행에서 실패");
            return "item-" + no;
        }
    }

    @RestController
    static class StreamApi {
        private final AsyncWork work;

        StreamApi(AsyncWork work) {
            this.work = work;
        }

        /** n 행 목록. failAt 번째 행의 getName() 이 던진다 — JSON 을 쓰는 도중의 실패 */
        @GetMapping("/rows")
        List<Row> rows(@RequestParam int n, @RequestParam int failAt) {
            Row.failAt = failAt;
            List<Row> list = new ArrayList<>();
            for (int i = 1; i <= n; i++) list.add(new Row(i));
            return list;
        }

        /** 조금 쓰고 flush 한 뒤 던진다 */
        @GetMapping("/flushed")
        void flushed(HttpServletResponse res) throws Exception {
            res.setContentType("text/plain;charset=UTF-8");
            res.getWriter().write("앞부분\n");
            res.flushBuffer();
            throw new IllegalStateException("flush 뒤에 실패");
        }

        /** 스트리밍 응답: 조금 쓰고 flush 한 뒤 던진다(Content-Type 을 정하지 않는다) */
        @GetMapping("/stream")
        org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody stream() {
            return out -> {
                out.write("앞부분\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.flush();
                throw new IllegalStateException("스트리밍 도중 실패");
            };
        }

        @GetMapping("/async")
        String async() {
            work.fire();
            return "접수됨";
        }

        @GetMapping("/async-future")
        String asyncFuture() {
            work.fireFuture();
            return "접수됨";
        }
    }

    static class AsyncWork {
        @org.springframework.scheduling.annotation.Async
        public void fire() {
            throw new IllegalStateException("@Async void 안에서 실패");
        }

        @org.springframework.scheduling.annotation.Async
        public CompletableFuture<String> fireFuture() {
            throw new IllegalStateException("@Async CompletableFuture 안에서 실패");
        }
    }

    @Bean
    AsyncWork asyncWork() {
        return new AsyncWork();
    }
}
