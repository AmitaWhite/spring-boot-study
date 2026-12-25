package com.example.demo.notes.obrc;

import java.io.RandomAccessFile;
import java.lang.ref.Reference;
import java.lang.reflect.Field;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import sun.misc.Unsafe;

/**
 * V5 — 바이트 하나씩이 아니라 8바이트(long)씩 처리한다. SWAR = SIMD Within A Register.
 * <ul>
 *   <li>Unsafe.getLong(주소) 로 매핑된 메모리를 직접 읽는다 → ByteBuffer 의 범위 검사가 없다</li>
 *   <li>';' 찾기: 8바이트를 한 번에 비교하는 비트 연산 (분기 없이 "어느 바이트가 ';' 인가")</li>
 *   <li>해시도 8바이트 단위로 섞는다</li>
 *   <li>기온 파싱: 형식이 X.X / XX.X / -X.X / -XX.X 넷뿐인 것을 이용해 분기 없이 곱셈 한 번으로.
 *       이 기법은 1BRC 저장소의 merykitty 제출(Apache-2.0)에서 널리 알려진 것이다.
 *       동작 원리는 docs/notes/one-billion-rows/concept.md 에서 비트 단위로 풀어 둔다.</li>
 * </ul>
 * 주의: Unsafe 는 범위 검사가 없다. 주소를 잘못 계산하면 예외가 아니라 JVM 이 죽는다.
 */
public class V5Swar {

    static final Unsafe U;
    static final long ADDRESS_OFFSET;

