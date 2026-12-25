package com.example.demo.notes.mb.sc;

import com.example.demo.notes.mb.app.InsertService;
import com.example.demo.notes.mb.app.Item;
import com.example.demo.notes.mb.app.MbApp;
import com.example.demo.notes.mb.common.Box;
import com.example.demo.notes.mb.common.Counter;
import com.example.demo.notes.mb.common.Text;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 3-3절: foreach 한 문장의 한도 — 자리표시자 65,535개, max_allowed_packet.
 */
public final class LimitLab {

    private LimitLab() {}

    public static void run() {
        InsertLab.table();
        try (Counter cnt = new Counter()) {
            System.out.println();
            System.out.println("## (1) 드라이버 기본 설정 (클라이언트 쪽 준비문)");
            try (ConfigurableApplicationContext ctx = MbApp.start(null)) {
                InsertService s = ctx.getBean(InsertService.class);
                size(ctx, 10_000);
                size(ctx, 20_000);
                one("foreach 10,000행 한 문장", cnt, 10_000, l -> s.foreach(l, l.size()));
                one("foreach 20,000행 한 문장", cnt, 20_000, l -> s.foreach(l, l.size()));
            }

            System.out.println();
            System.out.println("## (2) useServerPrepStmts=true (서버 쪽 준비문)");
            try (ConfigurableApplicationContext ctx = MbApp.start("useServerPrepStmts=true")) {
                InsertService s = ctx.getBean(InsertService.class);
                one("foreach 10,000행 한 문장", cnt, 10_000, l -> s.foreach(l, l.size()));
                one("foreach 20,000행 한 문장", cnt, 20_000, l -> s.foreach(l, l.size()));
                one("foreach 20,000행 1000씩", cnt, 20_000, l -> s.foreach(l, 1000));
            }

            System.out.println();
            System.out.println("## (2') useServerPrepStmts=true + emulateUnsupportedPstmts=false");
            System.out.println("   (서버가 준비를 거절할 때 드라이버가 클라이언트 쪽으로 몰래 바꾸지 않게)");
            try (ConfigurableApplicationContext ctx =
                    MbApp.start("useServerPrepStmts=true&emulateUnsupportedPstmts=false")) {
                InsertService s = ctx.getBean(InsertService.class);
                one("foreach 10,000행 한 문장", cnt, 10_000, l -> s.foreach(l, l.size()));
                one("foreach 20,000행 한 문장", cnt, 20_000, l -> s.foreach(l, l.size()));
            }

            System.out.println();
            System.out.println("## (3) max_allowed_packet 을 256KB 로 줄이면 (기본 64MB)");
            Box.exec("SET GLOBAL max_allowed_packet = 262144");
            try (ConfigurableApplicationContext ctx = MbApp.start(null)) {
                InsertService s = ctx.getBean(InsertService.class);
                one("foreach 10,000행 한 문장", cnt, 10_000, l -> s.foreach(l, l.size()));
                one("foreach 10,000행 1000씩", cnt, 10_000, l -> s.foreach(l, 1000));
            }
            try (ConfigurableApplicationContext ctx = MbApp.start("rewriteBatchedStatements=true")) {
                InsertService s = ctx.getBean(InsertService.class);
                one("BATCH+rewrite 10,000행", cnt, 10_000, s::batch);
            }
            Box.exec("SET GLOBAL max_allowed_packet = 67108864");
            System.out.println("   (max_allowed_packet 을 64MB 로 되돌렸다)");
        }
    }

    /** MyBatis 가 만든 SQL 의 길이와 자리표시자(?) 수 */
    static void size(ConfigurableApplicationContext ctx, int rows) {
        SqlSessionFactory f = ctx.getBean(SqlSessionFactory.class);
        Map<String, Object> p = new HashMap<>();
        p.put("list", InsertLab.items(rows));
        BoundSql b = f.getConfiguration()
                .getMappedStatement("com.example.demo.notes.mb.app.ItemMapper.insertAll")
                .getBoundSql(p);
        System.out.println("   " + String.format("%,d", rows) + "행 → SQL "
                + String.format("%,d", b.getSql().length()) + "자, 자리표시자 "
                + String.format("%,d", b.getParameterMappings().size()) + "개");
    }

    static void one(String name, Counter cnt, int rows, Consumer<List<Item>> call) {
        Box.exec("TRUNCATE TABLE bulk_item");
        List<Item> list = InsertLab.items(rows);
        cnt.start();
        long t0 = System.nanoTime();
        String result;
        try {
            call.accept(list);
            result = "성공";
        } catch (RuntimeException e) {
            result = "실패 — " + Text.root(e);
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        long[] d = cnt.stop();
        long inTable = Box.longValue("SELECT COUNT(*) FROM bulk_item");
        System.out.println("   " + Text.l(name, 26) + Text.r(ms, 6) + " ms  INSERT " + d[1] + "  테이블 " + inTable + "행");
        System.out.println("      " + Text.wrap(result, 70, "      "));
    }
}
