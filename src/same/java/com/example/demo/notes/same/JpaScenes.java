package com.example.demo.notes.same;

import static com.example.demo.notes.same.SameLab.bucket;
import static com.example.demo.notes.same.SameLab.call;
import static com.example.demo.notes.same.SameLab.h;
import static com.example.demo.notes.same.SameLab.initialized;
import static com.example.demo.notes.same.SameLab.mask;
import static com.example.demo.notes.same.SameLab.p;
import static com.example.demo.notes.same.SameLab.tx;
import static com.example.demo.notes.same.SameLab.txRun;

import com.example.demo.notes.same.data.Coupon;
import com.example.demo.notes.same.data.DataJpa;
import com.example.demo.notes.same.fix.Account;
import com.example.demo.notes.same.fix.Book;
import com.example.demo.notes.same.fix.FixJpa;
import com.example.demo.notes.same.fix.Memo;
import com.example.demo.notes.same.fix.Shelf;
import com.example.demo.notes.same.loop.ListMember;
import com.example.demo.notes.same.loop.ListTeam;
import com.example.demo.notes.same.loop.LoopJpa;
import com.example.demo.notes.same.loop.Member;
import com.example.demo.notes.same.loop.SetMember;
import com.example.demo.notes.same.loop.SetTeam;
import com.example.demo.notes.same.loop.Team;
import com.example.demo.notes.same.newid.NewidJpa;
import com.example.demo.notes.same.newid.Ticket;
import com.example.demo.notes.same.proxy.FieldItem;
import com.example.demo.notes.same.proxy.IdeItem;
import com.example.demo.notes.same.proxy.Item;
import com.example.demo.notes.same.proxy.Probe;
import com.example.demo.notes.same.proxy.ProxyJpa;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.context.ConfigurableApplicationContext;

/** JPA 장면(5 · 6 · 7절). 시나리오마다 그 패키지의 엔티티만 올린 컨텍스트를 띄운다. */
final class JpaScenes {

    // ------------------------------------------------------------------ 5-1

