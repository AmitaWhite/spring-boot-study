package com.example.demo.notes.dualwrite.crash;

import com.example.demo.notes.dualwrite.common.BrokerClient;
import com.example.demo.notes.dualwrite.common.Relay;
import java.util.Random;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 자식 프로세스의 할 일. 표준 출력의 READY · DONE 줄을 부모가 읽는다.
 */
@Configuration
@Profile("dwchild")
public class ChildRunner {

    @Bean
    BrokerClient brokerClient(Environment env) {
        return new BrokerClient(env.getRequiredProperty("dw.broker-port", Integer.class));
    }

    @Bean
    CommandLineRunner childMain(
            Environment env, OrderService orders, JdbcTemplate jdbc, TransactionTemplate tx, BrokerClient broker) {
        return args -> {
            String role = env.getProperty("dw.role", "produce");
            Relay relay = new Relay(jdbc, tx, broker, Relay.Mode.SKIPLOCKED, 10);
            if (role.equals("drain")) {
                drain(relay);
                System.out.println("DONE");
                System.exit(0);
            }
            String strategy = env.getRequiredProperty("dw.strategy");
            long count = env.getProperty("dw.count", Long.class, 0L); // 0 = 죽을 때까지
            double failRate = env.getProperty("dw.fail-rate", Double.class, 0.0);
            Random rnd = new Random(env.getProperty("dw.seed", Long.class, 29L));

            if (strategy.equals("outbox")) {
                Thread t = new Thread(
                        () -> {
                            while (true) {
                                if (relay.pollOnce() == 0) {
                                    sleep(20);
                                }
                            }
                        },
                        "relay");
                t.setDaemon(true);
                t.start();
            }
            System.out.println("READY");
            System.out.flush();
            for (long id = 1; count == 0 || id <= count; id++) {
                boolean fail = rnd.nextDouble() < failRate;
                try {
                    switch (strategy) {
                        case "inside" -> orders.inside(id, fail);
                        case "aftercommit" -> orders.afterCommit(id, fail);
                        case "outbox" -> orders.outbox(id, fail);
                        default -> throw new IllegalArgumentException(strategy);
                    }
                } catch (OrderService.PaymentFailed e) {
                    // 롤백됨. 다음 주문으로
                }
            }
            if (strategy.equals("outbox")) {
                drain(relay);
            }
            System.out.println("DONE");
            System.exit(0);
        };
    }

    /** outbox 가 빌 때까지 보낸다. 죽은 프로세스가 잡고 있던 잠금이 풀릴 때까지 기다리기도 한다. */
    private static void drain(Relay relay) {
        while (true) {
            if (relay.pollOnce() == 0) {
                if (relay.pending() == 0) {
                    return;
                }
                sleep(50);
            }
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
