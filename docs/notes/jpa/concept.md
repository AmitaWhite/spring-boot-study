# JPA 성능 — 쿼리가 몇 번 나가는가

`repository.findAll()` 한 줄을 썼는데 SQL이 201번 나간다. 엔티티의 필드 하나를 바꿨을 뿐인데 `save()`를 안 불러도 UPDATE가 나간다.
JPA를 쓰면 "SQL을 안 써도 된다"고 배우지만, 실제로는 **SQL이 언제 · 몇 번 나가는지 모르게 된다**는 뜻에 가깝다.
이 노트는 그 "언제 · 몇 번"을 직접 세어 본다.

- 영속성 컨텍스트가 무엇을 기억하고, 언제 SQL을 내보내는지 (1차 캐시, 변경 감지, 쓰기 지연, flush)
- N+1 문제(목록 1번 + 줄마다 1번씩 쿼리가 더 나가는 것)가 왜 생기고, 해결책 네 가지가 각각 SQL을 몇 번으로 줄이는지
- fetch join의 문제 — 페이징이 메모리에서 일어나고, 컬렉션 두 개를 한 번에 못 가져오는 이유
- 1만 건 INSERT가 방법에 따라 몇십 배 차이 나는 이유, 그리고 IDENTITY(DB의 자동 증가 컬럼으로 id를 받는 전략, [4-4 쓰기 지연](#4-4-쓰기-지연--insert는-모아-뒀다가-나간다))가 배치를 막는 이유
- 벌크 UPDATE 뒤에 남는 옛 값, 트랜잭션이 끝난 뒤 생기는 `LazyInitializationException`과 OSIV(요청이 끝날 때까지 영속성 컨텍스트를 열어 두는 Spring Boot 기본 설정, [10-2 OSIV](#10-2-osiv--spring-boot가-기본으로-켜-두는-것))

예제는 하나다. 고객 · 주문 · 상품 줄 · 쿠폰 네 엔티티(고객 100명, 고객마다 주문 2건, 주문마다 상품 줄 3개, 고객마다 쿠폰 2장)로 거의 모든 실험을 돌린다. 예외는 id 전략만 다른 상품 표 두 개를 쓰는 4-4 · 4-5와 [8절 1만 건 INSERT](#8-1만-건-insert--배치와-identity)이고, 그 자리에서 밝힌다.

모든 숫자는 이 프로젝트에서 H2와 Docker MySQL로 직접 돌려 얻은 값이다. 절차는 [runbook.md](runbook.md), 그림은 [visual.html](visual.html).

> **먼저 읽으면 좋은 것** — 이 노트는 아래 기초를 안다고 치고 진행한다. 낯선 단어가 나오면 건너가 보자.
>
> - [05. 데이터베이스](../basics/05-database.md) — 테이블 · 조인 · 인덱스, JDBC · JPA · Spring Data의 층(8절), 커넥션 (**가장 중요**)
> - [트랜잭션 노트 8~11절](../transactions/concept.md#8-spring-transactional은-어떻게-동작하나--프록시) — `@Transactional`이 프록시로 커넥션과 트랜잭션을 묶는 방식
> - [04. 네트워크](../basics/04-network.md) — "왕복 한 번"이 왜 비싼지 (N+1이 느린 실제 이유)
> - 용어가 막히면 [용어집](../basics/glossary.md)

<!-- 인용 블록 구분 -->

> 측정 환경: MacBook Pro 2018 (Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15 · Docker(OrbStack) · MySQL 8.0.46 · Spring Boot 3.5.15 (Hibernate 6.6.53, Spring Data JPA 3.5.12) · H2 2.3.232 · MySQL Connector/J 9.7.0 · JDK 21.

## 보는 순서 (추천)

| 순서 | 무엇을                                                 | 어디서                                                       | 시간 |
| ---- | ------------------------------------------------------ | ------------------------------------------------------------ | ---- |
| 0    | 기초가 불안하면 05 데이터베이스 7~8절부터              | [basics/05](../basics/05-database.md)                        | 20분 |
| 1    | 1절 먼저 찍어 보기 (답은 적기만)                       | 이 문서                                                      | 5분  |
| 2    | 2~4절: ORM, 연관관계, 영속성 컨텍스트                  | 이 문서 + visual 「영속성 컨텍스트」 탭                      | 35분 |
| 3    | runbook ①: 영속성 컨텍스트 실험                        | [runbook.md](runbook.md)                                     | 10분 |
| 4    | 5~6절: N+1과 해결책                                    | 이 문서 + runbook ② N+1과 해결책 + visual 「N+1」 탭         | 35분 |
| 5    | 7절: fetch join의 문제 (페이징, 컬렉션 두 개)          | 이 문서 + runbook ③ fetch join의 문제                        | 25분 |
| 6    | 8절: 1만 건 INSERT                                     | 이 문서 + runbook ④ 1만 건 INSERT + visual 「INSERT」 탭     | 25분 |
| 7    | 9~10절: 벌크 UPDATE, LazyInitializationException, OSIV | 이 문서 + runbook ⑤ 벌크 UPDATE, LazyInitializationException | 25분 |
| 8    | runbook ⑥: 같은 실험을 MySQL로 — 왕복 비용이 보인다    | [runbook.md](runbook.md)                                     | 20분 |
| 9    | 11절 할 수 있다 · PR에서 물어볼 것                     | 이 문서                                                      | 10분 |
| 10   | 12절 핵심 정리 — 1절 답 맞춰 보기                      | 이 문서                                                      | 5분  |

시간이 없으면 **1절(답 적기) → 5절 → 6절 → 11절 → 12절(답 맞춰 보기)**만 봐도 뼈대는 잡힌다.

## 목차

1. [먼저 찍어 보기](#1-먼저-찍어-보기)
2. [왜 ORM인가 — 객체와 테이블은 생김새가 다르다](#2-왜-orm인가--객체와-테이블은-생김새가-다르다)
3. [연관관계 매핑 — 화살표 한 줄의 뜻](#3-연관관계-매핑--화살표-한-줄의-뜻)
4. [영속성 컨텍스트 — JPA의 작업용 메모장](#4-영속성-컨텍스트--jpa의-작업용-메모장)
5. [지연 로딩과 N+1](#5-지연-로딩과-n1)
6. [N+1 해결책 네 가지](#6-n1-해결책-네-가지)
7. [fetch join의 문제](#7-fetch-join의-문제)
8. [1만 건 INSERT — 배치와 IDENTITY](#8-1만-건-insert--배치와-identity)
9. [벌크 UPDATE는 메모장을 건너뛴다](#9-벌크-update는-메모장을-건너뛴다)
10. [LazyInitializationException과 OSIV](#10-lazyinitializationexception과-osiv)
11. [할 수 있다 · PR에서 물어볼 것](#11-할-수-있다--pr에서-물어볼-것)
12. [핵심 정리 (복습용)](#12-핵심-정리-복습용)

---

## 1. 먼저 찍어 보기

읽기 전에 아래 열한 질문에 답을 적는다. 숫자는 "몇 번쯤", "몇 배쯤"으로 어림해도 된다. 맞혀야 하는 게 아니라, 틀린 곳이 이 노트에서 가장 오래 남는 곳이다. 답은 각 절의 결과에서 하나씩 나오고, [12절 핵심 정리](#12-핵심-정리-복습용)에서 한 번에 맞춰 본다.

데이터: 고객 100명, 고객마다 주문 2건(200건), 주문마다 상품 줄 3개(600개), 고객마다 쿠폰 2장(200장).
"SQL"은 JDBC 드라이버에 실제로 넘어간 문장 수다(세는 방법은 [runbook](runbook.md#sql을-어떻게-세나)).

1. 한 트랜잭션에서 같은 id로 `find`를 두 번 하면 SQL은 몇 번 나갈까? 두 객체는 `==`일까? (4-2절)
2. 엔티티의 필드만 바꾸고 `save()`를 안 부르면, 커밋 때 UPDATE가 나갈까? (4-3절)
3. `persist`를 3번 한 직후, INSERT는 몇 번 나갔을까? id 전략이 SEQUENCE(DB 시퀀스에서 번호를 미리 받는 전략)일 때와 IDENTITY일 때 같을까? (4-4절)
4. 연관을 LAZY(처음 쓸 때 가져오는 설정)로 둔 채 주문 200건을 읽고 줄마다 고객 이름을 찍으면 SQL은 몇 번일까? 상품 줄 수를 찍으면? (5-2절)
5. 4번을 join fetch(연관까지 JOIN으로 한 번에 가져오는 쿼리 문법)로 바꾸면 SQL은 몇 번일까? H2와 MySQL에서 빨라지는 배수가 같을까? (5-3 · 6절)
6. `@ManyToOne`을 EAGER(즉시 로딩)로 두면, 연관을 **안 읽는** 화면에서 SQL은 몇 번일까? (5-4절)
7. 고객 목록을 주문 컬렉션과 함께 fetch join하고 첫 페이지 10명만 달라고 하면, SQL에 `limit`이 붙을까? (7-1절)
8. `List` 컬렉션 두 개를 한 번에 fetch join하면? `Set`으로 바꾸면 읽는 행 수는? (7-2절)
9. 1만 건 INSERT에서 IDENTITY에 JDBC 배치를 켜면 JDBC 호출은 몇 번일까? 가장 빠른 방법과 몇 배 차이 날까? (8절)
10. JPQL(엔티티 이름으로 쓰는 JPA의 쿼리 언어, 4-5)로 벌크 UPDATE를 한 뒤 같은 트랜잭션에서 다시 조회하면 새 값이 보일까? (9절)
11. 트랜잭션이 끝난 뒤 `order.getLines().size()`를 부르면? `order.getCustomer().getId()`는? (10-1절)

---

## 2. 왜 ORM인가 — 객체와 테이블은 생김새가 다르다

자바는 객체가 객체를 **가리킨다**. 주문 객체 안에 고객 객체가 들어 있고, 주문 상품 목록이 들어 있다.

```java
// 설명용 예시 (레포에 없음)
PurchaseOrder order = ...;
order.getCustomer().getName();   // 주문 → 고객
order.getLines().size();         // 주문 → 상품 줄 목록
```

DB는 행이 행을 **번호로 참조**한다. 주문 행에는 고객 객체가 아니라 `customer_id` 숫자만 있다.

```text
jpa_customers       jpa_orders                     jpa_order_lines
┌────┬───────┐     ┌────┬─────────────┬────────┐  ┌────┬──────────┬─────┐
│ id │ name  │     │ id │ customer_id │ status │  │ id │ order_id │ ... │
├────┼───────┤     ├────┼─────────────┼────────┤  ├────┼──────────┼─────┤
│  1 │ 고객1 │◀────│ 10 │      1      │ PAID   │◀─│ 77 │    10    │     │
└────┴───────┘     └────┴─────────────┴────────┘  └────┴──────────┴─────┘
```

객체 그래프를 테이블로, 테이블을 객체 그래프로 옮기는 일을 손으로 하면 이렇게 된다(생성자는 설명용).

```java
// 설명용 예시 (레포에 없음)
// JDBC로 직접: 주문 하나와 고객을 객체로 조립
ResultSet rs = st.executeQuery(
    "select o.id, o.status, c.id, c.name from jpa_orders o " +
    "join jpa_customers c on c.id = o.customer_id where o.id = 10");
rs.next();
Customer c = new Customer(rs.getLong(3), rs.getString(4));
PurchaseOrder o = new PurchaseOrder(rs.getLong(1), c, rs.getString(2));
```

**ORM(Object-Relational Mapping)** 은 이 조립을 대신 해 주는 도구다. JPA는 그 표준 규격이고, Hibernate는 JPA의 구현체다([basics/05 8절 자바에서 DB까지의 층](../basics/05-database.md#8-자바에서-db까지의-층--jdbc--jpa--spring-data)).
편해지는 대신 대가가 있다. **어떤 SQL이 언제 나갈지를 Hibernate가 정한다.** 이 노트의 모든 문제는 여기서 나온다.

> 실험 코드의 도메인: 고객(`Customer`) 100명, 고객마다 주문(`PurchaseOrder`) 2건, 주문마다 상품 줄(`OrderLine`) 3개, 고객마다 쿠폰(`Coupon`) 2장.
> 코드는 [`notes/jpa`](../../../src/main/java/com/example/demo/notes/jpa/README.md) 패키지에 있다.

---

## 3. 연관관계 매핑 — 화살표 한 줄의 뜻

실험 코드의 주문 엔티티를 줄이면 이렇다.

```java
// PurchaseOrder.java · 클래스와 필드 일부
@Entity
@Table(name = "jpa_orders")
public class PurchaseOrder {
    @Id @GeneratedValue(strategy = GenerationType.SEQUENCE, ...)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)   // 주문 여러 개 → 고객 하나
    @JoinColumn(name = "customer_id")    // DB에는 customer_id 컬럼
    private Customer customer;

    @OneToMany(mappedBy = "order")       // 주문 하나 → 상품 줄 여러 개
    private List<OrderLine> lines;       // DB에는 컬럼이 없다
}
```

| 어노테이션    | 뜻                    | DB에서                         | 기본 로딩 |
| ------------- | --------------------- | ------------------------------ | --------- |
| `@ManyToOne`  | 여러 개 → 하나        | 내 테이블에 외래 키 컬럼       | **EAGER** |
| `@OneToOne`   | 하나 → 하나           | 한쪽 테이블에 외래 키 컬럼     | **EAGER** |
| `@OneToMany`  | 하나 → 여러 개 (목록) | 상대 테이블의 외래 키로 찾는다 | LAZY      |
| `@ManyToMany` | 여러 개 ↔ 여러 개     | 중간 테이블                    | LAZY      |

- **외래 키(FK)** 는 "다른 테이블의 행 번호를 적어 둔 컬럼"이다([basics/05 2절 관계형 DB 기본](../basics/05-database.md#2-관계형-db-기본--테이블--키--sql)). `jpa_orders.customer_id`가 그것이다.
- **`mappedBy`**: "외래 키는 상대편(`OrderLine.order`)이 관리한다"는 표시다. 외래 키를 가진 쪽을 **연관관계의 주인**이라고 한다. `order.getLines().add(line)`만 하고 `line.setOrder(order)`를 안 하면 DB에는 아무것도 안 바뀐다. DB에 쓰는 건 주인 쪽이다.
- **기본 로딩**: 하나짜리 연관(`@ManyToOne`, `@OneToOne`)의 기본이 EAGER(즉시)라는 것이 문제다. JPQL로 목록을 읽으면 EAGER는 N+1을 앞당겨 일으킨다([5-4 EAGER로 바꾸면 해결될까](#5-4-eager로-바꾸면-해결될까--아니다)). 실무 규칙은 거의 하나로 정리된다. **모든 연관을 LAZY로 두고, 필요한 곳에서 한 번에 가져온다([6절 N+1 해결책 네 가지](#6-n1-해결책-네-가지)).**

---

## 4. 영속성 컨텍스트 — JPA의 작업용 메모장

### 4-1. 무엇인가

트랜잭션 하나 동안 JPA가 들고 있는 **"지금까지 읽고 쓴 엔티티 목록"** 이다. 엔티티 매니저(Hibernate의 `Session`) 하나에 하나씩 있다.
Spring에서는 보통 **트랜잭션 하나 = 영속성 컨텍스트 하나**다. `@Transactional` 메서드가 시작될 때 생기고 끝날 때 사라진다(예외는 요청이 끝날 때까지 영속성 컨텍스트를 열어 두는 OSIV — [10-2 OSIV](#10-2-osiv--spring-boot가-기본으로-켜-두는-것)).

```text
@Transactional 시작 ───────────────────────────────────── 커밋
   │                                                      │
   │   영속성 컨텍스트 (메모장)                            │
   │   ┌─────────────────────────────────────────────┐    │
   │   │ 1차 캐시  Customer#1 → 객체 · 처음 읽은 값   │    │
   │   │           Order#10   → 객체 · 처음 읽은 값   │    │
   │   │ 쓰기 대기 INSERT Coupon#201                  │    │
   │   └─────────────────────────────────────────────┘    │
   │                                           flush ─────┤ 대기 SQL을 DB로
```

엔티티의 상태는 넷이다.

| 상태              | 뜻                                    | 예                               |
| ----------------- | ------------------------------------- | -------------------------------- |
| 비영속 (new)      | 그냥 자바 객체. JPA가 모른다          | `new Customer("고객")` 직후      |
| 영속 (managed)    | 메모장에 올라 있다. 바꾸면 JPA가 안다 | `find`로 읽은 것, `persist`한 것 |
| 준영속 (detached) | 한때 메모장에 있었지만 이제 없다      | 트랜잭션이 끝난 뒤의 엔티티      |
| 삭제 (removed)    | 커밋 때 DELETE될 예정                 | `remove`한 것                    |

아래 4-2~4-6은 [runbook ① 영속성 컨텍스트](runbook.md)의 출력이다. H2와 MySQL 결과가 같다(시퀀스 호출 수만 다르다 — [4-4 쓰기 지연](#4-4-쓰기-지연--insert는-모아-뒀다가-나간다)).

**실험 준비** — `./gradlew -q jpaLab -Pscenario=pc` 한 번이 (a)~(f)를 순서대로 돌린다(H2). 시작할 때 표를 비우고 기본 데이터(고객 100명 `고객-001`~`고객-100`, 등급은 모두 `BASIC`)를 다시 넣는다. (a)(b)(c)(f)는 id가 가장 작은 고객 한 명을 읽고 고친다. (d)(e)만 고객 대신 **상품 표 두 개**를 쓴다. `jpa_identity_items`(`IdentityItem`)와 `jpa_sequence_items`(`SequenceItem`)는 열이 `id` · `name` · `price`로 같고 id 전략만 IDENTITY와 SEQUENCE로 다르다. 1절 질문 1~3의 답이 여기서 나온다.

**출력 읽는 법** — 전체 출력은 맨 위에 어느 DB로 돌렸는지(`DB: H2 2.3.232`)와 시나리오 제목(`== pc — 영속성 컨텍스트`)이 먼저 찍히고, 이 노트는 그 아래만 옮긴다. 줄 앞의 (a)~(f)는 실험 이름이다. "SQL N번"은 그 실험 동안 JDBC 드라이버에 넘어간 문장 수다(실험 코드가 DataSource를 감싸서 센다, [runbook "SQL을 어떻게 세나"](runbook.md#sql을-어떻게-세나)). `1.` `2.`로 시작하는 줄은 실제로 나간 SQL을 나간 순서대로 찍은 것이고, 길면 뒤를 `…`로 자른다.

### 4-2. 1차 캐시 — 같은 걸 두 번 읽으면

```text
(a) 한 트랜잭션에서 같은 id 를 find 두 번
    SQL 1번, 두 객체 == → true
(b) 트랜잭션 두 개에서 한 번씩 find
    SQL 2번, 두 객체 == → false
```

- 처음 `find(Customer.class, 1L)`은 메모장에 없으니 SELECT를 보내고, 결과 객체를 메모장에 **id를 열쇠로** 적어 둔다. 이게 **1차 캐시**다.
- 두 번째 `find`는 메모장에서 꺼낸다. SQL이 없고, **같은 객체**가 나온다(`==`가 true). 그래서 한 트랜잭션 안에서는 "같은 행 = 같은 자바 객체"가 보장된다(동일성 보장).
- 트랜잭션이 다르면 메모장도 다르다. 그래서 (b)는 SQL 2번, 서로 다른 객체다.
- "캐시"라는 이름 때문에 오해하기 쉬운데, 1차 캐시는 **트랜잭션 하나 동안만** 산다. 여러 요청이 나눠 쓰는 캐시가 아니다. 성능 도구라기보다 **"같은 행을 두 객체로 만들지 않기 위한 장치"** 다.

### 4-3. 변경 감지 — `save()`를 안 불러도 UPDATE가 나간다

```text
(c) find → 이름만 바꾸고 save 안 함 → 커밋
    SQL 2번 (UPDATE 1번)
    1. select c1_0.id,c1_0.grade,c1_0.name from jpa_customers c1_0 where c…
    2. update jpa_customers set grade=?,name=? where id=?
    다시 읽은 이름 = 이름-바꿈
```

`find`로 읽을 때 Hibernate는 객체와 함께 **처음 읽은 값의 사본(스냅숏)** 을 메모장에 둔다. 커밋 직전 flush 때 메모장의 모든 엔티티를 스냅숏과 하나하나 비교해서, 달라진 것이 있으면 UPDATE를 만든다. 이게 **변경 감지(dirty checking)** 다.

- 그래서 영속 상태의 엔티티는 **필드만 바꾸면 끝**이다. `repository.save(customer)`를 또 부를 필요가 없다(불러도 결과는 같다).
- UPDATE가 `name`만이 아니라 **`grade=?,name=?` 모든 컬럼**을 SET한다. Hibernate는 기본으로 엔티티마다 UPDATE 문장 하나를 미리 만들어 재사용하기 때문이다. 바뀐 컬럼만 쓰고 싶으면 `@DynamicUpdate`를 붙인다(컬럼이 아주 많은 테이블에서만 고려할 일).
- 비교 비용은 메모장에 올라 있는 엔티티 수에 비례한다. 엔티티를 수만 개 읽기만 하는 트랜잭션이라면 `@Transactional(readOnly = true)`가 도움이 된다. Spring이 Hibernate 세션을 읽기 전용으로 바꿔서 스냅숏을 안 두고 변경 감지도 건너뛴다([트랜잭션 노트 11절 readOnly](../transactions/concept.md#11-readonly--무엇을-해-주고-무엇을-안-해-주나)). 레플리카로 보내 주는 것과는 별개다([복제 노트 3절 `readOnly = true`는 정말 레플리카로 가나](../replication/concept.md#3-readonly--true는-정말-레플리카로-가나)).

### 4-4. 쓰기 지연 — INSERT는 모아 뒀다가 나간다

(d)는 고객 대신 id 전략만 다른 상품 표 두 개(`jpa_sequence_items` · `jpa_identity_items`)에 한 트랜잭션에서 3행씩 넣고, persist 직후와 커밋 후의 INSERT 수를 센다.

```text
(d) persist 3개 — 커밋 전후에 나간 INSERT 수
    id 전략       persist 직후   커밋 후   그 밖의 SQL
    SEQUENCE                 0         3    2 (시퀀스)
    IDENTITY                 3         3             0
```

`persist()`는 "이 객체를 저장해 줘"이지 "지금 INSERT 해"가 아니다. Hibernate는 INSERT를 메모장의 **쓰기 대기열**에 쌓아 두고 flush 때 한꺼번에 보낸다. 이게 **쓰기 지연(transactional write-behind)** 이다. 모아서 보내기 때문에 INSERT 여러 개를 한 번에 보내는 JDBC 배치([8-2 JDBC 배치](#8-2-jdbc-배치--문장을-모아서-한-번에-보낸다))가 가능해진다.

그런데 IDENTITY는 `persist` 직후에 INSERT가 이미 3번 나갔다. 이유는 **id를 언제 아느냐**다.

| id 전략             | id는 누가 정하나                                        | 그래서                                                      |
| ------------------- | ------------------------------------------------------- | ----------------------------------------------------------- |
| `IDENTITY`          | DB의 자동 증가 컬럼(MySQL `AUTO_INCREMENT`)이 INSERT 때 | id를 알려면 **INSERT를 해 봐야** 한다 → persist 즉시 INSERT |
| `SEQUENCE` (pooled) | DB 시퀀스에서 번호를 **50개씩 미리** 받아 둔다          | id를 INSERT 전에 안다 → INSERT를 미룰 수 있다               |

영속성 컨텍스트는 엔티티를 id로 적어 두는 메모장이다([4-2 1차 캐시](#4-2-1차-캐시--같은-걸-두-번-읽으면)). 그래서 persist 시점에 id가 반드시 있어야 하고, IDENTITY는 그 id를 얻으려고 INSERT를 당장 실행할 수밖에 없다.

"그 밖의 SQL 2 (시퀀스)"는 번호를 받으러 간 횟수다. 새로 만든 시퀀스는 처음 받은 값이 1이라 Hibernate는 그 1 하나만 쓰고, 두 번째 id를 만들 때 다음 묶음(2~51)을 받으러 한 번 더 간다. 그 뒤로는 50개를 다 쓸 때까지 DB에 안 간다. MySQL에서는 이 숫자가 4가 된다. **MySQL에는 시퀀스가 없어서** Hibernate가 `jpa_sequence_items_seq`라는 **테이블로 시퀀스를 흉내 내고**(SELECT + UPDATE 두 문장) 있기 때문이다. 이 차이가 1만 건 INSERT에서는 번호 받기마다 커밋이 붙는 큰 비용으로 돌아온다([8-5 MySQL에서 SEQUENCE가 IDENTITY보다 느렸던 이유](#8-5-mysql에서-sequence가-identity보다-느렸던-이유)).

### 4-5. flush — 메모장을 DB에 반영하는 순간

(e)는 `jpa_sequence_items`를 비운 뒤 한 행을 persist 하고, 같은 트랜잭션에서 그 표의 행 수를 JPQL로 센다. 실행 순서에는 시퀀스 호출을 빼고 찍는다.

```text
(e) persist 1개 → 같은 트랜잭션에서 JPQL count
    persist 직후 INSERT 0번, count 결과 = 1 — 실행 순서:
    1. insert into jpa_sequence_items (name,price,id) values (?,?,?)
    2. select count(si1_0.id) from jpa_sequence_items si1_0
```

(**JPQL**은 JPA의 쿼리 언어다. 테이블 · 컬럼이 아니라 **엔티티 클래스와 필드 이름**으로 쓴다 — `select count(si) from SequenceItem si`. Hibernate가 이걸 실제 SQL로 번역해 보낸다.)

**flush**는 쓰기 대기열과 변경 감지 결과를 SQL로 만들어 DB에 보내는 일이다. 커밋이 아니다. flush된 변경도 커밋 전까지는 롤백될 수 있다.

flush가 일어나는 대표적인 때는 셋이다(벌크 UPDATE([9절 벌크 UPDATE](#9-벌크-update는-메모장을-건너뛴다))와 native SQL(아래 인용) 직전에도 일어난다).

1. 트랜잭션 커밋 직전 (가장 흔하다)
2. **JPQL 쿼리 실행 직전** — 단, 그 쿼리가 건드리는 테이블에 대기 중인 변경이 있을 때만
3. `em.flush()`를 직접 부를 때

flush가 일어나면 겹치는 테이블 것만이 아니라 대기 중인 변경 **전부**를 보낸다.

(e)가 2번(JPQL 쿼리 실행 직전)이다. INSERT를 미뤄 둔 채로 `select count`를 DB에 보내면 DB는 새 행을 모르니 0이 나올 것이다. 그래서 Hibernate는 count를 보내기 **직전에** 대기 중이던 INSERT를 먼저 보냈다. 결과는 1로 맞다.

> 흔한 오해: "JPA는 JPQL 실행 전에 **항상** flush 한다." JPA 명세는 "쿼리 결과에 영향을 줄 수 있는 변경이 보이게 하라"고만 요구한다. Hibernate는 **겹치는 테이블이 있을 때만** flush 한다. 무관한 테이블의 쿼리 앞에서는 flush가 없다. 반대로 EntityManager로 **native SQL**(JPQL이 아니라 DB의 SQL을 그대로 쓰는 쿼리, `em.createNativeQuery(...)`)을 실행하면 어느 테이블을 건드리는지 알 수 없으니 항상 flush 한다.

### 4-6. 준영속 — 트랜잭션 밖에서 고치면 아무 일도 없다

(f)의 고객은 (c)에서 이름을 `이름-바꿈`으로 바꿔 둔 그 고객이다. 트랜잭션 하나로 읽어 둔 객체의 이름을 트랜잭션 밖에서 `준영속-바꿈`으로 바꾼 뒤, 빈 트랜잭션 하나를 커밋하고 DB를 다시 읽는다.

```text
(f) 트랜잭션 밖(준영속) 객체의 이름을 바꾸고 다른 트랜잭션 커밋
    SQL 0번, DB 이름 = 이름-바꿈 (객체는 준영속-바꿈)
    merge 하면 → SQL 2번 (SELECT 후 UPDATE), DB 이름 = 준영속-바꿈
```

트랜잭션이 끝나면 메모장이 사라지고, 그 안에 있던 엔티티는 **준영속**이 된다. 자바 객체는 그대로 쓸 수 있지만 JPA는 더 이상 지켜보지 않는다. 그래서 필드를 바꾸고 다른 트랜잭션을 커밋해도 SQL이 0번이다.

`merge()`는 준영속 객체의 값을 새 메모장의 영속 객체로 **복사**한다. 메모장에 그 id가 없으니 먼저 SELECT로 읽어 오고, 값을 덮어쓴 뒤 변경 감지로 UPDATE가 나간다(SQL 2번). 주의할 점은 **merge가 돌려준 객체가 영속이고, 넘긴 객체는 여전히 준영속**이라는 것이다.

> Spring Data의 `save()`는 이렇게 동작한다: `isNew(entity) ? em.persist(entity) : em.merge(entity)`. isNew는 기본으로 래퍼 타입(`Long` 등) `@Version` 필드가 있으면 그 값이 null인가, 없으면 id가 null인가(원시 타입이면 0인가)로 판단한다. 그래서 **id를 직접 넣는 엔티티**(예: 주문 번호를 앱이 만든다)를 `save()`하면 새 엔티티인데도 merge로 가서 **INSERT 전에 SELECT가 한 번 더** 나간다. 이럴 땐 엔티티가 `Persistable`을 구현해 isNew를 직접 알려 주거나, `@Version Long version` 필드를 둔다(새 엔티티는 version이 null이라 persist로 간다).

---

## 5. 지연 로딩과 N+1

### 5-1. 지연 로딩은 "가짜 객체"로 한다

LAZY로 매핑된 연관을 가진 주문을 읽으면, Hibernate는 그 `customer` 자리에 진짜 고객 대신 **프록시(대리 객체)** 를 넣어 둔다. id만 알고 나머지는 비어 있는 객체다.
`getName()`처럼 id 말고 다른 값을 처음 꺼내는 순간, 프록시가 그제서야 SELECT를 보낸다.

```text
order.getCustomer()            → Customer$HibernateProxy (id=1, 나머지 빔)
order.getCustomer().getId()    → 1   (SQL 없음 — 주문 행의 customer_id로 안다)
order.getCustomer().getName()  → SELECT ... FROM jpa_customers WHERE id = 1
```

컬렉션(`order.getLines()`)도 비슷하다. 빈 껍데기 컬렉션(`PersistentBag`)이 들어 있다가 `size()`나 반복을 처음 하는 순간 SELECT를 보낸다.

(이 프록시는 [트랜잭션 노트의 `@Transactional` 프록시](../transactions/concept.md#8-1-진짜-객체-대신-대리인이-주입된다)와 같은 원리 — "진짜 대신 대리인이 서 있다"다.)

### 5-2. N+1 — 목록 1번 + 하나씩 N번

화면에 주문 목록 200건을 그리면서 각 줄에 고객 이름과 상품 줄 수를 찍는다고 하자.

```java
// 설명용 예시 (레포에 없음) — 실험은 NPlusOneLab.java · run()
List<PurchaseOrder> orders = em.createQuery(
        "select o from PurchaseOrder o", PurchaseOrder.class)
    .getResultList();                        // SQL 1번: 주문 200건
for (PurchaseOrder o : orders) {
    print(o.getCustomer().getName());        // (A) 고객 프록시 초기화
    print(o.getLines().size());              // (B) 컬렉션 초기화
}
```

**실험 준비** — 데이터는 기본 데이터 그대로다(고객 100명 · 주문 200건 · 상품 줄 600개). `./gradlew -q jpaLab -Pscenario=nplus1 -Pdb=mysql`이 위 코드처럼 주문 200건을 읽고 (A) 주문마다 고객 이름을, (B) 주문마다 상품 줄 수를 읽는다. 위 코드 그대로인 방법이 ①이고, 나머지 ②~⑥은 EAGER와 해결책 넷이다([5-4 EAGER로 바꾸면 해결될까](#5-4-eager로-바꾸면-해결될까--아니다) · [6절 N+1 해결책 네 가지](#6-n1-해결책-네-가지)). 방법마다 한 번 예열하고 5번 재며, 매번 새 트랜잭션(빈 영속성 컨텍스트)이라 앞 실행의 1차 캐시 덕을 보지 않는다. 1절 질문 4의 답이 여기서 나온다.

**출력 읽는 법** — 표 한 줄이 방법 하나다. 줄 앞 원문자는 실험 코드가 붙인 방법 번호다(① LAZY 그대로 · ② EAGER · ③ join fetch · ④ `@EntityGraph` · ⑤ 배치 페치 · ⑥ DTO 프로젝션). "SQL"은 마지막 실행에서 JDBC 드라이버에 넘어간 문장 수, "ms"는 5번 잰 시간의 중앙값, "결과"는 (A)는 읽은 이름 수 · (B)는 상품 줄 합계, "읽은 행"은 DB가 돌려준 행 수다. 표 아래 `+N = …` 줄은 실험 코드가 찍는 설명이다.

[runbook ⑥-2 N+1 — 왕복 비용이 보인다](runbook.md)의 MySQL 출력 중 "① LAZY 그대로" 줄이다.

```text
  (A) 주문마다 고객 이름 읽기 — 결과: 읽은 이름 수
    방식                             SQL      ms    결과  읽은 행
    ① LAZY 그대로                    101     137     200      300
    +N = 서로 다른 고객 수(100). 같은 고객의 두 번째 주문은 1차 캐시에서 꺼낸다

  (B) 주문마다 상품 줄 수 읽기 — 결과: 상품 줄 합계
    방식                             SQL      ms    결과  읽은 행
    ① LAZY 그대로                    201     229     600      800
    +N = 주문 수(200). 컬렉션은 주문마다 따로라 캐시 덕을 못 본다
```

목록을 가져오는 쿼리 **1번** + 줄마다 연관을 가져오는 쿼리 **N번**. 그래서 **N+1 문제**라고 부른다.

여기서 N이 무엇인지가 (A)와 (B)에서 다르다.

- (A) 주문은 200건인데 SQL은 101번이다. 고객은 100명뿐이고, 같은 고객의 두 번째 주문은 **1차 캐시**(4-2)에서 꺼내기 때문이다. 즉 **+N = 서로 다른 외래 키 값의 수**다. 실무 데이터가 "주문 1만 건, 고객 9천 명"이라면 +9천이다.
- (B) 상품 줄 목록은 주문마다 다른 컬렉션이라 캐시 덕을 못 본다. **+N = 주문 수(200)** 다.

N+1이 무서운 이유는 **코드에 SQL이 안 보인다**는 것이다. 위 코드에는 쿼리가 한 줄뿐이다. 개발 DB에 데이터가 10건일 때는 아무도 모르다가, 운영에서 목록이 1,000건이 되면 쿼리가 1,001번 나간다.

### 5-3. 왜 느린가 — 왕복 횟수

같은 실험을 H2(같은 JVM 안의 메모리 DB)와 MySQL(Docker)에서 돌린 시간이다.

| (B) 상품 줄 수 읽기 | SQL | H2   | MySQL | MySQL에서 SQL 한 번당 |
| ------------------- | --- | ---- | ----- | --------------------- |
| ① LAZY 그대로       | 201 | 34ms | 229ms | 약 1.1ms              |
| ③ join fetch        | 1   | 11ms | 11ms  | —                     |

H2에서는 3배 차이였던 것이 MySQL에서는 **20배**가 됐다. SQL 하나하나가 느린 게 아니다. 쿼리 한 번마다 이런 일이 생긴다.

```text
자바 ── 요청 ──▶ (네트워크) ──▶ MySQL: 파싱 · 실행 · 결과 만들기
자바 ◀── 결과 ── (네트워크) ◀──
     ↑ 이 왕복 하나가 약 1ms. 200번이면 200ms
```

H2는 같은 프로세스 안에서 메서드를 부르는 것과 비슷해서 왕복 비용이 거의 없다. 그래서 **H2로만 테스트하면 N+1이 안 보인다.** 그리고 여기 MySQL은 같은 노트북 안의 Docker다. 실제 서비스처럼 DB가 다른 서버에 있으면 왕복 하나가 더 비싸다(같은 데이터센터 안이라도 네트워크 왕복이 하나 더 붙는다). [basics/04](../basics/04-network.md)의 TCP 왕복 이야기가 여기서 돈이 된다.

정리하면 **비용 ≈ 왕복 횟수 × 왕복 한 번의 비용**이다. N+1을 고친다는 건 왕복 횟수를 N+1에서 1~2로 줄이는 일이다.

### 5-4. EAGER로 바꾸면 해결될까 — 아니다

"LAZY라서 나중에 하나씩 가져오니까, EAGER(즉시 로딩)로 바꾸면 처음에 같이 가져오지 않을까?" 해 보면 이렇다. 5-2와 같은 실험(MySQL)의 ② 줄과, 연관을 하나도 안 읽고 `getResultList()`만 했을 때의 SQL 수다. 줄 끝의 (A) · (B)는 어느 표에서 왔는지다.

```text
② EAGER 효과(fetch profile)      101     115     200      300   (A)
② EAGER 효과(fetch profile)      201     268     600      800   (B)
연관을 안 읽고 getResultList() 만 해도: ① 1번, ② 101번   (A)
연관을 안 읽고 getResultList() 만 해도: ① 1번, ② 201번   (B)
```

SQL 수가 LAZY와 똑같다. 게다가 **연관을 전혀 안 읽어도** 101번 / 201번이 나간다.

이유는 JPQL이 동작하는 방식에 있다. `select o from PurchaseOrder o`는 글자 그대로 SQL `select ... from jpa_orders`로 번역된다. 매핑에 EAGER라고 적혀 있어도 JPQL 번역은 그걸 보고 JOIN을 붙이지 않는다. 대신 결과를 받은 직후 "EAGER니까 지금 채워야 한다"며 **연관 대상마다 따로 SELECT**를 보낸다(고객이면 서로 다른 고객 100명 → 100번, 상품 줄이면 주문 200건 → 200번). N+1이 사라진 게 아니라 **앞당겨졌을 뿐**이고, 고객 이름이 필요 없는 화면에서도 비용을 낸다.

(`em.find(PurchaseOrder.class, id)`처럼 id로 한 건을 찾을 때는 Hibernate가 EAGER 연관을 JOIN으로 같이 가져온다. "EAGER는 JOIN으로 가져온다"는 설명은 이 경우에만 맞다.)

그래서 실무 규칙이 **"`@ManyToOne`, `@OneToOne`에는 `fetch = LAZY`를 꼭 적는다"** 이다. 기본값이 EAGER라 안 적으면 EAGER가 된다.

> 실험 메모: ②는 엔티티를 하나 더 만드는 대신 Hibernate의 fetch profile(`@FetchProfile`, SELECT + EAGER)을 세션에서 켜서 재현했다. SQL 수는 진짜 EAGER와 같지만, (B)의 시간(268ms)에는 프로필용 로더를 만드는 비용이 섞여 있을 수 있다. 시간보다 **SQL 수**를 보자.

---

## 6. N+1 해결책 네 가지

같은 (A)·(B) 문제를 네 가지 방법으로 푼 결과다(MySQL, 중앙값 5회. 실험 준비와 표 읽는 법은 [5-2 N+1](#5-2-n1--목록-1번--하나씩-n번)과 같다. 전체 출력은 runbook ⑥-2 N+1 — 왕복 비용이 보인다, H2 결과는 runbook ② N+1과 해결책). ⑥의 DTO(Data Transfer Object)는 값만 담아 나르는 객체다([6-4 DTO 프로젝션](#6-4-dto-프로젝션--엔티티가-아니라-필요한-값만)).

```text
  (A) 주문마다 고객 이름 읽기 — 결과: 읽은 이름 수
    방식                             SQL      ms    결과  읽은 행
    ① LAZY 그대로                    101     137     200      300
    ③ join fetch                       1     9.4     200      200
    ④ @EntityGraph                     1     9.5     200      200
    ⑤ 배치 페치 100                    2      14     200      300
    ⑥ DTO 프로젝션                     1     4.6     200      200

  (B) 주문마다 상품 줄 수 읽기 — 결과: 상품 줄 합계
    방식                             SQL      ms    결과  읽은 행
    ① LAZY 그대로                    201     229     600      800
    ③ join fetch                       1      11     600      600
    ④ @EntityGraph                     1      12     600      600
    ⑤ 배치 페치 100                    3      14     600      800
    ⑥ DTO 프로젝션                     1     4.4     600      200
```

"읽은 행"은 DB가 돌려준 행 수(`ResultSet.next()` 횟수)다. 쿼리 수와 함께 보면 각 방법의 성격이 보인다.

### 6-1. join fetch — "이번 쿼리에서는 같이 가져와"

```java
// NPlusOneLab.java · run() · 일부 (query()를 풀어 씀)
em.createQuery("select o from PurchaseOrder o join fetch o.customer",
        PurchaseOrder.class).getResultList();
// SQL: select o.*, c.* from jpa_orders o join jpa_customers c on ...
```

JPQL에 `join fetch`를 쓰면 SQL 한 번에 JOIN으로 연관까지 가져와서 프록시 대신 진짜 객체를 채운다. 가장 직접적이고 가장 많이 쓴다.

- (B)처럼 **컬렉션**을 join fetch 하면 주문 1건이 상품 줄 3행으로 불어난다. DB는 600행을 돌려줬지만 결과는 주문 200건이다. Hibernate 6은 엔티티 결과의 중복을 **메모리에서 자동으로** 걸러 준다. 예전(5.x) 글에서 보던 `select distinct o ...`는 이제 필요 없다(쓰면 SQL에 DISTINCT가 그대로 붙는다).
- `join fetch`는 inner join이다. 고객이 없는(`customer_id`가 null인) 주문은 결과에서 빠진다. 빠지면 안 되면 `left join fetch`를 쓴다.
- 단, 중복을 거르는 건 행을 **받은 뒤**다. 네트워크로 온 행 수(600)는 줄지 않는다. 이 "곱해진 행" 때문에 컬렉션 fetch join에 페이징을 걸면 메모리에서 자르고, 컬렉션 두 개는 한 번에 못 가져온다([7절 fetch join의 문제](#7-fetch-join의-문제)).

### 6-2. `@EntityGraph` — 어노테이션으로 쓰는 join fetch

```java
// PurchaseOrderRepository.java · findAllWithCustomer()
@EntityGraph(attributePaths = "customer")
@Query("select o from PurchaseOrder o")
List<PurchaseOrder> findAllWithCustomer();
```

Spring Data 리포지토리 메서드에 "이 연관도 같이"라고 적는다. 결과도 SQL 수도 join fetch와 같다(SQL 1번). JPQL을 안 쓰는 `findAll()` 같은 메서드에도 붙일 수 있는 게 장점이다. 보통 LEFT JOIN으로 번역된다.

### 6-3. 배치 페치 — "하나씩 말고 100개씩 모아서"

```properties
# 설명용 예시 (레포에 없음) — 실험은 Session#setFetchBatchSize(100)
spring.jpa.properties.hibernate.default_batch_fetch_size=100
```

쿼리는 그대로 두고, 프록시나 컬렉션을 초기화할 때 **아직 초기화 안 된 다른 것들까지 IN 절로 묶어서** 가져온다.

```text
⑤ 의 SQL 끝부분 (? 개수 = 배치 크기, 빈자리는 null 바인딩):
  2. … where c1_0.id in (?,?,…,?)  (? 100개)          ← (A) 고객 100명
  2. … where l1_0.order_id in (?,?,…,?)  (? 100개)    ← (B) 주문 1~100
  3. … where l1_0.order_id in (?,?,…,?)  (? 100개)    ← (B) 주문 101~200
```

N+1이 **1 + N/100** 이 된다. 설정 한 줄로 프로젝트 전체에 적용되고, JOIN이 아니라 행이 곱해지지 않으며, 페이징과도 충돌하지 않는다([7-1 컬렉션 fetch join + 페이징](#7-1-컬렉션-fetch-join--페이징--메모리에서-페이징)). 그래서 **"전역으로 배치 페치를 켜 두고, 꼭 필요한 곳만 join fetch"** 가 흔한 기본 전략이다.

- `?` 개수는 실제 남은 개수와 상관없이 **항상 배치 크기만큼**이다. 남는 자리는 null을 바인딩한다. 문장 모양이 하나로 고정되어야 DB가 실행 계획을 재사용하기 좋기 때문이다. (이 실험은 키가 딱 100개씩이라 빈자리가 없다. 고객이 30명이면 `?` 100개 중 70개에 null이 들어간다. PostgreSQL에서는 IN 대신 배열 파라미터 `= any(?)` 하나로 나간다.)
- 실험에서는 전역 설정 대신 `Session#setFetchBatchSize(100)`으로 켰다. 연관 하나에만 걸고 싶으면 `@BatchSize(size = 100)`을 붙인다.

### 6-4. DTO 프로젝션 — 엔티티가 아니라 필요한 값만

```java
// OrderCustomerName.java + NPlusOneLab.java · run() · 일부
// record는 별도 파일(최상위)로 두고, select new 에는 패키지까지 쓴
// 전체 이름(FQCN)을 적는다. 아래 com.example.demo… 는 줄인 표기
public record OrderCustomerName(Long orderId, String customerName) {}

em.createQuery("""
    select new com.example.demo…OrderCustomerName(o.id, c.name)
    from PurchaseOrder o join o.customer c""", OrderCustomerName.class)
  .getResultList();
```

화면에 필요한 값만 SQL로 골라 자바 레코드에 담는다. 결과가 엔티티가 아니라서 **영속성 컨텍스트에 아무것도 안 올라간다** — 스냅숏도, 변경 감지도, 프록시도 없다. 그래서 가장 빠르다(MySQL 4.4~4.6ms, join fetch의 절반). (B)는 `group by`로 개수를 DB에서 세서 200행만 받았다.

대신 받은 값은 그냥 데이터다. 고쳐도 UPDATE가 안 나가고, 연관을 따라갈 수 없다. **읽기 전용 화면(목록, 통계)에 맞다.**

### 6-5. 무엇을 고르나

| 방법           | SQL     | 행 곱해짐     | 페이징             | 수정 가능 | 언제                            |
| -------------- | ------- | ------------- | ------------------ | --------- | ------------------------------- |
| join fetch     | 1       | 컬렉션이면 예 | 컬렉션이면 ✗ (7-1) | 예        | 한 화면에서 연관을 확실히 쓸 때 |
| `@EntityGraph` | 1       | 같음          | 같음               | 예        | 리포지토리 메서드에 간단히      |
| 배치 페치      | 1+N/100 | 아니오        | ✓                  | 예        | **전역 기본값으로**             |
| DTO 프로젝션   | 1       | 고르기 나름   | ✓                  | 아니오    | 읽기 전용 목록 · 통계           |

---

## 7. fetch join의 문제

### 7-1. 컬렉션 fetch join + 페이징 = 메모리에서 페이징

고객 100명 중 첫 페이지 10명을 주문과 함께 보여 주려고 이렇게 썼다.

```java
// PagingLab.java · run() · 일부
em.createQuery("select c from Customer c join fetch c.orders order by c.id",
        Customer.class)
    .setFirstResult(0).setMaxResults(10)      // 첫 페이지 10명
    .getResultList();
```

**실험 준비** — 데이터는 기본 데이터 그대로다(고객 100명, 고객마다 주문 2건). `-Pscenario=paging -Pdb=mysql`이 같은 첫 페이지를 네 가지 방법으로 가져온다. ①이 위 코드, ②는 join fetch를 빼고 배치 페치 100을 켠 것, ③은 id만 먼저 페이징한 뒤 다시 읽는 것, ④는 Spring Data `@EntityGraph`(주문 포함) + `Pageable`이다. 방법마다 한 번 예열하고 5번 잰다(ms는 중앙값). 맞는 결과는 고객 10명 · 주문 20건이다. 출력의 "결과 10/20"이 고객 수/주문 수이고, 마지막 두 줄은 방법마다 나간 SQL에 `limit`/`offset`이 붙었는지를 SQL 순서대로 적은 것이다("있음,없음"은 첫 SQL에는 붙고 둘째에는 안 붙었다는 뜻).

[runbook ⑥-3 페이징](runbook.md)의 MySQL 출력이다(H2 결과는 runbook ③-1 컬렉션 fetch join + 페이징).

```text
방식                            SQL  읽은 행      결과     ms
① fetch join + 페이징             1      200     10/20     16
② 페이징 + 배치 페치 100          2       30     10/20    9.1
③ id 만 페이징 → fetch join       2       30     10/20    8.0
④ @EntityGraph + Pageable         2      201     10/20     18
결과 = 고객 수/주문 수.  SQL 에 limit/offset 이 붙었나:
  ① 없음  ② 있음,없음  ③ 있음,없음  ④ 없음,없음
```

①은 결과가 10명으로 맞는데, **SQL에 `limit`이 없고 200행을 전부 읽었다.** 그리고 Hibernate가 경고를 남겼다.

```text
WARN org.hibernate.orm.query
    HHH90003004: firstResult/maxResults specified with collection
    fetch; applying in memory
```

왜 SQL에서 자를 수 없을까. JOIN 결과는 **고객 × 주문** 행이다.

```text
고객1-주문1, 고객1-주문2, 고객2-주문3, 고객2-주문4, ...
```

여기에 `limit 10`을 붙이면 "행 10개 = 고객 5명"이 된다. 고객의 주문이 몇 건인지 모르니 SQL로는 "고객 10명"을 자를 수 없다. 그래서 Hibernate는 **전부 가져와서 자바에서 10명을 자른다.** 데이터가 고객 100명이면 괜찮지만 100만 명이면 **100만 명 × 주문을 메모리에 올렸다가** 10명만 쓰고 버린다. OOM(메모리 부족)으로 서버가 죽는 전형적인 원인이다.

④처럼 Spring Data의 `@EntityGraph`에 컬렉션을 넣고 `Pageable`("몇 번째 페이지를 몇 개씩"을 담는 Spring Data의 요청 객체. 결과 `Page`에 전체 개수가 들어가서 count 쿼리가 한 번 더 나간다)을 같이 써도 같은 일이 생긴다(두 번째 SQL은 전체 개수를 세는 count 쿼리).

해결:

- **② 페이징 + 배치 페치**: 고객만 `limit 10`으로 가져오고(10행), 주문은 배치 페치가 IN 절로 한 번에(20행). SQL 2번, 30행.
- **③ id만 먼저 페이징**: `select c.id from Customer c order by c.id` + `limit 10`으로 id 10개를 얻고, `... join fetch c.orders where c.id in :ids`로 다시 읽는다. SQL 2번, 30행.

이 경고를 놓치지 않으려면 경고 대신 **예외**가 나게 바꿀 수 있다. 개발 · 테스트 환경에서 켜 두면 좋다.

```yaml
# application.yml 예시 (레포에 없음) — 실험은 application-jpa.properties
spring:
  jpa:
    properties:
      hibernate.query.fail_on_pagination_over_collection_fetch: true
```

실험에서는 `-Pargs=--jpa.strict-paging=true`로 이 설정을 켜고 다시 돌렸다(H2, runbook ③-1 컬렉션 fetch join + 페이징).

```text
① fetch join + 페이징 → 경고 대신 예외
  org.hibernate.HibernateException
      setFirstResult() or setMaxResults() specified with collection
      fetch join (in-memory pagination was about to be applied, but
      'hibernate.query.fail_on_pagination_over_collection_fetch' is
      enabled)
```

### 7-2. 컬렉션 두 개를 한 번에 — MultipleBagFetchException

고객의 주문과 쿠폰을 한 번에 가져오려고 컬렉션 두 개를 join fetch 하면:

```java
// BagsLab.java · run() · 일부
"select c from Customer c join fetch c.orders join fetch c.coupons"
```

**실험 준비** — `-Pscenario=bags`(H2)는 기본 데이터(고객 100명 · 주문 200 · 상품 줄 600 · 쿠폰 200)로 돈다. `Customer`의 두 컬렉션 `orders` · `coupons`는 둘 다 `List`다. 아래 ①은 위 쿼리를 그대로 실행한 결과다.

```text
① List 두 개 (Customer.orders + Customer.coupons)
  java.lang.IllegalArgumentException
  ← 원인 org.hibernate.loader.MultipleBagFetchException
      cannot simultaneously fetch multiple bags:
      [com.example.demo.notes.jpa.domain.Customer.coupons,
      com.example.demo.notes.jpa.domain.Customer.orders]
```

**bag**은 Hibernate가 "순서 정보도 없고 중복도 허용하는 컬렉션"을 부르는 말이다. `@OrderColumn` 없는 `List`가 bag으로 매핑된다. 두 컬렉션을 한 SQL로 JOIN하면 행이 **고객 × 주문 × 쿠폰**으로 곱해지는데, bag은 중복을 허용하니 "주문1이 두 번 나온 게 쿠폰 때문인지, 실제로 주문이 두 건인지" 구분할 수 없다. 그래서 Hibernate가 아예 거부한다. (JPA API로 실행하면 `IllegalArgumentException`으로 한 번 감싸져 나온다.)

인터넷에서 흔히 보는 해법은 "`List`를 `Set`으로 바꿔라"다. 예외는 사라진다. 하지만 **행이 곱해지는 건 그대로**다.

아래 표의 ②③은 `Customer`를 고치는 대신 같은 `jpa_customers` 표를 컬렉션만 `Set`으로 매핑한 읽기 전용 엔티티 `CustomerSetView`로 읽었다(다른 실험이 `List`에 기대고 있어서다). ④는 한 트랜잭션에서 쿼리 세 번으로 나눠 fetch join 하고, ⑤는 fetch join 없이 배치 페치 100으로 읽는다. 방법마다 영속성 컨텍스트를 비우고 5번 잰다(ms는 중앙값). "고객"은 결과로 받은 고객 수다. 둘째 표는 고객마다 쿠폰 8장을 더한(800장) 트랜잭션 안에서 같은 측정을 하고 롤백한 것이다.

```text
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

(H2 결과. 행 수는 MySQL도 같다.)

- 쿠폰 2장일 때 ②는 400행이다. 고객 한 명당 주문 2 × 쿠폰 2 = 4행이고, 이건 우연히 따로 가져올 때(2 + 2)와 같아서 곱의 효과가 안 보인다.
- 쿠폰을 10장으로 늘리면 고객당 2 × 10 = 20행 → **2,000행**. 따로 가져오면 주문 2 + 쿠폰 10 = 12행 → 1,200행이다.
- 상품 줄까지 붙인 ③은 고객당 주문 2 × 상품 줄 3 × 쿠폰 10 = 60행 → **6,000행**. 고객 100명을 얻으려고 6,000행을 받았다. 같은 세 컬렉션을 ④처럼 나눠 가져오면 주문 2 + 상품 줄 6 + 쿠폰 10 = 18행 → 1,800행이다. 한 쿼리로 묶으면 행이 **곱**으로, 나누면 **합**으로 는다.

이 정도 데이터에서는 시간 차이가 작지만, 실무 데이터에서 곱은 순식간에 수십만 행이 된다. 결론:

- **컬렉션 join fetch는 쿼리 하나에 하나만.**
- 컬렉션이 여럿이면 **나눠서 가져오거나(④) 배치 페치(⑤)** 를 쓴다. ④는 같은 트랜잭션 안에서 쿼리를 세 번 보내면 1차 캐시가 같은 고객 객체에 컬렉션을 하나씩 채워 준다.

---

## 8. 1만 건 INSERT — 배치와 IDENTITY

여기서는 고객 · 주문 대신 [4-4 쓰기 지연](#4-4-쓰기-지연--insert는-모아-뒀다가-나간다)에서 본 상품 표 두 개를 쓴다. id 전략이 배치를 막는지 보려면 id 전략만 다르고 나머지는 같은 표가 필요해서다. `jpa_identity_items`(`IdentityItem`, IDENTITY)와 `jpa_sequence_items`(`SequenceItem`, SEQUENCE로 50개씩 미리 받기)는 둘 다 열이 `id` · `name` · `price`다.

**실험 준비** — `-Pscenario=batch -Pdb=mysql`이 방법마다 빈 표에 1만 행(`상품0`부터, 가격 1000~1099)을 넣는다. ①②는 `IdentityItem`을, ③④는 `SequenceItem`을 `saveAll`로 넣고, ②④만 Hibernate의 JDBC 배치를 50으로 켠다. ⑤는 JPA 없이 `JdbcTemplate.batchUpdate`로 `jpa_identity_items`에 50행씩 넣는다. 방법마다 같은 양으로 한 번 예열하고 3번 잰다(ms는 중앙값). 잴 때마다 표를 비우고, 앞뒤로 MySQL의 `SHOW GLOBAL STATUS`를 읽어 서버I · 서버Q를 낸다. MySQL은 바이너리 로그를 끈 Docker 컨테이너다(runbook ⑥-1 MySQL 띄우기). 표 아래 줄들이 열의 뜻이다.

1만 행을 넣는 다섯 가지 방법이다. 먼저 MySQL에서 드라이버 기본 설정으로 돌린 결과.

```text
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

④ · ⑤의 서버Q가 배치 없는 ③ · ①보다 200 많은 것은 Connector/J가 `executeBatch()` 앞마다 `SELECT @@session.transaction_read_only`를 한 번씩 보내기 때문이다(배치 200번, [쓰기 경로 노트 6-3절 배치마다 끼는 SELECT 하나](../write-path/concept.md#6-3-배치마다-끼는-select-하나)).

같은 실험에 JDBC URL 끝에 `?rewriteBatchedStatements=true` 하나만 붙였다(`-Pargs=--jpa.rewrite=true`).

```text
rewriteBatchedStatements = true
방식                           INSERT   호출  기타     ms  서버I  서버Q
① IDENTITY saveAll              10000  10000     0   4469  10000  10003
② IDENTITY saveAll + 배치 50    10000  10000     0   3968  10000  10003
③ SEQUENCE saveAll              10000  10000   400   4304  10000  11003
④ SEQUENCE saveAll + 배치 50    10000    200   400    995    200   1403
⑤ JdbcTemplate.batchUpdate 50   10000    200     0    218    200    403
```

①(IDENTITY saveAll) 4.4초와 두 번째 표의 ⑤(JdbcTemplate 배치 + 재작성) 0.22초는 20배 차이다. 무슨 일이 있었는지 층별로 풀어 보자.

### 8-1. `saveAll`은 반복문이다

Spring Data의 `saveAll(list)`는 내부적으로 `for (e : list) save(e)`다. "한 번에 INSERT"가 아니다. 한 트랜잭션 안에서 `persist`를 1만 번 부를 뿐이다. 빠른지 느린지는 그 아래 층에서 정해진다.

### 8-2. JDBC 배치 — 문장을 모아서 한 번에 보낸다

```java
// 설명용 예시 (레포에 없음) — 실험은 BatchLab.java · run()
ps = conn.prepareStatement("insert into ... values (?, ?, ?)");
for (...) { ps.setXxx(...); ps.addBatch(); }   // 50개 모으고
ps.executeBatch();                              // 한 번에 보낸다
```

Hibernate에서는 `hibernate.jdbc.batch_size=50`(실험은 `Session#setJdbcBatchSize(50)`)으로 켠다. 쓰기 대기열(4-4)에 쌓인 INSERT를 50개씩 `executeBatch()`로 보낸다. ④와 ⑤의 "호출"이 10000 → **200**이 된 게 이것이다.

### 8-3. IDENTITY는 배치가 안 된다

②는 배치를 켰는데도 호출이 10,000번이다. [4-4 쓰기 지연](#4-4-쓰기-지연--insert는-모아-뒀다가-나간다)에서 본 이유 그대로다. IDENTITY는 id를 알려고 **persist마다 INSERT를 즉시 실행**해야 하니 모아 둘 대기열 자체가 없다. Hibernate는 IDENTITY 엔티티의 INSERT 배치를 말없이 꺼 버린다(경고도 없다).

대량 INSERT가 중요한 테이블이라면 선택지는 셋이다. SEQUENCE(pooled)를 쓰거나, id를 앱에서 만들거나(UUID 등. 이때는 [4-6 준영속](#4-6-준영속--트랜잭션-밖에서-고치면-아무-일도-없다) 끝 인용에서 본 `Persistable`. UUID는 버전이 중요하다. 무작위인 v4는 표가 버퍼 풀을 넘으면 무너지고, 시간순인 v7 · TSID는 괜찮았다. [쓰기 경로 노트 4절 버퍼 풀을 넘으면](../write-path/concept.md#4-버퍼-풀을-넘으면--uuidv4만-무너진다) · [6절 JPA에서 — PK 방식이 배치와 SELECT를 정한다](../write-path/concept.md#6-jpa에서--pk-방식이-배치와-select를-정한다)), JPA를 거치지 않고 ⑤처럼 JdbcTemplate으로 넣는다.

### 8-4. rewriteBatchedStatements — 드라이버가 문장을 합친다

rewrite가 꺼진 첫 표를 다시 보자. ④와 ⑤는 JDBC 호출이 200번인데 **서버I(서버가 처리한 INSERT)는 10,000**이다. 시간도 거의 안 줄었다. MySQL 드라이버(Connector/J)는 기본으로 `executeBatch()`를 받아도 **안에서 INSERT를 하나씩** 서버에 보내기 때문이다. 왕복 수가 그대로다.

`rewriteBatchedStatements=true`를 켜면 드라이버가 50개를 **한 문장으로 다시 쓴다.**

```sql
-- 설명용 예시 (레포에 없음, 표 t는 가상의 표)
-- 꺼져 있을 때: 서버로 50번
insert into t (a, b) values (1, 'x');
insert into t (a, b) values (2, 'y');
...
-- 켜져 있을 때: 서버로 1번
insert into t (a, b) values (1, 'x'), (2, 'y'), ... (50, 'z');
```

그래서 두 번째 표의 ④⑤는 서버I가 **200**이 되고, 시간은 ④가 7.5초 → 1.0초(약 1/8), ⑤가 4.2초 → 0.22초(약 1/20)로 줄었다. 주의할 점:

- Hibernate의 SQL 로그(`org.hibernate.SQL`)에는 **여전히 INSERT가 한 줄씩** 찍힌다. 다시 쓰는 일은 그보다 아래인 드라이버 안에서 일어나기 때문이다. 로그만 보고 "배치가 안 된다"고 판단하면 틀린다. 실험은 서버의 `Com_insert` 카운터로 확인했다.
- 이 설정은 Hibernate 쪽 JDBC 배치가 켜져 있을 때만 의미가 있다(①②③은 그대로다).
- PostgreSQL 드라이버에는 비슷한 `reWriteBatchedInserts` 옵션이 따로 있다.

### 8-5. MySQL에서 SEQUENCE가 IDENTITY보다 느렸던 이유

첫 표에서 ③④(SEQUENCE)는 ①(IDENTITY)보다 **느리게** 나왔다(6.5~7.5초 vs 4.4초). 다만 MySQL 쪽 시간은 실행마다 편차가 크다(③은 rewrite와 상관없는 방식인데 두 번째 표에서는 4.3초였다). 흔들리지 않는 비교는 두 번째 표의 ④(995ms)와 ⑤(218ms)다. 둘 다 JDBC 배치 + 재작성인데 ④가 4배 이상 느리다. 차이는 "기타 400"뿐이다.

[4-4 쓰기 지연](#4-4-쓰기-지연--insert는-모아-뒀다가-나간다)에서 봤듯 MySQL에는 시퀀스가 없어서 Hibernate는 **시퀀스 흉내 테이블**을 쓴다. 50개마다 번호를 받으러 가는데(1만 행 ÷ 50 = 200번), 이 번호 받기는 **별도 커넥션의 별도 트랜잭션**으로 한다(SELECT + UPDATE + **COMMIT**). 본 트랜잭션이 롤백돼도 번호가 중복되지 않게, 그리고 시퀀스 행의 락을 본 트랜잭션 내내 쥐지 않게 하려는 설계다. 이 "보이지 않는 별도 커넥션"은 [트랜잭션 노트 14-2 커넥션 풀 데드락](../transactions/concept.md#14-2-커넥션-풀-데드락--requires_new를-동시에-10개)에서 커넥션 풀을 마르게 한 원인이기도 했다.

MySQL은 커밋마다 redo 로그(변경 기록)를 디스크에 **fsync**한다([basics/02 7-2절 쓰기도 일단 캐시에](../basics/02-os.md#7-2-쓰기도-일단-캐시에--그래서-db는-fsync를-한다), 기본 설정 `innodb_flush_log_at_trx_commit=1`). 즉 1만 행을 넣으면서 **디스크 동기화를 200번** 기다린 셈이다. 확인하려고 한 번만 이 설정을 2(커밋 때 OS에만 넘기고 fsync는 1초마다)로 바꿔 rewrite를 켠 채 돌렸더니(명령과 전체 출력은 runbook ⑥-4 1만 건 INSERT의 "진단") ④가 995ms → **492ms**로 절반이 됐다(⑤는 218 → 171ms). 계산해 보면 번호 받기 한 번에 (995 − 218) ÷ 200 ≈ 3.9ms가 들었고, fsync를 미루자 (492 − 171) ÷ 200 ≈ 1.6ms가 됐다. **번호 받기 비용의 절반 이상이 커밋의 디스크 동기화**였다는 뜻이다.

> 이 "커밋 한 번 = fsync 한 번"의 비용이 어디서 오는지, 왜 설정 하나로 절반이 되는지는 [내구성 노트 9-3절 실측 — MySQL](../durability/concept.md#9-3-실측--mysql)에서 따로 잰다. 같은 binlog 끈 MySQL에서 커밋 1회가 2.04ms → 0.13ms로, 여기서 본 차이(약 2.3ms)와 같은 크기다.
>
> 진짜 시퀀스가 있는 PostgreSQL · Oracle에서는 이 비용이 없다. "MySQL에서 대량 INSERT 하려고 IDENTITY를 SEQUENCE로 바꾸면 된다"는 조언은 반만 맞다. MySQL이라면 ⑤처럼 JdbcTemplate + rewrite가 가장 확실하다.

### 8-6. H2와 비교

같은 실험을 H2로 돌린 결과다(`-Pscenario=batch`, runbook ④ 1만 건 INSERT). H2에는 서버 카운터 열이 없다.

```text
방식                           INSERT   호출  기타     ms
① IDENTITY saveAll              10000  10000     0    680
② IDENTITY saveAll + 배치 50    10000  10000     0    382
③ SEQUENCE saveAll              10000  10000   200    143
④ SEQUENCE saveAll + 배치 50    10000    200   200     81
⑤ JdbcTemplate.batchUpdate 50   10000    200     0     34
```

H2는 왕복도, 디스크도 없어서 순서는 비슷해도 절대값이 수십 배 작다. H2의 ①②는 실행마다 수백 ms씩 흔들렸다(남긴 두 실행에서 ① 502 · 680ms, ② 286 · 382ms). 같은 일을 하는 ①이 늘 ②보다 느린 이유는 확인하지 못했다. 먼저 돌아서 [JIT 예열](../basics/03-jvm.md#3-인터프리터와-jit--첫-요청이-느린-이유)을 덜 받았을 수 있지만, 예열을 늘려도 남았으니 그것만은 아닐 수 있다. 시간보다 **호출 수와 서버 카운터**를 믿자.

---

## 9. 벌크 UPDATE는 메모장을 건너뛴다

"모든 고객의 등급을 VIP로"처럼 많은 행을 한 문장으로 바꾸는 걸 **벌크 연산**이라고 한다. 엔티티를 하나씩 읽어 고치면(변경 감지) UPDATE가 행 수만큼 나가니, JPQL로 한 번에 한다.

```java
// 설명용 예시 (레포에 없음) — 실제 코드는 BulkLab.java · run()
em.createQuery("update Customer c set c.grade = 'VIP'").executeUpdate();
```

**실험 준비** — `-Pscenario=bulk`(H2)가 기본 데이터(고객 100명, 등급은 모두 `BASIC`)에서 네 실험을 ①→④ 순서로 돌린다. 실험마다 트랜잭션 하나다. ①은 id가 가장 작은 고객을 `find`로 읽어 둔 뒤 같은 트랜잭션에서 위 벌크 UPDATE로 전원을 `VIP`로 바꾸고, 그 고객을 여러 방법으로 다시 읽는다. ②③은 Spring Data 리포지토리 메서드로 전원을 `GOLD` · `SILVER`로 바꾸고, ④는 그 고객의 이름을 바꿔 둔 채 전원을 `BRONZE`로 바꾼다. 앞 실험이 바꾼 값이 다음 실험의 시작 값이다(②는 VIP에서, ③은 GOLD에서 시작한다). 줄 오른쪽 `grade =`가 그 줄의 방법으로 읽은 값이고, `←` 뒤는 실험 코드가 붙인 설명이다. MySQL로 돌려도 같다(runbook ⑥-5 나머지).

[runbook ⑤ 벌크 UPDATE, LazyInitializationException](runbook.md)의 출력이다.

```text
① EntityManager: 고객을 읽고 → update Customer set grade='VIP'
  바뀐 행 100개
  읽어 둔 객체의 grade                grade = BASIC
  다시 find (SQL 0번, 같은 객체 true) grade = BASIC
  JPQL 로 다시 조회 (SQL 1번)         grade = BASIC  ← DB 를 읽고도 옛 값
  grade 컬럼만 조회 (스칼라)          grade = VIP    ← DB 의 실제 값
  clear() 후 find (SQL 1번)           grade = VIP
```

벌크 UPDATE는 SQL로 **DB에 바로** 실행된다. 메모장(영속성 컨텍스트)에 이미 올라 있는 고객 객체는 그 사실을 모른다.

- `find`는 1차 캐시에서 꺼내니 옛 값이다.
- 더 놀라운 건 **JPQL로 다시 조회해도 옛 값**이라는 것이다. SQL은 실제로 나갔고 DB는 VIP를 돌려줬다. 그런데 Hibernate는 결과 행의 id를 보고 "이 id는 이미 메모장에 있다"며 **메모장의 객체를 돌려준다.** DB 값으로 덮어쓰지 않는다. 동일성 보장(4-2)의 뒷면이다.
- 엔티티가 아니라 컬럼 값만(`select c.grade ...`) 조회하면 메모장을 거치지 않으니 DB의 실제 값(VIP)이 보인다.
- `em.clear()`로 메모장을 비우면 다음 `find`가 DB에서 새로 읽는다.

Spring Data에서는 `@Query`로 UPDATE · DELETE를 쓸 때 `@Modifying`을 붙여야 `executeUpdate()`로 실행된다. 옛 값 문제는 그 옵션으로 다룬다.

```text
② Spring Data @Modifying (clearAutomatically 없음) → 'GOLD'
  findById 다시 (같은 객체 true)      grade = VIP    ← 옛 값
③ @Modifying(clearAutomatically = true) → 'SILVER'
  findById 다시 (같은 객체 false)     grade = SILVER
  옛 객체 (em.contains = false)       grade = GOLD   ← 준영속, 옛 값
```

```java
// CustomerRepository.java · updateAllGradesAndClear()
@Modifying(clearAutomatically = true)
@Query("update Customer c set c.grade = :grade")
int updateAllGradesAndClear(@Param("grade") String grade);
```

`clearAutomatically = true`는 벌크 실행 직후 메모장을 비운다. 그 뒤 `findById`는 새 객체(SILVER)를 읽어 온다. 단, 그 전에 들고 있던 변수는 **준영속이 된 옛 객체**(GOLD)다. 벌크 연산 뒤에는 예전 변수를 쓰지 말고 다시 조회하자.

그럼 "벌크 전에 고쳐 둔(아직 flush 안 된) 변경은 날아가나?" 하나 더 실험했다.

```text
④ 이름만 바꾸고(저장 안 함) 바로 벌크 UPDATE 를 실행하면
  executeUpdate 한 번에 SQL 2번 — 실행 순서:
    1. update jpa_customers set grade=?,name=? where id=?
    2. update jpa_customers c1_0 set grade='BRONZE'
```

Hibernate는 벌크 UPDATE **직전에도** 같은 테이블의 대기 변경을 먼저 flush 한다([4-5 flush](#4-5-flush--메모장을-db에-반영하는-순간)에서 본 auto flush와 같은 규칙). 그래서 `@Modifying(flushAutomatically = true)`는 같은 테이블만 고쳤을 때는 대체로 필요 없다. 쓸모가 생기는 건 **벌크 대상과 다른 테이블에 대기 변경이 있을 때**다. 이때는 Hibernate의 auto flush가 일어나지 않는데, `clearAutomatically = true`가 메모장을 비우면 그 변경이 버려진다. 둘을 같이 쓰면(`@Modifying(flushAutomatically = true, clearAutomatically = true)`) 비우기 전에 전부 flush 해 준다. 벌크 연산에서 정말 챙길 것은 **실행 뒤의 옛 값 — `clearAutomatically`** 다.

> 주의: `clear()`는 메모장 전체를 비운다. **flush 안 된 변경도 같이 버린다.** 위 ④처럼 Hibernate가 벌크 전에 flush 해 주긴 하지만, 벌크 대상 테이블에 대기 변경이 **없고** 다른 테이블에만 있으면 flush가 아예 일어나지 않는다. 그 상태에서 `clear()`하면 그 변경은 사라진다. `flushAutomatically = true`를 같이 쓰거나, 벌크 연산은 트랜잭션의 맨 앞이나 독립된 트랜잭션에서 하는 게 안전하다.

---

## 10. LazyInitializationException과 OSIV

### 10-1. 메모장이 닫힌 뒤 프록시를 건드리면

**실험 준비** — `-Pscenario=lazyinit`(H2)가 기본 데이터에서 id가 가장 작은 주문을 트랜잭션 안에서 `find`로 읽고 트랜잭션을 끝낸다. 그 뒤 트랜잭션 밖에서 세 가지를 부르고, 예외가 나면 예외 클래스와 메시지 첫 줄을 찍는다(runbook ⑤ 벌크 UPDATE, LazyInitializationException). `초기화됐나?` 줄은 트랜잭션이 끝난 시점에 상품 줄 컬렉션과 고객 프록시가 이미 채워져 있었는지(`Hibernate.isInitialized`)다. `Customer#1`의 1은 그 주문의 고객 id다.

```text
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

프록시(5-1)는 "필요해지면 **내 영속성 컨텍스트**를 통해 DB에서 가져오겠다"는 약속이다. 트랜잭션이 끝나 영속성 컨텍스트가 닫히면 약속을 지킬 길이 없다. 그래서 예외가 난다. 메시지의 "no Session"이 바로 그 뜻이다.

전형적인 상황은 이렇다.

```java
// 설명용 예시 (레포에 없음) — 실험은 LazyInitLab.java · run()
@Transactional(readOnly = true)
public PurchaseOrder getOrder(Long id) { return repo.findById(id).get(); }

// 컨트롤러 (트랜잭션 밖)
PurchaseOrder o = service.getOrder(1L);
return new OrderResponse(o.getCustomer().getName());  // 💥
```

서비스 메서드가 끝나며 트랜잭션과 영속성 컨텍스트가 닫혔고, 컨트롤러에서 프록시를 건드렸다. Jackson이 엔티티를 JSON으로 바꾸다가 LAZY 필드를 건드려서 나는 경우도 많다.

해결은 결국 하나다. **트랜잭션 안에서 필요한 데이터를 다 준비해서 내보낸다.**

- 서비스에서 join fetch / `@EntityGraph` / 배치 페치로 필요한 연관을 미리 채운다([6절 N+1 해결책 네 가지](#6-n1-해결책-네-가지)).
- 더 좋은 건 서비스가 **엔티티 대신 DTO를 돌려주는 것**이다. 트랜잭션 안에서 DTO로 옮겨 담으면 바깥에는 프록시가 아예 나가지 않는다.

> 하면 안 되는 해결: `hibernate.enable_lazy_load_no_trans=true`. 트랜잭션 밖에서 프록시를 건드리면 **그때마다 임시 세션과 커넥션을 새로 열어** 가져오게 하는 설정이다. 예외는 사라지지만 N+1이 "N번의 커넥션 획득 + N개의 따로 노는 트랜잭션"으로 바뀌어 숨는다. Hibernate 공식 설명도 권장하지 않는다며 기본으로 꺼 둔다.

### 10-2. OSIV — Spring Boot가 기본으로 켜 두는 것

그런데 Spring Boot 웹 앱에서 위 코드를 돌리면 예외가 **안 날 때가 많다.** OSIV(Open Session In View) 때문이다. 이 프로젝트의 평소 앱(`DemoApplication`)을 테스트로 띄우면 시작할 때 이런 경고가 찍힌다(실제 로그를 줄바꿈만 했다. 터미널에는 안 보이고 테스트 결과 파일 `build/test-results/test/*.xml`에 남는다).

```text
WARN ... JpaBaseConfiguration$JpaWebConfiguration :
  spring.jpa.open-in-view is enabled by default. Therefore, database
  queries may be performed during view rendering. Explicitly configure
  spring.jpa.open-in-view to disable this warning
```

`spring.jpa.open-in-view`의 기본값이 true다. 켜져 있으면 Spring이 **HTTP 요청이 들어올 때 영속성 컨텍스트를 열고, 응답을 다 쓸 때 닫는다.**

```text
OSIV 꺼짐 (open-in-view=false)
요청 ──┬──────────────────────────────────────────────┬── 응답
       │ 컨트롤러  [ @Transactional 서비스 ]  JSON 변환 │
       │           ├─ 영속성 컨텍스트 ─┤              │
       │           ├─ 커넥션 ──────────┤  ← 여기서 반납│
       │                       이 뒤에 프록시를 건드리면 💥

OSIV 켜짐 (기본값)
요청 ──┬──────────────────────────────────────────────┬── 응답
       ├─ 영속성 컨텍스트 ─────────────────────────────┤
       │ 컨트롤러  [ @Transactional 서비스 ]  JSON 변환 │
       │           ├─ 커넥션 ─────────────────────────┤ ← 요청 끝까지 쥔다
       │                       LAZY 로딩이 된다 (트랜잭션 없이)
```

장점은 분명하다. 컨트롤러와 JSON 변환에서도 LAZY 로딩이 되니 `LazyInitializationException`이 안 난다. 대가는 셋이다.

1. **커넥션을 요청 끝까지 쥔다.** Spring이 Hibernate를 "커넥션은 처음 필요할 때 잡고, 영속성 컨텍스트가 닫힐 때까지 놓지 않는다"(`DELAYED_ACQUISITION_AND_HOLD`) 모드로 설정하기 때문이다. OSIV에서는 영속성 컨텍스트가 요청 끝에 닫히니, 서비스 트랜잭션이 끝나도 커넥션이 풀로 돌아가지 않는다. 컨트롤러에서 외부 API를 2초 부르면 그동안 DB 커넥션도 2초 묶인다. 동시 요청이 몰리면 **커넥션 풀이 마른다**([트랜잭션 노트 14절 커넥션 풀과 트랜잭션](../transactions/concept.md#14-커넥션-풀과-트랜잭션)의 풀 고갈과 같은 모양이다).
2. **트랜잭션 밖에서 쿼리가 나간다.** 뷰 · 직렬화 단계의 LAZY 로딩은 트랜잭션 없이 [자동 커밋](../transactions/concept.md#2-3-autocommit--begin이-없으면)으로 하나씩 실행된다. N+1이 서비스 밖으로 숨어서 찾기 어려워진다.
3. **서비스 경계가 흐려진다.** "이 서비스가 무슨 데이터를 읽나"가 서비스 코드만 봐서는 알 수 없다.

그래서 많은 팀이 **`spring.jpa.open-in-view=false`로 끄고**, 필요한 데이터는 서비스 안에서 DTO로 만들어 내보낸다. 끄면 숨어 있던 `LazyInitializationException`이 드러나는데, 그게 바로 고쳐야 할 곳의 목록이다. (이 노트의 실험 앱은 웹 서버가 없어서 OSIV와 무관하고, 설정 파일에도 false로 적어 두었다.)

---

## 11. 할 수 있다 · PR에서 물어볼 것

**할 수 있다** — 이 노트를 끝내면 손으로 할 수 있는 것. 명령은 [runbook](runbook.md)에 있다.

- [ ] `./gradlew -q jpaLab -Pscenario=pc`를 돌리고, (d)에서 IDENTITY만 persist 직후 INSERT가 3인 줄을 짚는다. 이유를 "id를 알려면 INSERT를 해 봐야 한다"로 설명한다(4-4 쓰기 지연 · runbook ① 영속성 컨텍스트).
- [ ] `-Pscenario=nplus1` 출력 (A) · (B)의 ① 줄에서 101 · 201을 짚고, +N이 각각 무엇인지(서로 다른 고객 수 · 주문 수) 말한다. `PurchaseOrder.lines`에 `@BatchSize(size = 10)`을 붙여 (B) ①이 몇 번이 될지 먼저 적고 돌려 본다(5-2 N+1 · 6-3 배치 페치 · runbook ② N+1과 해결책 · 더 해 볼 것).
- [ ] `-Pscenario=paging`을 `-Pargs=--jpa.strict-paging=true`로 다시 돌려 ①의 경고 `HHH90003004`가 예외로 바뀌는 걸 본다. ② · ③이 "읽은 행 30"으로 끝나는 이유를 limit이 붙은 SQL로 설명한다(7-1 · runbook ③-1 컬렉션 fetch join + 페이징).
- [ ] `-Pscenario=bulk` ① 출력에서 "JPQL 로 다시 조회"는 BASIC, "grade 컬럼만 조회"는 VIP인 이유를 **노트를 닫고** 1차 캐시로 설명한다(9절 벌크 UPDATE · runbook ⑤ 벌크 UPDATE).
- [ ] Docker MySQL을 띄우고 `-Pscenario=batch -Pdb=mysql`을 `--jpa.rewrite=true` 없이 · 붙여 두 번 돌린다. ⑤의 서버I가 10000 → 200이 되는 걸 짚고, Hibernate SQL 로그로는 이 차이가 안 보이는 이유를 말한다(8-4 rewriteBatchedStatements · runbook ⑥-4 1만 건 INSERT).

**PR에서 물어볼 것** — JPA 코드를 쓰거나 리뷰할 때.

**매핑**

- [ ] `@ManyToOne`, `@OneToOne`에 `fetch = FetchType.LAZY`를 적었다 (기본값 EAGER, 5-4)
- [ ] 연관관계의 주인(외래 키를 가진 쪽)에 값을 넣는다. `mappedBy` 쪽만 고치면 DB가 안 바뀐다 (3)
- [ ] `hibernate.default_batch_fetch_size`(100 전후)를 전역으로 켰다 (6-3)
- [ ] 대량 INSERT가 있는 테이블은 IDENTITY가 배치를 막는다는 걸 안다 (8-3). PK(기본 키)를 무엇으로 할지는 [쓰기 경로 노트 10절 그래서 무엇을 고르나](../write-path/concept.md#10-그래서-무엇을-고르나)

**조회**

- [ ] 목록 화면은 SQL 수를 센다. 개발 중에 `spring.jpa.show-sql`이나 `org.hibernate.SQL=DEBUG` 로그를 켜고 목록 한 번에 몇 줄 찍히는지 본다(운영 프로필에는 남기지 않는다. [관측 비용 노트 11절 할 수 있다 · PR에서 물어볼 것](../observability/concept.md#11-할-수-있다--pr에서-물어볼-것)). `spring.jpa.properties.hibernate.generate_statistics=true`를 켜면 세션이 끝날 때 `Session Metrics { … N JDBC statements … }`로 개수를 알려 준다
- [ ] 연관을 쓰는 화면은 join fetch / `@EntityGraph` / 배치 페치 중 하나로 가져온다 (6)
- [ ] 컬렉션 join fetch는 쿼리 하나에 **하나만**. `List`를 `Set`으로 바꿔 예외를 없애도 행 곱셈은 남는다 (7-2)
- [ ] 컬렉션 join fetch에 페이징을 걸지 않는다. `fail_on_pagination_over_collection_fetch=true`로 실수를 예외로 만든다 (7-1)
- [ ] 읽기 전용 목록 · 통계는 DTO 프로젝션을 고려한다 (6-4)
- [ ] 성능 테스트는 H2가 아니라 실제와 같은 DB로 한다. H2에서는 왕복 비용이 안 보인다 (5-3)

**쓰기**

- [ ] 영속 엔티티는 필드만 바꾸면 된다. 불필요한 `save()`를 부르지 않는다 (4-3)
- [ ] id를 직접 넣는 엔티티의 `save()`는 merge(SELECT 1번 추가)로 간다 — `Persistable`로 해결 (4-6)
- [ ] MySQL 대량 INSERT: `rewriteBatchedStatements=true` + JDBC 배치, 또는 JdbcTemplate (8-4)
- [ ] 벌크 UPDATE/DELETE 뒤에는 `clearAutomatically = true`(다른 엔티티를 고쳐 둔 상태라면 `flushAutomatically = true`도), 그리고 옛 변수를 다시 쓰지 않는다 (9)

**경계**

- [ ] `spring.jpa.open-in-view`를 명시적으로 정했다 (끄는 것을 권장, 10-2)
- [ ] 서비스는 트랜잭션 안에서 필요한 데이터를 다 채워 DTO로 내보낸다 (10-1)
- [ ] `enable_lazy_load_no_trans`를 켜지 않는다 (10-1)

---

## 12. 핵심 정리 (복습용)

<details>
<summary>1절 답 맞춰 보기 — 질문마다 센 것</summary>

| 질문 (절)                                    | 센 것                                                                     |
| -------------------------------------------- | ------------------------------------------------------------------------- |
| 같은 id로 `find` 두 번? (4-2)                | SQL **1번**, 두 객체가 `==`                                               |
| 필드만 바꾸고 `save()` 안 부르면? (4-3)      | 커밋 때 **UPDATE가 나간다** (모든 컬럼을 SET)                             |
| `persist` 3번 직후 INSERT는? (4-4)           | SEQUENCE는 0번(커밋 때 3번), IDENTITY는 **바로 3번**                      |
| 주문 200건 + 고객 이름 · 상품 줄 수? (5-2)   | SQL **101번**(MySQL 137ms) · **201번**(MySQL 229ms)                       |
| join fetch로 바꾸면? (5-3 · 6)               | SQL **1번** — MySQL 11ms(약 20배). H2에서는 3배                           |
| EAGER로 두고 연관을 안 읽으면? (5-4)         | 그래도 SQL **101번**                                                      |
| 컬렉션 fetch join + 페이징(10명)? (7-1)      | limit 없이 **200행을 다 읽고** 자바에서 자름 + 경고 `HHH90003004`         |
| 컬렉션 두 개를 fetch join하면? (7-2)         | List 두 개는 `MultipleBagFetchException`                                  |
|                                              | Set 두 개 + 상품 줄은 고객 100명에 **6,000행** (쿠폰 10장일 때)           |
| 1만 건 INSERT, IDENTITY + 배치? (8)          | JDBC 호출 **10,000번** — MySQL 4.0~4.5초                                  |
|                                              | JdbcTemplate 배치 + 재작성은 서버 INSERT **200개** — **0.22초** (약 20배) |
| 벌크 UPDATE 뒤 다시 조회하면? (9)            | DB를 읽고도 **옛 값**. `clear()`나 `clearAutomatically`가 필요            |
| 트랜잭션 끝난 뒤 `getLines().size()`? (10-1) | `LazyInitializationException`. `getCustomer().getId()`는 OK               |

</details>

한 줄로 줄이면: **JPA의 성능 문제는 대부분 "SQL 한 번이 느린 것"이 아니라 "SQL이 너무 많이 나가는 것"이다.** 그러니 먼저 세어야 한다.

1. **영속성 컨텍스트는 트랜잭션 하나짜리 메모장이다.** 같은 id는 한 번만 읽고(1차 캐시), 바뀐 필드는 스스로 찾아 UPDATE하고(변경 감지), INSERT는 모았다가 보낸다(쓰기 지연). **쓰기 SQL**(INSERT · UPDATE · DELETE)이 나가는 순간은 flush — 커밋 직전, 겹치는 JPQL 직전, 벌크 연산 직전이다(IDENTITY의 persist만 예외로 즉시).
2. **N+1은 "목록 1번 + 연관 N번"이다.** 코드에 SQL이 안 보여서 위험하다. +N은 to-one이면 서로 다른 외래 키 수, 컬렉션이면 부모 수다. 비용은 **왕복 횟수 × 왕복 비용**이라 H2에서는 3배, MySQL에서는 20배였다.
3. **EAGER는 해결책이 아니다.** JPQL에서는 N+1을 앞당길 뿐이고, 안 써도 비용을 낸다. 모두 LAZY로 두고 필요한 곳에서 가져온다.
4. **해결책: join fetch · `@EntityGraph`(SQL 1번), 배치 페치(1 + N/100), DTO 프로젝션(가장 가볍다).** 전역 배치 페치를 기본으로 깔고, 필요한 곳에 join fetch.
5. **컬렉션 join fetch는 행을 곱한다.** 그래서 페이징은 메모리에서 일어나고(HHH90003004), 두 개를 한 번에 하면 예외가 나거나(bag) 행이 a×b×c로 분다(Set).
6. **IDENTITY는 INSERT 배치를 막는다.** id를 알려면 INSERT를 해 봐야 하기 때문이다. MySQL은 드라이버 재작성(`rewriteBatchedStatements`)까지 켜야 실제로 한 번에 간다. IDENTITY saveAll 4.4초 → JdbcTemplate 배치 + 재작성 0.22초(재작성만 놓고 보면 ⑤ JdbcTemplate 배치 4.2초 → 0.22초).
7. **벌크 연산은 메모장을 건너뛴다.** DB를 다시 읽어도 메모장의 옛 객체가 이긴다. `clearAutomatically = true`.
8. **프록시는 영속성 컨텍스트가 살아 있을 때만 쓸 수 있다.** OSIV는 그 수명을 요청 끝까지 늘려서 예외를 숨기는 대신 커넥션을 오래 쥔다. 끄고, 서비스 안에서 DTO를 만들어 내보내자.

## 지금은 건너뛰어도 되는 것

| 지금은 건너뛰어도 되는 것                               | 언제 볼까                                                                                                                                                   |
| ------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `@DynamicUpdate` — 바뀐 컬럼만 UPDATE                   | 컬럼이 아주 많은 테이블에서 UPDATE 문장이 무거울 때 → [4-3절](#4-3-변경-감지--save를-안-불러도-update가-나간다)                                             |
| `save()`의 isNew 판단 · `Persistable`                   | id를 직접 넣는 엔티티를 저장할 때 INSERT 앞에 SELECT가 보이면 → [4-6절](#4-6-준영속--트랜잭션-밖에서-고치면-아무-일도-없다)                                 |
| MySQL 시퀀스 흉내 테이블과 커밋의 fsync                 | MySQL에서 IDENTITY를 SEQUENCE로 바꿨는데 더 느릴 때 → [8-5절](#8-5-mysql에서-sequence가-identity보다-느렸던-이유) · [내구성 노트](../durability/concept.md) |
| PK 방식 — UUID v4 · v7 · TSID                           | 대량 INSERT 테이블의 PK를 정할 때 → [쓰기 경로 노트](../write-path/concept.md)                                                                              |
| `@Modifying(flushAutomatically = true)`                 | 벌크 대상과 다른 테이블에 아직 flush 안 된 변경이 있을 때 → [9절](#9-벌크-update는-메모장을-건너뛴다)                                                       |
| 커넥션 확보 · 반환 모드(`DELAYED_ACQUISITION_AND_HOLD`) | OSIV를 켠 채 커넥션을 얼마나 쥐는지 따져야 할 때 → [10-2절](#10-2-osiv--spring-boot가-기본으로-켜-두는-것)                                                  |
| PostgreSQL의 차이(`= any(?)`, `reWriteBatchedInserts`)  | PostgreSQL 프로젝트를 맡았을 때 → 6-3 · 8-4절                                                                                                               |
| datasource-proxy · p6spy로 SQL 수 세기                  | 테스트에서 "SQL이 몇 번인가"를 단언하고 싶을 때 → [runbook "SQL을 어떻게 세나"](runbook.md#sql을-어떻게-세나)                                               |

## 더 보기

- [runbook.md](runbook.md) — 직접 돌리는 절차와 전체 출력
- [visual.html](visual.html) — 그림으로
- 이전 노트 → [트랜잭션 · 동시성](../transactions/concept.md) — 영속성 컨텍스트가 묶여 있는 트랜잭션과 커넥션 풀
- 다음 노트 → [두 번 쓰기와 중복](../dual-write/concept.md) — 저장과 발송 사이에서 죽으면
- 추천 경로로 이어 가면: [스레드 모델](../thread-model/concept.md) — 데이터 정합성 줄기를 잠시 떠나, 요청 하나를 Tomcat의 어느 스레드가 받는지로 간다. [10-2절](#10-2-osiv--spring-boot가-기본으로-켜-두는-것) OSIV가 커넥션을 쥔 채 붙잡는 그 스레드다
- 실무 노트: [MyBatis는 DB에 무엇을 보내나](../mybatis/concept.md) — 같은 N+1 · 1만 행 넣기를 MyBatis로 쟀다. `#{}` · `${}`와 1차 캐시도
- 실무 노트: [시각이 9시간 어긋날 때](../datetime/concept.md) — `LocalDateTime` · `Instant`가 드라이버 설정과 JPA를 지나 어떤 글자로 적히는지(4-5 JPA)
- 실무 노트: [같은 객체란](../same-object/concept.md) — 엔티티에 Lombok `@EqualsAndHashCode`를 붙이면 [5-1절](#5-1-지연-로딩은-가짜-객체로-한다)의 프록시 · `PersistentBag`과 만나 무엇이 깨지는지, [4-2절](#4-2-1차-캐시--같은-걸-두-번-읽으면)의 1차 캐시만으로 충분한 때
- 심화 노트: [내구성과 fsync](../durability/concept.md) — 8-5절의 "커밋 200번"이 디스크에서 무슨 일을 하는지
- [MySQL 쿼리 튜닝 노트](../mysql-query-tuning/README.md) — 줄인 SQL 하나하나를 빠르게 만드는 법
- [쓰기 경로 노트](../write-path/concept.md) — PK 방식(IDENTITY · UUID · TSID)이 배치 · SELECT · 디스크에 남기는 것
- [Hibernate 6.6 User Guide](https://docs.hibernate.org/orm/6.6/userguide/html_single/Hibernate_User_Guide.html) — 영속성 컨텍스트(Persistence Context), Fetching, Batching 장
- [Hibernate 6.6 Javadoc — PhysicalConnectionHandlingMode](https://docs.hibernate.org/orm/6.6/javadocs/org/hibernate/resource/jdbc/spi/PhysicalConnectionHandlingMode.html) — `DELAYED_ACQUISITION_AND_HOLD` 등 커넥션 확보 · 반환 시점 모드
- 용어가 헷갈리면 [용어집](../basics/glossary.md)
