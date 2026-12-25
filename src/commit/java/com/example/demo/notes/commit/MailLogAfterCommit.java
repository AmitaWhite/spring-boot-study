package com.example.demo.notes.commit;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 6절 (라) (마) — AFTER_COMMIT 리스너 안에서 DB에 쓰면 남나.
 *
 * (라) 그냥 JdbcTemplate 로 INSERT 한다.
 * (마) {@code @Transactional(REQUIRES_NEW)} 를 붙인 리스너에서 INSERT 한다.
 *      두 리스너를 한 빈에 두면 프록시 하나를 같이 쓰므로, (마)는 아래 Fresh 빈에 둔다.
 */
@Component
public class MailLogAfterCommit {

    private final JdbcTemplate jdbc;
    private final DataSource ds;

    public MailLogAfterCommit(JdbcTemplate jdbc, DataSource ds) {
        this.jdbc = jdbc;
        this.ds = ds;
    }

    @TransactionalEventListener(condition = "!#e.newTx()")
    public void on(MailLogged e) throws SQLException {
        jdbc.update("INSERT INTO mail_log (item) VALUES (?)", e.item());
        System.out.println("    리스너: mail_log INSERT (새 트랜잭션 없이) — 오류 없음");
        System.out.println("    리스너: 커넥션 autocommit = "
                + jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>) Connection::getAutoCommit));
        System.out.println("    리스너: 다른 커넥션에서 본 mail_log = " + countElsewhere() + "건");
    }

    /** 풀에서 다른 커넥션을 직접 꺼내 센다 (지금 트랜잭션과 무관한 눈). */
    int countElsewhere() throws SQLException {
        try (Connection c = ds.getConnection();
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM mail_log")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    @Component
    public static class Fresh {

        private final JdbcTemplate jdbc;

        public Fresh(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @TransactionalEventListener(condition = "#e.newTx()")
        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void on(MailLogged e) {
            jdbc.update("INSERT INTO mail_log (item) VALUES (?)", e.item());
            System.out.println("    리스너: mail_log INSERT (REQUIRES_NEW) — 오류 없음");
        }
    }
}
