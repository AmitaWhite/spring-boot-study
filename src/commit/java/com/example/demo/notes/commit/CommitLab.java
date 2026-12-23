package com.example.demo.notes.commit;

import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * docs/notes/commit 의 실험 지휘자.
 *
 *   cd docs/notes/commit && docker compose up -d --wait
 *   ./gradlew -q commitLab -Pscenario=loop
 *
 * 시나리오
 *   loop     같은 1,000행을 커밋 1,000번 · 1번 · 10번 · 1번+배치로 넣기 (3절)
 *   big      한 트랜잭션에 1천 · 1만 · 10만 · 100만 행 — INSERT 시간과 COMMIT 시간 (4절)
 *   threads  스레드 1 · 4 · 16 개가 동시에 커밋 (5절)
 *   order    @Transactional 안에서 보낸 메일 vs 커밋 뒤에 보낸 메일 (6절)
 * 설정: --cm.rows=1000 (loop 의 행 수)
 */
public final class CommitLab {

    private CommitLab() {
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> opt = new HashMap<>();
        for (String a : args) {
            if (a.startsWith("--cm.") && a.contains("=")) {
                opt.put(a.substring(5, a.indexOf('=')), a.substring(a.indexOf('=') + 1));
            }
        }
        String scenario = opt.getOrDefault("scenario", "loop");

        Map<String, Object> p = new HashMap<>();
        p.put("spring.main.web-application-type", "none");
        p.put("spring.main.banner-mode", "off");
        p.put("spring.main.log-startup-info", "false");
        p.put("spring.sql.init.mode", "always");
        p.put("spring.sql.init.schema-locations", "classpath:commit-schema.sql");
        p.put("logging.level.root", "WARN");
        // 예외는 첫 줄과 맨 위 한 칸만 찍는다 (6-1절 (바))
        p.put("logging.pattern.console", "      [log] %logger{0}: %msg%n%ex{short}");
        // rewriteBatchedStatements: JDBC 배치를 INSERT ... VALUES (...),(...) 한 문장으로 묶는다 (3절 ④)
        // 포트는 --cm.port 로 바꾼다 (4절 대조 실험: binlog 끈 MySQL 3312)
        p.put("spring.datasource.url",
                "jdbc:mysql://127.0.0.1:${cm.port:3311}/commit?rewriteBatchedStatements=true");
        p.put("spring.datasource.username", "root");
        p.put("spring.datasource.password", "commit");
        p.put("spring.datasource.hikari.maximum-pool-size", "20");

        SpringApplication app = new SpringApplication(CommitApp.class);
        app.setDefaultProperties(p);
        try (ConfigurableApplicationContext ctx = app.run(args)) {
            Lab lab = new Lab(ctx);
            System.out.println("# commitLab " + scenario + " · " + lab.serverSettings());
            switch (scenario) {
                case "loop" -> LoopLab.run(lab, Integer.parseInt(opt.getOrDefault("rows", "1000")));
                case "big" -> BigTxLab.run(lab);
                case "threads" -> ThreadsLab.run(lab);
                case "order" -> OrderLab.run(lab, ctx);
                default -> System.out.println("모르는 시나리오: " + scenario
                        + " (loop · big · threads · order)");
            }
        }
    }
}
