package com.example.demo.notes.sieve.common;

import java.util.HashMap;
import java.util.Map;

/** --sv.키=값 꼴의 실행 인자. */
public final class Opt {

    private final Map<String, String> m = new HashMap<>();

    public Opt(String[] args) {
        for (String a : args) {
            if (a.startsWith("--sv.") && a.contains("=")) {
                int i = a.indexOf('=');
                m.put(a.substring(5, i), a.substring(i + 1));
            }
        }
    }

    public double d(String key, double def) {
        return m.containsKey(key) ? Double.parseDouble(m.get(key)) : def;
    }

    public String str(String key, String def) {
        return m.getOrDefault(key, def);
    }

    public int i(String key, int def) {
        return m.containsKey(key) ? Integer.parseInt(m.get(key).replace("_", "")) : def;
    }
}