    static void loop(String[] args) {
        try (ConfigurableApplicationContext ctx = SameLab.boot(LoopJpa.class, "same-loop", args)) {
            EntityManagerFactory emf = ctx.getBean(EntityManagerFactory.class);

            h("(1) 저장 전 — members 는 new ArrayList, 양쪽을 다 이었다 (kim · lee)");
            Team t = new Team("A");
            new Member("kim", t);
            new Member("lee", t);
            p("  members 클래스 → " + t.getMembers().getClass().getSimpleName());
            p("  team.hashCode()  " + call(t::hashCode));
            p("  team.toString()  " + call(t::toString));
            txRun(emf, em -> {
                em.persist(t);
                t.getMembers().forEach(em::persist);
            });
            Long teamId = t.getId();
            Long memberId = t.getMembers().get(0).getId();

            h("(2) 다시 읽은 뒤 — 새 EntityManager 에서 find(Team)");
            txRun(emf, em -> {
                Team r = em.find(Team.class, teamId);
                p("  members 클래스 → " + r.getMembers().getClass().getSimpleName() + " · 초기화됐나 "
                        + initialized(r.getMembers()));
                SqlLog.start();
                p("  team.hashCode()  " + call(() -> "정수 하나 (예외 없음)" + noop(r.hashCode())));
                p("    SQL " + SqlLog.stop() + "번 · members 초기화됐나 " + initialized(r.getMembers()));
            });
            txRun(emf, em -> {
                Team r = em.find(Team.class, teamId);
                SqlLog.start();
                p("  team.toString()  " + call(r::toString));
                p("    SQL " + SqlLog.stop() + "번");
            });

            h("(3) 다시 읽은 뒤 — 새 EntityManager 에서 find(Member), team 은 프록시");
            txRun(emf, em -> {
                Member m = em.find(Member.class, memberId);
                p("  member.getTeam() 프록시인가 → " + SameLab.isProxy(m.getTeam()) + " · 초기화됐나 "
                        + initialized(m.getTeam()));
                SqlLog.start();
                p("  member.hashCode()  " + call(() -> "정수 하나 (예외 없음)" + noop(m.hashCode())));
                p("    SQL " + SqlLog.stop() + "번 · team 초기화됐나 " + initialized(m.getTeam()));
            });

            h("(4) members 가 Set 이면 — 주인 쪽(team)만 채워 저장하고 다시 읽는다");
            SetTeam st = new SetTeam("B");
            txRun(emf, em -> {
                em.persist(st);
                em.persist(new SetMember("kim", st));
                em.persist(new SetMember("lee", st));
            });
            txRun(emf, em -> {
                SetTeam r = em.find(SetTeam.class, st.getId());
                p("  members 클래스 → " + r.getMembers().getClass().getSimpleName() + " · 초기화됐나 "
                        + initialized(r.getMembers()));
                SqlLog.start();
                p("  team.hashCode()  " + call(r::hashCode));
                p("    SQL " + SqlLog.stop() + "번");
            });
            h("(5) Set 이고 저장 전 — kim 을 넣은 뒤 lee 를 members 에 add");
            SetTeam st2 = new SetTeam("C");
            st2.getMembers().add(new SetMember("kim", st2));
            p("  members.add(lee)  " + call(() -> st2.getMembers().add(new SetMember("lee", st2))));

            h("(6) members 가 @OrderColumn List 면 — 저장하고 다시 읽는다");
            ListTeam lt = new ListTeam("D");
            new ListMember("kim", lt);
            new ListMember("lee", lt);
            txRun(emf, em -> {
                em.persist(lt);
                lt.getMembers().forEach(em::persist);
            });
            txRun(emf, em -> {
                ListTeam r = em.find(ListTeam.class, lt.getId());
                p("  members 클래스 → " + r.getMembers().getClass().getSimpleName() + " · 초기화됐나 "
                        + initialized(r.getMembers()));
                SqlLog.start();
                p("  team.hashCode()  " + call(r::hashCode));
                p("    SQL " + SqlLog.stop() + "번 · members 초기화됐나 " + initialized(r.getMembers()));
            });

            h("(7) 같은 행의 Team 을 EntityManager 둘에서 따로 읽어 equals (List · bag)");
            Team r1 = SameLab.tx(emf, em -> em.find(Team.class, teamId));
            Team r2 = SameLab.tx(emf, em -> em.find(Team.class, teamId));
            p("  id · name 같나 → "
                    + (r1.getId().equals(r2.getId()) && r1.getName().equals(r2.getName())));
            p("  r1.equals(r2)  " + call(() -> r1.equals(r2)));
            p("  r1.getMembers().equals(r2.getMembers()) → " + r1.getMembers().equals(r2.getMembers()));
        }
    }

    static String noop(int ignored) {
        return "";
    }

    // ------------------------------------------------------------------ 5-2

