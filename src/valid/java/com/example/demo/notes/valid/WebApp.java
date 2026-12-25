package com.example.demo.notes.valid;

import com.example.demo.notes.valid.Broken.FormLong;
import com.example.demo.notes.valid.Broken.FormNoGroups;
import com.example.demo.notes.valid.Groups.OnCreate;
import com.example.demo.notes.valid.Groups.OnCreateD;
import com.example.demo.notes.valid.Groups.PostReq;
import com.example.demo.notes.valid.Groups.PostReqD;
import com.example.demo.notes.valid.Nested.OrderForm;
import com.example.demo.notes.valid.PathCheck.JoinReq;
import com.example.demo.notes.valid.Pw.JoinA;
import com.example.demo.notes.valid.Pw.JoinB;
import com.example.demo.notes.valid.Pw.JoinC;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * HTTP 장면(2-1 · 2-3 · 4 · 5-1 · 9절 · 11-3). 127.0.0.1:18340 에 실제 서버를 띄운다(8080 은 쓰지 않는다).
 * advice 는 error-response 노트 4-1 의 ApiErrors 와 같은 방식으로 errors 를 만든다 — getFieldErrors 만 {field, message} 로.
 */
public final class WebApp {

    static final int PORT = 18340;

    private WebApp() {}

    @RestController
    public static class Api {

        @PostMapping("/no-groups")
        String noGroups(@RequestBody @Valid FormNoGroups f) {
            return "통과: " + f.phone();
        }

        @PostMapping("/type")
        String type(@RequestBody @Valid FormLong f) {
            return "통과: " + f.phone();
        }

        @PostMapping("/join-a")
        String joinA(@RequestBody @Valid JoinA f) {
            return "가입";
        }

        @PostMapping("/join-b")
        String joinB(@RequestBody @Valid JoinB f) {
            return "가입";
        }

        @PostMapping("/join-c")
        String joinC(@RequestBody @Valid JoinC f) {
            return "가입";
        }

        @PostMapping("/posts")
        String create(@RequestBody @Validated(OnCreate.class) PostReq p) {
            return "저장: id=" + p.id() + " title='" + p.title() + "'";
        }

        @PostMapping("/posts-d")
        String createD(@RequestBody @Validated(OnCreateD.class) PostReqD p) {
            return "저장: id=" + p.id() + " title='" + p.title() + "'";
        }

        @PostMapping("/orders")
        String order(@RequestBody @Valid OrderForm f) {
            return "주문";
        }

        /** 9-2: 본문이 목록 그 자체 */
        @PostMapping("/bulk")
        String bulk(@RequestBody @Valid List<Nested.Item> items) {
            return "저장 " + items.size() + "건";
        }

        @PostMapping("/bulk-size")
        String bulkSize(@RequestBody @Valid @Size(max = 2) List<Nested.Item> items) {
            return "저장 " + items.size() + "건";
        }

        /** 9-2: 목록을 객체로 감쌌다 */
        @PostMapping("/wrap")
        String wrap(@RequestBody @Valid Wrap w) {
            return "저장 " + w.items().size() + "건";
        }

        /** 11-3: @ModelAttribute(쿼리 파라미터 · 폼)로 받을 때의 예외 */
        @GetMapping("/model")
        String model(@Valid @ModelAttribute JoinReq r) {
            return "통과: " + r.phone();
        }
    }

    public record Wrap(@Valid @Size(max = 2) List<Nested.Item> items) {}

    /** 마지막으로 처리한 검증 예외(실험 출력용) */
    static volatile String last;

    @RestControllerAdvice
    public static class ApiErrors extends ResponseEntityExceptionHandler {

        @Override
        protected ResponseEntity<Object> handleMethodArgumentNotValid(
                MethodArgumentNotValidException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
            last = describe(e);
            ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "입력값을 확인한다");
            p.setProperty("code", "INVALID");
            p.setProperty(
                    "errors",
                    e.getFieldErrors().stream() // error-response 4-1 과 같다
                            .map(f -> new FieldErr(f.getField(), f.getDefaultMessage()))
                            .sorted(Comparator.comparing(FieldErr::field).thenComparing(FieldErr::message))
                            .toList());
            return ResponseEntity.badRequest().body(p);
        }

        @Override
        protected ResponseEntity<Object> handleExceptionInternal(
                Exception ex, Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
            if (last == null) {
                last = "MVC 예외: " + ex.getClass().getSimpleName();
                if (ex instanceof HandlerMethodValidationException h) {
                    last += h.getParameterValidationResults().stream()
                            .map(r -> "\n  매개변수 " + r.getMethodParameter().getParameterName() + " · "
                                    + r.getClass().getSimpleName() + " · 원소 " + r.getContainerIndex() + " · "
                                    + r.getResolvableErrors().stream()
                                            .map(x -> x instanceof FieldError fe
                                                    ? fe.getField() + ": " + fe.getDefaultMessage()
                                                    : x.getDefaultMessage())
                                            .sorted()
                                            .collect(Collectors.joining(" | ", "[", "]")))
                            .sorted()
                            .collect(Collectors.joining());
                }
            }
            return super.handleExceptionInternal(ex, body, headers, statusCode, request);
        }

        static String describe(MethodArgumentNotValidException e) {
            List<FieldError> fe = e.getFieldErrors();
            List<ObjectError> ge = e.getGlobalErrors();
            return "MVC 예외: " + e.getClass().getSimpleName()
                    + "\n  getFieldErrors " + fe.size() + "개 "
                    + fe.stream().map(FieldError::getField).sorted().collect(Collectors.joining(", ", "[", "]"))
                    + " · getGlobalErrors " + ge.size() + "개 "
                    + ge.stream().map(ObjectError::getObjectName).sorted().collect(Collectors.joining(", ", "[", "]"));
        }
    }

    public record FieldErr(String field, String message) {}

    // ---- 실행 ----------------------------------------------------------------------

    static ConfigurableApplicationContext start() {
        return ValidLab.boot(true, List.of(), Api.class, ApiErrors.class);
    }

    static final HttpClient CLIENT = HttpClient.newHttpClient();

    static void post(String path, String json) throws Exception {
        send(
                "POST " + path + "  본문 " + json,
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + PORT + path))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                        .build());
    }

    static void get(String pathAndQuery) throws Exception {
        send(
                "GET " + pathAndQuery,
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + PORT + pathAndQuery))
                        .GET()
                        .build());
    }

    private static void send(String title, HttpRequest req) throws Exception {
        last = null;
        System.out.println(title);
        HttpResponse<String> res = CLIENT.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        String body = res.body()
                .replaceAll("\"timestamp\":\"[^\"]*\"", "\"timestamp\":\"…\"")
                .replace("\"type\":\"about:blank\",", "")
                .replaceAll(",\"instance\":\"[^\"]*\"", "");
        System.out.println("  → " + res.statusCode());
        System.out.println("  본문: " + body);
        if (last != null) {
            System.out.println("  " + last);
        }
        System.out.println();
    }
}
