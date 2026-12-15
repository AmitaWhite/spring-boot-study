package com.example.demo.notes.deploy.common;

import java.util.HashMap;
import java.util.Map;

/** --dl.키=값 꼴의 실행 인자. */
public final class Opt {

    private final Map<String, String> m = new HashMap<>();

    public Opt(String[] args) {
        for (String a : args) {
            if (a.startsWith("--dl.") && a.contains("=")) {
                int i = a.indexOf('=');
                String k = a.substring(5, i);
                String v = a.substring(i + 1);
                // --dl.server 는 여러 번 줄 수 있다 (쉼표로 이어 붙임)
                m.merge(k, v, (x, y) -> k.equals("server") ? x + "," + y : y);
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
