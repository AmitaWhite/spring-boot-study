package com.example.demo.notes.writepath.common;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.Random;
import java.util.UUID;

/**
 * 비교할 PK 다섯 가지와, 각 PK 값을 만드는 생성기.
 *
 * - AI: BIGINT AUTO_INCREMENT. 값은 DB가 정한다(INSERT 에서 id 를 빼고 보낸다).
 * - TSID: 앱이 만드는 시간순 BIGINT. 41비트 ms + 22비트 순번 (Snowflake · TSID 흉내).
 * - V7: UUIDv7 (RFC 9562). 48비트 ms + 같은 ms 안에서 1씩 오르는 12비트 순번(6.2절 방법 1) + 62비트 난수.
 * - V4: UUIDv4 (122비트 난수) 를 BINARY(16) 에.
 * - V4_CHAR: 같은 UUIDv4 를 문자열 36자로 CHAR(36) 에.
 *
 * JDK 21 에는 UUIDv7 생성기가 없어서 직접 만든다. 생성기 하나는 스레드 하나가 쓴다.
 */
public enum Ids {
    AI("BIGINT AUTO_INCREMENT", "① auto_increment"),
    TSID("BIGINT", "② 시간순 BIGINT"),
    V7("BINARY(16)", "③ UUIDv7"),
    V4("BINARY(16)", "④ UUIDv4"),
    V4_CHAR("CHAR(36) CHARACTER SET ascii", "⑤ UUIDv4 문자열");

    public final String sqlType;
    public final String label;

    Ids(String sqlType, String label) {
        this.sqlType = sqlType;
        this.label = label;
    }

    public static Ids of(String s) {
        return switch (s.strip().toLowerCase()) {
            case "ai" -> AI;
            case "tsid" -> TSID;
            case "v7" -> V7;
            case "v4" -> V4;
            case "v4char", "char" -> V4_CHAR;
            default -> throw new IllegalArgumentException("모르는 PK: " + s);
        };
    }

    /** 스레드마다 하나씩 만든다. */
    public Gen gen(long seed) {
        return new Gen(this, seed);
    }

    public static final class Gen {
        private final Ids kind;
        private final Random rnd;
        private final SecureRandom secure = new SecureRandom();
        private long lastMs = -1;
        private int seq;

        Gen(Ids kind, long seed) {
            this.kind = kind;
            this.rnd = new Random(seed);
        }

        /** JDBC 에 넣을 값 (AI 는 null — 쓰지 않는다). */
        public Object next() {
            return switch (kind) {
                case AI -> null;
                case TSID -> tsid();
                case V7 -> v7();
                case V4 -> bytes(UUID.randomUUID());
                case V4_CHAR -> UUID.randomUUID().toString();
            };
        }

        static final long EPOCH = 1_577_836_800_000L; // 2020-01-01T00:00:00Z

        private long tsid() {
            long ms = System.currentTimeMillis();
            if (ms == lastMs) {
                if (++seq >= (1 << 22)) { // 1ms 에 400만 개를 넘으면 다음 ms 를 기다린다
                    while ((ms = System.currentTimeMillis()) == lastMs) {
                        Thread.onSpinWait();
                    }
                    seq = 0;
                }
            } else {
                seq = 0;
            }
            lastMs = ms;
            return ((ms - EPOCH) << 22) | seq;
        }

        private byte[] v7() {
            long ms = System.currentTimeMillis();
            if (ms == lastMs) {
                if (++seq >= (1 << 12)) {
                    while ((ms = System.currentTimeMillis()) == lastMs) {
                        Thread.onSpinWait();
                    }
                    seq = secure.nextInt(1 << 11); // 새 ms 의 순번은 난수에서 시작 (넘침 여유를 남긴다)
                }
            } else {
                seq = secure.nextInt(1 << 11);
            }
            lastMs = ms;
            long hi = (ms << 16) | (0x7L << 12) | seq; // 48비트 시각 · 버전 7 · 12비트 순번
            long lo = (secure.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L; // 변형 10 + 62비트 난수
            return ByteBuffer.allocate(16).putLong(hi).putLong(lo).array();
        }

        private static byte[] bytes(UUID u) {
            return ByteBuffer.allocate(16)
                    .putLong(u.getMostSignificantBits())
                    .putLong(u.getLeastSignificantBits())
                    .array();
        }

        /** 행의 나머지 값에 쓰는 난수 (시드 고정). */
        public Random rnd() {
            return rnd;
        }
    }
}
