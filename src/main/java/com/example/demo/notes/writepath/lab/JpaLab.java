package com.example.demo.notes.writepath.lab;

import com.example.demo.notes.writepath.common.Box;
import com.example.demo.notes.writepath.common.Opt;
import com.example.demo.notes.writepath.common.Text;
import com.example.demo.notes.writepath.lab.jpa.JpaBench;
import com.example.demo.notes.writepath.lab.jpa.WpEntities;
import com.example.demo.notes.writepath.lab.jpa.WpJpaApp;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * (3) JPA 로 저장할 때 PK 방식이 바꾸는 것 — 배치가 되나, SELECT 가 끼나.
 *
 * 버퍼 풀 512MB(다 들어감). 다섯 가지 엔티티를 Spring Data save() 로 10만 개씩.
 * hibernate.jdbc.batch_size = 50 · order_inserts · rewriteBatchedStatements. 데우기로 5천 개씩 먼저 넣고 버린다.
 */
public final class JpaLab {

    public static void run(Opt opt) throws Exception {
        int n = opt.i("jpaRows", 100_000);
        System.out.printf("%n== jpa — save() 로 %,d개, batch_size 50 (버퍼 풀 512MB)%n", n);
        try (Box box = Box.start(Box.Storage.VOLUME, "--innodb-buffer-pool-size=512M");
                ConfigurableApplicationContext ctx = new SpringApplicationBuilder(WpJpaApp.class)
                        .profiles("writepath")
                        .web(WebApplicationType.NONE)
                        .run(
                                "--spring.main.banner-mode=off",
                                "--spring.datasource.url=" + box.jdbcUrl(),
                                "--spring.datasource.username=root",
                                "--spring.datasource.password=" + Box.PASSWORD,
                                "--spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
                                "--spring.jpa.hibernate.ddl-auto=create",
                                "--spring.jpa.open-in-view=false",
                                "--spring.jpa.show-sql=false",
                                "--spring.jpa.properties.hibernate.format_sql=false",
                                "--spring.jpa.properties.hibernate.jdbc.batch_size=50",
                                "--spring.jpa.properties.hibernate.order_inserts=true",
                                "--spring.sql.init.mode=never",
                                "--logging.level.root=WARN",
                                "--logging.level.org.hibernate.orm.deprecation=OFF")) {
            JpaBench b = ctx.getBean(JpaBench.class);
            Object[][] ways = {
                {"① IDENTITY", WpEntities.Identity.class, (java.util.function.Supplier<?>) b::identity, "j_identity"},
                {
                    "④ @UuidGenerator(RANDOM)",
                    WpEntities.UuidRandom.class,
                    (java.util.function.Supplier<?>) b::uuidRandom,
                    "j_uuid_random"
                },
                {
                    "③ v7 직접 (Persistable 없음)",
                    WpEntities.V7Plain.class,
                    (java.util.function.Supplier<?>) b::v7Plain,
                    "j_v7_plain"
                },
                {
                    "③ v7 직접 + Persistable",
                    WpEntities.V7Persistable.class,
                    (java.util.function.Supplier<?>) b::v7Persistable,
                    "j_v7_persistable"
                },
                {"② 시간순 BIGINT + Persistable", WpEntities.Tsid.class, (java.util.function.Supplier<?>) b::tsid, "j_tsid"
                }
            };
            for (Object[] w : ways) { // 데우기
                save(b, w, 5_000);
            }
            System.out.println("   방식                             초   행/초 JDBC 문장     INSERT     SELECT");
            StringBuilder cols = new StringBuilder("   id 열:");
            for (Object[] w : ways) {
                JpaBench.Result r = save(b, w, n);
                System.out.printf(
                        "   %s%5.1f %7.0f %9s %10s %10s%n",
                        Text.pad((String) w[0], 30),
                        r.sec(),
                        n / r.sec(),
                        String.format("%,d", r.jdbcStatements()),
                        String.format("%,d", r.comInsert()),
                        String.format("%,d", r.comSelect()));
                cols.append(cols.length() > 9 ? " · " : " ")
                        .append(((String) w[0]).split(" ")[0])
                        .append(' ')
                        .append(b.columnType((String) w[3]));
            }
            System.out.println(cols);
            System.out.println("   JDBC 문장 = Hibernate 가 준비한 문장 · INSERT · SELECT = 서버가 받은 문장");
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static JpaBench.Result save(JpaBench b, Object[] w, int n) {
        return b.save((Class) w[1], (java.util.function.Supplier) w[2], n);
    }
}
