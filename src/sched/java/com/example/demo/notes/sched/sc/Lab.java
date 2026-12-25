package com.example.demo.notes.sched.sc;

import com.example.demo.notes.sched.common.Box;
import com.example.demo.notes.sched.common.Proc;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 시나리오가 함께 쓰는 것: 반복 횟수, 앱 출력 파일 자리, 자식 앱에 줄 공통 인자. */
public final class Lab {

    public final String scenario;
    public final int reps;
    /** 변형 하나만 돌릴 때(--sched.only=번호, 1부터. 출력의 "## [번호]"). */
    public final String only;

    /** 그 밖의 --sched.* 옵션. */
    public final java.util.Map<String, String> opt;

    public Lab(String scenario, int reps, String only, java.util.Map<String, String> opt) {
        this.scenario = scenario;
        this.reps = reps;
        this.only = only;
        this.opt = opt;
    }

    private int seen;

    /** 변형마다 한 번 부른다. 머리 줄을 찍고, --sched.only 에 걸리지 않으면 true(건너뜀). */
    public boolean skip(String title) {
        seen++;
        if (only != null && !only.equals(String.valueOf(seen))) {
            return true;
        }
        System.out.println();
        System.out.println("## [" + seen + "] " + title);
        return false;
    }

    /** 앱 출력 파일: build/sched-lab/<시나리오>/v<변형 번호>-<회>-<서버>.log */
    public Path log(String variant, int rep, String server) {
        return Path.of("build", "sched-lab", scenario, "v" + seen + "-" + rep + "-" + server + ".log");
    }

    /** DB 없이 띄울 때. */
    public static List<String> noDb(String job) {
        List<String> a = new ArrayList<>();
        a.add("--sched.job=" + job);
        a.add("--spring.autoconfigure.exclude="
                + "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration");
        return a;
    }

    /** sched-lab-mysql 에 붙여 띄울 때. */
    public static List<String> db(String job) {
        List<String> a = new ArrayList<>();
        a.add("--sched.job=" + job);
        a.add("--spring.datasource.url=" + Box.URL);
        a.add("--spring.datasource.username=root");
        a.add("--spring.datasource.password=" + Box.PASSWORD);
        a.add("--spring.datasource.hikari.maximum-pool-size=3");
        return a;
    }

    public static List<String> plus(List<String> base, String... more) {
        List<String> a = new ArrayList<>(base);
        a.addAll(List.of(more));
        return a;
    }

    /** 사건 목록에서 무엇(what)이 prefix 로 시작하는 것. */
    public static List<Proc.Ev> pick(List<Proc.Ev> evs, String job, String prefix) {
        return evs.stream()
                .filter(e -> (job == null || e.job().equals(job)) && e.what().startsWith(prefix))
                .toList();
    }
}
