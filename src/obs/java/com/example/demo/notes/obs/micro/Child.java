package com.example.demo.notes.obs.micro;

import com.example.demo.notes.obs.common.Bench;
import com.example.demo.notes.obs.common.Opt;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 조건 하나를 재는 자식 JVM. ObsLab 이 조건마다 새로 띄운다(JMH 의 fork 와 같은 뜻).
 *
 * <pre>
 *   --ob.exp=log|err|metric|trace|card|queue  --ob.cond=...  --ob.threads=1|4  --ob.file=로그 파일 경로
 * </pre>
 *
 * 결과는 stderr 에 "KV\t키=값\t..." 한 줄로 쓴다 (stdout 은 콘솔 로그 조건이 쓴다).
 */
public final class Child {

    private Child() {}

    /** 조건 하나 = 한 번의 작업 + 측정 뒤 남은 일 기다리기 + 측정 뒤 덧붙일 값. */
    public interface Cond {
        long run(long i);

        default void settle() {}

        default void after(Map<String, String> kv) {}
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> o = Opt.parse(args);
        String exp = o.get("exp");
        String cond = o.get("cond");
        int threads = Integer.parseInt(o.getOrDefault("threads", "1"));
        Map<String, String> kv = new LinkedHashMap<>();
        kv.put("exp", exp);
        kv.put("cond", cond);
        kv.put("threads", String.valueOf(threads));
        switch (exp) {
            case "card" -> Card.run(cond, kv);
            case "queue" -> Queue.run(cond, kv);
            case "stall" -> Stall.run(cond, o.get("file"), kv);
            default -> {
                Cond c = switch (exp) {
                    case "log" -> LogConds.make(cond, o.get("file"));
                    case "err" -> LogConds.makeErr(cond, o.get("file"));
                    case "metric" -> MetricConds.make(cond);
                    case "trace" -> TraceConds.make(cond);
                    default -> throw new IllegalArgumentException(exp);
                };
                Bench.Result r = threads == 1
                        ? Bench.one(c::run, c::settle)
                        : Bench.many(c::run, threads, Double.parseDouble(o.getOrDefault("sec", "2")), c::settle);
                kv.put("ns", f(r.nsPerOp()));
                kv.put("nsMin", f(r.nsMin()));
                kv.put("nsMax", f(r.nsMax()));
                kv.put("thrB", f(r.thrBytesPerOp()));
                kv.put("allB", f(r.allBytesPerOp()));
                kv.put("thrCpu", f(r.thrCpuPerOp()));
                kv.put("procCpu", f(r.procCpuPerOp()));
                kv.put("gcPerMop", f(r.gcPerMop()));
                kv.put("ops", String.valueOf(r.ops()));
                kv.put("warmCapped", String.valueOf(threads == 1 && Bench.warmCapped));
                if (threads == 1) {
                    kv.put("nsMean", f(Bench.lastMean));
                    kv.put("slowFrac", f(Bench.lastSlowFrac));
                }
                c.after(kv);
            }
        }
        StringBuilder sb = new StringBuilder("KV");
        kv.forEach((k, v) -> sb.append('\t').append(k).append('=').append(v));
        System.err.println(sb);
        System.err.flush();
        // 비동기 어펜더 · 리포터 스레드가 남아 있어도 바로 끝낸다 (남은 일은 after 에서 이미 정리했다)
        System.exit(0);
    }

    static String f(double d) {
        return Double.isNaN(d) ? "NaN" : String.format("%.2f", d);
    }
}
