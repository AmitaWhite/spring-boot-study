package com.example.demo.notes.jpa.lab;

import java.sql.Connection;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 시나리오를 골라 실행하고 결과를 찍은 뒤 앱을 끝낸다.
 *
 *   ./gradlew -q jpaLab -Pscenario=pc|nplus1|paging|bags|batch|lazyinit|bulk|all
 */
@Component
@Profile("jpa")
public class JpaLabRunner implements CommandLineRunner {

    private final ConfigurableApplicationContext ctx;
    private final Environment env;
    private final DataSource dataSource;
    private final Seeder seeder;
    private final PersistenceContextLab pc;
    private final NPlusOneLab nplus1;
    private final PagingLab paging;
    private final BagsLab bags;
    private final BatchLab batch;
    private final LazyInitLab lazyinit;
    private final BulkLab bulk;

    public JpaLabRunner(
            ConfigurableApplicationContext ctx,
            Environment env,
            DataSource dataSource,
            Seeder seeder,
            PersistenceContextLab pc,
            NPlusOneLab nplus1,
            PagingLab paging,
            BagsLab bags,
            BatchLab batch,
            LazyInitLab lazyinit,
            BulkLab bulk) {
        this.ctx = ctx;
        this.env = env;
        this.dataSource = dataSource;
        this.seeder = seeder;
        this.pc = pc;
        this.nplus1 = nplus1;
        this.paging = paging;
        this.bags = bags;
        this.batch = batch;
        this.lazyinit = lazyinit;
        this.bulk = bulk;
    }

    @Override
    public void run(String... args) throws Exception {
        printDatabase();
        String scenario = env.getProperty("jpa.scenario", "all");
        List<String> all = List.of("pc", "nplus1", "paging", "bags", "batch", "lazyinit", "bulk");
        for (String s : scenario.equals("all") ? all : List.of(scenario.split(","))) {
            seeder.reset(); // 시나리오마다 같은 데이터에서 시작 (측정 밖)
            switch (s.strip()) {
                case "pc" -> pc.run();
                case "nplus1" -> nplus1.run();
                case "paging" -> paging.run();
                case "bags" -> bags.run();
                case "batch" -> batch.run();
                case "lazyinit" -> lazyinit.run();
                case "bulk" -> bulk.run();
                default -> System.out.println("모르는 시나리오: " + s);
            }
        }
        System.exit(SpringApplication.exit(ctx));
    }

    /** 어느 DB 에서 돌렸는지 맨 위에 찍는다. */
    private void printDatabase() throws Exception {
        try (Connection c = dataSource.getConnection()) {
            var meta = c.getMetaData();
            System.out.printf(
                    "%nDB: %s %s%n",
                    meta.getDatabaseProductName(),
                    meta.getDatabaseProductVersion().split(" ")[0]);
        }
    }
}
