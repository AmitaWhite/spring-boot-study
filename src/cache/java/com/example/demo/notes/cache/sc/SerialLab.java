package com.example.demo.notes.cache.sc;

import com.example.demo.notes.cache.app.Boot;
import com.example.demo.notes.cache.app.Product;
import com.example.demo.notes.cache.app.QueryCounter;
import com.example.demo.notes.cache.common.Box;
import com.example.demo.notes.cache.common.Text;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.ByteArrayCodec;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.JdkSerializationRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializer;

/**
 * S3 직렬화 — 캐시에 들어가는 바이트와, 클래스가 바뀐 채 배포했을 때.
 *
 * 1. 같은 값의 크기와 왕복(직렬화 + 역직렬화) 시간: JDK 직렬화(Boot 기본) vs JSON(GenericJackson2Json)
 * 2. 배포 흉내: 옛 클래스(ser.a)로 저장한 바이트에서 클래스 이름만 새 클래스(ser.b · c · d)로 바꿔 읽는다.
 *    패키지 이름 길이가 같아서 바이트 안의 이름만 바꾸면 "옛 캐시 값을 새 코드가 읽는" 상황이 된다.
 * 3. 타입 정보 없는 JSON 직렬화기로 읽으면
 * 4. Spring @Cacheable 에서 역직렬화가 실패하면 요청은 어떻게 되나, 로컬 캐시는 참조를 돌려준다
 */
public final class SerialLab {

    private SerialLab() {}

    public static void main(String[] args) {
        Box.up();
        sizeAndSpeed();
        versions();
        untyped();
        inSpring();
    }

    static Product product(long id) {
        Product p = new Product();
        p.setId(id);
        p.setName("product-" + id);
        p.setPrice((int) (1000 + (id * 37) % 9000));
        p.setStock((int) (id % 500));
        p.setCategory("cat-" + id % 50);
        p.setVersion(0);
        p.setUpdatedAt(LocalDateTime.of(2026, 12, 1, 0, 0));
        return p;
    }

    static GenericJackson2JsonRedisSerializer jsonWithTime() {
        return new GenericJackson2JsonRedisSerializer().configure(m -> m.registerModule(new JavaTimeModule()));
    }

    static void sizeAndSpeed() {
        List<Product> list = new ArrayList<>();
        for (long i = 1; i <= 100; i++) {
            list.add(product(i * 50 + 1));
        }
        Object[] values = {product(1), new ArrayList<>(list)};
        String[] vnames = {"Product 1개", "List<Product> 100개"};
        Map<String, RedisSerializer<Object>> sers = new java.util.LinkedHashMap<>();
        sers.put("JDK 직렬화 (Boot 기본)", new JdkSerializationRedisSerializer(SerialLab.class.getClassLoader()));
        sers.put("JSON (GenericJackson2Json 기본)", new GenericJackson2JsonRedisSerializer());
        sers.put("JSON + JavaTimeModule", jsonWithTime());

        RedisClient client = RedisClient.create("redis://127.0.0.1:" + Box.REDIS_PORT);
        try (StatefulRedisConnection<byte[], byte[]> c = client.connect(ByteArrayCodec.INSTANCE)) {
            System.out.println("## S3-1 크기와 왕복 시간 (직렬화 + 역직렬화, 워밍업 5만 번 뒤 2만 번 × 5회 중앙값)");
            System.out.println(Text.pad("값", 20) + Text.pad("직렬화기", 34) + Text.rpad("바이트", 8)
                    + Text.rpad("Redis 메모리", 13) + Text.rpad("µs/왕복", 10) + "  비고");
            for (int v = 0; v < values.length; v++) {
                for (var e : sers.entrySet()) {
                    Object val = values[v];
                    RedisSerializer<Object> s = e.getValue();
                    byte[] b;
                    try {
                        b = s.serialize(val);
                    } catch (Exception ex) {
                        System.out.println(Text.pad(vnames[v], 20) + Text.pad(e.getKey(), 34) + Text.rpad("-", 8)
                                + Text.rpad("-", 13) + Text.rpad("-", 10) + "  "
                                + ex.getClass().getSimpleName() + ": "
                                + KeyLab.first(rootMsg(ex)));
                        continue;
                    }
                    byte[] key = ("s3:" + v + ":" + e.getKey().hashCode()).getBytes(StandardCharsets.UTF_8);
                    c.sync().set(key, b);
                    Long mem = c.sync().memoryUsage(key);
                    int warm = 50_000;
                    int n = 20_000;
                    for (int i = 0; i < warm; i++) {
                        s.deserialize(s.serialize(val));
                    }
                    List<Double> us = new ArrayList<>();
                    for (int r = 0; r < 5; r++) {
                        long t0 = System.nanoTime();
                        for (int i = 0; i < n; i++) {
                            s.deserialize(s.serialize(val));
                        }
                        us.add((System.nanoTime() - t0) / 1e3 / n);
                    }
                    System.out.println(Text.pad(vnames[v], 20)
                            + Text.pad(e.getKey(), 34)
                            + Text.rpad(String.format("%,d", b.length), 8)
                            + Text.rpad(String.format("%,d", mem), 13)
                            + Text.rpad(String.format("%.1f", Text.median(us)), 10));
                }
            }
        } finally {
            client.shutdown();
        }
        System.out.println();
    }

