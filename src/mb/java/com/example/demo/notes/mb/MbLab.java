package com.example.demo.notes.mb;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

import com.example.demo.notes.mb.common.Box;
import com.example.demo.notes.mb.sc.CacheLab;
import com.example.demo.notes.mb.sc.InsertLab;
import com.example.demo.notes.mb.sc.LimitLab;
import com.example.demo.notes.mb.sc.NPlusOneLab;
import com.example.demo.notes.mb.sc.SqlLab;

/**
 * docs/notes/mybatis 의 실험 지휘자.
 *
 *   ./gradlew -q mbLab -Pscenario=sql
 *   ./gradlew -q mbLab -Pscenario=insert -Pargs='--mb.reps=3 --mb.rows=10000'
 *
 * 시나리오: sql · insert · limit · nplus1 · cache · down(컨테이너 지우기)
 */
public final class MbLab {

    private MbLab() {
    }

    public static void main(String[] args) {
        Map<String, String> opt = new HashMap<>();
        for (String a : args) {
            if (a.startsWith("--mb.") && a.contains("=")) {
                opt.put(a.substring(5, a.indexOf('=')), a.substring(a.indexOf('=') + 1));
            }
        }
        String scenario = opt.getOrDefault("scenario", "sql");
        int reps = Integer.parseInt(opt.getOrDefault("reps", "3"));
        if (scenario.equals("down")) {
            Box.down();
            return;
        }
        Box.up();
        System.out.println("# mbLab " + scenario + " · "
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        System.out.println("# MySQL " + Box.version() + " · MyBatis "
                + org.apache.ibatis.session.Configuration.class.getPackage().getImplementationVersion()
                + " · mybatis-spring "
                + org.mybatis.spring.SqlSessionTemplate.class.getPackage().getImplementationVersion()
                + " · Connector/J " + Box.driverVersion());
        System.out.println("# Spring Boot " + org.springframework.boot.SpringBootVersion.getVersion() + " · JDK "
                + Runtime.version().feature() + " · 반복 " + reps + "회");
        // --mb.trace=true: 실험 내내 general log 를 켜 두고, 끝에 서버가 받은 문장을 다 찍는다(적은 행으로만)
        boolean trace = opt.getOrDefault("trace", "false").equals("true");
        if (trace) {
            Box.logOn();
        }
        switch (scenario) {
            case "sql" -> SqlLab.run(reps);
            case "insert" -> InsertLab.run(reps, Integer.parseInt(opt.getOrDefault("rows", "10000")), opt.get("only"));
            case "limit" -> LimitLab.run();
            case "nplus1" -> NPlusOneLab.run(reps);
            case "cache" -> CacheLab.run(reps);
            default -> System.out.println("모르는 시나리오: " + scenario + " (sql · insert · limit · nplus1 · cache · down)");
        }
        if (trace) {
            Box.logOff();
            System.out.println();
            System.out.println("## 서버가 받은 문장 (general log, SHOW · TRUNCATE · COUNT 는 뺌)");
            Box.traceDump();
        }
    }
}
