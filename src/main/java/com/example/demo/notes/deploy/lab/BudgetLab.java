package com.example.demo.notes.deploy.lab;

import com.example.demo.notes.deploy.common.Opt;
import com.example.demo.notes.deploy.common.Proc;
import com.example.demo.notes.deploy.common.Raw;
import com.example.demo.notes.deploy.common.Res;
import com.example.demo.notes.deploy.common.Text;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * A5. 종료 예산을 넘으면?
 *
 * 플랫폼은 SIGTERM 뒤 정해진 시간이 지나면 SIGKILL 을 보낸다 (docker stop 기본 10초, 쿠버네티스 기본 30초).
 * 15초짜리 요청 10개 + @Async 작업 80개(2초씩, 스레드 8개 → 약 20초)를 걸어 두고 SIGTERM,
 * T초 뒤에도 살아 있으면 SIGKILL.
 */
public final class BudgetLab {

    private BudgetLab() {}

    public static void run(Opt opt) throws Exception {
        int reps = opt.i("reps", 3);
        String[] budgets = opt.str("budgets", "10,30").split(",");
        System.out.println("A5. 종료 예산 — 15초 요청 10개 + @Async 80개(2초씩), SIGTERM 뒤 T초에 SIGKILL");
        System.out.println();
        System.out.println("예산 · 회차   요청 성공  작업 행  끝나기(초)  코드  graceful 로그");
        for (String b : budgets) {
            int budget = Integer.parseInt(b.trim());
            for (int r = 1; r <= reps; r++) {
                Target t = Target.start("a5-t" + budget + "-" + r, List.of());
                try (ExecutorService ex = Executors.newVirtualThreadPerTaskExecutor()) {
                    Raw.Reply work = Raw.once(t.port, "POST", "/work?n=80&ms=2000", 10_000);
                    List<Future<Raw.Reply>> fs = new ArrayList<>();
                    for (int i = 0; i < 10; i++) {
                        int id = i;
                        fs.add(ex.submit(() -> Raw.once(t.port, "GET", "/slow?ms=15000&id=g" + id, 90_000)));
                    }
                    if (!t.proc.waitCount("handler-start", 10, 20_000)) {
                        throw new IllegalStateException("요청이 다 시작되지 않았다");
                    }
                    Proc.sleep(1000);
                    long t0 = System.nanoTime();
                    t.proc.term();
                    int code = t.proc.waitExit(budget * 1000L);
                    boolean killed = false;
                    if (code == -1) {
                        t.proc.kill();
                        killed = true;
                        code = t.proc.waitExit(10_000);
                    }
                    double sec = (System.nanoTime() - t0) / 1e9;
                    int ok = 0;
                    Map<Res, Integer> fails = new EnumMap<>(Res.class);
                    for (Future<Raw.Reply> f : fs) {
                        Raw.Reply r2 = f.get();
                        if (r2.res() == Res.OK) {
                            ok++;
                        } else {
                            fails.merge(r2.res(), 1, Integer::sum);
                        }
                    }
                    String g = t.proc.count("Graceful shutdown complete") > 0
                            ? "완료"
                            : t.proc.count("Commencing graceful shutdown") > 0 ? "시작만" : "없음";
                    System.out.println(Text.pad("T=" + budget + " #" + r, 13) + Text.rpad(ok + "/10", 9)
                            + Text.rpad(t.rows("jobs") + "/80", 9) + Text.rpad(String.format("%.2f", sec), 12)
                            + Text.rpad(String.valueOf(code), 6) + "  " + g + (killed ? " · SIGKILL" : ""));
                    StringBuilder sb = new StringBuilder();
                    fails.forEach(
                            (k, v) -> sb.append(k.ko).append(' ').append(v).append("  "));
                    System.out.println("    등록 응답: " + work.status() + " " + work.body() + "   요청 실패: "
                            + (sb.isEmpty() ? "없음" : sb.toString().trim()));
                }
            }
        }
        System.out.println();
        System.out.println("작업 행 = 끝까지 가서 DB 에 남은 @Async 작업.");
        System.out.println("코드 137 = SIGKILL(128+9), 143 = SIGTERM 정상 종료(128+15).");
    }
}
