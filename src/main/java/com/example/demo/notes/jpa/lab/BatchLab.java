package com.example.demo.notes.jpa.lab;

import static com.example.demo.notes.jpa.lab.Out.line;
import static com.example.demo.notes.jpa.lab.Out.lpad;
import static com.example.demo.notes.jpa.lab.Out.pad;

import com.example.demo.notes.jpa.domain.IdentityItem;
import com.example.demo.notes.jpa.domain.IdentityItemRepository;
import com.example.demo.notes.jpa.domain.SequenceItem;
import com.example.demo.notes.jpa.domain.SequenceItemRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * batch — 1만 행 INSERT 를 네 가지(+1) 방법으로.
 *
 * 핵심: IDENTITY 는 persist 때 id 를 받아 와야 하므로 Hibernate 가 INSERT 를 모을 수 없다.
 * 배치 크기를 켜도 무시된다. JDBC 자체는 IDENTITY 테이블에도 배치를 할 수 있다(⑤ JdbcTemplate).
 *
 * 숫자 세 가지:
 *   INSERT  DB 가 실행할 INSERT 문장 수 (배치 안의 행도 하나씩)
 *   호출     JDBC 실행 호출 수 (executeBatch 한 번 = 1)
 *   기타     INSERT 가 아닌 SQL — 여기서는 시퀀스 호출(id 확보)
 *   서버I    MySQL 만: 서버가 실제로 처리한 INSERT 문 수 (SHOW GLOBAL STATUS 의 Com_insert 차이)
 *   서버Q    MySQL 만: 서버가 받은 문장 수 (Questions 차이) — 사실상 왕복 수
 */
@Component
@Profile("jpa")
public class BatchLab {

    private final LabSupport lab;
    private final IdentityItemRepository identities;
    private final SequenceItemRepository sequences;
    private final int rows;
    private final int runs;

    public BatchLab(
            LabSupport lab, IdentityItemRepository identities, SequenceItemRepository sequences, Environment env) {
        this.lab = lab;
        this.identities = identities;
        this.sequences = sequences;
        this.rows = env.getProperty("jpa.rows", Integer.class, 10_000);
        this.runs = env.getProperty("jpa.batch-runs", Integer.class, 3);
    }

    record Case(String label, IntConsumer insert) {}

