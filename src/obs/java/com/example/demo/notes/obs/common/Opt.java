package com.example.demo.notes.obs.common;

import java.util.HashMap;
import java.util.Map;

/** --ob.키=값 꼴의 실행 인자. */
public final class Opt {

    private final Map<String, String> m = new HashMap<>();

    private static final java.util.Set<String> LISTS = java.util.Set.of("conds", "conds4", "pairs");

    public Opt(String[] args) {
        for (String a : args) {
            if (a.startsWith("--ob.") && a.contains("=")) {
                int i = a.indexOf('=');
                String k = a.substring(5, i);
                String v = a.substring(i + 1);
                // 목록 값(conds · conds4 · pairs)은 여러 번 주면 쉼표로 잇는다: 긴 목록을 여러 줄로 나눠 쓸 수 있게
                if (LISTS.contains(k) && m.containsKey(k)) {
                    v = m.get(k) + "," + v;
                }
                m.put(k, v);
            }
        }
    }

    public static Map<String, String> parse(String[] args) {
        return new HashMap<>(new Opt(args).m);
    }

    public double d(String key, double def) {
        return m.containsKey(key) ? Double.parseDouble(m.get(key)) : def;
    }

    public String str(String key, String def) {
        return m.getOrDefault(key, def);
    }

    public int i(String key, int def) {
        return m.containsKey(key) ? Integer.parseInt(m.get(key)) : def;
    }

    public boolean has(String key) {
        return m.containsKey(key);
    }
}
