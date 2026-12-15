package com.example.demo.notes.deploy;

import com.example.demo.notes.deploy.common.Opt;
import com.example.demo.notes.deploy.lab.AsyncLab;
import com.example.demo.notes.deploy.lab.BudgetLab;
import com.example.demo.notes.deploy.lab.InflightLab;
import com.example.demo.notes.deploy.lab.LbLab;
import com.example.demo.notes.deploy.lab.StartupLab;
import com.example.demo.notes.deploy.lab.Target;

/**
 * docs/notes/deploy 실습 — 배포 생명주기 (그레이스풀 셧다운 · 시작 시간).
 *
 * 실험 대상 앱을 java 자식 프로세스로 띄우고 SIGTERM · SIGKILL 을 보내거나, 시작 시간을 잰다.
 *   ./gradlew -q deployLab -Pscenario=inflight
 *   ./gradlew -q deployLab -Pscenario=lb,budget,async
 *   ./gradlew -q deployLab -Pscenario=startup
 */
public final class DeployLab {

    private DeployLab() {
    }

    public static void main(String[] args) throws Exception {
        Opt opt = new Opt(args);
        if (opt.has("server")) {
            Target.EXTRA.addAll(java.util.List.of(opt.str("server", "").split(",")));
        }
        for (String s : opt.str("scenario", "inflight").split(",")) {
            switch (s.trim()) {
                case "inflight" -> InflightLab.run(opt);
                case "lb" -> LbLab.run(opt);
                case "budget" -> BudgetLab.run(opt);
                case "async" -> AsyncLab.run(opt);
                case "startup" -> StartupLab.run(opt);
                case "breakdown" -> StartupLab.breakdown(opt);
                case "jit" -> StartupLab.jit(opt);
                default -> throw new IllegalArgumentException("모르는 시나리오: " + s);
            }
            System.out.println();
        }
    }
}
