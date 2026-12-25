package com.example.demo.notes.fail;

import com.example.demo.notes.fail.sc.CatchLab;
import com.example.demo.notes.fail.sc.JoinLab;
import com.example.demo.notes.fail.sc.LoopLab;
import com.example.demo.notes.fail.sc.SignalsLab;
import com.example.demo.notes.fail.sc.TraceLab;
import com.example.demo.notes.fail.sc.WhereLab;
import com.example.demo.notes.fail.sc.ZeroLab;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * docs/notes/failure-signals 의 실험 지휘자.
 *
 *   ./gradlew -q failLab -Pscenario=signals
 *   ./gradlew -q failLab -Pscenario=loop -Pargs='--fl.db=mysql'
 *
 * 시나리오: signals · fix · join · catch · loop · trace · zero · where
 * DB: h2(기본, 인메모리) · mysql(127.0.0.1:3309) · postgres(127.0.0.1:5434)
 *     — mysql · postgres 는 노트 폴더의 docker-compose.yml. postgres 에서는 zero 를 돌리지 않는다(DUAL)
 */
public final class FailLab {

    private FailLab() {}

    public static void main(String[] args) {
        Map<String, String> opt = new HashMap<>();
        for (String a : args) {
            if (a.startsWith("--fl.") && a.contains("=")) {
                opt.put(a.substring(5, a.indexOf('=')), a.substring(a.indexOf('=') + 1));
            }
        }
        String scenario = opt.getOrDefault("scenario", "signals");
        String db = opt.getOrDefault("db", "h2");

        Map<String, Object> p = new HashMap<>();
        p.put("spring.main.web-application-type", "none");
        p.put("spring.main.banner-mode", "off");
        p.put("spring.main.log-startup-info", "false");
        p.put("spring.sql.init.mode", "always");
        p.put("spring.sql.init.schema-locations", "classpath:fail-schema.sql");
        p.put("logging.level.root", "WARN");
        p.put("logging.pattern.console", "      [log] %logger{0}: %msg%n");
        if (db.equals("mysql")) {
            p.put("spring.datasource.url", "jdbc:mysql://127.0.0.1:3309/fail");
            p.put("spring.datasource.username", "root");
            p.put("spring.datasource.password", "fail");
        } else if (db.equals("postgres")) {
            // --fl.pg=autosave=always 처럼 주면 접속 문자열 뒤에 붙인다(드라이버 설정 실험)
            String extra = opt.containsKey("pg") ? "?" + opt.get("pg") : "";
            p.put("spring.datasource.url", "jdbc:postgresql://127.0.0.1:5434/fail" + extra);
            System.out.println("# 접속 설정: " + (extra.isEmpty() ? "(기본)" : extra.substring(1)));
            p.put("spring.datasource.username", "postgres");
            p.put("spring.datasource.password", "fail");
        } else {
            p.put("spring.datasource.url", "jdbc:h2:mem:fail;DB_CLOSE_DELAY=-1");
            p.put("spring.datasource.username", "sa");
            p.put("spring.datasource.password", "");
        }

        SpringApplication app = new SpringApplication(FailApp.class);
        app.setDefaultProperties(p);
        try (ConfigurableApplicationContext ctx = app.run()) {
            System.out.println("# failLab " + scenario + " · DB=" + db);
            switch (scenario) {
                case "signals" -> SignalsLab.signals(ctx);
                case "fix" -> SignalsLab.fix(ctx);
                case "join" -> JoinLab.run(ctx);
                case "catch" -> CatchLab.run(ctx);
                case "loop" -> LoopLab.run(ctx);
                case "trace" -> TraceLab.run(ctx);
                case "zero" -> ZeroLab.run(ctx, db);
                case "where" -> WhereLab.run(ctx);
                default ->
                    System.out.println(
                            "모르는 시나리오: " + scenario + " (signals · fix · join · catch · loop · trace · zero · where)");
            }
        }
    }
}
