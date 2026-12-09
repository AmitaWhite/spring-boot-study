package com.example.demo.notes.jpa.lab;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.read.ListAppender;

/**
 * 블록이 도는 동안 WARN 이상 로그를 콘솔 대신 메모리에 모은다.
 * 콘솔 로그 한 줄은 80칸을 훌쩍 넘으므로, 잡아 두었다가 로거 이름과 메시지만 줄 바꿈해서 찍으려는 것.
 */
final class WarningCapture implements AutoCloseable {

    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private final ListAppender<ILoggingEvent> list = new ListAppender<>();
    private final List<Appender<ILoggingEvent>> detached = new ArrayList<>();

    WarningCapture() {
        list.start();
        root.iteratorForAppenders().forEachRemaining(detached::add);
        detached.forEach(root::detachAppender);
        root.addAppender(list);
    }

    List<ILoggingEvent> events() {
        return List.copyOf(list.list);
    }

    @Override
    public void close() {
        root.detachAppender(list);
        detached.forEach(root::addAppender);
        list.stop();
    }
}
