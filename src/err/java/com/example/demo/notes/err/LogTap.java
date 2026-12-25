package com.example.demo.notes.err;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.LoggerFactory;

/** WARN 이상 로그를 모은다. 앱을 띄운 뒤(로깅 설정이 끝난 뒤) install 한다. */
final class LogTap {

    private static ListAppender<ILoggingEvent> tap;

    static void install() {
        LoggerContext lc = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger root = lc.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        tap = new ListAppender<>();
        tap.setContext(lc);
        tap.start();
        root.addAppender(tap);
    }

    static synchronized List<ILoggingEvent> drain() {
        List<ILoggingEvent> out = new ArrayList<>(tap.list);
        tap.list.clear();
        return out;
    }

    /** 한 줄 요약: 레벨 · 로거 이름 끝 · 메시지 첫 줄 · 스택이 붙었는지 */
    static String line(ILoggingEvent e) {
        String name = e.getLoggerName();
        String shortName = name.substring(name.lastIndexOf('.') + 1);
        String msg = e.getFormattedMessage().lines().findFirst().orElse("");
        if (msg.length() > 240) msg = msg.substring(0, 240) + "…";
        IThrowableProxy t = e.getThrowableProxy();
        String stack = "";
        if (t != null) {
            StringBuilder chain = new StringBuilder(simple(t.getClassName()));
            for (IThrowableProxy c = t.getCause(); c != null; c = c.getCause())
                chain.append(" ← ").append(simple(c.getClassName()));
            stack = " [스택: " + chain + "]";
        }
        return (e.getLevel() == Level.ERROR ? "ERROR " : e.getLevel() + "  ") + shortName + " | " + msg + stack;
    }

    static String simple(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }

    private LogTap() {}
}
