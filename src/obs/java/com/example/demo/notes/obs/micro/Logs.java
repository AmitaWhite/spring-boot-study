package com.example.demo.notes.obs.micro;

import ch.qos.logback.classic.AsyncAppender;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.encoder.PatternLayoutEncoder;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.ConsoleAppender;
import ch.qos.logback.core.CoreConstants;
import ch.qos.logback.core.FileAppender;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.LoggerFactory;

/** Spring 없이 logback 을 코드로 설정한다. 패턴은 Spring Boot 3.5 의 기본 파일 패턴과 같게 둔다. */
final class Logs {

    private Logs() {
    }

    /**
     * Boot 3.5 DefaultLogbackConfiguration 의 FILE_LOG_PATTERN 을 그대로 푼 것.
     * spring.application.name 이 없을 때 모양(이름 칸이 비어 있음). PID 는 실제 값.
     * LOG_CORRELATION_PATTERN 은 트레이싱이 없으니 빈 문자열.
     */
    static String bootFilePattern() {
        return "%d{yyyy-MM-dd'T'HH:mm:ss.SSSXXX} %5p " + ProcessHandle.current().pid()
                + " --- [%t] %-40.40logger{39} : %m%n%wEx";
    }

    static LoggerContext reset() {
        LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();
        ctx.reset();
        // Boot 가 등록하는 %wEx 변환기 (예외를 한 줄 띄우고 찍는다)
        @SuppressWarnings("unchecked")
        Map<String, String> rules = (Map<String, String>) ctx.getObject(CoreConstants.PATTERN_RULE_REGISTRY);
        if (rules == null) {
            rules = new HashMap<>();
            ctx.putObject(CoreConstants.PATTERN_RULE_REGISTRY, rules);
        }
        rules.put("wEx", "org.springframework.boot.logging.logback.ExtendedWhitespaceThrowableProxyConverter");
        return ctx;
    }

    static PatternLayoutEncoder encoder(LoggerContext ctx, String pattern) {
        PatternLayoutEncoder e = new PatternLayoutEncoder();
        e.setContext(ctx);
        e.setPattern(pattern);
        e.start();
        return e;
    }

    static FileAppender<ILoggingEvent> file(LoggerContext ctx, String path, String pattern, boolean immediateFlush) {
        FileAppender<ILoggingEvent> a = new FileAppender<>();
        a.setContext(ctx);
        a.setName("FILE");
        a.setFile(path);
        a.setAppend(false);
        a.setImmediateFlush(immediateFlush);
        a.setEncoder(encoder(ctx, pattern));
        a.start();
        return a;
    }

    static ConsoleAppender<ILoggingEvent> console(LoggerContext ctx, String pattern) {
        ConsoleAppender<ILoggingEvent> a = new ConsoleAppender<>();
        a.setContext(ctx);
        a.setName("CONSOLE");
        a.setEncoder(encoder(ctx, pattern));
        a.start();
        return a;
    }

    /**
     * @param discardingThreshold -1 이면 logback 기본값(큐 크기의 1/5)을 그대로 둔다
     */
    static AsyncAppender async(LoggerContext ctx, Appender<ILoggingEvent> inner, int queue, int discardingThreshold,
            boolean neverBlock) {
        AsyncAppender a = new AsyncAppender();
        a.setContext(ctx);
        a.setName("ASYNC");
        a.setQueueSize(queue);
        if (discardingThreshold >= 0) {
            a.setDiscardingThreshold(discardingThreshold);
        }
        a.setNeverBlock(neverBlock);
        a.addAppender(inner);
        a.start();
        return a;
    }

    static void root(LoggerContext ctx, Appender<ILoggingEvent> a, Level level) {
        ch.qos.logback.classic.Logger root = ctx.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        root.setLevel(level);
        root.addAppender(a);
    }
}
