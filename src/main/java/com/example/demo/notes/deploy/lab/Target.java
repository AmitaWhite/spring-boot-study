package com.example.demo.notes.deploy.lab;

import com.example.demo.notes.deploy.common.Proc;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** 셧다운 실험 대상 앱(DeployTargetApp)을 띄우고, 내려간 뒤 DB 를 연다. */
public final class Target {

    static final Path ROOT = Path.of("build", "deploy-lab").toAbsolutePath();

    /** 모든 실행에 덧붙일 스프링 설정 (--dl.server=a,b — 확인 실험용). */
    public static final List<String> EXTRA = new ArrayList<>();

    final Proc proc;
    final int port;
    final Path db;

    private Target(Proc proc, int port, Path db) {
        this.proc = proc;
        this.port = port;
        this.db = db;
    }

    /** 새 DB 폴더로 띄우고 "ready" 까지 기다린다. extra = 스프링 설정 인자. */
    static Target start(String name, List<String> extra) {
        int port = Proc.freePort();
        Path db = ROOT.resolve("db-" + name);
        wipe(db);
        List<String> cmd = new ArrayList<>(List.of(
                Proc.java(),
                "-cp",
                System.getProperty("java.class.path"),
                "com.example.demo.notes.deploy.target.DeployTargetApp",
                "--spring.config.name=deploy-lab",
                "--server.port=" + port,
                "--deploy.db=" + db));
        cmd.addAll(extra);
        cmd.addAll(EXTRA);
        Proc p = Proc.start(cmd, ROOT.resolve("logs").resolve(name + ".log"));
        if (!p.waitLog(" app-ready", 60_000)) {
            p.kill();
            throw new IllegalStateException("대상 앱이 안 떴다: " + p.log + "\n" + p.text());
        }
        return new Target(p, port, db);
    }

    /** 앱이 내려간 뒤 표의 행 수. */
    int rows(String table) {
        try (Connection c = DriverManager.getConnection("jdbc:h2:file:" + db + "/lab", "sa", "");
                Statement s = c.createStatement();
                ResultSet r = s.executeQuery("select count(*) from " + table)) {
            r.next();
            return r.getInt(1);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    static void wipe(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> w = Files.walk(dir)) {
            w.sorted(Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
