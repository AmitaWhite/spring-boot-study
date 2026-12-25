package com.example.demo.notes.dualwrite.lab;

import com.example.demo.notes.dualwrite.common.Schema;
import java.sql.Connection;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 시나리오를 골라 실행하고 결과를 찍은 뒤 앱을 끝낸다.
 *
 *   ./gradlew -q dualWriteLab -Pscenario=crash|relay|consumer|idem|version|skipprobe|deadlock|all
 */
@Component
@Profile("dualwrite")
public class DualWriteRunner implements CommandLineRunner {

    private final ConfigurableApplicationContext ctx;
    private final Environment env;
    private final DataSource dataSource;
    private final JdbcTemplate jdbc;
    private final CrashLab crash;
    private final RelayLab relay;
    private final ConsumerLab consumer;
    private final IdempotencyLab idem;
    private final VersionLab version;
    private final SkipProbeLab skipProbe;
    private final DeadlockLab deadlock;

    public DualWriteRunner(
            ConfigurableApplicationContext ctx,
            Environment env,
            DataSource dataSource,
            JdbcTemplate jdbc,
            CrashLab crash,
            RelayLab relay,
            ConsumerLab consumer,
            IdempotencyLab idem,
            VersionLab version,
            SkipProbeLab skipProbe,
            DeadlockLab deadlock) {
        this.ctx = ctx;
        this.env = env;
        this.dataSource = dataSource;
        this.jdbc = jdbc;
        this.crash = crash;
        this.relay = relay;
        this.consumer = consumer;
        this.idem = idem;
        this.version = version;
        this.skipProbe = skipProbe;
        this.deadlock = deadlock;
    }

    @Override
    public void run(String... args) throws Exception {
        printDatabase();
        Schema.create(jdbc);
        String scenario = env.getProperty("dw.scenario", "crash");
        List<String> all = List.of("crash", "relay", "consumer", "idem", "version", "skipprobe");
        try (FakeBroker broker = new FakeBroker(2)) {
            for (String s : scenario.equals("all") ? all : List.of(scenario.split(","))) {
                long t0 = System.nanoTime();
                switch (s.strip()) {
                    case "crash" -> crash.run(broker);
                    case "relay" -> relay.run(broker);
                    case "consumer" -> consumer.run();
                    case "idem" -> idem.run();
                    case "version" -> version.run();
                    case "skipprobe" -> skipProbe.run();
                    case "deadlock" -> deadlock.run(broker); // all 에는 넣지 않는다 (MySQL 용, 몇 분 걸림)
                    default -> System.out.println("모르는 시나리오: " + s);
                }
                System.out.printf("   (%s %.1f초)%n", s.strip(), (System.nanoTime() - t0) / 1e9);
            }
        }
        System.exit(SpringApplication.exit(ctx));
    }

    private void printDatabase() throws Exception {
        try (Connection c = dataSource.getConnection()) {
            var meta = c.getMetaData();
            System.out.printf(
                    "%nDB: %s %s · CPU %d개%n",
                    meta.getDatabaseProductName(),
                    meta.getDatabaseProductVersion().split(" ")[0],
                    Runtime.getRuntime().availableProcessors());
        }
    }
}
