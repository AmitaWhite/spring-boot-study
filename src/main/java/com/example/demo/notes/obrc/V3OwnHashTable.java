package com.example.demo.notes.obrc;

import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;

/**
 * V3 — V2 에서 "줄마다 new String" 을 없앤다.
 * <ul>
 *   <li>이름 바이트를 훑으면서 해시를 같이 계산한다 (두 번 읽지 않는다)</li>
 *   <li>직접 만든 열린 주소법(open addressing) 해시 테이블에 바이트 그대로 찾는다</li>
 *   <li>처음 보는 이름일 때만 byte[] 를 복사해 둔다 → 1억 줄에 할당은 관측소 수만큼</li>
 * </ul>
 */
public class V3OwnHashTable {

    /** 관측소 이름(바이트) → 집계. 크기는 2의 거듭제곱, 충돌하면 다음 칸. */
    static final class Table {
        static final int SIZE = 1 << 14; // 16,384칸 (관측소 최대 1만 개 가정)
        final byte[][] names = new byte[SIZE][];
        final int[] hashes = new int[SIZE];
        final int[] mins = new int[SIZE], maxs = new int[SIZE];
        final long[] sums = new long[SIZE], counts = new long[SIZE];

        void add(byte[] buf, int off, int len, int hash, int t) {
            int i = hash & (SIZE - 1);
            while (true) {
                byte[] n = names[i];
                if (n == null) { // 처음 보는 이름: 여기서만 할당
                    names[i] = Arrays.copyOfRange(buf, off, off + len);
                    hashes[i] = hash;
                    mins[i] = t;
                    maxs[i] = t;
                    sums[i] = t;
                    counts[i] = 1;
                    return;
                }
                if (hashes[i] == hash && n.length == len && Arrays.equals(n, 0, len, buf, off, off + len)) {
                    if (t < mins[i]) mins[i] = t;
                    if (t > maxs[i]) maxs[i] = t;
                    sums[i] += t;
                    counts[i]++;
                    return;
                }
                i = (i + 1) & (SIZE - 1);
            }
        }

        void mergeInto(TreeMap<String, V1Bytes.Agg> out) {
            for (int i = 0; i < SIZE; i++) {
                if (names[i] == null) continue;
                V1Bytes.Agg a =
                        out.computeIfAbsent(new String(names[i], StandardCharsets.UTF_8), k -> new V1Bytes.Agg());
                a.min = Math.min(a.min, mins[i]);
                a.max = Math.max(a.max, maxs[i]);
                a.sum += sums[i];
                a.count += counts[i];
            }
        }
    }

    public static void main(String[] args) throws Exception {
        String path = args[0];
        int threads = args.length > 1
                ? Integer.parseInt(args[1])
                : Runtime.getRuntime().availableProcessors();
        long[] bounds = V2Parallel.chunkBounds(path, threads);

        List<Table> tables = new ArrayList<>();
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Table tb = new Table();
            tables.add(tb);
            long from = bounds[i], to = bounds[i + 1];
            workers.add(Thread.ofPlatform().start(() -> work(path, from, to, tb)));
        }
        for (Thread t : workers) t.join();

        TreeMap<String, V1Bytes.Agg> merged = new TreeMap<>();
        for (Table tb : tables) tb.mergeInto(merged);
        V1Bytes.print(merged);
    }

    static void work(String path, long from, long to, Table table) {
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
                    int hash = 0;
                    int semi = pos;
                    byte b;
                    while ((b = buf[semi]) != ';') { // 훑으면서 해시
                        hash = 31 * hash + b;
                        semi++;
                    }
                    int p = semi + 1;
                    boolean neg = buf[p] == '-';
                    if (neg) p++;
                    int t = 0;
                    while (buf[p] != '\n') {
                        if (buf[p] != '.') t = t * 10 + (buf[p] - '0');
                        p++;
                    }
                    table.add(buf, pos, semi - pos, hash ^ (hash >>> 16), neg ? -t : t);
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
