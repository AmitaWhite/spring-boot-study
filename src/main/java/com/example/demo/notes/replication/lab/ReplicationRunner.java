package com.example.demo.notes.replication.lab;

import com.example.demo.notes.replication.common.Rig;
import com.example.demo.notes.replication.common.Schema;
import java.util.List;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 시나리오를 골라 실행하고 결과를 찍은 뒤 앱을 끝낸다.
 *
 *   ./gradlew -q replicationLab -Pscenario=routing|stale|gauge|snapshot|decide|mitigate|semisync|all
 */
@Component
@Profile("replication")
public class ReplicationRunner implements CommandLineRunner {

    static final List<String> ALL = List.of("routing", "snapshot", "decide", "stale", "gauge", "mitigate", "semisync");

    private final ConfigurableApplicationContext ctx;
    private final Environment env;
    private final Rig rig;

    public ReplicationRunner(ConfigurableApplicationContext ctx, Environment env, Rig rig) {
        this.ctx = ctx;
        this.env = env;
        this.rig = rig;
    }

    @Override
    public void run(String... args) throws Exception {
        String version = rig.src().queryForObject("SELECT @@version", String.class);
        System.out.printf(
                "%nMySQL %s · 원본 server_id %d · 레플리카 server_id %d · CPU %d개%n",
                version,
                rig.src().queryForObject("SELECT @@server_id", Integer.class),
                rig.rep().queryForObject("SELECT @@server_id", Integer.class),
                Runtime.getRuntime().availableProcessors());
        String scenario = env.getProperty("rp.scenario", "stale");
        for (String s : scenario.equals("all") ? ALL : List.of(scenario.split(","))) {
            Schema.create(rig);
            long t0 = System.nanoTime();
            lab(ctx, s.strip());
            System.out.printf("   (%s %.1f초)%n", s.strip(), (System.nanoTime() - t0) / 1e9);
        }
        System.exit(SpringApplication.exit(ctx));
    }

    private static void lab(ApplicationContext ctx, String s) throws Exception {
        switch (s) {
            case "routing" -> ctx.getBean(RoutingLab.class).run();
            case "stale" -> ctx.getBean(StaleLab.class).run();
            case "gauge" -> ctx.getBean(GaugeLab.class).run();
            case "snapshot" -> ctx.getBean(SnapshotLab.class).run();
            case "decide" -> ctx.getBean(DecideLab.class).run();
            case "mitigate" -> ctx.getBean(MitigateLab.class).run();
            case "semisync" -> ctx.getBean(SemiSyncLab.class).run();
            default -> System.out.println("모르는 시나리오: " + s);
        }
    }
}
