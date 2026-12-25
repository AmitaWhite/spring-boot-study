package com.example.demo.notes.deploy.lab;

import com.example.demo.notes.deploy.common.Opt;
import com.example.demo.notes.deploy.common.Proc;
import com.example.demo.notes.deploy.common.Raw;
import com.example.demo.notes.deploy.common.Text;
import java.util.ArrayList;
import java.util.List;

/**
 * A4. 202 를 받았는데 일이 사라지나? — @Async 작업과 종료.
 *
 * POST /work 로 작업 N개(2초 ± 0.5초)를 등록하고 0.3초 뒤 SIGTERM.
 * 기본 풀은 스레드 8개 + 끝없는 큐라서, 큐를 다 비우는 데 N × 2 ÷ 8 초가 걸린다.
 * 100개 ≈ 25초 (단계 제한 30초 안), 200개 ≈ 50초 (넘음).
 */
public final class AsyncLab {

    private AsyncLab() {}

    record Cond(String name, int n, List<String> args) {}

    static final List<String> AWAIT = List.of(
            "--spring.task.execution.shutdown.await-termination=true",
            "--spring.task.execution.shutdown.await-termination-period=60s");

    static List<String> plus(List<String> a, String b) {
        List<String> out = new ArrayList<>(a);
        out.add(b);
        return out;
    }

    public static void run(Opt opt) throws Exception {
        int reps = opt.i("reps", 3);
        List<Cond> all = List.of(
                new Cond("기본", 100, List.of()),
                new Cond("기본", 200, List.of()),
                new Cond("await 60s", 100, AWAIT),
                new Cond("await 60s", 200, AWAIT),
                new Cond("가상 스레드", 100, List.of("--spring.threads.virtual.enabled=true")),
                new Cond("단계 60s", 200, List.of("--spring.lifecycle.timeout-per-shutdown-phase=60s")),
                new Cond("await+DB 의존", 200, plus(AWAIT, "--deploy.executor-after-db=true")));
        List<Cond> conds = all;
        if (opt.has("conds")) {
            List<String> pick = List.of(opt.str("conds", "").split(","));
            conds = new ArrayList<>();
            for (int i = 0; i < all.size(); i++) {
                if (pick.contains(String.valueOf(i + 1))) {
                    conds.add(all.get(i));
                }
            }
        }
        System.out.println("A4. @Async 작업 — N개(2초 ± 0.5초) 등록 0.3초 뒤 SIGTERM");
        System.out.println();
        System.out.println("조건 · N · 회차         202 받음  DB 행  인터럽트  끝나기(초)  코드");
        for (Cond c : conds) {
            for (int r = 1; r <= reps; r++) {
                String tag = switch (c.name) {
                            case "기본" -> "def";
                            case "await 60s" -> "await";
                            case "가상 스레드" -> "vt";
                            case "단계 60s" -> "phase60";
                            default -> "await-dep";
                        }
                        + "-" + c.n;
                Target t = Target.start("a4-" + tag + "-" + r, c.args);
                Raw.Reply w = Raw.once(t.port, "POST", "/work?n=" + c.n + "&ms=2000&jitter=500", 30_000);
                Proc.sleep(300);
                long t0 = System.nanoTime();
                t.proc.term();
                int code = t.proc.waitExit(180_000);
                double sec = (System.nanoTime() - t0) / 1e9;
                int accepted = w.body().startsWith("accepted=")
                        ? Integer.parseInt(w.body().split(" ")[0].substring(9))
                        : -1;
                System.out.println(Text.pad(c.name + " · " + c.n + " #" + r, 22)
                        + Text.rpad(String.valueOf(accepted), 9)
                        + Text.rpad(String.valueOf(t.rows("jobs")), 7)
                        + Text.rpad(String.valueOf(t.proc.count("job-interrupted")), 10)
                        + Text.rpad(String.format("%.2f", sec), 12)
                        + Text.rpad(String.valueOf(code), 6));
                List<String> notes = new ArrayList<>();
                int failed = t.proc.count("job-failed");
                if (failed > 0) {
                    notes.add("작업 실패 " + failed);
                }
                for (String l : t.proc.lines()) {
                    if (l.contains("still running after timeout")) {
                        String ms = l.replaceAll(".*timeout of (\\d+)ms.*", "$1");
                        notes.add("단계 시간 초과(" + ms + "ms): " + l.substring(l.lastIndexOf('[')));
                    } else if (l.contains("Failed to shut down") || l.contains("did not terminate")) {
                        notes.add(l.substring(l.indexOf(" : ") + 3).trim());
                    }
                }
                if (!notes.isEmpty()) {
                    notes.forEach(n -> System.out.println("    " + n));
                }
            }
        }
        System.out.println();
        System.out.println("202 받음 = 등록된 작업 수. DB 행 = 끝까지 간 작업 수.");
        System.out.println("둘의 차이가 소리 없이 사라진 일이다.");
    }
}
