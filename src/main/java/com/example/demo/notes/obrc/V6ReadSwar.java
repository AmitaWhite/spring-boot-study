package com.example.demo.notes.obrc;

import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * V6 — V5 의 SWAR 파싱은 그대로, 파일을 mmap 대신 read() 로 direct 버퍼에 읽어 온다.
 * <p>
 * 왜? 파일이 RAM 보다 크면(10억 행 = 13.3GB, RAM 8GB) mmap 은 페이지마다 page fault 가 나고
 * 커널이 그때그때 디스크에서 채워 넣는다. read() 는 큰 덩어리를 한 번의 시스템 콜로 복사한다.
 * 파일이 페이지 캐시에 다 들어가는 1억 행에서는 둘이 비슷하고, 넘치는 10억 행에서 차이가 난다.
 * <p>
 * 덤: 버퍼를 (조각 + 여유분) 크기로 직접 잡으므로 8바이트씩 조금 넘겨 읽어도 항상 버퍼 안이다.
 * 그래서 V5 의 slowLine(매핑 끝 처리)이 필요 없다.
 */
public class V6ReadSwar {

    static final long CHUNK = 32L << 20;
    static final int SLACK = 4096;          // 줄 경계로 조각이 조금 길어지는 몫 + 8바이트 넘겨 읽기 여유

    public static void main(String[] args) throws Exception {
        String path = args[0];
        int threads = args.length > 1 ? Integer.parseInt(args[1])
                : Runtime.getRuntime().availableProcessors();
        long size;
        try (RandomAccessFile f = new RandomAccessFile(path, "r")) {
            size = f.length();
        }
        long[] bounds = V2Parallel.chunkBounds(path, (int) Math.max(1, (size + CHUNK - 1) / CHUNK));
        AtomicInteger next = new AtomicInteger();

        List<V5Swar.Table> tables = new ArrayList<>();
        List<Thread> workers = new ArrayList<>();
        try (FileChannel ch = new RandomAccessFile(path, "r").getChannel()) {
            for (int i = 0; i < threads; i++) {
                V5Swar.Table tb = new V5Swar.Table();
                tables.add(tb);
                workers.add(Thread.ofPlatform().start(() -> {
                    // 스레드마다 버퍼 하나를 계속 재사용한다 (힙 밖 메모리, GC 대상 아님)
                    ByteBuffer buf = ByteBuffer.allocateDirect((int) CHUNK + SLACK);
                    long base = V5Swar.U.getLong(buf, V5Swar.ADDRESS_OFFSET);
                    int c;
                    while ((c = next.getAndIncrement()) < bounds.length - 1) {
                        work(ch, buf, base, bounds[c], bounds[c + 1], tb);
                    }
                }));
            }
            for (Thread t : workers) t.join();
        }

        TreeMap<String, V1Bytes.Agg> merged = new TreeMap<>();
        for (V5Swar.Table tb : tables) tb.mergeInto(merged);
        V1Bytes.print(merged);
    }

    static void work(FileChannel ch, ByteBuffer buf, long base, long from, long to, V5Swar.Table table) {
        int len = (int) (to - from);
        if (len <= 0) return;
        if (len > CHUNK + SLACK - 64) throw new IllegalStateException("조각이 버퍼보다 큼: " + len);
        buf.clear().limit(len);
        try {
            long pos = from;
            while (buf.hasRemaining()) {
                int n = ch.read(buf, pos);             // 위치 지정 read: 스레드끼리 채널 위치를 공유하지 않는다
                if (n < 0) throw new IllegalStateException("파일이 예상보다 짧음");
                pos += n;
            }
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
        long p = base;
        long end = base + len;
        while (p < end) {
            p = V5Swar.fastLine(p, table);
        }
    }
}
