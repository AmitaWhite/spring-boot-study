package com.example.demo.notes.dt.sc;

import com.example.demo.notes.dt.common.Reps;
import com.example.demo.notes.dt.common.Text;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;

/**
 * 7절: JSON(Jackson). Spring Boot 가 자동 설정으로 만드는 ObjectMapper 를 그대로 꺼내 쓴다.
 *
 * Boot 앱을 띄우되 JacksonAutoConfiguration 하나만 들인다(웹 서버 · DB 없음).
 * spring.jackson.* 속성만 바꿔 가며 같은 순간 X 의 다섯 타입을 직렬화 · 역직렬화한다.
 * JVM 기본 시간대는 Asia/Seoul 로 못 박는다.
 */
public final class JsonLab {

    static final Instant X = Instant.parse("2026-12-24T01:00:00Z");
    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration(JacksonAutoConfiguration.class)
    static class JsonApp {}

    private JsonLab() {}

    static ObjectMapper boot(String... props) {
        List<String> all = new ArrayList<>(List.of("spring.main.banner-mode=off", "logging.level.root=WARN"));
        all.addAll(List.of(props));
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(JsonApp.class)
                .web(WebApplicationType.NONE)
                .properties(all.toArray(String[]::new))
                .run()) {
            return ctx.getBean(ObjectMapper.class);
        }
    }

    static Map<String, Object> values() {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("LocalDateTime", LocalDateTime.ofInstant(X, SEOUL));
        v.put("Instant", X);
        v.put("OffsetDateTime", X.atOffset(ZoneOffset.ofHours(9)));
        v.put("ZonedDateTime", X.atZone(SEOUL));
        v.put("java.util.Date", Date.from(X));
        return v;
    }

    public static void run(int reps) {
        TimeZone.setDefault(TimeZone.getTimeZone(SEOUL));
        Map<String, ObjectMapper> mappers = new LinkedHashMap<>();
        mappers.put("(a) Boot 기본값", boot());
        mappers.put("(b) spring.jackson.time-zone=Asia/Seoul", boot("spring.jackson.time-zone=Asia/Seoul"));
        mappers.put(
                "(c) spring.jackson.serialization.write-dates-as-timestamps=true",
                boot("spring.jackson.serialization.write-dates-as-timestamps=true"));
        mappers.put("(d) new ObjectMapper() — Boot 밖에서 직접 만든 것", new ObjectMapper());
        ObjectMapper noAdjust = boot("spring.jackson.deserialization.adjust-dates-to-context-time-zone=false");
        System.out.println("# Jackson " + com.fasterxml.jackson.databind.cfg.PackageVersion.VERSION
                + " · Spring Boot " + org.springframework.boot.SpringBootVersion.getVersion()
                + " · JVM 기본 시간대 " + TimeZone.getDefault().getID());
        System.out.println("# 같은 순간 X = " + X + " (서울 10:00)");
        System.out.println("# LocalDateTime 은 서울 벽시계 10:00");
        Reps.run(reps, out -> {
            out.add("");
            out.add("## (0) 매퍼마다 설정 값");
            out.add("   WRITE_DATES_AS_TIMESTAMPS · ADJUST_DATES_TO_CONTEXT_TIME_ZONE · 시간대");
            for (var m : mappers.entrySet()) {
                ObjectMapper om = m.getValue();
                out.add("   " + m.getKey().substring(0, 3) + " "
                        + om.isEnabled(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                        + " · "
                        + om.isEnabled(
                                com.fasterxml.jackson.databind.DeserializationFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE)
                        + " · " + om.getSerializationConfig().getTimeZone().getID());
            }
            out.add("");
            out.add("## (1) 직렬화 — writeValueAsString(값)");
            for (var m : mappers.entrySet()) {
                out.add(m.getKey());
                for (var v : values().entrySet()) {
                    out.add("   " + Text.l(v.getKey(), 16) + write(m.getValue(), v.getValue()));
                }
            }
            try {
                new ObjectMapper().writeValueAsString(LocalDateTime.ofInstant(X, SEOUL));
            } catch (Exception e) {
                out.add("   (d) 예외 메시지 전문:");
                out.add("      " + Text.wrap(e.getMessage().split("\n")[0], 70, "      "));
            }

            ObjectMapper a = mappers.get("(a) Boot 기본값");
            ObjectMapper b = mappers.get("(b) spring.jackson.time-zone=Asia/Seoul");
            out.add("");
            out.add("## (2) 역직렬화 — 오프셋 없는 \"2026-12-24T10:00:00\" 을 받으면");
            out.add("   " + Text.l("읽는 타입", 15) + Text.l("(a) Boot 기본값", 28) + "(b) time-zone=Asia/Seoul");
            for (Class<?> k : List.of(
                    LocalDateTime.class, Instant.class, OffsetDateTime.class, ZonedDateTime.class, Date.class)) {
                out.add("   " + Text.l(k.getSimpleName(), 15) + Text.l(read(a, "\"2026-12-24T10:00:00\"", k), 28)
                        + read(b, "\"2026-12-24T10:00:00\"", k));
            }
            out.add("");
            out.add("## (3) 역직렬화 — 오프셋 있는 \"2026-12-24T10:00:00+09:00\" 을 받으면");
            out.add("   " + Text.l("읽는 타입", 15) + Text.l("(a) Boot 기본값", 28) + "(b) time-zone=Asia/Seoul");
            for (Class<?> k : List.of(
                    LocalDateTime.class, Instant.class, OffsetDateTime.class, ZonedDateTime.class, Date.class)) {
                out.add("   " + Text.l(k.getSimpleName(), 15)
                        + Text.l(read(a, "\"2026-12-24T10:00:00+09:00\"", k), 28)
                        + read(b, "\"2026-12-24T10:00:00+09:00\"", k));
            }
            out.add("   (a) 에서 spring.jackson.deserialization.adjust-dates-to-context-time-zone");
            out.add("       =false 만 바꾸면: OffsetDateTime "
                    + read(noAdjust, "\"2026-12-24T10:00:00+09:00\"", OffsetDateTime.class));

            out.add("");
            out.add("## (4) 서울 서버가 보낸 문자열을 다른 시간대의 클라이언트가 자기 시간대로 읽으면");
            out.add("   (클라이언트 = JVM 기본 시간대만 바꾼 자바.");
            out.add("    오프셋 없는 문자열: LocalDateTime.parse 뒤 atZone(기본 시간대)");
            out.add("    오프셋 있는 문자열: OffsetDateTime.parse)");
            out.add("   " + Text.l("클라이언트 시간대", 22) + Text.l("오프셋 없음: 순간 - X", 24) + "오프셋 +09:00: 순간 - X");
            for (String z : List.of("Asia/Seoul", "UTC", "America/Los_Angeles")) {
                TimeZone.setDefault(TimeZone.getTimeZone(z));
                Instant noOffset = LocalDateTime.parse("2026-12-24T10:00:00")
                        .atZone(ZoneId.systemDefault())
                        .toInstant();
                Instant withOffset =
                        OffsetDateTime.parse("2026-12-24T10:00:00+09:00").toInstant();
                out.add("   " + Text.l(z, 22)
                        + Text.l(DriverLab.hours(noOffset.getEpochSecond() - X.getEpochSecond()), 24)
                        + DriverLab.hours(withOffset.getEpochSecond() - X.getEpochSecond()));
            }
            TimeZone.setDefault(TimeZone.getTimeZone(SEOUL));
        });
    }

    static String write(ObjectMapper m, Object v) {
        try {
            return m.writeValueAsString(v);
        } catch (Exception e) {
            String msg = Text.root(e);
            if (msg.contains("not supported by default")) {
                // 메시지 전문: Java 8 date/time type `…` not supported by default: add Module
                // "com.fasterxml.jackson.datatype:jackson-datatype-jsr310" to enable handling
                return "예외 " + e.getClass().getSimpleName() + ": not supported by default";
            }
            return "예외 " + Text.wrap(msg, 56, "                       ");
        }
    }

    static String read(ObjectMapper m, String json, Class<?> k) {
        try {
            Object o = m.readValue(json, k);
            return o instanceof Date d ? String.valueOf(d.toInstant()) : String.valueOf(o);
        } catch (Exception e) {
            return "예외 " + e.getClass().getSimpleName();
        }
    }
}
