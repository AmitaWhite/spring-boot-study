package com.example.demo.notes.obrc;

import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * V2 — V1 의 파싱 그대로, 파일을 코어 수만큼 잘라 스레드로 나눠 읽는다.
 * <ul>
 *   <li>자르는 지점은 줄 경계로 맞춘다 (잘린 지점에서 다음 '\n' 까지 밀기)</li>
 *   <li>스레드마다 자기 HashMap → 공유 자료구조·잠금이 없다. 끝에 한 번 합친다</li>
 * </ul>
 */
public class V2Parallel {

    public static void main(String[] args) throws Exception {
        String path = args[0];
        int threads = args.length > 1
                ? Integer.parseInt(args[1])
                : Runtime.getRuntime().availableProcessors();
        long[] bounds = chunkBounds(path, threads);

        List<Map<String, V1Bytes.Agg>> partials = new ArrayList<>();
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Map<String, V1Bytes.Agg> m = new HashMap<>();
            partials.add(m);
            long from = bounds[i], to = bounds[i + 1];
            workers.add(Thread.ofPlatform().start(() -> work(path, from, to, m)));
        }
        for (Thread t : workers) t.join();

        Map<String, V1Bytes.Agg> merged = new HashMap<>();
        for (Map<String, V1Bytes.Agg> m : partials) {
            m.forEach((k, a) -> merged.merge(k, a, (x, y) -> {
                x.min = Math.min(x.min, y.min);
                x.max = Math.max(x.max, y.max);
                x.sum += y.sum;
                x.count += y.count;
                return x;
            }));
        }
        V1Bytes.print(merged);
    }

    /** 파일을 n 조각으로. 각 경계는 그 위치 다음 '\n' 바로 뒤로 민다. */
    static long[] chunkBounds(String path, int n) throws Exception {
        try (RandomAccessFile f = new RandomAccessFile(path, "r")) {
            long size = f.length();
            long[] b = new long[n + 1];
            b[n] = size;
            for (int i = 1; i < n; i++) {
                long p = Math.max(size / n * i, b[i - 1]);
                f.seek(p);
                while (p < size && f.read() != '\n') p++;
                b[i] = Math.min(p + 1, size);
            }
            return b;
        }
    }

    static void work(String path, long from, long to, Map<String, V1Bytes.Agg> map) {
        try (FileChannel ch = new RandomAccessFile(path, "r").getChannel()) {
            ByteBuffer bb = ByteBuffer.allocate(1 << 20);
            byte[] buf = bb.array();
            long filePos = from;
            int filled = 0;
            while (filePos < to) {
                bb.limit((int) Math.min(buf.length, filled + (to - filePos)));
                bb.position(filled);
                int n = ch.read(bb, filePos);
                if (n <= 0) break;
                filePos += n;
                filled += n;
                int pos = 0;
                int lastNl = V1Bytes.lastIndexOf(buf, filled, (byte) '\n');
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
                    map.computeIfAbsent(name, k -> new V1Bytes.Agg()).add(neg ? -t : t);
                    pos = p + 1;
                }
                int rest = filled - pos;
                System.arraycopy(buf, pos, buf, 0, rest);
                filled = rest;
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