    static void proxy(String[] args) {
        try (ConfigurableApplicationContext ctx = SameLab.boot(ProxyJpa.class, "same-proxy", args)) {
            EntityManagerFactory emf = ctx.getBean(EntityManagerFactory.class);
            txRun(emf, em -> {
                em.persist(new Item("kim"));
                em.persist(new FieldItem("kim"));
                em.persist(new IdeItem("kim"));
            });

            h("(1) getReference(Item.class, 1L) 로 받은 것");
            txRun(emf, em -> {
                Item px = em.getReference(Item.class, 1L);
                p("  getClass().getName() → " + px.getClass().getName().replace(SameLab.PKG, ""));
                p("  HibernateProxy 인가  → " + SameLab.isProxy(px) + " · 초기화됐나 " + initialized(px));
                SqlLog.start();
                p("  getId()              → " + px.getId());
                p("    SQL " + SqlLog.stop() + "번 · 초기화됐나 " + initialized(px));
            });

            Item real = tx(emf, em -> em.find(Item.class, 1L));
            h("(2) real = 다른 EntityManager 에서 find 한 Item(1, kim) · px = 새 프록시 (줄마다 새로)");
            probe(emf, "px instanceof Item            ", px -> px instanceof Item);
            probe(emf, "px.canEqual(real)             ", px -> Probe.canEqual(px, real));
            probe(emf, "real.equals(px)               ", real::equals);
            probe(emf, "px.equals(real)               ", px -> px.equals(real));
            probe(emf, "real.hashCode()==px.hashCode()", px -> real.hashCode() == px.hashCode());

            h("(3) 세션이 닫힌 뒤 — em.close() 다음에 real.equals(px)");
            EntityManager em = emf.createEntityManager();
            Item closed = em.getReference(Item.class, 1L);
            em.close();
            p("  real.equals(px)  " + call(() -> real.equals(closed)));

            h("(4) doNotUseGetters = true — FieldItem (생성 코드가 필드를 직접 읽는다)");
            FieldItem freal = tx(emf, e -> e.find(FieldItem.class, 1L));
            txRun(emf, e -> {
                FieldItem fpx = e.getReference(FieldItem.class, 1L);
                SqlLog.start();
                p("  real.equals(px) → " + freal.equals(fpx));
                p("    SQL " + SqlLog.stop() + "번 · 초기화됐나 " + initialized(fpx));
                p("  프록시 객체 자신의 필드 → id=" + field(fpx, "id") + ", name=" + field(fpx, "name"));
                p("  px.getId(), px.getName() → " + fpx.getId() + ", " + fpx.getName());
            });

            h("(5) IDE 모양 getClass() 비교 — IdeItem");
            IdeItem ireal = tx(emf, e -> e.find(IdeItem.class, 1L));
            txRun(emf, e -> {
                IdeItem ipx = e.getReference(IdeItem.class, 1L);
                SqlLog.start();
                p("  real.equals(px) → " + ireal.equals(ipx));
                p("    SQL " + SqlLog.stop() + "번");
                p("  real.getClass() == px.getClass() → " + (ireal.getClass() == ipx.getClass()));
            });
        }
    }

    static void probe(EntityManagerFactory emf, String label, Function<Item, Object> f) {
        txRun(emf, em -> {
            Item px = em.getReference(Item.class, 1L);
            SqlLog.start();
            Object r = f.apply(px);
            int n = SqlLog.stop();
            p("  " + label + " → " + r + " · SQL " + n + "번 · 초기화 " + (initialized(px) ? "됨" : "안 됨"));
        });
    }

    static Object field(Object o, String name) {
        try {
            Field f = o.getClass().getSuperclass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(o);
        } catch (ReflectiveOperationException e) {
            return e.getClass().getSimpleName();
        }
    }

    // ------------------------------------------------------------------ 5-3 · 5-4

    static void newid(String[] args) {
        try (ConfigurableApplicationContext ctx = SameLab.boot(NewidJpa.class, "same-newid", args)) {
            EntityManagerFactory emf = ctx.getBean(EntityManagerFactory.class);

            h("(1) persist 전 Ticket 둘 — kim, lee");
            Ticket a = new Ticket("kim");
            Ticket b = new Ticket("lee");
            p("  a.getId(), b.getId() → " + a.getId() + ", " + b.getId());
            p("  a.equals(b)          → " + a.equals(b));
            p("  hashCode             → " + a.hashCode() + ", " + b.hashCode());
            Set<Ticket> s = new HashSet<>();
            s.add(a);
            s.add(b);
            p("  HashSet 에 a, b      → size " + s.size() + " · 남은 이름 "
                    + s.stream().map(Ticket::getName).toList());

            h("(2) HashSet 에 넣고 나서 persist");
            Ticket c = new Ticket("kim");
            Set<Ticket> set = new HashSet<>();
            set.add(c);
            p("  set.add(c)   id=" + c.getId() + "  hashCode=" + c.hashCode() + "  칸(16칸)=" + bucket(c.hashCode()));
            txRun(emf, em -> {
                em.persist(c);
                p("  persist(c)   id=" + c.getId() + "  hashCode=" + c.hashCode() + "  칸(16칸)=" + bucket(c.hashCode()));
            });
            p("  set.contains(c)        → " + set.contains(c));
            p("  set.remove(c)          → " + set.remove(c));
            p("  set.size()             → " + set.size());
            p("  반복으로 찾기(x == c)  → " + set.stream().anyMatch(x -> x == c));

            h("(3) real = 다른 EntityManager 에서 find 한 Ticket(1) · px = 새 EntityManager 의 getReference");
            Ticket real = SameLab.tx(emf, em -> em.find(Ticket.class, c.getId()));
            txRun(emf, em -> {
                Ticket px = em.getReference(Ticket.class, c.getId());
                SqlLog.start();
                boolean r = real.equals(px);
                int n = SqlLog.stop();
                p("  real.equals(px) → " + r + " · SQL " + n + "번");
            });
            txRun(emf, em -> {
                Ticket px = em.getReference(Ticket.class, c.getId());
                SqlLog.start();
                boolean r = px.equals(real);
                int n = SqlLog.stop();
                p("  px.equals(real) → " + r + " · SQL " + n + "번");
            });
        }
    }

