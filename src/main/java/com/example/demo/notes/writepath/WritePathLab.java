package com.example.demo.notes.writepath;

import com.example.demo.notes.writepath.common.Box;
import com.example.demo.notes.writepath.common.Opt;
import com.example.demo.notes.writepath.lab.ConcurrencyLab;
import com.example.demo.notes.writepath.lab.FlushLab;
import com.example.demo.notes.writepath.lab.JpaLab;
import com.example.demo.notes.writepath.lab.KneeLab;
import com.example.demo.notes.writepath.lab.PgLab;
import com.example.demo.notes.writepath.lab.StorageLab;
import com.example.demo.notes.writepath.lab.StructureLab;
import java.util.List;

/**
 * docs/notes/write-path 실습 진입점 — PK 설계 · 페이지 분할 · 쓰기 증폭 · flush_method.
 *
 * 실험마다 MySQL 컨테이너(pk-lab, 127.0.0.1:3314)를 새로 띄우고 끝나면 지운다. 이미 받아 둔 mysql:8.0 · postgres:18-alpine 이미지를 쓴다.
 *
 *   ./gradlew -q writePathLab -Pscenario=structure
 *   ./gradlew -q writePathLab -Pscenario=knee -Pargs='--wp.kinds=ai,v4 --wp.rows=600000'
 */
public final class WritePathLab {

    static final List<String> ALL = List.of("structure", "knee", "jpa", "concurrency", "flush", "storage", "pg");

    public static void main(String[] args) throws Exception {
        Opt opt = new Opt(args);
        String scenario = opt.str("scenario", "structure");
        if (opt.has("mysqld")) {
            Box.MORE.addAll(List.of(opt.str("mysqld", "").split(",")));
        }
        System.out.printf(
                "%nmysql:8.0 · postgres:18-alpine · CPU %d개 · JVM %s%n",
                Runtime.getRuntime().availableProcessors(), System.getProperty("java.version"));
        try {
            for (String s : scenario.equals("all") ? ALL : List.of(scenario.split(","))) {
                long t0 = System.nanoTime();
                switch (s.strip()) {
                    case "structure" -> StructureLab.run(opt);
                    case "knee" -> KneeLab.run(opt);
                    case "jpa" -> JpaLab.run(opt);
                    case "concurrency" -> ConcurrencyLab.run(opt);
                    case "flush" -> FlushLab.run(opt);
                    case "storage" -> StorageLab.run(opt);
                    case "pg" -> PgLab.run(opt);
                    default -> throw new IllegalArgumentException("모르는 시나리오: " + s);
                }
                System.out.printf("   (%s %.1f초)%n", s.strip(), (System.nanoTime() - t0) / 1e9);
            }
        } finally {
            Box.removeQuietly();
            PgLab.removeQuietly();
        }
        System.exit(0);
    }
}