    static {
        try {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            U = (Unsafe) f.get(null);
            // MappedByteBuffer 가 가리키는 메모리 주소는 java.nio.Buffer.address 필드에 있다
            ADDRESS_OFFSET = U.objectFieldOffset(java.nio.Buffer.class.getDeclaredField("address"));
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    static final long CHUNK = 32L << 20;
    static final int OVERLAP = 128; // 조각 끝 너머를 8바이트씩 읽어도 안전하도록 더 매핑
    static final long SEMIS = 0x3B3B3B3B3B3B3B3BL; // ';' 여덟 개
    static final long ONES = 0x0101010101010101L;
    static final long HIGHS = 0x8080808080808080L;

    /** 집계 테이블. 이름은 long 배열(8바이트 단위)로 저장해 비교도 8바이트씩. */
    static final class Table {
        static final int SIZE = 1 << 14;
        final long[][] keys = new long[SIZE][];
        final int[] lens = new int[SIZE];
        final int[] mins = new int[SIZE], maxs = new int[SIZE];
        final long[] sums = new long[SIZE], counts = new long[SIZE];

        void add(long addr, int len, int hash, int t) {
            int i = hash & (SIZE - 1);
            while (true) {
                long[] k = keys[i];
                if (k == null) {
                    keys[i] = copyKey(addr, len);
                    lens[i] = len;
                    mins[i] = t;
                    maxs[i] = t;
                    sums[i] = t;
                    counts[i] = 1;
                    return;
                }
                if (lens[i] == len && sameKey(k, addr, len)) {
                    if (t < mins[i]) mins[i] = t;
                    if (t > maxs[i]) maxs[i] = t;
                    sums[i] += t;
                    counts[i]++;
                    return;
                }
                i = (i + 1) & (SIZE - 1);
            }
        }

        /** slowLine 용: 이름을 이미 long 배열로 만들어 둔 경우 (매핑 밖을 읽지 않으려고) */
        void addWords(long[] words, int len, int hash, int t) {
            int n = (len + 7) >>> 3;
            int i = hash & (SIZE - 1);
            while (true) {
                long[] k = keys[i];
                if (k == null) {
                    keys[i] = java.util.Arrays.copyOf(words, n);
                    lens[i] = len;
                    mins[i] = t;
                    maxs[i] = t;
                    sums[i] = t;
                    counts[i] = 1;
                    return;
                }
                if (lens[i] == len && java.util.Arrays.equals(k, 0, n, words, 0, n)) {
                    if (t < mins[i]) mins[i] = t;
                    if (t > maxs[i]) maxs[i] = t;
                    sums[i] += t;
                    counts[i]++;
                    return;
                }
                i = (i + 1) & (SIZE - 1);
            }
        }

        static long[] copyKey(long addr, int len) {
            long[] k = new long[(len + 7) >>> 3];
            for (int w = 0; w < k.length; w++) k[w] = wordAt(addr, len, w);
            return k;
        }

        static boolean sameKey(long[] k, long addr, int len) {
            for (int w = 0; w < k.length; w++) {
                if (k[w] != wordAt(addr, len, w)) return false;
            }
            return true;
        }

        /** 이름의 w번째 8바이트. 마지막 조각은 이름 밖의 바이트를 0으로 지운다. */
        static long wordAt(long addr, int len, int w) {
            long v = U.getLong(addr + ((long) w << 3));
            int rest = len - (w << 3);
            return rest >= 8 ? v : v & ((1L << (rest << 3)) - 1);
        }

        void mergeInto(TreeMap<String, V1Bytes.Agg> out) {
            for (int i = 0; i < SIZE; i++) {
                if (keys[i] == null) continue;
                byte[] b = new byte[lens[i]];
                for (int j = 0; j < b.length; j++) b[j] = (byte) (keys[i][j >>> 3] >>> ((j & 7) << 3));
                V1Bytes.Agg a = out.computeIfAbsent(new String(b, StandardCharsets.UTF_8), x -> new V1Bytes.Agg());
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
        long size;
        try (RandomAccessFile f = new RandomAccessFile(path, "r")) {
            size = f.length();
        }
        long[] bounds = V2Parallel.chunkBounds(path, (int) Math.max(1, (size + CHUNK - 1) / CHUNK));
        AtomicInteger next = new AtomicInteger();

        List<Table> tables = new ArrayList<>();
        List<Thread> workers = new ArrayList<>();
        try (FileChannel ch = new RandomAccessFile(path, "r").getChannel()) {
            for (int i = 0; i < threads; i++) {
                Table tb = new Table();
                tables.add(tb);
                workers.add(Thread.ofPlatform().start(() -> {
                    int c;
                    while ((c = next.getAndIncrement()) < bounds.length - 1) {
                        work(ch, size, bounds[c], bounds[c + 1], tb);
                    }
                }));
            }
            for (Thread t : workers) t.join();
        }

        TreeMap<String, V1Bytes.Agg> merged = new TreeMap<>();
        for (Table tb : tables) tb.mergeInto(merged);
        V1Bytes.print(merged);
    }

    static void work(FileChannel ch, long fileSize, long from, long to, Table table) {
        if (to <= from) return;
        MappedByteBuffer bb;
        try {
            bb = ch.map(FileChannel.MapMode.READ_ONLY, from, Math.min(to - from + OVERLAP, fileSize - from));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        long base = U.getLong(bb, ADDRESS_OFFSET);
        long end = base + (to - from); // 이 조각이 맡은 줄은 여기까지
        long safe = base + bb.limit() - OVERLAP; // 여기 전까지는 8바이트씩 읽어도 매핑 안
        long p = base;
        while (p < end) {
            p = p < safe ? fastLine(p, table) : slowLine(p, table);
        }
        Reference.reachabilityFence(bb); // 다 읽기 전에 GC 가 매핑을 풀지 않게
    }

    /** 한 줄 처리, 다음 줄 시작 주소를 돌려준다. */
    static long fastLine(long start, Table table) {
        long p = start;
        long h = 0;
        while (true) {
            long w = U.getLong(p);
            long x = w ^ SEMIS; // ';' 인 바이트만 0이 된다
            long m = (x - ONES) & ~x & HIGHS; // 0인 바이트 자리에 최상위 비트가 켜진다
            if (m != 0) {
                int k = Long.numberOfTrailingZeros(m) >>> 3; // 이 8바이트 중 ';' 앞 바이트 수
                h = (h ^ (w & ((1L << (k << 3)) - 1))) * 0x9E3779B97F4A7C15L;
                p += k;
                break;
            }
            h = (h ^ w) * 0x9E3779B97F4A7C15L;
            p += 8;
        }
        int len = (int) (p - start);
        int hash = (int) (h ^ (h >>> 29) ^ (h >>> 47));

        // ---- 기온: ';' 다음 8바이트를 한 번에 ----
        long word = U.getLong(p + 1);
        int dot = Long.numberOfTrailingZeros(~word & 0x10101000L); // '.' 의 비트 위치
        long signed = (~word << 59) >> 63; // '-' 면 -1, 아니면 0
        long designMask = ~(signed & 0xFF);
        long digits = ((word & designMask) << (28 - dot)) & 0x0F000F0F00L;
        long abs = ((digits * 0x640a0001L) >>> 32) & 0x3FF;
        int t = (int) ((abs ^ signed) - signed);

        table.add(start, len, hash, t);
        return p + 1 + (dot >>> 3) + 3;
    }

    /** 매핑 끝 근처: 8바이트를 넘겨 읽지 않도록 한 바이트씩. 해시·키는 fastLine 과 같게 만든다. */
    static long slowLine(long start, Table table) {
        long[] words = new long[16]; // 이름 최대 128바이트 가정 (끝부분 몇 줄만 지나감)
        long p = start;
        long h = 0;
        int nw = 0;
        while (true) {
            long w = 0;
            int k = 0;
            for (; k < 8; k++) {
                byte b = U.getByte(p + k);
                if (b == ';') break;
                w |= (b & 0xFFL) << (k << 3);
            }
            h = (h ^ w) * 0x9E3779B97F4A7C15L;
            if (k > 0) words[nw++] = w;
            if (k < 8) {
                p += k;
                break;
            }
            p += 8;
        }
        int len = (int) (p - start);
        int hash = (int) (h ^ (h >>> 29) ^ (h >>> 47));
        p++;
        boolean neg = U.getByte(p) == '-';
        if (neg) p++;
        int t = 0;
        byte b;
        while ((b = U.getByte(p++)) != '\n') {
            if (b != '.') t = t * 10 + (b - '0');
        }
        table.addWords(words, len, hash, neg ? -t : t);
        return p;
    }
}
