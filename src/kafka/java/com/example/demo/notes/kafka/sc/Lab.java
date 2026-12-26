package com.example.demo.notes.kafka.sc;

import com.example.demo.notes.kafka.common.Proc;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 시나리오가 같이 쓰는 것: 반복 횟수 · 변형 고르기 · 앱 띄우기 · 사건 세기 · 출력. */
public final class Lab {

    public final String scenario;
    public final int reps;
    private final String only;
    public final Map<String, String> opt;
    public final Path workDir;
    private final List<Proc> procs = new ArrayList<>();

    public Lab(String scenario, int reps, String only, Map<String, String> opt) {
        this.scenario = scenario;
        this.reps = reps;
        this.only = only;
        this.opt = opt;
        this.workDir =
                Path.of(System.getProperty("kafka.workDir", "build/kafka-lab")).resolve(scenario);
    }

    public boolean want(int variant) {
        return only == null || only.equals(String.valueOf(variant));
    }

    public void title(int variant, String text) {
        System.out.println("## [" + variant + "] " + text);
    }

    /** 앱 하나 띄우기. 로그는 build/kafka-lab/<시나리오>/<이름>.log */
    public Proc app(String name, List<String> args) {
        List<String> all = new ArrayList<>(args);
        // --kafka.appArgs=--a=1,--b=2 : 모든 앱에 설정을 더 얹는다(확인 실험용)
        if (opt.containsKey("appArgs")) {
            all.addAll(List.of(opt.get("appArgs").split(",")));
        }
        Proc p = Proc.start(name, workDir.resolve(name + ".log"), all);
        procs.add(p);
        return p;
    }

    /** 실험이 끝나면 남은 자식 프로세스를 모두 내린다. */
    public void cleanup() {
        for (Proc p : procs) {
            p.kill();
            p.waitExit(10_000);
        }
        procs.clear();
    }

    /** 값마다 done 이 몇 번 찍혔나. */
    public static Map<String, Integer> doneCounts(List<Proc> ps, String kind) {
        Map<String, Integer> m = new TreeMap<>();
        for (Proc p : ps) {
            for (var e : p.events()) {
                if (e.kind().equals(kind)) {
                    m.merge(e.value(), 1, Integer::sum);
                }
            }
        }
        return m;
    }

    public static List<String> args(String... kv) {
        return new ArrayList<>(List.of(kv));
    }

    public static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    public static String n(long v) {
        return String.format("%,d", v);
    }
}
