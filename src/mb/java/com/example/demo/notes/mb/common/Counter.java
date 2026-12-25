package com.example.demo.notes.mb.common;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

/**
 * 서버가 받은 문장 수를 센다. 전역 상태 변수의 전후 차이다.
 *
 * - Com_select · Com_insert : 서버가 실행한 SELECT · INSERT 문 수. SHOW 는 여기에 안 잡힌다.
 * - Questions : 클라이언트가 보낸 문장 수 전부(SET · COMMIT · SHOW 포함).
 *   이 카운터 자신의 SHOW 도 잡히므로, 아무 일 없이 두 번 잰 차이(base)를 빼서 보여 준다.
 * 실험하는 동안 이 서버에 다른 클라이언트는 없다.
 */
public final class Counter implements AutoCloseable {

    private final Connection c;
    private final long base;
    private Map<String, Long> before;

    public Counter() {
        try {
            c = Box.connect();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        Map<String, Long> a = read();
        Map<String, Long> b = read();
        base = b.get("Questions") - a.get("Questions");
    }

    public void start() {
        before = read();
    }

    /** start() 뒤의 차이: [Com_select, Com_insert, Questions(보정)] */
    public long[] stop() {
        Map<String, Long> after = read();
        return new long[] {
            after.get("Com_select") - before.get("Com_select"),
            after.get("Com_insert") - before.get("Com_insert"),
            after.get("Questions") - before.get("Questions") - base
        };
    }

    private Map<String, Long> read() {
        Map<String, Long> m = new HashMap<>();
        try (ResultSet rs = c.createStatement()
                .executeQuery("SHOW GLOBAL STATUS WHERE Variable_name IN ('Com_select', 'Com_insert', 'Questions')")) {
            while (rs.next()) {
                m.put(rs.getString(1), rs.getLong(2));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return m;
    }

    @Override
    public void close() {
        try {
            c.close();
        } catch (SQLException ignored) {
            // 닫기 실패는 무시
        }
    }
}
