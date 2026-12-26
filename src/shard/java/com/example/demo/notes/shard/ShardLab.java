package com.example.demo.notes.shard;

import com.example.demo.notes.shard.common.Db;
import com.example.demo.notes.shard.sc.FirstLab;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

/**
 * docs/notes/sharding 의 실험 지휘자. 컨테이너는 docs/notes/sharding/docker-compose.yml 로 먼저 띄운다.
 *
 *   ./gradlew -q shardLab -Pscenario=first
 *   ./gradlew -q shardLab -Pscenario=key -Pargs='--shard.reps=1'
 *
 * 시나리오: first · partition · key · reshard · cross · id · redis
 */
public final class ShardLab {

    private ShardLab() {}

    public static void main(String[] args) throws Exception {
        Map<String, String> opt = new HashMap<>();
        for (String a : args) {
            if (a.startsWith("--shard.") && a.contains("=")) {
                opt.put(a.substring(8, a.indexOf('=')), a.substring(a.indexOf('=') + 1));
            }
        }
        String scenario = opt.getOrDefault("scenario", "first");
        int reps = Integer.parseInt(opt.getOrDefault("reps", "3"));
        if (scenario.equals("transfer-child")) {
            com.example.demo.notes.shard.sc.CrossLab.transferChild(Long.parseLong(opt.get("amount")));
            return;
        }
        boolean mysql = !scenario.equals("redis");
        if (mysql) {
            Db.waitUp();
        }
        System.out.println("# shardLab " + scenario + " · "
                + ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx")));
        System.out.println("# JDK " + System.getProperty("java.vm.vendor") + " " + Runtime.version()
                + (mysql ? " · MySQL " + Db.version() + " × 2 (127.0.0.1:18380 · 18381)" : ""));
        System.out.println();
        switch (scenario) {
            case "first" -> FirstLab.run(reps);
            case "redis" -> com.example.demo.notes.shard.sc.RedisLab.run();
            case "id" -> com.example.demo.notes.shard.sc.IdLab.run(reps, opt.get("only"));
            case "reshard" -> com.example.demo.notes.shard.sc.ReshardLab.run();
            case "key" -> com.example.demo.notes.shard.sc.KeyLab.run(reps, opt.get("only"));
            case "partition" -> com.example.demo.notes.shard.sc.PartitionLab.run(reps);
            case "cross" -> com.example.demo.notes.shard.sc.CrossLab.run(reps, opt.get("only"));
            default -> throw new IllegalArgumentException("모르는 시나리오: " + scenario);
        }
    }
}