    /** 옛 클래스(ser.a)로 쓴 바이트를 새 클래스로 읽기. */
    static void versions() {
        System.out.println("## S3-2 클래스가 바뀐 채 배포 — 옛 캐시 값(ser.a, id=1 name=x price=1000)을 새 코드가 읽으면");
        String[] targets = {"b", "c", "d", "z"};
        String[] tnames = {"필드 추가(stock)", "필드 삭제(price)", "이름 변경(price → amount)", "패키지 이동(클래스 없음)"};
        String[] fams = {"JDK, serialVersionUID 없음", "JDK, serialVersionUID = 1L", "JSON (GenericJackson2Json)"};
        System.out.println(Text.pad("바뀐 것", 28) + fams[0] + " | " + fams[1] + " | " + fams[2]);
        for (int t = 0; t < targets.length; t++) {
            StringBuilder row = new StringBuilder(Text.pad(tnames[t], 28));
            for (int f = 0; f < fams.length; f++) {
                String cls = f == 1 ? "ItemU" : "ItemN";
                Object old = f == 1 ? newU() : newN();
                RedisSerializer<Object> s = f == 2
                        ? new GenericJackson2JsonRedisSerializer()
                        : new JdkSerializationRedisSerializer(SerialLab.class.getClassLoader());
                byte[] b = s.serialize(old);
                byte[] moved = replace(b, ".ser.a." + cls, ".ser." + targets[t] + "." + cls);
                String r;
                try {
                    Object got = s.deserialize(moved);
                    r = "읽힘 " + describe(got);
                } catch (Exception ex) {
                    r = "실패 " + rootName(ex);
                }
                row.append(f == 0 ? "" : " | ").append(r);
            }
            System.out.println(row);
        }
        System.out.println();
    }

    static com.example.demo.notes.cache.sc.ser.a.ItemN newN() {
        var x = new com.example.demo.notes.cache.sc.ser.a.ItemN();
        x.id = 1;
        x.name = "x";
        x.price = 1000;
        return x;
    }

    static com.example.demo.notes.cache.sc.ser.a.ItemU newU() {
        var x = new com.example.demo.notes.cache.sc.ser.a.ItemU();
        x.id = 1;
        x.name = "x";
        x.price = 1000;
        return x;
    }