    // ------------------------------------------------------------------ 6절

    static void fix(String[] args) {
        try (ConfigurableApplicationContext ctx = SameLab.boot(FixJpa.class, "same-fix", args)) {
            EntityManagerFactory emf = ctx.getBean(EntityManagerFactory.class);

            h("A ① 연관 — Shelf ↔ Book 양쪽을 이었다 (id 패턴, @ToString 은 id · 이름만)");
            Shelf shelf = new Shelf("s1");
            new Book("kim", shelf);
            new Book("lee", shelf);
            p("  저장 전 shelf.hashCode()  " + call(() -> "정수 하나 (예외 없음)" + noop(shelf.hashCode())));
            p("  저장 전 shelf.toString()  " + call(shelf::toString));
            txRun(emf, em -> {
                em.persist(shelf);
                shelf.getBooks().forEach(em::persist);
            });
            txRun(emf, em -> {
                Shelf r = em.find(Shelf.class, shelf.getId());
                SqlLog.start();
                p("  다시 읽은 뒤 shelf.hashCode()  " + call(() -> "정수 하나 (예외 없음)" + noop(r.hashCode())));
                p("  다시 읽은 뒤 shelf.toString()  " + call(r::toString));
                p("    SQL " + SqlLog.stop() + "번");
            });

            scene(emf, "A. Book — id + 실제 클래스 + 클래스 상수 hashCode", Book.class, k -> new Book(k, null), Book::getId);
            scene(
                    emf,
                    "B. Account — @NaturalId email 하나만 (Lombok @Include)",
                    Account.class,
                    k -> new Account(k + "@example.com", k),
                    Account::getId);
            scene(emf, "C. Memo — 재정의 안 함 (Object 그대로)", Memo.class, Memo::new, Memo::getId);

            h("A 의 비용 — 서로 다른 Book 둘의 hashCode");
            Book b1 = new Book("x", null);
            Book b2 = new Book("y", null);
            p("  같나 → " + (b1.hashCode() == b2.hashCode()) + " (클래스마다 상수 하나)");
        }
    }

