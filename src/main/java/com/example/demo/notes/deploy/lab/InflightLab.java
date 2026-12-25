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
 * A1. SIGTERM 순간 처리 중인 요청은?
 *
 * 5초짜리 GET /slow 10개 + 5초짜리 트랜잭션 POST /tx 10개를 보내 두고,
 * 20개가 모두 시작된 게 서버 로그로 보인 뒤 1초 있다가 SIGTERM.
 */
public final class InflightLab {

    private InflightLab() {}

    record Cond(String name, String ko, List<String> args) {}

    static final List<Cond> CONDS = List.of(
            new Cond("graceful", "graceful (기본)", List.of()),
            new Cond("immediate", "immediate", List.of("--server.shutdown=immediate")),
            new Cond("graceful-2s", "graceful, 단계 제한 2초", List.of("--spring.lifecycle.timeout-per-shutdown-phase=2s")));

    public static void run(Opt opt) throws Exception {
        int reps = opt.i("reps", 3);
        int each = opt.i("each", 10);
        long ms = opt.i("ms", 10000);
        System.out.println(
                "A1. 처리 중 요청 — " + ms / 1000 + "초짜리 GET " + each + "개 + 트랜잭션 POST " + each + "개, 시작 1초 뒤 SIGTERM");
        System.out.println();
        System.out.println("조건 · 회차      GET 성공  TX 성공  TX 행  서버 완료  소켓 닫힘  끝나기  코드");
        String cause = null;
        for (Cond c : CONDS) {
            List<Double> exits = new ArrayList<>();
            for (int r = 1; r <= reps; r++) {
                Row row = once(c, r, each, ms);
                exits.add(row.exitSec);
                System.out.println(Text.pad(c.name + " #" + r, 16)
                        + Text.rpad(row.getOk + "/" + each, 8)
                        + Text.rpad(row.txOk + "/" + each, 9)
                        + Text.rpad(String.valueOf(row.txRows), 7)
                        + Text.rpad(row.slowDone + "+" + row.txDone, 11)
                        + Text.rpad(String.format("%.2f", row.closedSec), 11)
                        + Text.rpad(String.format("%.2f", row.exitSec), 8)
                        + Text.rpad(String.valueOf(row.code), 6));
                System.out.println("    클라이언트: " + row.fails + "   서버: " + row.serverNote);
                if (cause == null && row.cause != null) {
                    cause = row.cause;
                }
            }
        }
        if (cause != null) {
            System.out.println("tx 실패 원인(로그): " + cause);
        }
        System.out.println();
        System.out.println("GET · TX 성공 = 클라이언트가 200 을 받은 수. TX 행 = 내려간 뒤 DB 에 남은 행.");
        System.out.println("서버 완료 = 핸들러가 끝까지 간 수 (slow + tx).");
        System.out.println("소켓 닫힘 = SIGTERM 뒤 새 연결이 처음 거절된 시각(10ms 마다 시도).");
        System.out.println("끝나기 = 프로세스가 끝날 때까지(초).");
        System.out.println("코드 143 = SIGTERM 을 받고 정상 종료(128+15).");
    }

    record Row(
            int getOk,
            int txOk,
            int txRows,
            int slowDone,
            int txDone,
            double closedSec,
            double exitSec,
            int code,
            String fails,
            String serverNote,
            String cause) {}

    static Row once(Cond c, int rep, int each, long ms) throws Exception {
        Target t = Target.start("a1-" + c.name + "-" + rep, c.args);
        try (ExecutorService ex = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Raw.Reply>> gets = new ArrayList<>();
            List<Future<Raw.Reply>> txs = new ArrayList<>();
            for (int i = 0; i < each; i++) {
                int id = i;
                gets.add(ex.submit(() -> Raw.once(t.port, "GET", "/slow?ms=" + ms + "&id=g" + id, 90_000)));
                txs.add(ex.submit(() -> Raw.once(t.port, "POST", "/tx?ms=" + ms + "&id=t" + id, 90_000)));
            }
            if (!t.proc.waitCount("handler-start", 2 * each, 20_000)) {
                throw new IllegalStateException("요청이 다 시작되지 않았다");
            }
            Proc.sleep(1000);
            long t0 = System.nanoTime();
            t.proc.term();
            // 듣는 소켓이 언제 닫히나: 10ms 마다 connect 해 보고 처음 거절된 시각
            double closedSec = Double.NaN;
            while (t.proc.p.isAlive() && System.nanoTime() - t0 < 60_000_000_000L) {
                if (!Raw.canConnect(t.port, 200)) {
                    closedSec = (System.nanoTime() - t0) / 1e9;
                    break;
                }
                Proc.sleep(10);
            }
            int code = t.proc.waitExit(120_000);
            double exitSec = (System.nanoTime() - t0) / 1e9;
            Map<Res, Integer> fails = new EnumMap<>(Res.class);
            int getOk = 0;
            int txOk = 0;
            for (Future<Raw.Reply> f : gets) {
                Raw.Reply r = f.get();
                if (r.res() == Res.OK) {
                    getOk++;
                } else {
                    fails.merge(r.res(), 1, Integer::sum);
                }
            }
            for (Future<Raw.Reply> f : txs) {
                Raw.Reply r = f.get();
                if (r.res() == Res.OK) {
                    txOk++;
                } else {
                    fails.merge(r.res(), 1, Integer::sum);
                }
            }
            StringBuilder fs = new StringBuilder();
            fails.forEach((k, v) -> fs.append(k.ko).append(' ').append(v).append("  "));
            String note = summarize(t.proc);
            return new Row(
                    getOk,
                    txOk,
                    t.rows("tx_rows"),
                    t.proc.count("handler-done slow"),
                    t.proc.count("handler-done tx"),
                    closedSec,
                    exitSec,
                    code,
                    fs.isEmpty() ? "없음" : fs.toString().trim(),
                    note,
                    firstCause(t.proc));
        }
    }

    /** 처음 실패한 tx 의 예외 (없으면 null). */
    static String firstCause(Proc p) {
        for (String l : p.lines()) {
            if (l.contains("handler-failed tx")) {
                String first = l.substring(l.indexOf("handler-failed tx") + 18);
                return first.substring(first.indexOf(' ') + 1);
            }
        }
        return null;
    }

    /** 서버 로그에서 종료 과정의 핵심 줄만. */
    static String summarize(Proc p) {
        List<String> out = new ArrayList<>();
        if (p.count("Graceful shutdown complete") > 0) {
            out.add("graceful 완료");
        }
        if (p.count("Graceful shutdown aborted") > 0) {
            out.add("graceful 중단");
        }
        int failed = p.count("handler-failed tx");
        if (failed > 0) {
            out.add("tx 실패 " + failed);
        }
        int interrupted = p.count("handler-interrupted");
        if (interrupted > 0) {
            out.add("인터럽트 " + interrupted);
        }
        return out.isEmpty() ? "-" : String.join(" · ", out);
    }
}
