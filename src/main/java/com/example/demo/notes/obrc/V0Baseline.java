package com.example.demo.notes.obrc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collector;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * V0 — 기준선. "평범하게 짠 자바" 그대로.
 * 한 줄씩 String 으로 읽고, split 으로 자르고, Double.parseDouble, 스트림 groupingBy.
 * (원조 챌린지의 baseline 과 같은 방식이다)
 */
public class V0Baseline {

    static final class Agg {
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY, sum;
        long count;
    }

    public static void main(String[] args) throws Exception {
        Collector<String[], Agg, Agg> collector = Collector.of(
                Agg::new,
                (a, parts) -> {
                    double t = Double.parseDouble(parts[1]);
                    a.min = Math.min(a.min, t);
                    a.max = Math.max(a.max, t);
                    a.sum += t;
                    a.count++;
                },
                (a, b) -> {
                    a.min = Math.min(a.min, b.min);
                    a.max = Math.max(a.max, b.max);
                    a.sum += b.sum;
                    a.count += b.count;
                    return a;
                });

        Map<String, Agg> result;
        try (Stream<String> lines = Files.lines(Path.of(args[0]))) {
            result = lines.map(line -> line.split(";"))
                    .collect(Collectors.groupingBy(p -> p[0], TreeMap::new, collector));
        }

        StringBuilder sb = new StringBuilder("{");
        result.forEach((name, a) -> {
            if (sb.length() > 1) sb.append(", ");
            sb.append(name)
                    .append('=')
                    .append(round(a.min))
                    .append('/')
                    .append(round(a.sum / a.count))
                    .append('/')
                    .append(round(a.max));
        });
        System.out.println(sb.append('}'));
    }

    static double round(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
