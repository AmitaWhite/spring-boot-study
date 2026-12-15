package com.example.demo.practice.tx;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 가짜 메일 발송. (주어진 것 — 고치지 않는다)
 * 보내는 순간, 커넥션 풀과 상관없는 별도 연결로 그 상품의 재고를 읽어 함께 기록한다.
 * 커밋된 값만 보이므로 "메일이 나간 순간 주문이 DB 에 확정돼 있었나"를 테스트가 알 수 있다.
 */
@Component
public class MailSender {

    public record Sent(Long productId, String message, Integer stockSeen) {
    }

    private final String url;
    private final List<Sent> sent = new CopyOnWriteArrayList<>();

    public MailSender(@Value("${spring.datasource.url}") String url) {
        this.url = url;
    }

    public void send(Long productId, String message) {
        sent.add(new Sent(productId, message, committedStock(productId)));
    }

    private Integer committedStock(Long productId) {
        try (Connection c = DriverManager.getConnection(url, "sa", "");
             PreparedStatement ps = c.prepareStatement("select quantity from practice_stock where id = ?")) {
            ps.setLong(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : null;
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public List<Sent> sent() {
        return List.copyOf(sent);
    }

    public void reset() {
        sent.clear();
    }
}
