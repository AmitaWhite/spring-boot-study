package com.example.demo.notes.valid;

import ch.qos.logback.classic.Level;
import com.example.demo.notes.valid.Broken.FormLong;
import com.example.demo.notes.valid.Broken.FormNoGroups;
import com.example.demo.notes.valid.Broken.FormNoMessage;
import com.example.demo.notes.valid.Broken.FormNoPayload;
import com.example.demo.notes.valid.Broken.FormNoRet;
import com.example.demo.notes.valid.Groups.OnCreate;
import com.example.demo.notes.valid.Groups.OnCreateD;
import com.example.demo.notes.valid.Groups.OnUpdate;
import com.example.demo.notes.valid.Groups.PostReq;
import com.example.demo.notes.valid.Groups.PostReqD;
import com.example.demo.notes.valid.Inject.CtorJoinForm;
import com.example.demo.notes.valid.Inject.CtorUniqueEmailValidator;
import com.example.demo.notes.valid.Inject.JoinForm;
import com.example.demo.notes.valid.Inject.MemberRepo;
import com.example.demo.notes.valid.Inject.UniqueEmailValidator;
import com.example.demo.notes.valid.Messages.MsgForm;
import com.example.demo.notes.valid.Messages.NameForm;
import com.example.demo.notes.valid.Nested.Address;
import com.example.demo.notes.valid.Nested.Item;
import com.example.demo.notes.valid.Nested.OrderForm;
import com.example.demo.notes.valid.PathCheck.JoinReq;
import com.example.demo.notes.valid.PathCheck.JoinService;
import com.example.demo.notes.valid.Pw.JoinA;
import com.example.demo.notes.valid.Pw.JoinB;
import com.example.demo.notes.valid.Pw.JoinC;
import com.example.demo.notes.valid.jpa.EmailEntity;
import com.example.demo.notes.valid.jpa.EmailRepo;
import com.example.demo.notes.valid.jpa.IdPhoneEntity;
import com.example.demo.notes.valid.jpa.IdPhoneRepo;
import com.example.demo.notes.valid.jpa.PhoneEntity;
import com.example.demo.notes.valid.jpa.PhoneRepo;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.validation.groups.Default;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.hibernate.validator.HibernateValidator;
import org.hibernate.validator.HibernateValidatorConfiguration;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * docs/notes/validation-custom 의 실험. 순수 Validator 실험은 서버 없이, HTTP 장면만 127.0.0.1:18340 에 서버를 띄운다.
 * 로캘은 Locale.ENGLISH 로 고정한다(내장 제약의 기본 메시지가 JVM 로캘을 따르기 때문).
 *
 *   define      제약 하나 만들기 · 필수 요소를 빼면 · @Retention 을 빼면   (1 · 2-1 · 2-2)
 *   type        @Phone 을 Long 에 붙이면 — UnexpectedTypeException · HTTP 상태    (2-3)
 *   nulls       null 과 "" — 내 제약 · @NotBlank · 내장 제약                     (3절)
 *   classlevel  클래스 레벨 @PasswordMatch 세 구현 — 경로 · FieldError · JSON    (4절)
 *   groups      OnCreate · OnUpdate — Default 를 상속하지 않으면                  (5-1)
 *   compose     합성 제약 @Nickname — @ReportAsSingleViolation                   (5-2)
 *   message     {키} · ${식} · 덮어쓰기 키 · 없는 키 · 입력을 템플릿에 넣으면     (6절)
 *   inject      검사기 안의 @Autowired · 생성자 주입 — Spring 의 Validator 와 직접 만든 것 (7절)
 *   share       검사기 인스턴스는 몇 개 · initialize 는 몇 번                      (8절)
 *   nested      안쪽 객체 · 목록 · List<@Phone String>                           (9-1)
 *   list        본문이 목록 그 자체일 때                                          (9-2)
 *   service     서비스 계층 — 인터페이스와 구현의 제약 · 자기 호출                (10-1)
 *   path        메서드 검증의 위반 경로 — 매개변수 이름                            (10-2)
 *   javax       javax 어노테이션 + jakarta 검증기                                (11-1)
 *   jpa         JPA 저장 직전 검증 — SEQUENCE · IDENTITY · @UniqueEmail          (11-2)
 *   model       @ModelAttribute 로 받을 때의 예외                                 (11-3)
 *   (nohv 는 build.gradle 이 nohv.NoHvLab 을 hibernate-validator 없이 띄운다       (12-1))
 */