    static <T> void scene(
            EntityManagerFactory emf, String title, Class<T> type, Function<String, T> make, Function<T, Long> idOf) {
        h(title);
        // ② 프록시
        T saved = make.apply("kim");
        txRun(emf, em -> em.persist(saved));
        Long id = idOf.apply(saved);
        T real = tx(emf, em -> em.find(type, id));
        txRun(emf, em -> {
            T px = em.getReference(type, id);
            SqlLog.start();
            boolean r = real.equals(px);
            int n = SqlLog.stop();
            p("  ② real.equals(프록시)          → " + r + " · SQL " + n + "번");
        });
        txRun(emf, em -> {
            T px = em.getReference(type, id);
            SqlLog.start();
            boolean r = px.equals(real);
            int n = SqlLog.stop();
            p("  ② 프록시.equals(real)          → " + r + " · SQL " + n + "번");
        });
        EntityManager em0 = emf.createEntityManager();
        T closed = em0.getReference(type, id);
        em0.close();
        p("  ② 세션 닫힌 뒤 real.equals(프록시) " + call(() -> real.equals(closed)));
        // ③ 새 엔티티 둘
        T a = make.apply("lee");
        T b = make.apply("park");
        Set<T> s = new HashSet<>();
        s.add(a);
        s.add(b);
        p("  ③ 새 엔티티 둘 a.equals(b)     → " + a.equals(b) + " · HashSet size " + s.size());
        // ④ 넣고 persist
        T c = make.apply("choi");
        Set<T> set = new HashSet<>();
        set.add(c);
        txRun(emf, em -> em.persist(c));
        p("  ④ add 뒤 persist, contains     → " + set.contains(c));
        // ⑤ 다른 EntityManager 에서 읽은 같은 행
        T r1 = tx(emf, em -> em.find(type, id));
        T r2 = tx(emf, em -> em.find(type, id));
        p("  ⑤ 다른 EM 에서 읽은 같은 행     → equals " + r1.equals(r2) + " · == " + (r1 == r2));
        // ⑥ 같은 EntityManager 에서 두 번
        txRun(emf, em -> {
            T x = em.find(type, id);
            T y = em.find(type, id);
            p("  ⑥ 같은 EM 에서 두 번 find      → equals " + x.equals(y) + " · == " + (x == y));
        });
    }

    // ------------------------------------------------------------------ 7절

    static void data(String[] args) {
        h("(1) @Data 엔티티 Coupon 이 가진 것 — javap -p");
        String classes;
        try {
            classes = Path.of(Coupon.class
                            .getProtectionDomain()
                            .getCodeSource()
                            .getLocation()
                            .toURI())
                    .toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        for (String line : SameLab.tool("javap", "-p", "-cp", classes, SameLab.PKG + "data.Coupon"))
            p("  " + mask(line));

        h("(2) 컨텍스트 띄우기 (EntityInstantiatorPojoStandard 로그만 INFO 로 연다 — Boot 기본 레벨이 INFO)");
        ConfigurableApplicationContext ctx;
        try {
            String[] more = java.util.Arrays.copyOf(args, args.length + 1);
            more[args.length] = "--logging.level.org.hibernate.metamodel.internal.EntityInstantiatorPojoStandard=info";
            ctx = SameLab.boot(DataJpa.class, "same-data", more);
            p("  → 성공");
        } catch (RuntimeException e) {
            p("  → 실패 " + chain(e));
            return;
        }
        try (ctx) {
            EntityManagerFactory emf = ctx.getBean(EntityManagerFactory.class);
            h("(3) persist(new Coupon(1L, \"A100\")) 후 커밋");
            p("  "
                    + call(() -> {
                        txRun(emf, em -> em.persist(new Coupon(1L, "A100")));
                        return "성공";
                    }));
            h("(4) 새 EntityManager 에서 find(Coupon.class, 1L)");
            p("  " + callChain(() -> tx(emf, em -> em.find(Coupon.class, 1L))));
            h("(5) 새 EntityManager 에서 getReference(Coupon.class, 1L).getCode()");
            p("  "
                    + callChain(() ->
                            tx(emf, em -> em.getReference(Coupon.class, 1L).getCode())));
        }
    }

    static String callChain(Supplier<Object> body) {
        try {
            return "→ " + body.get();
        } catch (RuntimeException e) {
            return "→ " + chain(e);
        }
    }

    static String chain(Throwable e) {
        StringBuilder sb = new StringBuilder();
        Throwable t = e;
        String pad = "";
        while (t != null) {
            sb.append(pad).append(t.getClass().getName()).append(": ").append(mask(SameLab.firstLine(t.getMessage())));
            t = t.getCause();
            pad = "\n      원인 ";
        }
        return sb.toString();
    }

    private JpaScenes() {}
}