    /** 읽힌 객체의 공개 필드를 "이름=값"으로. */
    static String describe(Object o) {
        StringBuilder sb = new StringBuilder("(");
        for (var f : o.getClass().getFields()) {
            try {
                sb.append(sb.length() > 1 ? " " : "")
                        .append(f.getName())
                        .append('=')
                        .append(f.get(o));
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        return sb.append(')').toString();
    }

    static byte[] replace(byte[] src, String from, String to) {
        byte[] f = from.getBytes(StandardCharsets.UTF_8);
        byte[] t = to.getBytes(StandardCharsets.UTF_8);
        if (f.length != t.length) {
            throw new IllegalArgumentException("길이가 달라 바꿀 수 없다");
        }
        byte[] out = src.clone();
        int hits = 0;
        outer:
        for (int i = 0; i + f.length <= out.length; i++) {
            for (int j = 0; j < f.length; j++) {
                if (out[i + j] != f[j]) {
                    continue outer;
                }
            }
            System.arraycopy(t, 0, out, i, t.length);
            hits++;
        }
        if (hits == 0) {
            throw new IllegalStateException("바이트 안에 " + from + " 이 없다");
        }
        return out;
    }

    /** 타입 정보 없는 JSON 직렬화기: 읽으면 무엇이 오나. */
    static void untyped() {
        System.out.println("## S3-3 타입 정보 없는 JSON 직렬화기(Jackson2JsonRedisSerializer<Object>)로 Product 를 읽으면");
        Jackson2JsonRedisSerializer<Object> s = new Jackson2JsonRedisSerializer<>(
                new com.fasterxml.jackson.databind.ObjectMapper().registerModule(new JavaTimeModule()), Object.class);
        byte[] b = s.serialize(product(1));
        Object got = s.deserialize(b);
        System.out.println("저장된 JSON: " + new String(b, StandardCharsets.UTF_8));
        System.out.println("읽힌 객체의 클래스: " + got.getClass().getName());
        try {
            Product p = (Product) got;
            System.out.println("Product 로 바꾸기: 성공 " + p);
        } catch (ClassCastException e) {
            System.out.println("Product 로 바꾸기: " + e.getClass().getSimpleName());
        }
        System.out.println();
    }

    /** Spring @Cacheable 안에서: 역직렬화 실패 · 로컬 캐시의 참조. */
    static void inSpring() {
        System.out.println("## S3-4 Spring @Cacheable 에서");
        Box.redisCli("FLUSHALL");
        Map<String, Object> p = Boot.base();
        p.put("spring.cache.type", "redis");
        try (ConfigurableApplicationContext ctx = Boot.start(p, false, NullLab.Plain.class)) {
            NullLab.Plain svc = ctx.getBean(NullLab.Plain.class);
            QueryCounter qc = ctx.getBean(QueryCounter.class);
            svc.find(1);
            // 캐시에 들어간 값을 "옛 클래스로 쓴 값"처럼 망가뜨린다: 클래스 이름의 한 글자를 바꿔 없는 클래스로
            RedisClient client = RedisClient.create("redis://127.0.0.1:" + Box.REDIS_PORT);
            try (StatefulRedisConnection<byte[], byte[]> c = client.connect(ByteArrayCodec.INSTANCE)) {
                byte[] key = "product::1".getBytes(StandardCharsets.UTF_8);
                byte[] v = c.sync().get(key);
                c.sync().set(key, replace(v, "cache.app.Product", "cache.apq.Product"));
            } finally {
                client.shutdown();
            }
            qc.reset();
            int err = 0;
            String first = "";
            for (int i = 0; i < 100; i++) {
                try {
                    svc.find(1);
                } catch (Exception e) {
                    if (err++ == 0) {
                        first = e.getClass().getSimpleName() + " ← " + rootName(e);
                    }
                }
            }
            System.out.println("캐시 값이 새 코드로 안 읽힐 때 100번 조회: 실패 " + err + "번, DB 조회 " + qc.db.get() + "번, 예외 " + first);

            // Boot 가 만들어 주는 RedisTemplate<Object, Object> 는 키도 JDK 직렬화한다
            @SuppressWarnings("unchecked")
            org.springframework.data.redis.core.RedisTemplate<Object, Object> rt =
                    ctx.getBean("redisTemplate", org.springframework.data.redis.core.RedisTemplate.class);
            org.springframework.data.redis.core.StringRedisTemplate st =
                    ctx.getBean(org.springframework.data.redis.core.StringRedisTemplate.class);
            rt.opsForValue().set("user:1", "kim");
            st.opsForValue().set("user:2", "lee");
            System.out.println("RedisTemplate 으로 user:1, StringRedisTemplate 으로 user:2 를 넣은 뒤 redis-cli --scan:");
            Box.redisCli("--no-raw", "--scan", "--pattern", "*user*")
                    .lines()
                    .sorted()
                    .forEach(k -> System.out.println("  " + k));
            System.out.println("StringRedisTemplate 으로 user:1 읽기 → "
                    + st.opsForValue().get("user:1") + ",  RedisTemplate 으로 user:2 읽기 → "
                    + rt.opsForValue().get("user:2"));
        }
        for (String type : new String[] {"simple", "redis"}) {
            Box.redisCli("FLUSHALL");
            Map<String, Object> q = Boot.base();
            q.put("spring.cache.type", type);
            try (ConfigurableApplicationContext ctx = Boot.start(q, false, NullLab.Plain.class)) {
                NullLab.Plain svc = ctx.getBean(NullLab.Plain.class);
                Product a = svc.find(5);
                int before = a.getPrice();
                a.setPrice(0); // 받은 객체를 고친다(예: 화면용으로 가격을 가공)
                Product b = svc.find(5);
                System.out.println((type.equals("simple") ? "로컬 캐시" : "Redis 캐시") + ": 받은 객체의 가격을 " + before
                        + " → 0 으로 고친 뒤 다시 조회하면 가격 " + b.getPrice() + ", 같은 객체? " + (a == b));
            }
        }
        System.out.println();
    }

    static Throwable root(Throwable t) {
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t;
    }

    static String rootName(Throwable t) {
        return root(t).getClass().getSimpleName();
    }

    static String rootMsg(Throwable t) {
        return root(t).getMessage();
    }

    static Function<Object, String> unused() {
        return Object::toString;
    }
}
