# JPA 성능 — 직접 돌려 보기

[concept.md](concept.md)에 나온 숫자를 내 터미널에서 다시 만들어 보는 절차다. 아래 출력은 전부 이 환경에서 실제로 돌려 받은 것을 그대로 붙였다.
시간(ms)은 돌릴 때마다 조금씩 다르다. **SQL 수, 읽은 행 수, 서버 카운터**가 같으면 된다. 이 셋은 몇 번을 돌려도 같은 값이 나온다.

> 측정 환경: MacBook Pro 2018 (Intel i5-8259U) · macOS 15 · OrbStack · MySQL 8.0.46 · Spring Boot 3.5.15 (Hibernate 6.6.53) · H2 2.3.232 · Connector/J 9.7.0 · JDK 21.

## 목차

<!-- GitHub 앵커는 ①② 같은 원문자를 뺀다. markdownlint 의 앵커 규칙과 달라서 이 목차만 검사를 끈다. -->
<!-- markdownlint-disable MD051 -->

- [준비 — 아무것도 설치하지 않아도 된다](#준비--아무것도-설치하지-않아도-된다)
- [출력 읽는 법](#출력-읽는-법)
- [SQL을 어떻게 세나](#sql을-어떻게-세나)
- [① 영속성 컨텍스트](#-영속성-컨텍스트)
- [② N+1과 해결책](#-n1과-해결책)
- [③ fetch join의 함정 — 페이징, 컬렉션 두 개](#-fetch-join의-함정--페이징-컬렉션-두-개)
- [④ 1만 건 INSERT](#-1만-건-insert)
- [⑤ 벌크 UPDATE, LazyInitializationException](#-벌크-update-lazyinitializationexception)
- [⑥ 같은 실험을 MySQL로](#-같은-실험을-mysql로)
- [데이터는 어떻게 만들어지나](#데이터는-어떻게-만들어지나)
- [더 해 볼 것](#더-해-볼-것)
- [정리 — 끄고 지우기](#정리--끄고-지우기)

<!-- markdownlint-enable MD051 -->

---

## 준비 — 아무것도 설치하지 않아도 된다

①~⑤는 H2(같은 JVM 안의 메모리 DB)로 돈다. 프로젝트 루트에서 Gradle 명령 하나면 된다. ⑥만 Docker가 필요하다.

```bash
./gradlew -q jpaLab -Pscenario=pc
```

- `jpaLab`은 `build.gradle`에 등록한 태스크다. `notes/jpa` 패키지만 스캔하는 별도의 스프링 앱(`JpaLabApplication`)을 띄워서 시나리오를 돌리고 끝난다. 웹 서버를 띄우지 않으니 8080 포트와도 상관없다.
- `-Pscenario`에 `pc`, `nplus1`, `paging`, `bags`, `batch`, `lazyinit`, `bulk`, `all` 중 하나를 준다. 쉼표로 여러 개를 줄 수 있다(`-Pscenario=pc,bulk`). 안 주면 `all`이다.
- 처음 한 번은 컴파일 때문에 30초쯤 걸린다. 그 뒤로는 시나리오마다 10초 안팎이다(batch만 1분쯤).
- 셸은 fish든 zsh든 상관없다. 아래 명령은 둘 다에서 그대로 돈다.

실험용 값은 `-Pargs`로 바꾼다.

| 설정                | 기본  | 뜻                                                               |
| ------------------- | ----- | ---------------------------------------------------------------- |
| `jpa.runs`          | 5     | `nplus1`에서 방식마다 잴 횟수 (중앙값). paging · bags는 5회 고정 |
| `jpa.rows`          | 10000 | `batch`에서 넣을 행 수                                           |
| `jpa.batch-runs`    | 3     | `batch`에서 방식마다 잴 횟수                                     |
| `jpa.strict-paging` | false | 컬렉션 fetch join + 페이징을 경고 대신 예외로                    |
| `jpa.rewrite`       | false | MySQL 드라이버의 `rewriteBatchedStatements`                      |
| `jpa.spy`           | true  | `false`면 SQL 세는 프록시를 끈다 (시간만 볼 때)                  |

```bash
./gradlew -q jpaLab -Pscenario=batch -Pargs=--jpa.rows=50000
```

값을 여러 개 줄 때는 작은따옴표로 묶는다(fish · zsh 공통).

```bash
./gradlew -q jpaLab -Pscenario=nplus1 '-Pargs=--jpa.runs=9 --jpa.spy=false'
```

## 출력 읽는 법

| 열            | 뜻                                                                                         |
| ------------- | ------------------------------------------------------------------------------------------ |
| SQL           | JDBC 드라이버에 실제로 넘긴 문장 수. JDBC 배치는 행 하나를 한 문장으로 센다                |
| 호출          | (batch) INSERT를 보낸 JDBC 호출 수. `executeBatch()` 한 번이 1                             |
| 기타          | (batch) INSERT가 아닌 SQL — 시퀀스 번호 받기                                               |
| 읽은 행       | DB가 돌려준 행 수(`ResultSet.next()`가 true였던 횟수). 네트워크로 온 데이터의 양           |
| 결과          | 자바가 받은 결과 개수. "읽은 행"보다 작으면 Hibernate가 중복을 걸렀거나 메모리에서 자른 것 |
| ms            | 측정 구간의 중앙값. 데이터를 넣는 시간은 빠진다                                            |
| 서버I · 서버Q | (MySQL batch) `SHOW GLOBAL STATUS`의 `Com_insert` · `Questions` 증가분                     |

## SQL을 어떻게 세나

처음에는 Hibernate의 `StatementInspector`(SQL을 만들 때마다 불리는 훅)로 세려고 했다. 그런데 이건 세 가지를 놓친다.

1. **JDBC 배치** — 문장을 한 번 만들고 행 50개를 붙이니 1로 센다.
2. **JdbcTemplate** — Hibernate를 거치지 않는 SQL은 아예 못 본다.
3. **MySQL의 시퀀스 흉내 테이블** — Hibernate가 별도 커넥션으로 처리해서 못 본다.

그래서 실험 코드는 **DataSource 자체를 감싼다**(`JdbcSpy`, JDK 동적 프록시). 앱이 커넥션을 빌리면 감싼 커넥션을 주고, 그 커넥션이 만든 `Statement`의 `execute*` · `addBatch` · `executeBatch`와 `ResultSet.next()`를 센다. 새 라이브러리 없이 자바 표준 기능(`java.lang.reflect.Proxy`)만 썼다. `StatementInspector`(`SqlCounter`)는 교차 확인용으로 남겨 두었다.

> 실무에서 같은 걸 하려면 datasource-proxy나 p6spy 같은 라이브러리를 쓴다. 원리는 같다 — DataSource를 감싸 JDBC 호출을 가로챈다.

MySQL에서는 서버 쪽 숫자도 본다. 실행 전후로 `SHOW GLOBAL STATUS LIKE 'Com_insert'`(서버가 처리한 INSERT 문 수)와 `'Questions'`(받은 문장 수)를 읽어 차이를 낸다. 드라이버가 문장을 몰래 합치는지(④)는 클라이언트 쪽 카운터로는 알 수 없고, 서버 카운터로만 보인다.

---

## ① 영속성 컨텍스트

```bash
./gradlew -q jpaLab -Pscenario=pc
```

```text
DB: H2 2.3.232

== pc — 영속성 컨텍스트
  (a) 한 트랜잭션에서 같은 id 를 find 두 번
      SQL 1번, 두 객체 == → true
  (b) 트랜잭션 두 개에서 한 번씩 find
      SQL 2번, 두 객체 == → false
  (c) find → 이름만 바꾸고 save 안 함 → 커밋
      SQL 2번 (UPDATE 1번)
      1. select c1_0.id,c1_0.grade,c1_0.name from jpa_customers c1_0 where c…
      2. update jpa_customers set grade=?,name=? where id=?
      다시 읽은 이름 = 이름-바꿈
  (d) persist 3개 — 커밋 전후에 나간 INSERT 수
      id 전략       persist 직후   커밋 후   그 밖의 SQL
      SEQUENCE                 0         3    2 (시퀀스)
      IDENTITY                 3         3             0
  (e) persist 1개 → 같은 트랜잭션에서 JPQL count
      persist 직후 INSERT 0번, count 결과 = 1 — 실행 순서:
      1. insert into jpa_sequence_items (name,price,id) values (?,?,?)
      2. select count(si1_0.id) from jpa_sequence_items si1_0
  (f) 트랜잭션 밖(준영속) 객체의 이름을 바꾸고 다른 트랜잭션 커밋
      SQL 0번, DB 이름 = 이름-바꿈 (객체는 준영속-바꿈)
      merge 하면 → SQL 2번 (SELECT 후 UPDATE), DB 이름 = 준영속-바꿈
```

- (a)(b) 1차 캐시와 동일성 — concept [4-2](concept.md#4-2-1차-캐시--같은-걸-두-번-읽으면)
- (c) 변경 감지. UPDATE가 바뀐 `name`만이 아니라 `grade`까지 SET한다 — [4-3](concept.md#4-3-변경-감지--save를-안-불러도-update가-나간다)
- (d) IDENTITY만 persist 직후에 INSERT가 나간다 — [4-4](concept.md#4-4-쓰기-지연--insert는-모아-뒀다가-나간다)
- (e) count 직전에 INSERT가 먼저 나갔다(auto flush) — [4-5](concept.md#4-5-flush--메모장을-db에-반영하는-순간)
- (f) 준영속 객체는 고쳐도 SQL 0번, merge는 SELECT 후 UPDATE — [4-6](concept.md#4-6-준영속--트랜잭션-밖에서-고치면-아무-일도-없다)

SQL을 직접 보고 싶으면 Hibernate SQL 로그를 켠다.

```bash
./gradlew -q jpaLab -Pscenario=pc -Pargs=--logging.level.org.hibernate.SQL=DEBUG
```

---

## ② N+1과 해결책

```bash
./gradlew -q jpaLab -Pscenario=nplus1
```

```text
DB: H2 2.3.232

== nplus1 — 주문 200건 + 연관 읽기 (중앙값 5회)
  (A) 주문마다 고객 이름 읽기 — 결과: 읽은 이름 수
    방식                             SQL      ms    결과  읽은 행
    ① LAZY 그대로                    101      27     200      300
    ② EAGER 효과(fetch profile)      101      15     200      300
    ③ join fetch                       1     5.6     200      200
    ④ @EntityGraph                     1     6.4     200      200
    ⑤ 배치 페치 100                    2     8.7     200      300
    ⑥ DTO 프로젝션                     1     0.7     200      200
    +N = 서로 다른 고객 수(100). 같은 고객의 두 번째 주문은 1차 캐시에서 꺼낸다
    연관을 안 읽고 getResultList() 만 해도: ① 1번, ② 101번
    ⑤ 의 SQL 끝부분 (? 개수 = 배치 크기, 빈자리는 null 바인딩):
      2. … where c1_0.id in (?,?,…,?)  (? 100개)

  (B) 주문마다 상품 줄 수 읽기 — 결과: 상품 줄 합계
    방식                             SQL      ms    결과  읽은 행
    ① LAZY 그대로                    201      34     600      800
    ② EAGER 효과(fetch profile)      201      82     600      800
    ③ join fetch                       1      11     600      600
    ④ @EntityGraph                     1      12     600      600
    ⑤ 배치 페치 100                    3      13     600      800
    ⑥ DTO 프로젝션                     1     0.8     600      200
    +N = 주문 수(200). 컬렉션은 주문마다 따로라 캐시 덕을 못 본다
    연관을 안 읽고 getResultList() 만 해도: ① 1번, ② 201번
    ⑤ 의 SQL 끝부분 (? 개수 = 배치 크기, 빈자리는 null 바인딩):
      2. … where l1_0.order_id in (?,?,…,?)  (? 100개)
      3. … where l1_0.order_id in (?,?,…,?)  (? 100개)
```

- ①의 101 / 201이 N+1이다. (A)의 +N은 서로 다른 고객 수(100), (B)는 주문 수(200) — concept [5-2](concept.md#5-2-n1--목록-1번--하나씩-n번)
- ②(EAGER)는 연관을 안 읽어도 101 / 201번 — [5-4](concept.md#5-4-eager로-바꾸면-해결될까--아니다)
- ③④⑥은 1번, ⑤는 1 + 200÷100 — [6절](concept.md#6-n1-해결책-네-가지)
- (B) 기준으로 H2에서는 ①과 ③의 시간 차이가 3배 정도다. ⑥에서 MySQL로 돌리면 20배가 된다.

②가 (B)에서 ①보다 두 배 느린 건 EAGER 자체의 비용이 아닐 수 있다. ②는 진짜 EAGER 엔티티 대신 fetch profile로 재현했기 때문에 프로필용 로더를 만드는 비용이 섞인다(concept 5-4의 실험 메모).

---

## ③ fetch join의 함정 — 페이징, 컬렉션 두 개

### ③-1. 컬렉션 fetch join + 페이징

```bash
./gradlew -q jpaLab -Pscenario=paging
```

```text
DB: H2 2.3.232

== paging — 고객 100명 중 첫 페이지 10명 + 주문 (중앙값 5회)
  방식                            SQL  읽은 행      결과     ms
  ① fetch join + 페이징             1      200     10/20     11
  ② 페이징 + 배치 페치 100          2       30     10/20    3.9
  ③ id 만 페이징 → fetch join       2       30     10/20    3.1
  ④ @EntityGraph + Pageable         2      201     10/20     14
  결과 = 고객 수/주문 수.  SQL 에 limit/offset 이 붙었나:
    ① 없음  ② 있음,없음  ③ 있음,없음  ④ 없음,없음
    (④ 의 두 번째 SQL 은 Page 의 전체 개수를 세는 count 쿼리)
  ① 의 SQL:
      1. select c1_0.id,c1_0.grade,c1_0.name,o1_0.customer_id,o1_0.id,o1_0.s…
  ① 에서 Hibernate 가 남긴 경고 (1건):
    WARN org.hibernate.orm.query
        HHH90003004: firstResult/maxResults specified with collection
        fetch; applying in memory
  ④ 에서 남긴 경고: 1건 — HHH90003004
```

- ①은 SQL에 limit이 없고 200행을 다 읽었다. 경고 `HHH90003004`를 실험 코드가 잡아서 찍었다(평소에는 애플리케이션 로그에 WARN으로 남는다) — concept [7-1](concept.md#7-1-컬렉션-fetch-join--페이징--메모리에서-페이징)
- ④ Spring Data `@EntityGraph` + `Pageable`도 같은 경고. 201행 = 200행 + count 쿼리 1행

같은 실수를 예외로 바꿔 본다.

```bash
./gradlew -q jpaLab -Pscenario=paging -Pargs=--jpa.strict-paging=true
```

```text
DB: H2 2.3.232

== paging — 고객 100명 중 첫 페이지 10명 + 주문 (중앙값 5회)
  ① fetch join + 페이징 → 경고 대신 예외
    org.hibernate.HibernateException
        setFirstResult() or setMaxResults() specified with collection
        fetch join (in-memory pagination was about to be applied, but
        'hibernate.query.fail_on_pagination_over_collection_fetch' is
        enabled)
```

### ③-2. 컬렉션 두 개를 한 번에

```bash
./gradlew -q jpaLab -Pscenario=bags
```

```text
DB: H2 2.3.232

== bags — 컬렉션 두 개를 한 번에 fetch join (ms 는 중앙값 5회)
  ① List 두 개 (Customer.orders + Customer.coupons)
    java.lang.IllegalArgumentException
    ← 원인 org.hibernate.loader.MultipleBagFetchException
        cannot simultaneously fetch multiple bags:
        [com.example.demo.notes.jpa.domain.Customer.coupons,
        com.example.demo.notes.jpa.domain.Customer.orders]

  고객 100명 · 주문 200 · 상품 줄 600 · 쿠폰 200 을 전부 메모리로
    방식                                SQL  읽은 행  고객     ms
    ② Set 두 개 fetch join                1      400   100     38
    ③ ②+상품 줄 (Set·List·Set)            1     1200   100     54
    ④ 나눠서 fetch join 세 번 (List)      3     1000   100     35
    ⑤ fetch join 없이 배치 페치 100       5     1100   100     35

  쿠폰을 고객당 10장으로 늘리면 (롤백할 트랜잭션 안에서 800장 추가)
    방식                                SQL  읽은 행  고객     ms
    ② Set 두 개 fetch join                1     2000   100     23
    ③ ②+상품 줄 (Set·List·Set)            1     6000   100     50
    ④ 나눠서 fetch join 세 번 (List)      3     1800   100     31
    ⑤ fetch join 없이 배치 페치 100       5     1900   100     25
```

- ① List 두 개 → `MultipleBagFetchException`(JPA API라 `IllegalArgumentException`으로 감싸져 나온다)
- ②③ Set으로 바꾸면 예외는 없지만 행이 곱해진다. 쿠폰 10장일 때 ③은 고객 100명을 얻으려고 6,000행 — concept [7-2](concept.md#7-2-컬렉션-두-개를-한-번에--multiplebagfetchexception)
- 쿠폰 10장 실험은 쿠폰 800장을 추가한 뒤 롤백하는 트랜잭션 안에서 돈다. 끝나면 데이터는 원래대로다.
- Set 실험에는 `CustomerSetView`라는 읽기 전용 엔티티를 썼다. 같은 `jpa_customers` 테이블을 컬렉션만 `Set`으로 매핑한 것이다. `Customer`의 `List`를 바꾸면 다른 시나리오가 흔들려서 따로 뒀다.

---

## ④ 1만 건 INSERT

```bash
./gradlew -q jpaLab -Pscenario=batch
```

```text
DB: H2 2.3.232

== batch — 10,000행 INSERT (ms 는 중앙값 3회)
  방식                           INSERT   호출  기타     ms
  ① IDENTITY saveAll              10000  10000     0    680
  ② IDENTITY saveAll + 배치 50    10000  10000     0    382
  ③ SEQUENCE saveAll              10000  10000   200    143
  ④ SEQUENCE saveAll + 배치 50    10000    200   200     81
  ⑤ JdbcTemplate.batchUpdate 50   10000    200     0     34
  호출 = INSERT 를 보낸 JDBC 호출 수 (executeBatch 한 번 = 1)
  기타 = 시퀀스 호출 등 INSERT 가 아닌 SQL
```

- ②: 배치를 켜도 IDENTITY는 호출이 10,000번 — concept [8-3](concept.md#8-3-identity는-배치가-안-된다)
- ④⑤: 호출이 200번(50행씩)
- "기타 200"은 시퀀스 번호를 받으러 간 횟수다(10,000 ÷ 50).
- H2의 ①②는 실행마다 수백 ms씩 흔들렸다(남긴 두 실행에서 ① 502 · 680ms, ② 286 · 382ms). ①이 늘 ②보다 느린 이유는 확인하지 못했다. 먼저 돌아서 [JIT 예열](../basics/03-jvm.md#3-인터프리터와-jit--첫-요청이-느린-이유)을 덜 받았을 수 있지만, 예열을 1만 행으로 늘려도 남았다. 시간보다 호출 수를 보자.

---

## ⑤ 벌크 UPDATE, LazyInitializationException

```bash
./gradlew -q jpaLab -Pscenario=bulk
./gradlew -q jpaLab -Pscenario=lazyinit
```

(두 시나리오를 `-Pscenario=bulk,lazyinit`처럼 한 번에 돌리면 시퀀스가 이어져서 lazyinit의 id가 `#1` 대신 `#101`처럼 나온다.)

```text
DB: H2 2.3.232

== bulk — 벌크 UPDATE 와 영속성 컨텍스트
  ① EntityManager: 고객을 읽고 → update Customer set grade='VIP'
    바뀐 행 100개
    읽어 둔 객체의 grade                grade = BASIC
    다시 find (SQL 0번, 같은 객체 true) grade = BASIC
    JPQL 로 다시 조회 (SQL 1번)         grade = BASIC  ← DB 를 읽고도 옛 값
    grade 컬럼만 조회 (스칼라)          grade = VIP    ← DB 의 실제 값
    clear() 후 find (SQL 1번)           grade = VIP
  ② Spring Data @Modifying (clearAutomatically 없음) → 'GOLD'
    findById 다시 (같은 객체 true)      grade = VIP    ← 옛 값
  ③ @Modifying(clearAutomatically = true) → 'SILVER'
    findById 다시 (같은 객체 false)     grade = SILVER
    옛 객체 (em.contains = false)       grade = GOLD   ← 준영속, 옛 값
  ④ 이름만 바꾸고(저장 안 함) 바로 벌크 UPDATE 를 실행하면
    executeUpdate 한 번에 SQL 2번 — 실행 순서:
      1. update jpa_customers set grade=?,name=? where id=?
      2. update jpa_customers c1_0 set grade='BRONZE'
```

```text
DB: H2 2.3.232

== lazyinit — 트랜잭션이 끝난 뒤 LAZY 연관 읽기
  트랜잭션 안에서 주문을 find 하고 트랜잭션 종료. 그 뒤에:
    초기화됐나? lines = false, customer = false
  order.getLines().size()
    → org.hibernate.LazyInitializationException
        failed to lazily initialize a collection of role:
        com.example.demo.notes.jpa.domain.PurchaseOrder.lines: could not
        initialize proxy - no Session
  order.getCustomer().getName()
    → org.hibernate.LazyInitializationException
        Could not initialize proxy
        [com.example.demo.notes.jpa.domain.Customer#1] - no session
  order.getCustomer().getId()
    → 예외 없음, 값 = 1 (프록시가 id 는 이미 들고 있다)
```

- bulk ①: JPQL로 다시 조회해 SQL이 나갔는데도 옛 값(BASIC). 메모장의 객체가 이긴다 — concept [9절](concept.md#9-벌크-update는-메모장을-건너뛴다)
- bulk ④: 벌크 UPDATE 직전에 대기 중이던 이름 변경이 먼저 flush됐다
- lazyinit: 컬렉션과 프록시의 메시지가 다르다. 컬렉션은 `no Session`, 프록시는 `no session`(대소문자까지 원문 그대로). `getId()`는 예외 없이 된다 — [10-1](concept.md#10-1-메모장이-닫힌-뒤-프록시를-건드리면)

---

## ⑥ 같은 실험을 MySQL로

H2는 SQL 한 번이 메서드 호출처럼 싸서 N+1과 배치의 차이가 작게 보인다. 진짜 DB 서버에서 다시 돌린다.

### ⑥-1. MySQL 띄우기

```bash
cd docs/notes/jpa
docker compose up -d
docker compose ps
```

- 컨테이너 이름 `jpa-mysql`, 포트 **3309**(3306 · 3307 · 3308은 다른 노트와 겹치지 않게 비워 둠), 비밀번호 `jpa`(로컬 실습 전용).
- 처음 뜰 때 초기화에 20~30초 걸린다. `docker compose ps`의 STATUS가 `Up`이 된 뒤 10초쯤 더 기다린다. 너무 빨리 실행하면 `Communications link failure`가 난다.
- `my.cnf`에서 바이너리 로그를 껐다(`skip-log-bin`). 1만 행 INSERT 실험에서 디스크 쓰기를 줄이려는 것이다.
- 테이블은 실험 앱이 뜰 때 Hibernate가 만들고(`create-drop`) 끝날 때 지운다.

이제 프로젝트 루트로 돌아가서 `-Pdb=mysql`만 붙인다.

```bash
cd ../../..
```

### ⑥-2. N+1 — 왕복 비용이 보인다

```bash
./gradlew -q jpaLab -Pscenario=nplus1 -Pdb=mysql
```

```text
DB: MySQL 8.0.46

== nplus1 — 주문 200건 + 연관 읽기 (중앙값 5회)
  (A) 주문마다 고객 이름 읽기 — 결과: 읽은 이름 수
    방식                             SQL      ms    결과  읽은 행
    ① LAZY 그대로                    101     137     200      300
    ② EAGER 효과(fetch profile)      101     115     200      300
    ③ join fetch                       1     9.4     200      200
    ④ @EntityGraph                     1     9.5     200      200
    ⑤ 배치 페치 100                    2      14     200      300
    ⑥ DTO 프로젝션                     1     4.6     200      200
    +N = 서로 다른 고객 수(100). 같은 고객의 두 번째 주문은 1차 캐시에서 꺼낸다
    연관을 안 읽고 getResultList() 만 해도: ① 1번, ② 101번
    ⑤ 의 SQL 끝부분 (? 개수 = 배치 크기, 빈자리는 null 바인딩):
      2. … where c1_0.id in (?,?,…,?)  (? 100개)

  (B) 주문마다 상품 줄 수 읽기 — 결과: 상품 줄 합계
    방식                             SQL      ms    결과  읽은 행
    ① LAZY 그대로                    201     229     600      800
    ② EAGER 효과(fetch profile)      201     268     600      800
    ③ join fetch                       1      11     600      600
    ④ @EntityGraph                     1      12     600      600
    ⑤ 배치 페치 100                    3      14     600      800
    ⑥ DTO 프로젝션                     1     4.4     600      200
    +N = 주문 수(200). 컬렉션은 주문마다 따로라 캐시 덕을 못 본다
    연관을 안 읽고 getResultList() 만 해도: ① 1번, ② 201번
    ⑤ 의 SQL 끝부분 (? 개수 = 배치 크기, 빈자리는 null 바인딩):
      2. … where l1_0.order_id in (?,?,…,?)  (? 100개)
      3. … where l1_0.order_id in (?,?,…,?)  (? 100개)
```

H2와 비교:

| (B) 상품 줄 수 | SQL | H2    | MySQL |
| -------------- | --- | ----- | ----- |
| ① LAZY         | 201 | 34ms  | 229ms |
| ③ join fetch   | 1   | 11ms  | 11ms  |
| ⑥ DTO          | 1   | 0.8ms | 4.4ms |

SQL 수는 똑같은데 늘어난 시간이 다르다. ①은 34 → 229ms로 **195ms** 늘었고, ③은 그대로, ⑥은 3.6ms 늘었다. 쿼리 한 번에 약 1ms의 왕복 비용이 붙었고, ①은 그걸 201번 냈다 — concept [5-3](concept.md#5-3-왜-느린가--왕복-횟수).

### ⑥-3. 페이징

```bash
./gradlew -q jpaLab -Pscenario=paging -Pdb=mysql
```

```text
DB: MySQL 8.0.46

== paging — 고객 100명 중 첫 페이지 10명 + 주문 (중앙값 5회)
  방식                            SQL  읽은 행      결과     ms
  ① fetch join + 페이징             1      200     10/20     16
  ② 페이징 + 배치 페치 100          2       30     10/20    9.1
  ③ id 만 페이징 → fetch join       2       30     10/20    8.0
  ④ @EntityGraph + Pageable         2      201     10/20     18
  결과 = 고객 수/주문 수.  SQL 에 limit/offset 이 붙었나:
    ① 없음  ② 있음,없음  ③ 있음,없음  ④ 없음,없음
    (④ 의 두 번째 SQL 은 Page 의 전체 개수를 세는 count 쿼리)
  ① 의 SQL:
      1. select c1_0.id,c1_0.grade,c1_0.name,o1_0.customer_id,o1_0.id,o1_0.s…
  ① 에서 Hibernate 가 남긴 경고 (1건):
    WARN org.hibernate.orm.query
        HHH90003004: firstResult/maxResults specified with collection
        fetch; applying in memory
  ④ 에서 남긴 경고: 1건 — HHH90003004
```

SQL 수와 읽은 행 수가 H2와 똑같다. 행 수는 DB가 아니라 Hibernate가 만든 SQL의 모양이 정하기 때문이다.

### ⑥-4. 1만 건 INSERT — 드라이버 설정 하나의 차이

먼저 기본 설정으로.

```bash
./gradlew -q jpaLab -Pscenario=batch -Pdb=mysql
```

```text
DB: MySQL 8.0.46

== batch — 10,000행 INSERT (ms 는 중앙값 3회)
  rewriteBatchedStatements = false
  방식                           INSERT   호출  기타     ms  서버I  서버Q
  ① IDENTITY saveAll              10000  10000     0   4441  10000  10003
  ② IDENTITY saveAll + 배치 50    10000  10000     0   4329  10000  10003
  ③ SEQUENCE saveAll              10000  10000   400   6485  10000  11003
  ④ SEQUENCE saveAll + 배치 50    10000    200   400   7521  10000  11203
  ⑤ JdbcTemplate.batchUpdate 50   10000    200     0   4248  10000  10203
  호출 = INSERT 를 보낸 JDBC 호출 수 (executeBatch 한 번 = 1)
  기타 = 시퀀스 호출 등 INSERT 가 아닌 SQL
  서버I = MySQL 이 처리한 INSERT 문 수 (Com_insert 증가분)
  서버Q = MySQL 이 받은 문장 수 (Questions 증가분, 시퀀스 · commit 포함)
```

④⑤는 JDBC 호출이 200번인데 서버I(서버가 처리한 INSERT)가 10,000이다. 드라이버가 배치를 받아서 안에서 하나씩 보냈다. 이제 드라이버가 문장을 합치게 한다.

```bash
./gradlew -q jpaLab -Pscenario=batch -Pdb=mysql -Pargs=--jpa.rewrite=true
```

```text
DB: MySQL 8.0.46

== batch — 10,000행 INSERT (ms 는 중앙값 3회)
  rewriteBatchedStatements = true
  방식                           INSERT   호출  기타     ms  서버I  서버Q
  ① IDENTITY saveAll              10000  10000     0   4469  10000  10003
  ② IDENTITY saveAll + 배치 50    10000  10000     0   3968  10000  10003
  ③ SEQUENCE saveAll              10000  10000   400   4304  10000  11003
  ④ SEQUENCE saveAll + 배치 50    10000    200   400    995    200   1403
  ⑤ JdbcTemplate.batchUpdate 50   10000    200     0    218    200    403
  호출 = INSERT 를 보낸 JDBC 호출 수 (executeBatch 한 번 = 1)
  기타 = 시퀀스 호출 등 INSERT 가 아닌 SQL
  서버I = MySQL 이 처리한 INSERT 문 수 (Com_insert 증가분)
  서버Q = MySQL 이 받은 문장 수 (Questions 증가분, 시퀀스 · commit 포함)
```

- ④⑤의 서버I가 200이 됐다. 50행이 `insert ... values (...), (...), ...` 한 문장으로 갔다. ⑤는 4,248 → **218ms** — concept [8-4](concept.md#8-4-rewritebatchedstatements--드라이버가-문장을-합친다)
- ①②③은 그대로다. JDBC 배치가 아니면 합칠 것도 없다.
- ④가 ⑤보다 4배 느린 이유는 "기타 400" — 시퀀스 흉내 테이블을 200번 별도 트랜잭션으로 커밋했다. ④의 서버Q가 ⑤보다 1,000개 많은 것도 이 번호 받기에서 나온 문장이다(한 번에 5문장꼴. 별도 커넥션이 autocommit을 끄고 → SELECT ... FOR UPDATE → UPDATE → COMMIT → autocommit을 다시 켜는 것으로 보인다) — concept [8-5](concept.md#8-5-mysql에서-sequence가-identity보다-느렸던-이유)

**진단: 커밋의 fsync를 미루면?** 8-5의 가설("시퀀스 커밋마다 디스크 동기화를 기다린다")을 확인하려고 한 번만 MySQL의 커밋 설정을 바꿔 돌렸다. 이 설정은 서버 전체에 걸리므로 끝나면 반드시 1로 되돌린다.

```bash
docker exec jpa-mysql mysql -uroot -pjpa \
  -e "SET GLOBAL innodb_flush_log_at_trx_commit = 2"
./gradlew -q jpaLab -Pscenario=batch -Pdb=mysql -Pargs=--jpa.rewrite=true
docker exec jpa-mysql mysql -uroot -pjpa \
  -e "SET GLOBAL innodb_flush_log_at_trx_commit = 1"
```

```text
DB: MySQL 8.0.46

== batch — 10,000행 INSERT (ms 는 중앙값 3회)
  rewriteBatchedStatements = true
  방식                           INSERT   호출  기타     ms  서버I  서버Q
  ① IDENTITY saveAll              10000  10000     0   3256  10000  10003
  ② IDENTITY saveAll + 배치 50    10000  10000     0   3258  10000  10003
  ③ SEQUENCE saveAll              10000  10000   400   3244  10000  11003
  ④ SEQUENCE saveAll + 배치 50    10000    200   400    492    200   1403
  ⑤ JdbcTemplate.batchUpdate 50   10000    200     0    171    200    403
  호출 = INSERT 를 보낸 JDBC 호출 수 (executeBatch 한 번 = 1)
  기타 = 시퀀스 호출 등 INSERT 가 아닌 SQL
  서버I = MySQL 이 처리한 INSERT 문 수 (Com_insert 증가분)
  서버Q = MySQL 이 받은 문장 수 (Questions 증가분, 시퀀스 · commit 포함)
```

④가 995 → 492ms로 절반이 됐다. 시퀀스 번호를 받을 때마다 하는 커밋의 디스크 동기화(fsync)가 비용의 절반 이상이었다. ③도 4.3 → 3.2초로 줄었는데, ③은 ④처럼 번호 받기 커밋이 200번 있으니 자연스럽다. 그런데 커밋이 트랜잭션 끝의 한 번뿐인 ①②도 4.0~4.5초 → 3.2초로 줄었다. 그러니 이 정도 차이에는 실행마다 생기는 편차가 섞여 있다. MySQL 쪽 시간은 실행마다 편차가 커서(③은 rewrite와 상관없는 방식인데 두 실행에서 4.3초와 6.5초가 나왔다) 수백 ms 차이는 잡음일 수 있다. (`mysql: [Warning] Using a password on the command line ...` 경고가 한 줄 찍히는 건 정상이다.)

### ⑥-5. 나머지

`pc`, `bulk`, `lazyinit`, `bags`도 `-Pdb=mysql`로 돌릴 수 있다. 결과는 H2와 같다. 다른 점은 하나 — `pc` (d)의 "그 밖의 SQL"이 `2 (시퀀스)` 대신 `4 (시퀀스)`다. MySQL은 시퀀스를 테이블로 흉내 내서 번호 받기 한 번이 SELECT + UPDATE 두 문장이기 때문이다.

---

## 데이터는 어떻게 만들어지나

측정 데이터는 파일로 남기지 않는다. 시나리오가 돌 때마다 코드가 만들고 지운다.

- **기본 데이터**(`lab/Seeder.java`): 고객 100명(`고객-001`~`고객-100`, 등급 `BASIC`), 고객마다 주문 2건(`PAID`), 주문마다 상품 줄 3개(`상품-A/B/C`, 수량 1~3), 고객마다 쿠폰 2장. 시나리오가 시작될 때마다 여섯 테이블을 비우고 JDBC 배치로 다시 넣는다. 넣는 시간은 측정에 들어가지 않는다.
- **batch**: 방식마다 `jpa_identity_items` · `jpa_sequence_items`에 이름 · 가격만 있는 행을 `jpa.rows`(기본 1만)개 넣고, 측정이 끝나면 지운다. 측정 전에 같은 양으로 한 번 예열한다.
- **bags의 쿠폰 10장**: 롤백되는 트랜잭션 안에서만 800장을 추가한다.
- H2는 JVM이 끝나면 메모리와 함께 사라진다. MySQL은 `create-drop`으로 앱이 끝날 때 테이블을 지우고, `docker compose down -v`로 볼륨까지 지운다.

## 더 해 볼 것

- `-Pargs=--jpa.rows=100000`으로 배치 실험을 10배로 — ⑤와 ①의 차이가 어떻게 벌어지나
- `notes/jpa/domain/PurchaseOrder.java`에서 `customer`의 `fetch = FetchType.LAZY`를 지우고(기본값 EAGER) `nplus1`을 돌려 보자. ①이 ②처럼 되는지
- `PurchaseOrder`의 `lines`에 `@BatchSize(size = 10)`을 붙이고 `nplus1` (B)의 ①을 다시 돌려 보자. 201번이 1 + 200÷10 = 21번이 되는지 본다. (A)를 줄이고 싶으면 `Customer` 클래스 자체에 `@BatchSize`를 붙인다
- `-Pargs=--logging.level.org.hibernate.orm.jdbc.batch=TRACE`로 Hibernate가 배치를 실제로 실행하는 로그(`Executing JDBC batch`)를 보자. IDENTITY에서는 안 나온다
- `spring.jpa.open-in-view`의 경고는 평소 앱의 테스트(`./gradlew test`)를 돌린 뒤 `grep -h open-in-view build/test-results/test/*.xml`로 볼 수 있다(터미널에는 안 찍힌다) — concept [10-2](concept.md#10-2-osiv--spring-boot가-기본으로-켜-두는-것)

## 정리 — 끄고 지우기

H2만 썼다면 정리할 것이 없다. MySQL을 띄웠다면:

```bash
cd docs/notes/jpa
docker compose down -v
```

`-v`가 볼륨까지 지운다. `docker ps -a | grep jpa-`로 남은 게 없는지 확인한다.
