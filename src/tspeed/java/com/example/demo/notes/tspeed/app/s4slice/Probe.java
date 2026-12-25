package com.example.demo.notes.tspeed.app.s4slice;

import com.example.demo.notes.tspeed.app.ext.PriceClient;
import com.example.demo.notes.tspeed.app.member.MemberController;
import com.example.demo.notes.tspeed.app.member.MemberRepository;
import com.example.demo.notes.tspeed.app.member.MemberService;
import java.sql.Connection;
import javax.sql.DataSource;
import org.springframework.context.ApplicationContext;

/** 컨텍스트에 무엇이 있나: 앱의 빈 넷이 있는지(describe)와 DB 주소(db). */
final class Probe {

    private Probe() {}

    static String describe(ApplicationContext ctx) {
        StringBuilder sb = new StringBuilder("있는 빈:");
        sb.append(has(ctx, MemberController.class, " 컨트롤러"));
        sb.append(has(ctx, MemberService.class, " 서비스"));
        sb.append(has(ctx, MemberRepository.class, " 리포지토리"));
        sb.append(has(ctx, PriceClient.class, " PriceClient"));
        return sb.toString();
    }

    static String db(ApplicationContext ctx) {
        StringBuilder sb = new StringBuilder("DB:");
        String[] ds = ctx.getBeanNamesForType(DataSource.class);
        if (ds.length == 0) {
            sb.append(" 없음");
        } else {
            try (Connection c = ctx.getBean(DataSource.class).getConnection()) {
                String url = c.getMetaData().getURL();
                sb.append(' ').append(url.replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "<uuid>"));
            } catch (Exception e) {
                sb.append(" ?");
            }
        }
        return sb.toString();
    }

    private static String has(ApplicationContext ctx, Class<?> type, String label) {
        return ctx.getBeanNamesForType(type).length > 0 ? label : "";
    }
}
