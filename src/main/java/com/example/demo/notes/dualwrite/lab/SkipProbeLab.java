package com.example.demo.notes.dualwrite.lab;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * SKIP LOCKED 가 "앞쪽 행이 잠겨 있을 때" 무엇을 돌려주는지 DB 마다 확인한다 (concept 4-5절).
 *
 * 세션 A 가 앞쪽 10행을 FOR UPDATE SKIP LOCKED 로 집어 쥐고 있는 동안,
 * 세션 B 가 같은 SELECT 를 한다. 기대는 11~20행이다.
 * (status, id) 인덱스가 있을 때와 없을 때를 비교한다. 표는 skip_probe 로 따로 만들고 끝나면 지운다.
 */
@Component
@Profile("dualwrite")
public class SkipProbeLab {

    private static final String PICK =
            "SELECT id FROM skip_probe WHERE status = 'NEW'" + " ORDER BY id LIMIT %d FOR UPDATE SKIP LOCKED";

    private final DataSource dataSource;

    public SkipProbeLab(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public void run() throws SQLException {
        System.out.println();
        System.out.println("== skipprobe — 앞쪽 행이 잠겨 있을 때 SKIP LOCKED 가 돌려주는 것");
        System.out.println("   행 100개(모두 NEW). A 가 앞쪽 10행을 집어 쥔 채로 B 가 같은 SELECT 를 한다");
        System.out.println("   기대: B 는 11~20. 마지막 줄은 A 가 5행만 쥘 때 (기대: B 는 6~15)");
        System.out.println("  " + Text.pad("(status, id) 인덱스", 22) + Text.pad("A 가 집은 행", 16) + "B 가 집은 행");
        probe(false, 10);
        probe(true, 10);
        probe(true, 5);
    }

    private void probe(boolean index, int aLimit) throws SQLException {
        try (Connection setup = dataSource.getConnection();
                Statement s = setup.createStatement()) {
            s.execute("DROP TABLE IF EXISTS skip_probe");
            s.execute("CREATE TABLE skip_probe (id BIGINT PRIMARY KEY, status VARCHAR(10) NOT NULL)");
            if (index) {
                s.execute("CREATE INDEX skip_probe_status_id ON skip_probe (status, id)");
            }
            for (int i = 1; i <= 100; i++) {
                s.addBatch("INSERT INTO skip_probe (id, status) VALUES (" + i + ", 'NEW')");
            }
            s.executeBatch();
        }
        try (Connection a = dataSource.getConnection();
                Connection b = dataSource.getConnection()) {
            a.setAutoCommit(false);
            b.setAutoCommit(false);
            List<Long> gotA = pick(a, aLimit);
            List<Long> gotB = pick(b, 10);
            b.rollback();
            a.rollback();
            System.out.println("  " + Text.pad(index ? "있음" : "없음", 22) + Text.pad(range(gotA), 16) + range(gotB));
        } finally {
            try (Connection c = dataSource.getConnection();
                    Statement s = c.createStatement()) {
                s.execute("DROP TABLE IF EXISTS skip_probe");
            }
        }
    }

    private static List<Long> pick(Connection c, int limit) throws SQLException {
        List<Long> ids = new ArrayList<>();
        try (Statement s = c.createStatement();
                ResultSet r = s.executeQuery(PICK.formatted(limit))) {
            while (r.next()) {
                ids.add(r.getLong(1));
            }
        }
        return ids;
    }

    private static String range(List<Long> ids) {
        if (ids.isEmpty()) {
            return "(빈 결과)";
        }
        return ids.get(0) + "~" + ids.get(ids.size() - 1) + " (" + ids.size() + "행)";
    }
}
