package com.example.demo.notes.cache;

import com.example.demo.notes.cache.common.Opt;
import java.util.Arrays;

/**
 * docs/notes/cache 의 실험 지휘자. 시나리오 이름으로 해당 실험의 main 을 부른다.
 *
 *   ./gradlew -q cacheLab -Pscenario=hit
 */
public final class CacheLab {

    private CacheLab() {}

    public static void main(String[] args) throws Exception {
        String sc = new Opt(args).str("scenario", "hit");
        String[] rest =
                Arrays.stream(args).filter(a -> !a.startsWith("--ca.scenario=")).toArray(String[]::new);
        switch (sc) {
            case "hit" -> com.example.demo.notes.cache.sim.HitSim.main(rest);
            case "proxy" -> com.example.demo.notes.cache.sc.ProxyLab.main(rest);
            case "key" -> com.example.demo.notes.cache.sc.KeyLab.main(rest);
            case "nulls" -> com.example.demo.notes.cache.sc.NullLab.main(rest);
            case "serial" -> com.example.demo.notes.cache.sc.SerialLab.main(rest);
            case "evict" -> com.example.demo.notes.cache.sc.InvalidLab.main(rest);
            case "stampede" -> com.example.demo.notes.cache.sc.StampedeLab.main(rest);
            case "outage" -> com.example.demo.notes.cache.sc.OutageLab.main(rest);
            case "policy" -> com.example.demo.notes.cache.sc.PolicyLab.main(rest);
            case "cost" -> com.example.demo.notes.cache.sc.CostLab.main(rest);
            default -> throw new IllegalArgumentException("모르는 시나리오: " + sc);
        }
    }
}
