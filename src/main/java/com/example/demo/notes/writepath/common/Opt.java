package com.example.demo.notes.writepath.common;

import java.util.HashMap;
import java.util.Map;

/** --wp.키=값 꼴의 실행 인자. */
public final class Opt {

    private final Map<String, String> m = new HashMap<>();

    public Opt(String[] args) {
        for (String a : args) {
            if (a.startsWith("--wp.") && a.contains("=")) {
                int i = a.indexOf('=');
                m.put(a.substring(5, i), a.substring(i + 1));
            }
        }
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
