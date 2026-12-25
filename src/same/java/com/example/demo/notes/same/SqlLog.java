package com.example.demo.notes.same;

import java.util.ArrayList;
import java.util.List;
import org.hibernate.resource.jdbc.spi.StatementInspector;

/**
 * Hibernate 가 보내는 SQL 을 센다. start() 와 stop() 사이의 SQL 만 센다.
 * 찍는 것은 SameLab.p() 가 한다 — 그 SQL 을 낸 결과 줄을 찍은 바로 아래에 들여 쓴다.
 * application 설정 hibernate.session_factory.statement_inspector 로 끼운다.
 */
public class SqlLog implements StatementInspector {
    private static volatile boolean on;
    private static final List<String> seen = new ArrayList<>();
    private static final List<String> pending = new ArrayList<>();

    @Override
    public String inspect(String sql) {
        if (on) {
            synchronized (seen) {
                seen.add(sql);
                pending.add(sql);
            }
        }
        return sql;
    }

    public static void start() {
        synchronized (seen) {
            seen.clear();
            pending.clear();
        }
        on = true;
    }

    public static int stop() {
        on = false;
        synchronized (seen) {
            return seen.size();
        }
    }

    /** 아직 안 찍은 SQL 을 꺼낸다. */
    static List<String> drain() {
        synchronized (seen) {
            List<String> r = new ArrayList<>(pending);
            pending.clear();
            return r;
        }
    }
}