    void run() {
        String url = lab.jdbc.getDataSource() == null ? "" : jdbcUrl();
        Out.title("batch — " + String.format("%,d", rows) + "행 INSERT (ms 는 중앙값 " + runs + "회)");
        if (lab.isMySql()) {
            line("rewriteBatchedStatements = " + url.contains("rewriteBatchedStatements=true"));
        }

        List<Case> cases = List.of(
                new Case("① IDENTITY saveAll", n -> lab.run(() -> identities.saveAll(identityItems(n)))),
                new Case(
                        "② IDENTITY saveAll + 배치 50",
                        n -> lab.run(() -> {
                            lab.session().setJdbcBatchSize(50); // 세션 단위로 켠다 — IDENTITY 라 소용없다
                            identities.saveAll(identityItems(n));
                        })),
                new Case("③ SEQUENCE saveAll", n -> lab.run(() -> sequences.saveAll(sequenceItems(n)))),
                new Case(
                        "④ SEQUENCE saveAll + 배치 50",
                        n -> lab.run(() -> {
                            lab.session().setJdbcBatchSize(50);
                            sequences.saveAll(sequenceItems(n));
                        })),
                new Case(
                        "⑤ JdbcTemplate.batchUpdate 50",
                        n -> lab.run(() -> {
                            List<Object[]> args = new ArrayList<>(n);
                            for (int i = 0; i < n; i++) {
                                args.add(new Object[] {"상품" + i, 1000 + i % 100});
                            }
                            lab.jdbc.batchUpdate(
                                    "insert into jpa_identity_items (name, price) values (?, ?)", args, 50, (ps, a) -> {
                                        ps.setString(1, (String) a[0]);
                                        ps.setInt(2, (Integer) a[1]);
                                    });
                        })));

        // 예열: 같은 양으로 한 번씩 (JIT · 커넥션 · 시퀀스 준비가 앞 방식에만 붙지 않게).
        // 1천 행으로만 예열했더니 ①이 같은 일을 하는 ②보다 40% 느리게 나왔다.
        for (Case c : cases) {
            truncate();
            c.insert().accept(rows);
        }

        String header = pad("방식", 30) + lpad("INSERT", 7) + lpad("호출", 7) + lpad("기타", 6) + lpad("ms", 7);
        line(lab.isMySql() ? header + lpad("서버I", 7) + lpad("서버Q", 7) : header);
        for (Case c : cases) {
            double[] ms = new double[runs];
            LabSupport.Result<Object> r = null;
            long[] server = new long[2];
            for (int i = 0; i < runs; i++) {
                truncate();
                long[] before = serverStatus();
                r = lab.measure(() -> {
                    c.insert().accept(rows);
                    return null;
                });
                long[] after = serverStatus();
                ms[i] = r.ms();
                // Questions 는 SHOW GLOBAL STATUS 자기 자신도 1 로 센다 → 1 을 뺀다
                server = new long[] {after[0] - before[0], after[1] - before[1] - 1};
            }
            java.util.Arrays.sort(ms);
            String row = pad(c.label(), 30)
                    + lpad(r.jdbc().inserts(), 7)
                    + lpad(callsForInserts(r), 7)
                    + lpad(r.jdbc().others(), 6)
                    + lpad(Out.ms(ms[runs / 2]), 7);
            line(lab.isMySql() ? row + lpad(server[0], 7) + lpad(server[1], 7) : row);
        }
        truncate();
        line("호출 = INSERT 를 보낸 JDBC 호출 수 (executeBatch 한 번 = 1)");
        line("기타 = 시퀀스 호출 등 INSERT 가 아닌 SQL");
        if (lab.isMySql()) {
            line("서버I = MySQL 이 처리한 INSERT 문 수 (Com_insert 증가분)");
            line("서버Q = MySQL 이 받은 문장 수 (Questions 증가분, 시퀀스 · commit 포함)");
        }
    }

    /** 기타 SQL 은 배치 없이 한 번씩 실행되므로, 전체 호출에서 빼면 INSERT 쪽 호출 수가 된다. */
    private static long callsForInserts(LabSupport.Result<?> r) {
        return r.jdbc().calls() - r.jdbc().others();
    }

    private List<IdentityItem> identityItems(int n) {
        List<IdentityItem> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            list.add(new IdentityItem("상품" + i, 1000 + i % 100));
        }
        return list;
    }

    private List<SequenceItem> sequenceItems(int n) {
        List<SequenceItem> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            list.add(new SequenceItem("상품" + i, 1000 + i % 100));
        }
        return list;
    }

    private void truncate() {
        lab.jdbc.update("delete from jpa_identity_items");
        lab.jdbc.update("delete from jpa_sequence_items");
    }

    /** MySQL 서버 전체 카운터 [Com_insert, Questions]. 이 컨테이너는 실험 전용이라 다른 손님이 없다. */
    private long[] serverStatus() {
        if (!lab.isMySql()) {
            return new long[2];
        }
        return lab.jdbc.query("show global status where Variable_name in ('Com_insert', 'Questions')", rs -> {
            long[] v = new long[2];
            while (rs.next()) {
                v[rs.getString(1).equals("Com_insert") ? 0 : 1] = rs.getLong(2);
            }
            return v;
        });
    }

    private String jdbcUrl() {
        try (var c = lab.jdbc.getDataSource().getConnection()) {
            return c.getMetaData().getURL();
        } catch (Exception e) {
            return "";
        }
    }
}