public final class ValidLab {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    public static class Base {}

    static final List<String> EXTRA = new ArrayList<>();

    private static ValidatorFactory factory;

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ENGLISH);
        quietLogs();
        String scenario = "define";
        for (String a : args) {
            if (a.startsWith("--valid.scenario=")) {
                scenario = a.substring("--valid.scenario=".length());
            } else if (a.startsWith("--")) {
                EXTRA.add(a.substring(2));
            }
        }
        switch (scenario) {
            case "define" -> define();
            case "nulls" -> nulls();
            case "type" -> type();
            case "classlevel" -> classLevel();
            case "groups" -> groups();
            case "compose" -> compose();
            case "message" -> message();
            case "inject" -> inject();
            case "share" -> share();
            case "nested" -> nested();
            case "javax" -> javax();
            case "path" -> path();
            case "service" -> service();
            case "list" -> list();
            case "jpa" -> jpa();
            case "model" -> model();
            default ->
                System.out.println(
                        "define | type | nulls | classlevel | groups | compose | message | inject | share | nested | list | service | path | javax | jpa | model (nohv)");
        }
        System.exit(0);
    }

    // ---- 1 · 2절 ----------------------------------------------------------------------

    static void define() throws Exception {
        System.out.println("## (1) 정상 @Phone — Validator 를 직접 만들어 부른다");
        check("JoinReq(\"010-1234-5678\")", new JoinReq("010-1234-5678"));
        check("JoinReq(\"02-123-4567\")", new JoinReq("02-123-4567"));

        System.out.println("## (2) 필수 요소를 하나씩 뺀 제약 — 컴파일은 됐다");
        System.out.println("  Validator 만들기 → 성공 (" + validator().getClass().getSimpleName() + ")");
        check("FormNoMessage(\"010-1234-5678\")  — message() 없음 · 맞는 값", new FormNoMessage("010-1234-5678"));
        check("FormNoGroups(\"010-1234-5678\")   — groups() 없음 · 맞는 값", new FormNoGroups("010-1234-5678"));
        check("FormNoPayload(\"010-1234-5678\")  — payload() 없음 · 맞는 값", new FormNoPayload("010-1234-5678"));
        check("FormNoGroups(\"010-1234-5678\")   — 같은 것을 한 번 더", new FormNoGroups("010-1234-5678"));

        System.out.println("## (3) @Retention 을 뺀 제약 (@PhoneNoRet) — 틀린 값 \"abc\"");
        check("FormNoRet(\"abc\")", new FormNoRet("abc"));
        System.out.println("  phone 필드의 getAnnotations() → "
                + names(FormNoRet.class.getDeclaredField("phone").getAnnotations()));
        System.out.println();

        System.out.println("## (4) HTTP — groups() 없는 제약을 쓰는 DTO 를 받는 컨트롤러");
        try (ConfigurableApplicationContext ctx = WebApp.start()) {
            System.out.println("  앱 시작: 성공");
            System.out.println();
            WebApp.post("/no-groups", "{\"phone\":\"010-1234-5678\"}");
            WebApp.post("/no-groups", "{\"phone\":\"010-1234-5678\"}");
        }
    }

    // ---- 3절 -------------------------------------------------------------------------

    public record Optional(@Phone String phone) {}

    public record Required(@NotBlank @Phone String phone) {}

    public record Builtins(
            @Size(min = 2) String size,
            @Pattern(regexp = "^01.*") String pattern,
            @Email String email) {}

    static void nulls() {
        System.out.println("## (1) @Phone 만 — 선택 입력");
        check("Optional(null)", new Optional(null));
        check("Optional(\"\")", new Optional(""));
        check("Optional(\"010-1234-5678\")", new Optional("010-1234-5678"));
        System.out.println("## (2) @NotBlank @Phone — 필수 입력");
        check("Required(null)", new Required(null));
        check("Required(\"\")", new Required(""));
        check("Required(\"abc\")", new Required("abc"));
        System.out.println("## (3) 내장 제약 @Size(min=2) · @Pattern · @Email");
        check("Builtins(null, null, null)", new Builtins(null, null, null));
        check("Builtins(\"\", \"\", \"\")", new Builtins("", "", ""));
    }

    // ---- 2-3 ------------------------------------------------------------------------

    static void type() throws Exception {
        System.out.println("## (1) @Phone 을 Long 필드에 — Validator 를 직접 부른다");
        check("FormLong(1012345678L)", new FormLong(1012345678L));
        check("FormLong(null)", new FormLong(null));
        System.out.println("## (2) HTTP — @RequestBody @Valid FormLong");
        try (ConfigurableApplicationContext ctx = WebApp.start()) {
            WebApp.post("/type", "{\"phone\":1012345678}");
        }
    }

    // ---- 4절 ------------------------------------------------------------------------

    static void classLevel() throws Exception {
        System.out.println("## (1) Validator 를 직접 — password=\"secret1\" · passwordConfirm=\"secret2\"");
        check("A  return false 만", new JoinA("secret1", "secret2"));
        check("B  ① disable + ② addPropertyNode + ③", new JoinB("secret1", "secret2"));
        check("C  ① 없이 ② ③", new JoinC("secret1", "secret2"));
        System.out.println("## (2) HTTP — 같은 본문, error-response 4-1 과 같은 advice");
        try (ConfigurableApplicationContext ctx = WebApp.start()) {
            String body = "{\"password\":\"secret1\",\"passwordConfirm\":\"secret2\"}";
            WebApp.post("/join-a", body);
            WebApp.post("/join-b", body);
            WebApp.post("/join-c", body);
        }
    }

    // ---- 5절 ------------------------------------------------------------------------

    static void groups() throws Exception {
        System.out.println("## (1) 등록 요청 id=null · title=\"\" — 그룹이 Default 를 상속하지 않는다 (PostReq)");
        check("validate(p)                       — 그룹 없이 = Default", new PostReq(null, ""));
        check("validate(p, OnCreate.class)", new PostReq(null, ""), OnCreate.class);
        check("validate(p, OnCreate.class, Default.class)", new PostReq(null, ""), OnCreate.class, Default.class);
        System.out.println("## (2) 같은 요청 — 그룹이 Default 를 상속한다 (PostReqD)");
        check("validate(p, OnCreateD.class)", new PostReqD(null, ""), OnCreateD.class);
        System.out.println("## (3) 수정 요청 id=null · title=\"글\"");
        check("validate(p, OnUpdate.class)", new PostReq(null, "글"), OnUpdate.class);
        System.out.println("## (4) HTTP — @Validated(OnCreate.class) · @Validated(OnCreateD.class)");
        try (ConfigurableApplicationContext ctx = WebApp.start()) {
            WebApp.post("/posts", "{\"id\":null,\"title\":\"\"}");
            WebApp.post("/posts-d", "{\"id\":null,\"title\":\"\"}");
        }
    }

    static void compose() {
        System.out.println("## 합성 제약 — single: @Nickname (@ReportAsSingleViolation 있음) · each: 같은 묶음, 그 한 줄만 없음");
        for (String v : new String[] {"가", "", "kim lee", "김철수"}) {
            check("\"" + v + "\"", new Nickname.Form(v, v));
        }
        System.out.println("## (비교) 로캘을 KOREAN 으로 만든 Validator — \"가\"");
        HibernateValidatorConfiguration conf =
                Validation.byProvider(HibernateValidator.class).configure().defaultLocale(Locale.KOREAN);
        try (ValidatorFactory ko = conf.buildValidatorFactory()) {
            print("\"가\"", () -> ko.getValidator().validate(new Nickname.Form("가", "가")));
        }
    }

    // ---- 6절 ------------------------------------------------------------------------

    static void message() {
        System.out.println("## (1) 메시지 키 — email=\"kim\" · name=\"k\" · qty=11 · memo=null · phone=\"abc\"");
        check("MsgForm", new MsgForm("kim", "k", 11, null, "abc"));

        System.out.println("## (2) 사용자 입력을 메시지에 — 기본 설정 (Hibernate Validator 8)");
        names();
        System.out.println("## (3) 같은 것을 custom_violation_expression_language_feature_level=bean-methods 로");
        HibernateValidatorConfiguration conf = Validation.byProvider(HibernateValidator.class)
                .configure()
                .addProperty("hibernate.validator.custom_violation_expression_language_feature_level", "bean-methods");
        try (ValidatorFactory loose = conf.buildValidatorFactory()) {
            for (String in : INPUTS) {
                print("입력 " + in, () -> loose.getValidator().validate(new NameForm(in, in, in)));
            }
        }
        System.out.println("## (4) 기본 설정 + 검사기가 위반마다 enableExpressionLanguage() 를 부르면");
        for (String in : INPUTS) {
            check("입력 " + in, new Messages.ElForm(in, in));
        }
        System.out.println("## (5) Boot 컨텍스트의 Validator 빈(기본 설정)으로 (2)와 같은 것");
        try (ConfigurableApplicationContext ctx = boot(false, List.of())) {
            Validator springValidator = ctx.getBean(Validator.class);
            for (String in : INPUTS) {
                print("입력 " + in, () -> springValidator.validate(new NameForm(in, in, in)));
            }
        }
    }

    static final String[] INPUTS = {"admin", "admin${1+1}", "admin${'x'.toUpperCase()}", "admin{validation.phone}"};

    static void names() {
        for (String in : INPUTS) {
            check("입력 " + in, new NameForm(in, in, in));
        }
    }

    // ---- 7절 ------------------------------------------------------------------------

    static void inject() throws Exception {
        System.out.println("## (1) Spring 이 만든 Validator — Boot 컨텍스트의 jakarta.validation.Validator 빈");
        try (ConfigurableApplicationContext ctx = boot(false, List.of(), MemberRepo.class)) {
            Validator springValidator = ctx.getBean(Validator.class);
            System.out.println(
                    "  Validator 빈의 클래스: " + springValidator.getClass().getSimpleName());
            UniqueEmailValidator.INSTANCES.clear();
            print("JoinForm(\"kim@example.com\")", () -> springValidator.validate(new JoinForm("kim@example.com")));
            print("JoinForm(\"lee@example.com\")", () -> springValidator.validate(new JoinForm("lee@example.com")));
            print("JoinForm(\"park@example.com\")", () -> springValidator.validate(new JoinForm("park@example.com")));
            System.out.println("  UniqueEmailValidator 빈 개수: "
                    + ctx.getBeansOfType(UniqueEmailValidator.class).size() + " · 검사 세 번에 쓰인 인스턴스: "
                    + UniqueEmailValidator.INSTANCES.size() + "개");
            print(
                    "CtorJoinForm(\"kim@example.com\")  — 생성자 주입 검사기",
                    () -> springValidator.validate(new CtorJoinForm("kim@example.com")));
        }
        System.out.println();
        System.out.println("## (2) Validation.buildDefaultValidatorFactory() 로 직접 만든 Validator — 단위 테스트의 흔한 모양");
        check("JoinForm(\"lee@example.com\")      — 필드 주입 검사기", new JoinForm("lee@example.com"));
        check("CtorJoinForm(\"lee@example.com\")  — 생성자 주입 검사기", new CtorJoinForm("lee@example.com"));
        System.out.println("## (3) 검사기를 new 로 만들어 isValid 를 직접 — 가짜 저장소");
        CtorUniqueEmailValidator direct = new CtorUniqueEmailValidator(new MemberRepo());
        System.out.println("  isValid(\"kim@example.com\") → " + direct.isValid("kim@example.com", null)
                + " · isValid(\"lee@example.com\") → " + direct.isValid("lee@example.com", null));
        System.out.println("## (4) Spring 이 만든 Validator — 저장소(MemberRepo) 빈이 없는 컨텍스트");
        try (ConfigurableApplicationContext ctx = boot(false, List.of())) {
            Validator springValidator = ctx.getBean(Validator.class);
            print("JoinForm(\"lee@example.com\")", () -> springValidator.validate(new JoinForm("lee@example.com")));
        }
    }

    // ---- 8절 ------------------------------------------------------------------------

    public record ShareForm(
            @Phone String a,
            @Phone String b,
            @Phone String c,
            @Phone(allowHyphen = false) String d,
            @Phone(message = "다른 문구") String e) {}

    public record OtherForm(@Phone String x) {}

    static void share() throws Exception {
        String ok = "010-1234-5678";
        Counting.reset();
        System.out.println("## ShareForm — @Phone a · b · c (같은 속성) · d (allowHyphen=false) · e (message 만 다름)");
        try (ValidatorFactory first = Counting.factory()) {
            Validator v = first.getValidator();
            v.validate(new ShareForm(ok, ok, ok, "01012345678", ok));
            report("(1) 한 객체를 한 번 검사");
            ExecutorService pool = Executors.newFixedThreadPool(8);
            for (int i = 0; i < 1000; i++) {
                pool.submit(() -> v.validate(new ShareForm(ok, ok, ok, "01012345678", ok)));
            }
            pool.shutdown();
            pool.awaitTermination(30, TimeUnit.SECONDS);
            report("(2) 같은 Validator 로 1,000개를 스레드 8개에서 더 검사");
            v.validate(new OtherForm(ok));
            report("(3) 다른 DTO OtherForm(@Phone x) 를 검사");
        }
        try (ValidatorFactory second = Counting.factory()) {
            second.getValidator().validate(new ShareForm(ok, ok, ok, "01012345678", ok));
        }
        report("(4) ValidatorFactory 를 하나 더 만들어 ShareForm 을 검사");
    }

    static void report(String title) {
        System.out.println("  " + title);
        System.out.println("    PhoneValidator 인스턴스 " + Counting.INSTANCES.size() + "개 · initialize 호출 "
                + Counting.INITS.get() + "번");
    }

    // ---- 9절 ------------------------------------------------------------------------

    static void nested() throws Exception {
        System.out.println("## (1) Validator 를 직접 — 주소 city=\"\" · 둘째 품목 name=\"\" qty=0 · 둘째 전화 \"abc\"");
        List<Item> items = List.of(new Item("펜", 1), new Item("", 0));
        check(
                "OrderForm",
                new OrderForm(new Address(""), new Address(""), items, items, List.of("010-1234-5678", "abc")));
        System.out.println("## (2) HTTP — 같은 본문");
        try (ConfigurableApplicationContext ctx = WebApp.start()) {
            WebApp.post(
                    "/orders",
                    "{\"home\":{\"city\":\"\"},\"office\":{\"city\":\"\"},"
                            + "\"items\":[{\"name\":\"펜\",\"qty\":1},{\"name\":\"\",\"qty\":0}],"
                            + "\"checkedItems\":[{\"name\":\"펜\",\"qty\":1},{\"name\":\"\",\"qty\":0}],"
                            + "\"phones\":[\"010-1234-5678\",\"abc\"]}");
        }
    }

    static void list() throws Exception {
        System.out.println("## 본문이 목록일 때 — 둘째 품목 name=\"\" qty=0 / 품목 셋");
        try (ConfigurableApplicationContext ctx = WebApp.start()) {
            WebApp.post("/bulk", "[{\"name\":\"펜\",\"qty\":1},{\"name\":\"\",\"qty\":0}]");
            WebApp.post(
                    "/bulk-size", "[{\"name\":\"a\",\"qty\":1},{\"name\":\"b\",\"qty\":1},{\"name\":\"c\",\"qty\":1}]");
            WebApp.post("/wrap", "{\"items\":[{\"name\":\"펜\",\"qty\":1},{\"name\":\"\",\"qty\":0}]}");
        }
    }

    // ---- 10 · 11절 ---------------------------------------------------------------------

    static void javax() throws Exception {
        System.out.println("## javaxName · jakartaName 둘 다 \"\"");
        check("JavaxForm(\"\", \"\")", new JavaxForm("", ""));
        System.out.println("  javaxName 필드의 getAnnotations() → "
                + names(JavaxForm.class.getDeclaredField("javaxName").getAnnotations()));
    }

    static void path() throws Exception {
        Method join = JoinService.class.getMethod("join", JoinReq.class);
        System.out.println("## join(JoinReq req) 의 매개변수 이름 — 클래스 파일에 남았나");
        System.out.println("  getParameters()[0] = " + join.getParameters()[0].getName() + " · isNamePresent="
                + join.getParameters()[0].isNamePresent());
        System.out.println("## (1) Spring 의 메서드 검증 — @Validated 빈 JoinService.join(new JoinReq(\"abc\"))");
        try (ConfigurableApplicationContext ctx = boot(false, List.of(), JoinService.class)) {
            JoinService svc = ctx.getBean(JoinService.class);
            try {
                svc.join(new JoinReq("abc"));
                System.out.println("    → 통과");
            } catch (jakarta.validation.ConstraintViolationException e) {
                printViolations(e.getConstraintViolations());
            }
        }
        System.out.println("## (2) Hibernate Validator 를 직접 — getExecutableValidator().validateParameters(…)");
        print(
                "join(new JoinReq(\"abc\"))",
                () -> validator()
                        .forExecutables()
                        .validateParameters(new JoinService(), join, new Object[] {new JoinReq("abc")}));
    }

    static void service() throws Exception {
        Service.JoinReq blank = new Service.JoinReq("");
        System.out.println("## (1) Hibernate Validator 를 직접 — getExecutableValidator().validateParameters(…)");
        var ev = validator().forExecutables();
        print(
                "인터페이스에만 @Valid — OnlyIfaceImpl.join(\"\")",
                () -> ev.validateParameters(
                        new Service.OnlyIfaceImpl(),
                        Service.OnlyIfaceImpl.class.getMethod("join", Service.JoinReq.class),
                        new Object[] {blank}));
        print(
                "구현에만 @Valid — OnlyImpl.join(\"\")",
                () -> ev.validateParameters(
                        new Service.OnlyImpl(),
                        Service.OnlyImpl.class.getMethod("join", Service.JoinReq.class),
                        new Object[] {blank}));
        print(
                "둘 다 @NotNull — Both.find(null)",
                () -> ev.validateParameters(
                        new Service.Both(), Service.Both.class.getMethod("find", Long.class), new Object[] {null}));
        System.out.println("## (2) Spring 의 @Validated 빈 — 인터페이스로 주입받아 부른다");
        try (ConfigurableApplicationContext ctx =
                boot(false, List.of(), Service.MemberServiceImpl.class, Service.PlainServiceImpl.class)) {
            Service.MemberService ms = ctx.getBean(Service.MemberService.class);
            Service.PlainService ps = ctx.getBean(Service.PlainService.class);
            call("MemberService.join(\"\")        — 구현에만 @Valid", () -> ms.join(blank));
            call("PlainService.join(\"\")         — 인터페이스 · 구현 둘 다 @Valid", () -> ps.join(blank));
            call("PlainService.joinAll([\"\"])    — 안에서 this.join", () -> ps.joinAll(List.of(blank)));
        }
    }

    static void call(String label, java.util.concurrent.Callable<?> c) {
        System.out.println("  " + label);
        try {
            System.out.println("    → " + c.call());
        } catch (jakarta.validation.ConstraintViolationException e) {
            System.out.println("    → 예외 ConstraintViolationException");
            printViolations(e.getConstraintViolations());
        } catch (Throwable e) {
            printEx(e);
        }
    }

    static void jpa() throws Exception {
        List<String> props = List.of(
                "spring.datasource.url=jdbc:h2:mem:valid;DB_CLOSE_DELAY=-1",
                "spring.jpa.hibernate.ddl-auto=create-drop",
                "logging.level.org.hibernate.orm.deprecation=OFF");
        try (ConfigurableApplicationContext ctx = boot(false, props, MemberRepo.class)) {
            PhoneRepo phones = ctx.getBean(PhoneRepo.class);
            IdPhoneRepo idPhones = ctx.getBean(IdPhoneRepo.class);
            EmailRepo emails = ctx.getBean(EmailRepo.class);
            System.out.println("## (1) PhoneRepo.save(new PhoneEntity(\"abc\"))  — 엔티티 필드에 @Phone · id 는 SEQUENCE");
            attempt(() -> phones.save(new PhoneEntity("abc")));
            System.out.println("    저장된 행: " + phones.count());
            System.out.println("## (1-b) PhoneRepo.saveAndFlush(new PhoneEntity(\"abc\"))");
            attempt(() -> phones.saveAndFlush(new PhoneEntity("abc")));
            System.out.println("    저장된 행: " + phones.count());
            System.out.println("## (1-c) IdPhoneRepo.save(new IdPhoneEntity(\"abc\"))  — id 만 IDENTITY");
            attempt(() -> idPhones.save(new IdPhoneEntity("abc")));
            System.out.println("    저장된 행: " + idPhones.count());
            System.out.println("## (2) PhoneRepo.save(new PhoneEntity(\"010-1234-5678\"))");
            attempt(() -> phones.save(new PhoneEntity("010-1234-5678")));
            System.out.println("    저장된 행: " + phones.count());
            System.out.println(
                    "## (3) EmailRepo.save(new EmailEntity(\"lee@example.com\"))  — 엔티티 필드에 @UniqueEmail (7절)");
            attempt(() -> emails.save(new EmailEntity("lee@example.com")));
            System.out.println("    저장된 행: " + emails.count());
        }
    }

    static void model() throws Exception {
        System.out.println("## @Valid @ModelAttribute JoinReq — 쿼리 파라미터로 받는다");
        try (ConfigurableApplicationContext ctx = WebApp.start()) {
            WebApp.get("/model?phone=abc");
        }
        System.out.println("  MethodArgumentNotValidException 의 부모 클래스: "
                + org.springframework.web.bind.MethodArgumentNotValidException.class
                        .getSuperclass()
                        .getName());
    }

    // ---- 공통 ------------------------------------------------------------------------

    static ConfigurableApplicationContext boot(boolean web, List<String> props, Class<?>... sources) {
        Class<?>[] all = new Class<?>[sources.length + 1];
        all[0] = Base.class;
        System.arraycopy(sources, 0, all, 1, sources.length);
        List<String> p = new ArrayList<>(List.of(
                "logging.level.root=WARN",
                "logging.pattern.console=%-5level [%logger{0}] %msg%nopex%n",
                "spring.main.banner-mode=off",
                "server.address=127.0.0.1",
                "server.port=" + WebApp.PORT));
        boolean jpa = props.stream().anyMatch(s -> s.startsWith("spring.datasource"));
        if (!jpa) {
            p.add("spring.autoconfigure.exclude="
                    + "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                    + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration");
        }
        p.addAll(props);
        p.addAll(EXTRA);
        return new SpringApplicationBuilder(all)
                .web(web ? WebApplicationType.SERVLET : WebApplicationType.NONE)
                .logStartupInfo(false)
                .properties(p.toArray(String[]::new))
                .run();
    }

    static Validator validator() {
        if (factory == null) {
            factory = Validation.buildDefaultValidatorFactory();
        }
        return factory.getValidator();
    }

    static void check(String label, Object target, Class<?>... groups) {
        print(label, () -> validator().validate(target, groups));
    }

    interface ViolationCall {
        Set<? extends ConstraintViolation<?>> call() throws Exception;
    }

    static void print(String label, ViolationCall c) {
        System.out.println("  " + label);
        try {
            printViolations(c.call());
        } catch (Throwable e) {
            printEx(e);
        }
    }

    static void printViolations(Set<? extends ConstraintViolation<?>> vs) {
        System.out.println("    → 위반 " + vs.size() + "건");
        vs.stream()
                .map(v -> "      경로 " + quote(v.getPropertyPath().toString()) + " · @"
                        + v.getConstraintDescriptor()
                                .getAnnotation()
                                .annotationType()
                                .getSimpleName()
                        + " · " + v.getMessage())
                .sorted()
                .forEach(System.out::println);
    }

    static void attempt(ThrowingRunnable r) {
        try {
            r.run();
            System.out.println("    → 성공");
        } catch (Throwable e) {
            printEx(e);
        }
    }

    interface ThrowingRunnable {
        void run() throws Exception;
    }

    static void printEx(Throwable e) {
        System.out.println("    → 예외 " + e.getClass().getSimpleName() + ": " + firstLine(e.getMessage()));
        Throwable c = e.getCause();
        while (c != null && c != c.getCause()) {
            System.out.println("      원인 " + c.getClass().getSimpleName() + ": " + firstLine(c.getMessage()));
            c = c.getCause();
        }
    }

    static String firstLine(String s) {
        if (s == null) {
            return "null";
        }
        String line = s.lines().findFirst().orElse("");
        return line.replace("com.example.demo.notes.valid.", "");
    }

    static String quote(String s) {
        return "\"" + s + "\"";
    }

    static String names(Annotation[] anns) {
        return Arrays.stream(anns)
                .map(a -> "@" + a.annotationType().getName())
                .sorted(Comparator.naturalOrder())
                .collect(Collectors.joining(", ", "[", "]"));
    }

    /** Boot 를 띄우기 전(순수 Validator 실험)의 로그도 Boot 실험과 같은 모양 · WARN 이상으로 */
    static void quietLogs() {
        ch.qos.logback.classic.LoggerContext lc =
                (ch.qos.logback.classic.LoggerContext) LoggerFactory.getILoggerFactory();
        lc.reset();
        ch.qos.logback.classic.encoder.PatternLayoutEncoder enc =
                new ch.qos.logback.classic.encoder.PatternLayoutEncoder();
        enc.setContext(lc);
        enc.setPattern("%-5level [%logger{0}] %msg%nopex%n");
        enc.start();
        ch.qos.logback.core.ConsoleAppender<ch.qos.logback.classic.spi.ILoggingEvent> out =
                new ch.qos.logback.core.ConsoleAppender<>();
        out.setContext(lc);
        out.setEncoder(enc);
        out.start();
        ch.qos.logback.classic.Logger root = lc.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        root.addAppender(out);
        root.setLevel(Level.WARN);
    }
}
