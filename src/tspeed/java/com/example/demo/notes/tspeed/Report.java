package com.example.demo.notes.tspeed;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 테스트 · 리스너가 남기는 메모와, 테스트 클래스마다 쓴 컨텍스트 번호. TspeedLab 이 찍는다. */
public final class Report {

    private static final Map<String, List<String>> notes = new LinkedHashMap<>();
    private static final Map<String, List<Integer>> used = new LinkedHashMap<>();
    private static String current = "";

    private Report() {}

    static synchronized void startClass(String className) {
        current = className;
    }

    /** 테스트 안에서 부른다. 출력의 클래스 줄 아래에 "· 메모"로 찍힌다. */
    public static synchronized void note(String text) {
        notes.computeIfAbsent(current, k -> new ArrayList<>()).add(text);
    }

    static synchronized void used(String className, int contextId) {
        List<Integer> ids = used.computeIfAbsent(className, k -> new ArrayList<>());
        if (ids.isEmpty() || ids.get(ids.size() - 1) != contextId) {
            ids.add(contextId);
        }
    }

    static synchronized List<String> notesOf(String className) {
        return notes.getOrDefault(className, List.of());
    }

    static synchronized List<Integer> usedBy(String className) {
        return used.getOrDefault(className, List.of());
    }
}
