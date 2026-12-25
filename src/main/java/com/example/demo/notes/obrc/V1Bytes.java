package com.example.demo.notes.obrc;

import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * V1 — 한 스레드 그대로, "일" 자체를 줄인다.
 * <ul>
 *   <li>줄마다 String 을 만들지 않는다: 바이트 배열을 직접 훑는다</li>
 *   <li>split(정규식 엔진 + 배열) 대신 ';' 를 직접 찾는다</li>
 *   <li>Double.parseDouble 대신 "소수 한 자리"라는 형식을 이용해 정수(0.1 단위)로 읽는다</li>
 *   <li>스트림·Collector 대신 HashMap + 고칠 수 있는 집계 객체</li>
 * </ul>
 * 남은 낭비: 관측소 이름은 여전히 줄마다 new String (HashMap 키로 쓰려고).
 */
public class V1Bytes {

    static final class Agg {
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        long sum, count;

        void add(int t) {
            if (t < min) min = t;
            if (t > max) max = t;
            sum += t;
            count++;
        }
    }

    public static void main(String[] args) throws Exception {
        Map<String, Agg> map = new HashMap<>();
        byte[] buf = new byte[1 << 20];
        int filled = 0;
        try (InputStream in = new FileInputStream(args[0])) {
            int n;
            while ((n = in.read(buf, filled, buf.length - filled)) > 0) {
                filled += n;
                int pos = 0;
                int lastNl = lastIndexOf(buf, filled, (byte) '\n');
                while (pos <= lastNl) {
                    int semi = pos;
                    while (buf[semi] != ';') semi++;
                    String name = new String(buf, pos, semi - pos, StandardCharsets.UTF_8);

                    int p = semi + 1;
                    boolean neg = buf[p] == '-';
                    if (neg) p++;
                    int t = 0;
                    while (buf[p] != '\n') {
                        if (buf[p] != '.') t = t * 10 + (buf[p] - '0');
                        p++;
                    }
                    map.computeIfAbsent(name, k -> new Agg()).add(neg ? -t : t);
                    pos = p + 1;
                }
                // 버퍼 끝에 걸친 반쪽 줄은 앞으로 옮겨 다음 읽기와 이어 붙인다
                int rest = filled - pos;
                System.arraycopy(buf, pos, buf, 0, rest);
                filled = rest;
            }
        }
        print(map);
    }

    static int lastIndexOf(byte[] b, int len, byte v) {
        for (int i = len - 1; i >= 0; i--) if (b[i] == v) return i;
        return -1;
    }

    static void print(Map<String, Agg> map) {
        StringBuilder sb = new StringBuilder("{");
        new TreeMap<>(map).forEach((name, a) -> {
            if (sb.length() > 1) sb.append(", ");
            sb.append(name)
                    .append('=')
                    .append(a.min / 10.0)
                    .append('/')
                    .append(Math.round((double) a.sum / a.count) / 10.0)
                    .append('/')
                    .append(a.max / 10.0);
        });
        System.out.println(sb.append('}'));
    }
}
