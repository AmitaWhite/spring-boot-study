package com.example.demo.notes.fail;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 테이블 비우기 · 실패 씨앗 심기 · 행 수 세기 */
@Component
public class Db {

    public static final List<String> TABLES =
            List.of("orders", "order_item", "delivery", "point_log", "coupon");

    private final JdbcTemplate jdbc;

    public Db(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public JdbcTemplate jdbc() {
        return jdbc;
    }

    /** 다 비우고 쓸 수 있는 쿠폰 WELCOME 하나만 넣는다 */
    public void reset() {
        for (String t : TABLES) {
            jdbc.update("DELETE FROM " + t);
        }
        jdbc.update("INSERT INTO coupon (code, used) VALUES ('WELCOME', 0)");
    }

    public void seed(String sql) {
        jdbc.update(sql);
    }

    public Map<String, Integer> counts() {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (String t : TABLES) {
            String where = t.equals("coupon") ? " WHERE used = 1" : "";
            m.put(t, jdbc.queryForObject("SELECT COUNT(*) FROM " + t + where, Integer.class));
        }
        return m;
    }

    /** 호출 전후 차이. coupon 은 "쓴 것으로 바뀐 쿠폰 수" */
    public static String diff(Map<String, Integer> before, Map<String, Integer> after) {
        StringBuilder sb = new StringBuilder();
        for (String t : TABLES) {
            int d = after.get(t) - before.get(t);
            sb.append(String.format("%d ", d));
        }
        return sb.toString().trim();
    }
}
