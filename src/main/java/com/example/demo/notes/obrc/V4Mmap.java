package com.example.demo.notes.obrc;

import java.io.RandomAccessFile;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * V4 — 읽기 방식을 바꾼다: read() 로 힙 배열에 복사하지 않고 파일을 메모리에 매핑(mmap)한다.
 * <ul>
 *   <li>OS 페이지 캐시의 페이지를 프로세스 주소 공간에 그대로 붙인다 → 커널→힙 복사가 없다</li>
 *   <li>파일을 스레드 수보다 잘게(32MB) 나누고, 스레드가 다음 조각을 가져간다 (일 나눠 갖기)
 *       → 먼저 끝난 스레드가 놀지 않는다</li>
 *   <li>집계 테이블은 V3 그대로</li>
 * </ul>
 */
public class V4Mmap {

    static final long CHUNK = 32L << 20;

    public static void main(String[] args) throws Exception {
        String path = args[0];
        int threads = args.length > 1
                ? Integer.parseInt(args[1])
                : Runtime.getRuntime().availableProcessors();
        long size;
        try (RandomAccessFile f = new RandomAccessFile(path, "r")) {
            size = f.length();
        }
        long[] bounds = V2Parallel.chunkBounds(path, (int) Math.max(1, (size + CHUNK - 1) / CHUNK));
        AtomicInteger next = new AtomicInteger();

        List<V3OwnHashTable.Table> tables = new ArrayList<>();
        List<Thread> workers = new ArrayList<>();
        try (FileChannel ch = new RandomAccessFile(path, "r").getChannel()) {
            for (int i = 0; i < threads; i++) {
                V3OwnHashTable.Table tb = new V3OwnHashTable.Table();
                tables.add(tb);
                workers.add(Thread.ofPlatform().start(() -> {
                    byte[] name = new byte[128]; // 이름을 잠깐 옮겨 둘 자리 (재사용)
                    int c;
                    while ((c = next.getAndIncrement()) < bounds.length - 1) {
                        work(ch, bounds[c], bounds[c + 1], tb, name);
                    }
                }));
            }
            for (Thread t : workers) t.join();
        }

        TreeMap<String, V1Bytes.Agg> merged = new TreeMap<>();
        for (V3OwnHashTable.Table tb : tables) tb.mergeInto(merged);
        V1Bytes.print(merged);
    }

    static void work(FileChannel ch, long from, long to, V3OwnHashTable.Table table, byte[] name) {
        if (to <= from) return;
        MappedByteBuffer bb;
        try {
            bb = ch.map(FileChannel.MapMode.READ_ONLY, from, to - from);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        int end = bb.limit();
        int pos = 0;
        while (pos < end) {
            int hash = 0, len = 0;
            byte b;
            while ((b = bb.get(pos++)) != ';') {
                name[len++] = b;
                hash = 31 * hash + b;
            }
            boolean neg = bb.get(pos) == '-';
            if (neg) pos++;
            int t = 0;
            while ((b = bb.get(pos++)) != '\n') {
                if (b != '.') t = t * 10 + (b - '0');
            }
            table.add(name, 0, len, hash ^ (hash >>> 16), neg ? -t : t);
        }
    }
}
