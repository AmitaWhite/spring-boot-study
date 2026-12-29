# 실패는 어떻게 위로 올라가나 — 예외 · 실패 신호 · 트랜잭션 경계 (MyBatis)

> **실무 노트** — [기초 08. 예외](../basics/08-exceptions.md)(예외가 위로 올라가는 길 · 체크와 언체크)와 [트랜잭션 노트 10절 "전파"](../transactions/concept.md#10-전파--트랜잭션-안에서-트랜잭션을-부르면)를 실무 코드 하나에 적용한다. 그 두 곳을 먼저 읽는다.

`@Transactional`을 붙인 통합 저장 메서드 하나가 서비스 다섯을 부른다. 서비스마다 다른 테이블에 저장한다. 하나는 단건, 하나는 List를 for 문으로 돌며 한 행씩.
서비스를 만든 사람이 달라서 실패를 알리는 방식이 섞여 있다. 어떤 건 예외를 그대로 올리고, 어떤 건 `throws Exception`, 어떤 건 `try-catch` 뒤 `false`, 어떤 건 mapper가 돌려준 행 수를 본다.

"실패하면 롤백되겠지"라고 믿기 쉽다. 이 노트는 그 믿음이 **어느 경로에서 깨지는지**를 하나씩 돌려서 확인한다.

- 서비스 하나만 실패하게 해 두고, 실패 처리 방식 일곱 가지마다 **무엇이 남는지**
- `@Transactional`이 없는 서비스도 같은 트랜잭션에 들어가는지
- 바깥에서 `catch`하면 왜 어떤 때는 커밋되고 어떤 때는 `UnexpectedRollbackException`인지
- List 저장 중간에 실패하면 몇 행이 남는지, PostgreSQL에서는 왜 전부 달라지는지
- mapper가 돌려준 숫자(0 · 1 · 음수)를 믿을 수 있는지
- 실패 위치가 로그에 남는지, 남게 하려면 무엇을 해야 하는지
- 서비스는 그대로 두고 통합 메서드에서 실패 신호를 하나로 모으는 법

예제는 하나다. 주문서 하나(주문 번호 1, 상품 A · B · C, 배송지, 포인트 100, 쿠폰 `WELCOME`)를 테이블 다섯 `orders` · `order_item` · `delivery` · `point_log` · `coupon`에 나눠 저장한다([2절 상황](#2-상황--통합-저장-하나-서비스-다섯-실패-처리-일곱-가지)). 5절부터는 실험마다 그중 몇 테이블만 본다(5 · 6-1 · 8절은 상품 `order_item` 중심, 7절은 쿠폰 `coupon`). 모양이 다른 표는 6-2절의 SQL 실험이 쓰는 열 하나짜리 `t`뿐이고, 그 자리에서 밝힌다.

절차는 [runbook.md](runbook.md), 그림은 [visual.html](visual.html).

> **먼저 읽으면 좋은 것** — 이 노트는 아래를 안다고 치고 진행한다.
>
> - [기초 08. 자바 예외](../basics/08-exceptions.md) — 체크 · 언체크, cause, 삼키기, 예외 번역 (**가장 중요**)
> - [트랜잭션 학습판](../transactions/study.md) 장면 3 ~ 5 또는 [트랜잭션 8 ~ 10절](../transactions/concept.md#8-spring-transactional은-어떻게-동작하나--프록시) — 프록시, 롤백 규칙, 전파. 그쪽은 JPA로 쟀고, 이 노트는 MyBatis로 잰다. 겹치는 결론은 다시 풀지 않고 링크한다
> - 용어가 막히면 [용어집](../basics/glossary.md)
>
> 이 노트에 자주 나오는 말 셋:
>
> - **경계**(트랜잭션 경계) — 트랜잭션을 시작하고 끝내는 자리. `@Transactional`이 붙은 메서드의 프록시, `TransactionTemplate`이 경계다.
> - **참여** — 안쪽 메서드가 트랜잭션을 새로 시작하지 않고, 바깥이 시작한 트랜잭션에 들어가 함께 커밋 · 롤백되는 것([4절 참여](#4-참여--transactional이-없는-서비스도-같은-트랜잭션인가)).
> - **rollback-only** — 트랜잭션에 붙는 "끝에 롤백하라" 표시. 이 표시가 있으면 커밋을 요청해도 롤백된다([5절 바깥에서 catch하면](#5-바깥에서-catch하면--안쪽의-transactional이-가른다)).

<!-- 인용 블록 구분 -->

> 측정 환경: MacBook Pro 2018 (Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15 · Docker(OrbStack) · MySQL 8.0.46 · PostgreSQL 16.14 · Spring Boot 3.5.15 · MyBatis 3.5.19 · mybatis-spring 3.0.5 · H2 2.3.232 · Connector/J 9.7.0 · pgjdbc 42.7.11 · JDK 21.
> 결과는 실행할 때마다 같다(행 수 · 예외 이름 · 플래그). 시간을 재는 실험이 아니라서 흔들릴 곳이 없다. `signals`를 MySQL에서 네 번 돌려 출력이 글자 하나까지 같았다.
> 모든 시나리오를 H2와 MySQL에서 돌렸고, 이 노트의 실패(중복 키 · 빈 값 · 없는 쿠폰)에서는 결과가 같았다. 다른 곳은 7절 (2)(MySQL 드라이버 설정)과 8절 로그의 DB 오류 문구뿐이다. PostgreSQL은 결과가 크게 달라서 6-2 · 6-3절에 따로 모았다.
> 초안을 검토자 넷(초보 독자 · 실무자 · 실험 비평 · 사실)이 따로 읽었고, 지적에 따라 실험을 더하고 결론을 고쳤다 — [review.md](review.md).

## 보는 순서 (추천)

| 순서 | 무엇을                                        | 어디서                                                                              | 시간 |
| ---- | --------------------------------------------- | ----------------------------------------------------------------------------------- | ---- |
| 0    | 예외 기초가 불안하면 기초 08부터              | [basics/08](../basics/08-exceptions.md)                                             | 30분 |
| 1    | 1절 먼저 찍어 보기 (답은 적기만)              | 이 문서                                                                             | 5분  |
| 2    | 2 ~ 3절: 상황, 실패 신호 지도                 | 이 문서 + runbook ① signals                                                         | 20분 |
| 3    | 4 ~ 5절: 참여, 바깥 catch                     | 이 문서 + runbook ② join · ③ catch                                                  | 15분 |
| 4    | 6 ~ 7절: 반복문 중간 실패, PostgreSQL, 반환값 | 이 문서 + runbook ④ MySQL vs PostgreSQL · ⑤ loop · ⑥ zero · ⑨ PostgreSQL에서 Java로 | 30분 |
| 5    | 8 ~ 9절: 로그로 위치 찾기, 고치기             | 이 문서 + runbook ⑦ 로그로 실패 위치 찾기 · ⑧ fix                                   | 20분 |
| 6    | 10절 할 수 있다 · PR에서 물어볼 것            | 이 문서                                                                             | 10분 |
| 7    | 11절 핵심 정리 — 1절 답 맞춰 보기             | 이 문서                                                                             | 5분  |

시간이 없으면 **1절(답 적기) → 3절 → 9절 → 10절 → 11절(답 맞춰 보기)**만 봐도 뼈대는 잡힌다.

## 목차

1. [먼저 찍어 보기](#1-먼저-찍어-보기)
2. [상황 — 통합 저장 하나, 서비스 다섯, 실패 처리 일곱 가지](#2-상황--통합-저장-하나-서비스-다섯-실패-처리-일곱-가지)
3. [실패 신호 지도 — 무엇이 남나](#3-실패-신호-지도--무엇이-남나)
4. [참여 — `@Transactional`이 없는 서비스도 같은 트랜잭션인가](#4-참여--transactional이-없는-서비스도-같은-트랜잭션인가)
5. [바깥에서 catch하면 — 안쪽의 `@Transactional`이 가른다](#5-바깥에서-catch하면--안쪽의-transactional이-가른다)
6. [List 저장 중간에 실패하면 — 그리고 PostgreSQL](#6-list-저장-중간에-실패하면--그리고-postgresql)
7. [mapper 반환값을 믿을 수 있나](#7-mapper-반환값을-믿을-수-있나)
8. [어디서 무엇이 — 로그로 실패 위치 찾기](#8-어디서-무엇이--로그로-실패-위치-찾기)
9. [고치기 — 통합 메서드에서 실패 신호를 하나로](#9-고치기--통합-메서드에서-실패-신호를-하나로)
10. [할 수 있다 · PR에서 물어볼 것](#10-할-수-있다--pr에서-물어볼-것)
11. [핵심 정리 (복습용)](#11-핵심-정리-복습용)

---

## 1. 먼저 찍어 보기

읽기 전에 아래 여덟 질문에 답을 적는다. "롤백 · 커밋 · 반쪽" 한 단어여도 된다. 맞혀야 하는 게 아니라, 틀린 곳이 이 노트에서 가장 오래 남는 곳이다. 답은 각 절의 결과에서 하나씩 나오고, [11절 핵심 정리](#11-핵심-정리-복습용)에서 한 번에 맞춰 본다.

1. `@Transactional` 메서드가 서비스 다섯을 부른다. 하나가 실패하면 전부 롤백될까? (3절)
2. 서비스가 `throws Exception`이면 커밋될까, 롤백될까? (3절)
3. 서비스가 실패를 잡고 `false`를 돌려주면? mapper가 0행을 돌려주면? (3절)
4. `@Transactional`이 없는 서비스는 트랜잭션 밖에서 돌까? (4절)
5. 바깥이 안쪽 서비스의 예외를 `catch`하고 계속하면 커밋될까? (5절)
6. List 5건을 for 문으로 저장하다 3번째가 실패하면 몇 행이 남을까? (6절)
7. `if (insert(...) == 0) return false;`로 insert 실패를 잡을 수 있을까? (7절)
8. 서비스는 그대로 두고 통합 메서드만 고쳐서 실패를 다 잡을 수 있을까? (9절)

---

## 2. 상황 — 통합 저장 하나, 서비스 다섯, 실패 처리 일곱 가지

주문서 하나를 테이블 다섯에 나눠 저장한다. 테이블과 코드는 실험용으로 만든 일반적인 모양이다(`src/fail/java/com/example/demo/notes/fail/`). 실험은 어노테이션 mapper(`@Insert`)와 `System.out`을 쓴다. 실제 코드는 보통 XML mapper와 SLF4J 로그를 쓰는데, 이 노트의 결론은 그 차이와 상관없다.

| 서비스            | 테이블       | 저장                      | 실패를 다루는 방식                                                         |
| ----------------- | ------------ | ------------------------- | -------------------------------------------------------------------------- |
| `OrderService`    | `orders`     | 단건                      | 아무것도 안 한다. mapper 예외가 그대로 올라간다                            |
| `ItemService`     | `order_item` | List를 for 문으로 한 행씩 | 셋 중 하나: 안 잡음 / 반복문 안에서 잡고 계속 / 반복문 밖에서 잡고 `false` |
| `DeliveryService` | `delivery`   | 단건                      | 메서드에 `throws Exception`. 주소가 비면 `throw new Exception(…)`          |
| `PointService`    | `point_log`  | 단건                      | mapper 호출을 `try-catch`, 실패하면 `false` (`Boolean` 반환)               |
| `CouponService`   | `coupon`     | UPDATE                    | mapper가 돌려준 행 수가 0이면 `false`                                      |

테이블마다 PK가 하나씩 있어서 같은 키를 두 번 넣으면 중복 키 오류가 난다. `orders`는 `id`, `order_item`은 `(order_id, sku)`, `delivery` · `point_log`는 `order_id`, `coupon`은 `code`가 PK다(`src/fail/resources/fail-schema.sql`). 쿠폰은 행을 새로 넣지 않고, 안 쓴 쿠폰의 `used`를 0에서 1로 바꾼다.

통합 메서드(`OrderFacade.placeOrder`)는 고치기 전 모습을 흉내 냈다. 다섯을 차례로 부르고, **돌려받은 값은 보지 않는다.** `DeliveryService`가 `throws Exception`이라 통합 메서드도 `throws Exception`이 됐다.

```java
// OrderFacade.java · placeOrder() → body() · 일부
@Transactional
public void placeOrder(Order o) throws Exception {
    orders.save(o.id());
    items.saveAll(o.id(), o.skus(), o.itemStyle());  // boolean, 안 봄
    delivery.save(o.id(), o.addr());                 // throws Exception
    points.save(o.id(), o.point());                  // Boolean, 안 봄
    coupons.use(o.coupon());                         // boolean, 안 봄
}
```

서비스 몇 개만 옮겨 둔다. 나머지는 소스에 있다.

```java
// svc/PointService.java · save() · 일부 — catch 하고 false
public Boolean save(long orderId, int amount) {
    try {
        mapper.insert(orderId, amount);
        return true;
    } catch (Exception e) {
        System.out.println("      [PointService] 포인트 저장 실패");
        return false;
    }
}

// svc/CouponService.java · use() · 일부 — 반환값 == 0
public boolean use(String code) {
    int rows = mapper.markUsed(code);  // UPDATE … WHERE code=? AND used=0
    if (rows == 0) {
        System.out.println("      [CouponService] 쓸 수 있는 쿠폰이 아니다: "
                + code);
        return false;
    }
    return true;
}

// svc/ItemService.java · catchEach() — 반복문 안에서 잡고 계속 (CATCH_EACH)
for (String sku : skus) {
    try {
        mapper.insert(orderId, sku);
    } catch (Exception e) {
        System.out.println("      [ItemService] " + sku + " 저장 실패, 건너뜀");
    }
}
return true;
```

실패는 **데이터로** 일으킨다. 같은 키의 행을 미리 넣어 두면 insert가 중복 키로 실패한다. 없는 쿠폰 코드를 주면 UPDATE가 0행이 된다. 상품은 A · B · A 세 건을 넣어 3번째(마지막)가 중복이 되게 한다. 코드에 "여기서 실패해라" 같은 장치를 넣지 않았다.

---

## 3. 실패 신호 지도 — 무엇이 남나

**예측해 보자.** 서비스 하나만 실패하게 해 두고 `placeOrder`를 부른다. 정상이면 다섯 테이블에 `1 3 1 1 1`행이 생긴다(주문 1, 상품 3, 배송지 1, 포인트 1, 쿠폰 사용 1). 2절 서비스 표에서 나온 일곱 경우(① 주문 중복 · ② 배송지 중복 · ③ 배송지 빈 값 · ④ 포인트 중복 · ⑤ 없는 쿠폰 · ⑥ ⑦ 상품 3번째 중복)마다 다섯 숫자를 적어 본다. 적었으면 돌린다.

```bash
# FailLab.java → sc/SignalsLab.java · signals()
./gradlew -q failLab -Pscenario=signals
```

`./gradlew` 명령은 모두 레포 루트(`build.gradle`이 있는 곳)에서 돌린다. `--fl.db=…`를 주지 않으면 H2(메모리 안의 DB)로 돌아서 Docker가 필요 없다. MySQL · PostgreSQL이 필요한 명령은 그 앞에 준비를 적었다.

**실험 준비** — 경우마다 테이블 다섯을 비우고 쿠폰 `WELCOME`(used=0) 하나만 넣은 뒤, 실패 씨앗을 심는다. ①은 `orders`에 `(1, 'seed')`, ②는 `delivery`에 `(1, 'seed')`, ④는 `point_log`에 `(1, 0)`을 미리 넣어 주문 번호 1이 중복 키가 되게 한다. ③은 배송지를 빈 문자열로, ⑤는 쿠폰 코드를 `NOPE`로, ⑥ ⑦은 상품을 A · B · A로 바꾼 주문서를 쓴다(`ItemService`의 방식은 ⑥ `CATCH_EACH`, ⑦ `CATCH_ALL`, 나머지는 안 잡음 `NO_CATCH`). 그다음 행 수를 세고, `placeOrder`를 한 번 부르고, 다시 센다. 대조군 → ① → ⑦ 순서로 돌고, 같은 출력 아래에 3-4절의 `rollbackFor` 실험이 이어진다. 대조군이 `1 3 1 1 1`이 아니면 장치가 잘못 돈 것이다.

**출력 읽는 법** — 맨 첫 줄 `# failLab signals · DB=h2`는 시나리오와 DB 이름이고, 이 노트의 출력에서는 뺐다. `##` 줄이 실험 제목이다. 경우마다 `① 그대로 던짐  (주문 중복 키)`처럼 이름과 실패 원인 한 줄, 서비스가 직접 찍은 `[PointService] …` 같은 줄(실제 코드라면 `log.warn` 한 줄, 찍은 경우만), 결과 한 줄이 나온다. `새 행` 다섯 숫자는 호출 전후 행 수의 차이이고, 순서는 `orders · order_item · delivery · point_log · 쓴 쿠폰`이다(쿠폰은 `used`가 1로 바뀐 수). `0 0 0 0 0`이면 전부 롤백, 숫자가 하나라도 있으면 커밋이다. 대조군 `1 3 1 1 1`에서 빠진 자리가 실패한 서비스다. `호출자:`는 `placeOrder`를 부른 쪽이 받은 것으로, `정상 반환`이거나 `예외 이름: 메시지 첫 줄`이다. `rollback-only=` 열은 출력 바로 아래에서 설명한다. 다른 시나리오의 출력도 이 모양을 따른다.

<details>
<summary>결과 펼치기</summary>

```text
## 고치기 전 통합 메서드 — 서비스 하나만 실패
   새 행 = orders · order_item · delivery · point_log · 쓴 쿠폰
   대조군 (실패 없음)  (-)
      새 행 1 3 1 1 1   rollback-only=false   호출자: 정상 반환
   ① 그대로 던짐  (주문 중복 키)
      새 행 0 0 0 0 0   rollback-only=-   호출자: DuplicateKeyException
   ② throws Exception  (배송지 중복 키)
      새 행 0 0 0 0 0   rollback-only=-   호출자: DuplicateKeyException
   ③ throws Exception  (배송지 빈 값(체크 예외))
      새 행 1 3 0 0 0   rollback-only=-   호출자: Exception: 배송지가 비었다
   ④ catch → false  (포인트 중복 키)
      [PointService] 포인트 저장 실패
      새 행 1 3 1 0 1   rollback-only=false   호출자: 정상 반환
   ⑤ 반환값 == 0  (없는 쿠폰)
      [CouponService] 쓸 수 있는 쿠폰이 아니다: NOPE
      새 행 1 3 1 1 0   rollback-only=false   호출자: 정상 반환
   ⑥ 반복문 안 catch  (상품 3번째 중복)
      [ItemService] A 저장 실패, 건너뜀
      새 행 1 2 1 1 1   rollback-only=false   호출자: 정상 반환
   ⑦ 반복문 밖 catch  (상품 3번째 중복)
      [ItemService] 상품 저장 실패
      새 행 1 2 1 1 1   rollback-only=false   호출자: 정상 반환
```

`rollback-only`는 "이 트랜잭션은 끝에 롤백하라"는 표시다. 누가 언제 찍는지는 [5절 바깥에서 catch하면](#5-바깥에서-catch하면--안쪽의-transactional이-가른다)에서 본다. 여기 적힌 값은 통합 메서드가 끝나기 직전에 읽은 것이고, `-`는 예외로 끝나서 읽지 못한 경우다. 이 실험에는 안쪽 `@Transactional`이 없어서 값은 언제나 `false`다(5절과 비교하려고 남겨 둔 열이다).

| 방식                                   | 남은 행                         | 호출자가 안 것          |
| -------------------------------------- | ------------------------------- | ----------------------- |
| ① 그대로 던짐                          | 0 (전부 롤백)                   | `DuplicateKeyException` |
| ② `throws Exception` + 중복 키         | 0 (전부 롤백)                   | `DuplicateKeyException` |
| ③ `throws Exception` + `new Exception` | **주문 1 · 상품 3 커밋**        | 체크 예외 `Exception`   |
| ④ catch → `false`                      | **포인트만 빠지고 전부 커밋**   | 아무것도 (정상 반환)    |
| ⑤ 반환값 0 → `false`                   | **쿠폰만 빠지고 전부 커밋**     | 아무것도                |
| ⑥ 반복문 안 catch                      | **상품 1건만 빠지고 전부 커밋** | 아무것도                |
| ⑦ 반복문 밖 catch                      | **상품 2건만 들어간 채 커밋**   | 아무것도                |

</details>

⑥과 ⑦이 같은 숫자인 건 실패가 마지막(3번째) 상품이라서다. 실패 뒤에 상품이 더 있으면 둘이 갈린다. 반복문 안 catch는 실패 뒤 상품도 넣고, 밖 catch는 거기서 멈춘다([6-1절 어디서 잡느냐](#6-1-어디서-잡느냐로-남는-행이-정해진다)).

### 3-1. 롤백된 건 둘뿐이다

①과 ②만 전부 롤백됐다. 둘의 공통점은 **언체크 예외가 `@Transactional` 메서드 밖까지 나갔다**는 것이다. mybatis-spring(`SqlSessionTemplate` → `MyBatisExceptionTranslator`)이 SQL 실패를 `DuplicateKeyException`(Spring의 `DataAccessException` 자식, 언체크)으로 바꿔 올려 준다([MyBatis-Spring 문서 `SqlSessionTemplate`](https://mybatis.org/spring/sqlsession.html)). MyBatis를 Spring 없이 쓰면 `PersistenceException`이 올라온다([MyBatis 3.5.19 `ExceptionFactory`](https://github.com/mybatis/mybatis-3/blob/mybatis-3.5.19/src/main/java/org/apache/ibatis/exceptions/ExceptionFactory.java#L29-L31), [기초 08 7절 예외 번역](../basics/08-exceptions.md#7-예외-번역--sqlexception이-dataaccessexception이-되기까지)). 서비스가 아무것도 안 하면 롤백되는 게 기본이다.

### 3-2. `throws Exception`은 선언일 뿐이다

②와 ③은 같은 메서드(`DeliveryService.save`, `throws Exception`)인데 결과가 반대다.

- ②는 mapper가 던진 `DuplicateKeyException`이 그대로 나갔다. 언체크라 **롤백**.
- ③은 서비스가 직접 `new Exception("배송지가 비었다")`를 던졌다. 체크 예외라 **커밋**. 그때까지 저장한 주문 · 상품 4행이 남았다.

롤백을 정하는 건 `throws` 선언이 아니라 **실제로 던져진 예외 객체의 타입**이다([Spring 6.2 문서 "Rolling Back a Declarative Transaction"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/rolling-back.adoc?plain=1#L17-L20)). 체크 예외가 커밋되는 이유는 [트랜잭션 9절 롤백 규칙](../transactions/concept.md#9-롤백-규칙--체크-예외가-나도-롤백될까)에 있다. 여기서 새로 보인 건, 체크 예외로 커밋될 때 **호출자는 예외를 받는다**는 점이다. 호출자는 "실패했구나"라고 생각하는데 DB에는 반쪽이 남아 있다.

### 3-3. `false`와 0은 실패가 아니다

④ ⑤ ⑥ ⑦은 예외가 바깥까지 오지 않았다. 서비스가 로그 한 줄을 찍고 `false`(또는 `true`)를 돌려줬고, 통합 메서드는 그 값을 보지 않았다. 트랜잭션 쪽에서 보면 **아무 일도 없었다.** 호출자는 정상 반환, 커밋. 실패 뒤의 단계(④의 쿠폰, ⑦의 배송지 · 포인트 · 쿠폰)도 그대로 저장됐다.

서비스가 `void`이고 `catch` 뒤 그냥 `return`하는 모양도 같은 부류다. 돌려주는 값조차 없을 뿐이다.

⑦이 가장 헷갈린다. `ItemService`는 "실패했다"고 `false`를 돌려줬는데, 실패하기 전에 넣은 A · B 두 행은 그대로 커밋됐다. `catch`가 하는 일은 예외를 멈추는 것뿐이고, **이미 실행된 SQL을 되돌리지 않는다.** 되돌리는 건 롤백뿐이다.

### 3-4. `rollbackFor`는 체크 예외만 고친다

같은 몸통에 `@Transactional(rollbackFor = Exception.class)`를 달고(`OrderFacade.placeOrderRollbackFor`) ③ ④만 다시 돌렸다. 같은 `signals` 실행의 뒷부분이고, 씨앗 · 주문서는 위 실험과 같다.

```text
## 같은 몸통에 @Transactional(rollbackFor = Exception.class)
   ③ throws Exception  (배송지 빈 값(체크 예외))
      새 행 0 0 0 0 0   rollback-only=-   호출자: Exception: 배송지가 비었다
   ④ catch → false  (포인트 중복 키)
      [PointService] 포인트 저장 실패
      새 행 1 3 1 0 1   rollback-only=false   호출자: 정상 반환
```

③은 롤백으로 바뀌었고, ④는 그대로 커밋이다. `rollbackFor`는 "어떤 예외에서 롤백할까"를 바꾸는 설정이다. 예외가 오지 않으면 할 일이 없다.

---

## 4. 참여 — `@Transactional`이 없는 서비스도 같은 트랜잭션인가

서비스 다섯에는 `@Transactional`이 없다. 각 서비스 안에서 "지금 트랜잭션 안인가, 이름이 무엇인가"를 찍는다(`TransactionSynchronizationManager`).

**실험 준비** — 경우마다 테이블을 비우고 쿠폰 `WELCOME` 하나만 둔다. (a)는 2절의 정상 주문서(상품 A · B · C)로 `placeOrder`를 부른다. (b)는 `ItemService.saveAll`을 통합 메서드 없이 바로 A · B · A로 부르고, (c)는 상품만 A · B · A로 바꾼 주문서로 `placeOrder`를 부른다. (b) · (c)는 끝나고 `order_item`의 행 수를 센다. 출력의 `트랜잭션=`은 그 스레드에 진짜 트랜잭션이 걸려 있는지, `이름=`은 그 트랜잭션을 시작한 메서드(없으면 `-`)다. 이 줄은 서비스 메서드의 첫 줄이 찍고, (a) · (b)에서만 켠다.

```bash
# FailLab.java → sc/JoinLab.java · run()
./gradlew -q failLab -Pscenario=join
```

```text
## (a) 통합 메서드(@Transactional)를 거쳐서 — 서비스 다섯은 @Transactional 없음
      OrderService.save      트랜잭션=true  이름=OrderFacade.placeOrder
      ItemService.saveAll    트랜잭션=true  이름=OrderFacade.placeOrder
      DeliveryService.save   트랜잭션=true  이름=OrderFacade.placeOrder
      PointService.save      트랜잭션=true  이름=OrderFacade.placeOrder
      CouponService.use      트랜잭션=true  이름=OrderFacade.placeOrder
      → 정상 반환

## (b) 같은 ItemService 를 트랜잭션 없이 바로 — 3번째가 중복 키
      ItemService.saveAll    트랜잭션=false 이름=-
      → DuplicateKeyException
      order_item 에 남은 행 = 2

## (c) 같은 실패를 (a)처럼 통합 메서드 안에서
      → DuplicateKeyException
      order_item 에 남은 행 = 0
```

- (a) 다섯 모두 `OrderFacade.placeOrder`가 시작한 트랜잭션 안에서 돌았다. 다만 이 줄은 "트랜잭션이 걸린 스레드에서 돌았다"까지만 보여 준다. mapper가 같은 커넥션을 썼다는 증거는 (b)와 (c)의 대조(2행 대 0행)다. **트랜잭션은 스레드에 붙어 있다.** 통합 메서드의 프록시가 시작하면서 커넥션을 스레드(`ThreadLocal`)에 묶어 두고([`DataSourceTransactionManager`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-jdbc/src/main/java/org/springframework/jdbc/datasource/DataSourceTransactionManager.java#L42-L44)`.doBegin`), 같은 스레드에서 도는 mapper 호출은 전부 그 커넥션을 쓴다(mybatis-spring의 [`SpringManagedTransaction`](https://github.com/mybatis/spring/blob/mybatis-spring-3.0.5/src/main/java/org/mybatis/spring/transaction/SpringManagedTransaction.java#L76-L77) → `DataSourceUtils.getConnection`). 서비스에 `@Transactional`이 있든 없든 상관없다. [기초 07 7절](../basics/07-web.md#7-requestcontextholder--인자-없이-요청을-꺼내는-법)의 `RequestContextHolder`와 같은 원리다.
- (b) 같은 서비스를 트랜잭션 없이 부르면 mapper 호출 하나하나가 따로 커밋된다(autocommit). 3번째가 실패해도 앞의 2행은 이미 확정이다.
- (c) 통합 메서드 안이면 같은 실패에 0행. 이게 "참여"다.

> **다른 스레드는 참여하지 않는다.** 서비스 다섯을 빠르게 하려고 `CompletableFuture` · `parallelStream` · `@Async`로 돌리면, 그 스레드에는 트랜잭션이 없다([Spring 6.2 문서 "@Transactional" 설명](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/tx-decl-explained.adoc?plain=1#L33-L36)). 각 mapper 호출이 따로 커밋되고 (b)처럼 반쪽이 남는다. DataSource를 여러 개 쓸 때도 트랜잭션 매니저와 다른 DataSource의 mapper는 참여하지 않는다. ([트랜잭션 8-1 프록시](../transactions/concept.md#8-1-진짜-객체-대신-대리인이-주입된다))

그래서 서비스에 `@Transactional`을 다는 이유는 "트랜잭션에 들어가려고"가 아니다. 그 서비스를 **혼자 부를 때도** 트랜잭션을 걸고 싶을 때, 또는 전파 · 읽기 전용 같은 속성을 따로 주고 싶을 때다. 그리고 달면, 바깥이 그 서비스의 예외를 `catch`했을 때 결과가 뒤집힌다([5절 바깥에서 catch하면](#5-바깥에서-catch하면--안쪽의-transactional이-가른다)).

---

## 5. 바깥에서 catch하면 — 안쪽의 `@Transactional`이 가른다

"상품 저장은 실패해도 주문은 살리자"며 통합 메서드가 상품 저장을 `try-catch`로 감싼다. 상품 3건 중 3번째가 중복 키다. 바깥 코드는 이렇다(`CatchingFacade`).

```java
// CatchingFacade.java · tx() · 일부
@Transactional
public void tx(Order o) {
    orders.save(o.id());
    try {
        txItems.saveAll(o.id(), o.skus());   // 안쪽 서비스
    } catch (RuntimeException e) {
        System.out.println("[바깥] 상품 저장 실패를 잡았다: " + …);
    }
}
```

안쪽 서비스만 바꾼다. (a) `@Transactional` 없음, (b) 있음, (c) 있는데 스스로 잡고 `false`, (d) 있는데 체크 예외(`new Exception`)로 바꿔 던짐(바깥은 `catch (Exception e)`), (e) (c)의 `false`를 보고 바깥이 직접 `setRollbackOnly()`를 부르고 정상으로 끝냄.

이 절부터 예제가 줄어든다. 실패가 상품 저장 한 곳뿐이라 테이블 다섯 가운데 주문(`orders`)과 상품(`order_item`)만 본다. 바깥 메서드는 주문 1행을 넣은 뒤 상품 A · B · A를 넣는다. (b) ~ (e)의 안쪽 서비스 `TxItemService`는 `ItemService`의 안 잡는 반복문에 `@Transactional`만 붙인 실험용 서비스다. (c) · (e)는 그 반복문을 `try-catch`로 감싸 `false`를 돌려주는 `saveAllQuietly`를, (d)는 잡은 언체크 예외를 `new Exception`으로 바꿔 던지는 `saveAllChecked`를 부른다.

**실험 준비** — 경우마다 테이블을 비우고 쿠폰 `WELCOME` 하나만 둔다. 씨앗은 없다. (a) → (e) 순서로 `CatchingFacade`의 바깥 메서드(`plain` · `tx` · `txQuiet` · `txChecked` · `markOnly`)를 한 번씩 부르고, 끝난 뒤 `orders` · `order_item` 행 수를 센다. 출력의 `끝나기 직전 rollback-only`는 바깥 메서드의 마지막 줄에서 읽은 표시(3절 출력의 그 열)이고, `호출자`는 바깥 메서드를 부른 쪽이 받은 것이다.

**예측해 보자.** 다섯 경우마다 주문 · 상품이 몇 행 남는지, 호출자가 무엇을 받는지 적는다.

```bash
# FailLab.java → sc/CatchLab.java · run()
./gradlew -q failLab -Pscenario=catch
```

<details>
<summary>결과 펼치기</summary>

```text
## 주문 저장 → 상품 3건(3번째 중복) → 바깥이 catch 하고 계속
   (a) 안쪽 @Transactional 없음, 예외를 던짐
      [바깥] 상품 저장 실패를 잡았다: DuplicateKeyException
      끝나기 직전 rollback-only = false
      호출자 = 정상 반환
      남은 행: orders 1, order_item 2
   (b) 안쪽 @Transactional 있음, 예외를 던짐
      [바깥] 상품 저장 실패를 잡았다: DuplicateKeyException
      끝나기 직전 rollback-only = true
      호출자 = UnexpectedRollbackException: Transaction rolled back because it
               has been marked as rollback-only
      남은 행: orders 0, order_item 0
   (c) 안쪽 @Transactional 있음, 스스로 잡고 false
      [TxItemService] 상품 저장 실패
      [바깥] 상품 저장 결과 = false
      끝나기 직전 rollback-only = false
      호출자 = 정상 반환
      남은 행: orders 1, order_item 2
   (d) 안쪽 @Transactional 있음, 체크 예외(new Exception)를 던짐
      [바깥] 상품 저장 실패를 잡았다: Exception
      끝나기 직전 rollback-only = false
      호출자 = 정상 반환
      남은 행: orders 1, order_item 2
   (e) (c)의 false 를 보고 바깥이 setRollbackOnly() 후 정상 반환
      [TxItemService] 상품 저장 실패
      끝나기 직전 rollback-only = true
      호출자 = 정상 반환
      남은 행: orders 0, order_item 0
```

</details>

(b)의 메시지는 한 줄인데 접었다.

- **(a)** 예외가 mapper에서 나와 `ItemService`를 지나 바깥 `catch`까지 왔다. 그 길에 `@Transactional` 프록시가 하나도 없다. 그래서 아무도 rollback-only를 찍지 않았고, 바깥이 정상으로 끝나자 커밋됐다. **주문 1행과 상품 A · B 2행이 남았다.** "주문은 살리자"는 의도대로지만, 상품이 반쪽만 들어간 주문이다.
- **(b)** 안쪽에 `@Transactional`이 있다. 예외가 그 프록시를 지나가면서 "참여 중인 트랜잭션이 실패했다"고 rollback-only를 찍었다. 바깥이 잡아도 표시는 남고, 커밋하려는 순간 롤백 + `UnexpectedRollbackException`([Spring 6.2 문서 "Understanding PROPAGATION_REQUIRED"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/tx-propagation.adoc?plain=1#L39-L47)). [트랜잭션 10-1 REQUIRED 바깥 catch](../transactions/concept.md#10-1-required-안쪽이-실패했는데-바깥이-catch하면--unexpectedrollbackexception)과 같은 결과를 MyBatis에서 다시 본 것이다.
- **(c)** 호출은 안쪽 프록시를 지났지만(TRACE 로그에 `Getting · Completing transaction for [TxItemService.saveAllQuietly]`가 찍힌다), 예외가 **프록시 밖으로 나가지 않았다.** 표시가 안 찍히고 (a)와 같은 결과다.
- **(d)** 예외가 안쪽 프록시를 빠져나갔는데도 표시가 안 찍혔다. 체크 예외는 [기본 롤백 규칙](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/rolling-back.adoc?plain=1#L71-L73)(언체크 · `Error`)에 안 걸려서, 프록시가 "이 메서드는 정상 커밋"으로 처리한다. 참여 중이니 커밋은 바깥이 하고, 바깥은 잡고 끝났으니 커밋. [3-2절 `throws Exception`은 선언일 뿐](#3-2-throws-exception은-선언일-뿐이다)의 ③(체크 예외면 커밋)과 같은 규칙이다.
- **(e)** 호출자는 **정상 반환**을 받았는데 DB에는 아무것도 없다. 가장 바깥 트랜잭션에서 직접 찍은 표시는 `UnexpectedRollbackException` 없이 조용히 롤백된다([`AbstractPlatformTransactionManager.commit`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-tx/src/main/java/org/springframework/transaction/support/AbstractPlatformTransactionManager.java#L742-L755)이 표시를 보고 롤백한 뒤 그냥 돌아온다). API는 "주문 완료"를 응답하고 DB에는 주문이 없는, 찾기 아주 어려운 버그가 된다. 실패를 알리려면 직접 예외를 던진다.

정리하면 rollback-only는 **롤백 규칙에 맞는 예외가 참여 중인 트랜잭션 경계(`@Transactional` 프록시, `TransactionTemplate`)를 빠져나갈 때** 찍힌다(기본 설정에서. [`globalRollbackOnParticipationFailure`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-tx/src/main/java/org/springframework/transaction/support/AbstractPlatformTransactionManager.java#L898-L907) 기본값이 `true`). 코드가 `setRollbackOnly()`로 직접 찍을 수도 있다. MyBatis mapper(`SqlSessionTemplate`)는 경계가 아니라서 예외를 바꿔 올려 줄 뿐 표시하지 않는다.

```text
     예외가 지나간 길                       rollback-only  결과
(a)  mapper → ItemService → 바깥 catch      false          커밋 (반쪽)
(b)  mapper → [Tx 프록시] → 바깥 catch      true           롤백 + 예외
(c)  mapper → [Tx 프록시 안에서 catch]      false          커밋 (반쪽)
(d)  mapper → [Tx 프록시] → 바깥 catch      false          커밋 (반쪽)
     (체크 예외로 바뀌어서)
(e)  (c) + 바깥이 setRollbackOnly()         true           조용히 롤백
```

같은 코드라도 **누군가 안쪽 서비스에 `@Transactional`을 달거나 떼면**, 또는 던지는 예외를 체크 예외로 바꾸면 결과가 뒤집힌다. 바깥에서 `catch`로 실패를 넘기는 코드는 안쪽 서비스의 어노테이션 하나에 기대고 있는 셈이다.

부분 실패를 정말로 허용하려면 경계를 명시적으로 나눈다. 방법마다 대가가 있다.

- `REQUIRES_NEW`([트랜잭션 10-2](../transactions/concept.md#10-2-requires_new--새-트랜잭션-그리고-새-커넥션)): 안쪽이 커넥션을 하나 더 쓴다. 동시 요청이 많으면 풀이 바닥난다([Spring 6.2 문서 "Understanding PROPAGATION_REQUIRES_NEW"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/tx-propagation.adoc?plain=1#L54-L68) · [트랜잭션 14-2 커넥션 풀 데드락](../transactions/concept.md#14-2-커넥션-풀-데드락--requires_new를-동시에-10개)). 그리고 안쪽이 먼저 커밋되니, 바깥이 나중에 롤백되면 주문 없는 상품 행이 남는다.
- `NESTED`(저장점, [6-2절 PostgreSQL에서는](#6-2-postgresql에서는-잡고-계속이-안-된다)): 커넥션은 하나다([Spring 6.2 문서 "Understanding PROPAGATION_NESTED"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/tx-propagation.adoc?plain=1#L76-L82)). 안쪽만 저장점까지 되돌리고 바깥은 계속한다. MyBatis(JDBC 트랜잭션 매니저)에서는 되고, JPA에서는 안 된다.

---

## 6. List 저장 중간에 실패하면 — 그리고 PostgreSQL

### 6-1. 어디서 잡느냐로 남는 행이 정해진다

트랜잭션 하나 안에서 `saveAll(A, B, A, C, D)`를 부른다. 3번째 A가 중복이다.

**실험 준비** — 5절처럼 상품 테이블(`order_item`)만 본다. 이번엔 주문 없이 `ItemService.saveAll`만 `TransactionTemplate` 하나 안에서 부른다(주문 번호 1). 2절 표의 세 방식(`NO_CATCH` 안 잡음 → `CATCH_EACH` 반복문 안 → `CATCH_ALL` 반복문 밖)마다 테이블을 비우고 한 번씩 돌린 뒤, 남은 상품 코드를 정렬해 찍는다. 출력의 `→` 줄은 "돌려준 값(또는 예외), 커밋 결과, 남은 행 수 [남은 코드]" 순이다.

```bash
# FailLab.java → sc/LoopLab.java · run()
./gradlew -q failLab -Pscenario=loop
```

```text
## 트랜잭션 하나 안에서 saveAll(A, B, A, C, D) → 커밋 시도
   NO_CATCH
      → DuplicateKeyException, 롤백됨, 남은 행 0 []
   CATCH_EACH
      [ItemService] A 저장 실패, 건너뜀
      → 돌려준 값 true, 커밋 예외 없음, 남은 행 4 [A, B, C, D]
   CATCH_ALL
      [ItemService] 상품 저장 실패
      → 돌려준 값 false, 커밋 예외 없음, 남은 행 2 [A, B]
```

| 잡는 곳       | 남은 행 | 돌려준 값 | 뜻                                                  |
| ------------- | ------- | --------- | --------------------------------------------------- |
| 안 잡음       | 0       | (예외)    | 전부 아니면 전무                                    |
| 반복문 **안** | 4       | `true`    | 실패한 한 건만 빼고 저장. 호출자는 실패를 모른다    |
| 반복문 **밖** | 2       | `false`   | 실패 **앞**까지만 저장. 뒤의 C · D는 시도도 안 했다 |

셋 다 그럴 만한 요구가 있다. 문제는 **무엇을 원했는지가 코드에 안 드러나는 것**이다. 특히 반복문 밖 catch는 `false`라서 "실패했으니 아무것도 안 들어갔겠지"로 읽히기 쉬운데, 실제로는 앞의 2행이 남는다.

"커밋 예외 없음"은 `commit`이 예외 없이 돌아왔다는 뜻이다. 실제로 몇 행이 남았는지는 뒤의 "남은 행"이 말한다. PostgreSQL에서는 `커밋 예외 없음`인데 남은 행이 0이라 둘이 갈린다([6-3절 PostgreSQL에서 Java로](#6-3-postgresql에서-java로--삼킨-실패가-다음-단계에서-터진다)).

H2와 MySQL은 결과가 같았다. 둘 다 중복 키 오류에서 **실패한 문장 하나만 취소하고 트랜잭션은 계속**한다(MySQL은 [InnoDB 오류 처리 문서](https://dev.mysql.com/doc/refman/8.0/en/innodb-error-handling.html): 중복 키 오류는 "rolls back the SQL statement").

### 6-2. PostgreSQL에서는 "잡고 계속"이 안 된다

같은 순서를 SQL로 두 DB에 보낸다. 1을 넣고, 1을 또 넣고(중복), 2를 넣고, `COMMIT`.

여기서는 Java · MyBatis 없이 SQL만 보낸다. 실패한 문장 뒤를 DB가 어떻게 다루는지만 보려고서다. 그래서 표도 바꾼다. 주문 테이블 대신 열 하나짜리 표 `t`(`id INT PRIMARY KEY`)를 쓴다.

Docker가 필요하다. compose 파일과 스크립트가 노트 폴더에 있어서, 레포 루트에서 노트 폴더로 옮겨 가서 MySQL(3309) · PostgreSQL(5434)을 띄우고 스크립트를 돌린 뒤 돌아온다([runbook 0. 준비](runbook.md#0-준비)).

```bash
# 노트 폴더의 docker-compose.yml · sql/after-error.sh
cd docs/notes/failure-signals
docker compose up -d --wait
./sql/after-error.sh
cd -
```

다 쓴 뒤 내리는 법은 [runbook 9. 정리](runbook.md#9-정리)에 있다. 7절 반환값 · 8절 로그 실험에서 MySQL을 또 쓰니 그때까지 띄워 둬도 된다.

**실험 준비** — 스크립트 `sql/after-error.sh`가 실험마다 `t`를 지우고 새로 만들어 빈 표에서 시작한다. 순서는 `BEGIN` → `INSERT 1` → `INSERT 1`(중복) → `INSERT 2` → `COMMIT` → `SELECT COUNT(*) AS rows_left FROM t`다. 이 순서를 MySQL(`fail-lab-mysql`) → PostgreSQL(`fail-lab-postgres`) 컨테이너에 차례로 보내고, PostgreSQL에는 중복 앞에 저장점을 찍는 순서를 하나 더 보낸다. MySQL 클라이언트는 `--force`로 돌려서 오류가 나도 다음 문장을 계속 보낸다. 출력에서 `===` 줄이 실험 제목이고, 그 아래로 보낸 문장 한 줄과 서버의 답이 번갈아 나온다. 맨 끝 숫자가 커밋 뒤 남은 행 수(`rows_left`)다.

```text
=== MySQL 8.0 — 1 넣고, 1 다시(중복), 2 넣고, COMMIT
INSERT INTO t VALUES (1)
Query OK, 1 row affected (0.00 sec)
INSERT INTO t VALUES (1)
ERROR 1062 (23000) at line 4: Duplicate entry '1' for key 't.PRIMARY'
INSERT INTO t VALUES (2)
Query OK, 1 row affected (0.00 sec)
COMMIT
Query OK, 0 rows affected (0.01 sec)
…
|         2 |

=== PostgreSQL 16 — 같은 순서
INSERT INTO t VALUES (1);
INSERT 0 1
INSERT INTO t VALUES (1);
ERROR:  duplicate key value violates unique constraint "t_pkey"
DETAIL:  Key (id)=(1) already exists.
INSERT INTO t VALUES (2);
ERROR:  current transaction is aborted, commands ignored until end of
        transaction block
COMMIT;
ROLLBACK
…
         0
```

(출력 일부를 줄였다. 전체는 [runbook ④ MySQL vs PostgreSQL](runbook.md#-mysql-vs-postgresql--실패한-문장-뒤에-계속하면).)

- **MySQL**: 중복 문장만 실패하고, 2는 들어가고, 커밋하면 **2행**.
- **PostgreSQL**: 한 문장이 실패하면 **트랜잭션 전체가 "실패한 상태"**가 된다. 그 뒤 문장은 전부 `current transaction is aborted`로 거부되고, `COMMIT`을 보내면 서버가 **`ROLLBACK`이라고 답한다.** 결과는 **0행**.

그러니 SQL 오류를 잡고 커밋까지 가는 코드는 PostgreSQL에서 전부 다르게 동작한다. 6-1의 "반복문 안"만이 아니다. 3절의 ④ ⑥ ⑦, 5절의 (a) (c) (d)도 그렇다. Java로 돌린 결과는 바로 아래 [6-3절](#6-3-postgresql에서-java로--삼킨-실패가-다음-단계에서-터진다)에 있다.

PostgreSQL에서 한 건만 건너뛰려면 실패할 문장 앞에 **저장점(SAVEPOINT)**을 찍고 실패하면 거기로 되돌린다([PostgreSQL 16 문서 3.4절](https://www.postgresql.org/docs/16/tutorial-transactions.html)). 같은 스크립트의 세 번째 실험이다.

```text
=== PostgreSQL 16 — 중복 앞에 SAVEPOINT, 실패하면 거기로 되돌리고 계속
INSERT INTO t VALUES (1);
INSERT 0 1
SAVEPOINT before_dup;
SAVEPOINT
INSERT INTO t VALUES (1);
ERROR:  duplicate key value violates unique constraint "t_pkey"
DETAIL:  Key (id)=(1) already exists.
ROLLBACK TO SAVEPOINT before_dup;
ROLLBACK
INSERT INTO t VALUES (2);
INSERT 0 1
COMMIT;
COMMIT
…
         2
```

(`BEGIN`과 마지막 `SELECT`의 머리줄을 줄였다.)

Spring에서는 `Propagation.NESTED`가 이 저장점을 쓴다. JPA에서는 안 되지만([트랜잭션 10-3](../transactions/concept.md#10-3-nested--jpa에서는-안-된다)), MyBatis가 쓰는 JDBC 트랜잭션 매니저([`JdbcTransactionManager`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-jdbc/src/main/java/org/springframework/jdbc/support/JdbcTransactionManager.java#L53), `DataSourceTransactionManager`의 자식)에서는 된다([`JpaTransactionManager` 소스 설명](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-orm/src/main/java/org/springframework/orm/jpa/JpaTransactionManager.java#L94-L103): "JPA itself does not support nested transactions").

다른 DB 오류도 같은 질문이 걸린다. MySQL의 락 대기 타임아웃(1205)은 문장 하나만, 데드락은 트랜잭션 전체를 되돌린다([InnoDB 오류 처리 문서](https://dev.mysql.com/doc/refman/8.0/en/innodb-error-handling.html) · [트랜잭션 7-2](../transactions/concept.md#7-2-락-대기-타임아웃--1205는-문장만-롤백한다-함정) · [7-3](../transactions/concept.md#7-3-데드락--mysql은-즉시-postgresql은-1초-뒤)).

### 6-3. PostgreSQL에서 Java로 — 삼킨 실패가 다음 단계에서 터진다

앞의 6-2절은 `psql`로 SQL만 봤다. 같은 Java 코드를 PostgreSQL JDBC 드라이버(pgjdbc 42.7.11)로 돌린다. 이 실험을 위해 드라이버를 새로 받았다(`build.gradle`의 `failRuntimeOnly 'org.postgresql:postgresql'`).

PostgreSQL이 떠 있어야 한다. 6-2에서 띄우지 않았다면 레포 루트에서 먼저 `cd docs/notes/failure-signals && docker compose up -d --wait && cd -`.

```bash
# FailLab.java → sc/WhereLab.java · run()
./gradlew -q failLab -Pscenario=where -Pargs='--fl.db=postgres'
```

`where`는 실패를 삼키는 ④ ⑥을 고치기 전 · 고친 뒤 통합 메서드로 부르고, 호출자가 받은 예외가 **어느 mapper를 가리키는지**와 원인 사슬(cause)을 찍는다. MySQL로 돌리면 3절 · [9절 고치기](#9-고치기--통합-메서드에서-실패-신호를-하나로)와 같은 결과라 찍을 예외가 없다.

**실험 준비** — 테이블 · 씨앗 · 주문서는 3절 그대로다(경우마다 비우고 쿠폰 `WELCOME` 하나, ④는 `point_log`에 `(1, 0)`, ⑥은 상품 A · B · A에 `CATCH_EACH`). 두 경우마다 고치기 전(`OrderFacade`) → 고친 뒤(9절의 `FixedOrderFacade`) 순으로 부른다. `원인 사슬:` 아래는 호출자가 받은 예외에서 cause를 끝까지 따라간 것이고, 한 줄에 `예외 이름 [SQLState] — 메시지 첫 줄`이 하나씩이다. `예외가 가리키는 mapper`는 예외 메시지의 `### The error may involve …` 줄에서 뽑은 mapper 이름이다. PostgreSQL로 돌리면 출력 맨 앞에 `# 접속 설정: (기본)`이 찍힌다.

```text
   ④ catch → false  (포인트 중복 키) — 고치기 전
      [PointService] 포인트 저장 실패
      새 행 0 0 0 0 0   호출자: UncategorizedSQLException
      예외가 가리키는 mapper = CouponMapper.markUsed
      원인 사슬:
        UncategorizedSQLException — (MyBatis 여러 줄 메시지)
        PSQLException [25P02] — ERROR: current transaction is aborted,
          commands ignored until end of transaction block
        PSQLException [23505] — ERROR: duplicate key value violates
          unique constraint "point_log_pkey"
   …
   ⑥ 반복문 안 catch  (상품 3번째 중복) — 고친 뒤
      [ItemService] A 저장 실패, 건너뜀
      새 행 0 0 0 0 0
      호출자: OrderSaveException: 배송지 단계 실패:
              UncategorizedSQLException
      감싼 단계 = 배송지
      예외가 가리키는 mapper = DeliveryMapper.insert
      원인 사슬:
        OrderSaveException — 배송지 단계 실패: UncategorizedSQLException
        UncategorizedSQLException — (MyBatis 여러 줄 메시지)
        PSQLException [25P02] — ERROR: current transaction is aborted, …
        PSQLException [23505] — ERROR: duplicate key value violates
          unique constraint "order_item_pkey"
```

(긴 줄을 접었고 가운데 두 경우를 줄였다. 전체는 [runbook ⑨ PostgreSQL에서 Java로](runbook.md#-postgresql에서-java로).)

- **④** 포인트 서비스가 중복 키를 삼키고 `false`를 돌려줬다. 그다음 단계인 쿠폰 UPDATE가 "트랜잭션이 이미 실패했다"(25P02)로 거부됐다. 호출자가 받은 예외는 **`CouponMapper`를 가리킨다.** 쿠폰은 아무 잘못이 없다.
- **⑥ 고친 뒤** 9절에서 만드는 고친 메서드(서비스의 `false`와 예외를 단계 이름을 붙인 예외 하나로 바꾸는 `FixedOrderFacade`, [9절](#9-고치기--통합-메서드에서-실패-신호를-하나로))도 같은 함정에 걸린다. 상품 서비스가 삼키고 `true`를 돌려줬고, 다음 단계(배송지)가 25P02로 실패해서 **"배송지 단계 실패"**로 감쌌다. 단계 이름이 틀렸다.
- 진짜 위치는 **원인 사슬의 맨 아래**에 남아 있다. pgjdbc가 25P02 예외에 처음 실패(23505, `point_log_pkey` · `order_item_pkey`)를 cause로 붙여 준다. 스택 트레이스라면 마지막 `Caused by:`다([기초 08 5절 cause](../basics/08-exceptions.md#5-감쌀-때-cause를-넘긴다)). Spring은 25P02를 분류하지 못해 `UncategorizedSQLException`으로 올린다.

**다음 단계가 없으면 조용히 롤백된다.** 5절 바깥 catch와 6-1절 반복문 실험을 PostgreSQL로 돌린 결과다. 명령은 `-Pscenario=catch` · `-Pscenario=loop`에 `-Pargs='--fl.db=postgres'`를 붙인 것이다([runbook ⑨ PostgreSQL에서 Java로](runbook.md#-postgresql에서-java로)). 테이블과 순서는 5절 · 6-1절 그대로다.

| 실험                                     | MySQL · H2      | PostgreSQL (기본)                             | 호출자 (PostgreSQL) |
| ---------------------------------------- | --------------- | --------------------------------------------- | ------------------- |
| 5절 (a) 안쪽 어노테이션 없음, 바깥 catch | 주문 1 · 상품 2 | **0 · 0**                                     | 정상 반환           |
| 5절 (c) 안쪽이 잡고 `false`              | 주문 1 · 상품 2 | **0 · 0**                                     | 정상 반환           |
| 5절 (d) 안쪽이 체크 예외                 | 주문 1 · 상품 2 | **0 · 0**                                     | 정상 반환           |
| 6-1 반복문 안 catch (A B A C D)          | 4행             | **0행** (C · D도 25P02로 실패, 그것까지 삼킴) | `true`              |
| 6-1 반복문 밖 catch                      | 2행             | **0행**                                       | `false`             |

호출자는 정상 반환인데 아무것도 저장되지 않았다. 서버는 `COMMIT`을 `ROLLBACK`으로 처리했고, 이 버전의 드라이버는 `commit()`에서 예외를 내지 않았다. 5절 (e) `setRollbackOnly()`와 같은 "조용한 롤백"이 설정 없이 일어난다.

**`autosave=always`면 MySQL과 같아진다.** pgjdbc에는 문장마다 저장점을 찍어 실패한 문장만 되돌리는 설정이 있다([pgjdbc 연결 설정 문서 `autosave`](https://jdbc.postgresql.org/documentation/use/), 기본값 `never`).

```bash
# FailLab.java → sc/LoopLab.java · run() (접속 문자열에 ?autosave=always)
./gradlew -q failLab -Pscenario=loop \
  -Pargs='--fl.db=postgres --fl.pg=autosave=always'
```

접속 문자열에 `?autosave=always`를 붙이면 `signals` · `catch` · `loop` · `where` 출력이 MySQL과 글자까지 같았다(첫 줄 제외). 대신 문장마다 저장점을 하나씩 더 보내니 왕복이 늘어난다. 비용은 재지 않았다. 그리고 "잡고 계속"을 DB 설정으로 살려 주는 것이라, 3절의 반쪽 커밋도 그대로 돌아온다. 근본 처방은 통합 메서드에서 실패 신호를 하나로 모으는 [9절 고치기](#9-고치기--통합-메서드에서-실패-신호를-하나로)다.

---

## 7. mapper 반환값을 믿을 수 있나

`CouponService`처럼 mapper가 돌려준 숫자로 성공을 판단하는 코드가 많다. 같은 mapper를 여러 상황에서 불러 숫자를 찍는다. 처음에 쿠폰 `WELCOME`(used=0) 하나가 있다.

여기서 부르는 mapper는 서비스 없이 `coupon` 테이블에 바로 INSERT · UPDATE를 보내는 실험용 `ZeroMapper`다. `CouponService`가 쓰는 `markUsed`와 달리 UPDATE에 `used = 0` 조건이 없다(`UPDATE coupon SET used = ? WHERE code = ?`).

**실험 준비** — 테이블을 비우고 쿠폰 `WELCOME`(used=0) 하나만 둔 뒤, (1)의 여덟 호출을 위에서부터 차례로 같은 테이블에 보낸다. 트랜잭션으로 묶지 않고, 앞 호출이 남긴 것이 그대로 이어진다(`NEW`가 들어간 채로 가고, `WELCOME`은 다섯째 줄에서 used=1이 된다). (2)는 MyBatis를 거치지 않고 JDBC로 같은 UPDATE(`WELCOME`을 used=1로)를 접속 문자열만 바꿔 두 번 보낸다. 출력의 `→` 오른쪽이 돌려받은 값(또는 예외 이름)이다.

MySQL이 떠 있어야 한다. 6-2에서 띄우지 않았다면 레포 루트에서 먼저 `cd docs/notes/failure-signals && docker compose up -d --wait && cd -`. 인자 없이(H2로) 돌리면 아래 (2)만 빠진다.

```bash
# FailLab.java → sc/ZeroLab.java · run()
./gradlew -q failLab -Pscenario=zero -Pargs='--fl.db=mysql'
```

```text
## (1) 같은 mapper, 여러 상황의 반환값 (쿠폰 WELCOME 하나가 있다)
   INSERT 새 코드 NEW                      → 1
   INSERT 이미 있는 코드 WELCOME              → DuplicateKeyException
   INSERT … WHERE NOT EXISTS (WELCOME)  → 0
   UPDATE 없는 코드 NOPE                    → 0
   UPDATE WELCOME used 0 → 1            → 1
   UPDATE WELCOME used 1 → 1 (같은 값)     → 1
   boolean 반환 · 같은 값 UPDATE             → true
   boolean 반환 · 없는 코드                   → false

## (2) MySQL 같은 값 UPDATE — 드라이버 설정 useAffectedRows
   기본값                      → 1
   ?useAffectedRows=true    → 0
```

- **평범한 INSERT는 0을 돌려주지 않는다.** (MySQL의 `INSERT IGNORE` · `ON DUPLICATE KEY UPDATE`([MySQL 8.0 `INSERT` 문서](https://dev.mysql.com/doc/refman/8.0/en/insert.html)), PostgreSQL의 `ON CONFLICT DO NOTHING`([PostgreSQL 16 `INSERT` 문서](https://www.postgresql.org/docs/16/sql-insert.html#SQL-ON-CONFLICT))은 중복을 예외 대신 숫자로 알린다. "지금은 건너뛰어도 되는 것" 표에 적었다.) 성공하면 1, 실패하면 예외다. 그래서 `if (insert(...) == 0) return false;`는 **절대 실행되지 않는 줄**이다. 실패는 그 줄에 오기 전에 예외로 지나간다.
- int를 돌려주는 서비스라면 비교 기준을 업무로 정한다. List를 저장했다면 `n == skus.size()`처럼.
- 0이 나오는 건 **"조건에 맞는 행이 없다"**는 뜻일 때다. 없는 코드의 UPDATE, 이미 있어서 건너뛴 `INSERT … WHERE NOT EXISTS`. 이건 SQL 오류가 아니라 정상 결과다. 실패로 볼지는 업무가 정한다(3절 ⑤의 없는 쿠폰은 실패로 봐야 맞다).
- **같은 값으로 UPDATE하면** 기본 설정에서는 1이다. MySQL Connector/J는 기본으로 "조건에 맞은 행 수"를 돌려주고, [`useAffectedRows`](https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-connection.html)`=true`를 주면 "실제로 바뀐 행 수"(0)를 돌려준다. 같은 SQL의 숫자가 **접속 문자열 하나로** 바뀐다. H2는 기본 설정과 같은 1이었다.
- mapper 반환 타입을 `boolean`으로 두면 MyBatis가 "행 수 > 0"으로 바꿔 준다([`MapperMethod.rowCountResult`](https://github.com/mybatis/mybatis-3/blob/mybatis-3.5.19/src/main/java/org/apache/ibatis/binding/MapperMethod.java#L106-L116)). 숫자의 뜻은 같고 겉모양만 다르다.

### 7-1. BATCH 실행기 — 숫자도, 실패 위치도 달라진다

MyBatis에는 SQL을 모았다가 한 번에 보내는 BATCH 실행기가 있다([MyBatis 설정 문서 `defaultExecutorType`](https://mybatis.org/mybatis-3/configuration.html#settings)). 대량 저장을 빠르게 하려고 쓴다. 같은 상품 A · B · A를 BATCH로 넣는다.

**실험 준비** — 같은 `zero` 실행의 뒷부분이다(명령은 7절 그대로). 상품 테이블(`order_item`)로 돌아간다. (3) · (4)마다 테이블을 비우고, BATCH 실행기로 만든 `ItemMapper`로 `TransactionTemplate` 하나 안에서 주문 번호 1의 상품 A · B · A를 넣는다. (3)은 그대로 끝내 커밋에 맡기고, (4)는 끝에서 `flushStatements()`를 부른다. (3)의 스택은 MyBatis · 트랜잭션 · 실험 패키지 프레임만 위에서 여섯 개 골라 찍는다.

```text
## (3) BATCH 실행기 — 상품 A, B, A 를 한 트랜잭션에서
      insert(A) 반환값 = -2147482646
      insert(B) 반환값 = -2147482646
      insert(A) 반환값 = -2147482646
      서비스 메서드 끝 (아직 예외 없음)
   → DuplicateKeyException: com.example.demo.notes.fail.mapper.ItemMapper
     .insert (batch index #1) failed. …
     예외가 난 곳(위에서부터, 프레임 이름만):
       MyBatisExceptionTranslator.translateExceptionIfPossible
       SqlSessionUtils$SqlSessionSynchronization.beforeCommit
       TransactionSynchronizationUtils.triggerBeforeCommit
       AbstractPlatformTransactionManager.triggerBeforeCommit
       AbstractPlatformTransactionManager.processCommit
       AbstractPlatformTransactionManager.commit
   order_item 에 남은 행 = 0

## (4) 같은 BATCH 인데 메서드 끝에서 flushStatements() 를 부르면
      flushStatements() 부르기 전 (아직 예외 없음)
   → DuplicateKeyException: com.example.demo.notes.fail.mapper.ItemMapper
     .insert (batch index #1) failed. … — 메서드 안, flushStatements() 에서
   order_item 에 남은 행 = 0
```

- 반환값은 행 수가 아니라 **"아직 안 보냈다"는 표시값**([`BatchExecutor.BATCH_UPDATE_RETURN_VALUE`](https://github.com/mybatis/mybatis-3/blob/mybatis-3.5.19/src/main/java/org/apache/ibatis/executor/BatchExecutor.java#L43) = `Integer.MIN_VALUE + 1002`)이다. 이 값은 0이 아니라서 `== 0` 검사를 통과하고, `> 0`이 아니라서 `boolean` 반환이면 `false`가 된다. 성공했는데 `false`다.
- (3) 중복 A가 있는데 **서비스 메서드는 예외 없이 끝났다.** SQL은 커밋 직전에야 DB로 갔고(`beforeCommit`), 예외는 트랜잭션 매니저의 `commit` 안에서 터졌다. 스택에 서비스 메서드가 없다. 실패 위치를 로그로 찾는 [8절](#8-어디서-무엇이--로그로-실패-위치-찾기)의 "어디서"를 찾기가 가장 어려운 경우다.
- (4) 실패는 "커밋 때"가 아니라 **모아 둔 SQL을 보낼 때**(flush) 터진다. 커밋 말고도 `flushStatements()`를 부르거나 같은 세션에서 SELECT를 하면(MyBatis가 [조회 전에 flush한다](https://github.com/mybatis/mybatis-3/blob/mybatis-3.5.19/src/main/java/org/apache/ibatis/executor/BatchExecutor.java#L82-L87)) 그 자리에서 터진다. 메서드 안에서 flush하면 [9절 고치기](#9-고치기--통합-메서드에서-실패-신호를-하나로)처럼 단계 이름을 붙여 감쌀 수 있다.

---

## 8. 어디서 무엇이 — 로그로 실패 위치 찾기

### 8-1. 같은 실패, 네 가지 처리

상품 5건 중 3번째가 중복인 실패 하나를 네 가지로 다룬다. 서비스 안에서 찍는 로그와, 예외가 맨 바깥(통합 메서드를 부른 쪽, 컨트롤러 등)까지 왔을 때 남기는 로그를 본다. 출력에서는 이 맨 바깥 로그를 "경계 로그"라고 부른다.

여기서 "서비스"는 실험 코드 `TraceLab.saveWith`가 맡는다. 상품 A · B · A · C · D를 `ItemMapper.insert`로 한 행씩 넣는 반복문이고, 네 처리는 그 `catch` 안만 다르다. ⓐ ~ ⓓ는 출력에 찍히는 이름이다.

**실험 준비** — 처리마다 테이블을 비우고(쿠폰 `WELCOME` 하나), `TransactionTemplate` 하나 안에서 `saveWith`를 부른다. 이 `TransactionTemplate` 호출이 경계다. 예외가 거기까지 나오면 `[경계 로그]` 아래에 스택을 줄여 찍고, 안 나오면 `(경계까지 예외가 안 왔다. 경계 로그 없음)`을 찍는다. 줄인 스택 끝에는 `(전체 43줄 중 13줄만 보였다)`처럼 원래 길이가 붙는다(아래 출력에서는 그 줄도 뺐다).

MySQL이 떠 있어야 한다. 6-2에서 띄우지 않았다면 레포 루트에서 먼저 `cd docs/notes/failure-signals && docker compose up -d --wait && cd -`. 인자 없이(H2로) 돌려도 되는데, DB 오류 문구만 다르다.

```bash
# FailLab.java → sc/TraceLab.java · run()
./gradlew -q failLab -Pscenario=trace -Pargs='--fl.db=mysql'
```

출력이 길어서 줄였다(ⓑ · ⓒ 전체는 [runbook ⑦ 로그로 실패 위치 찾기](runbook.md#-로그로-실패-위치-찾기)). 실험은 로거 대신 `System.out`으로 흉내 냈고, 스택은 실험 패키지 줄만 남겼다. 실제 Logback의 `log.error("…", e)`는 프레임워크 줄까지 수십 줄을 찍어서, 내 코드 줄(`saveWith:73`)이 그 사이에 묻힌다. 내 패키지 이름으로 찾는다.

```text
   --- ⓐ catch → return false
      (경계까지 예외가 안 왔다. 경계 로그 없음)
   --- ⓑ catch → log.error(e.getMessage())
      [서비스 로그] ### Error updating database.  Cause: java.sql.SQLIntegrity
        ConstraintViolationException: Duplicate entry '1-A' for key
        'order_item.PRIMARY'
        ### The error may exist in com/example/demo/notes/fail/mapper/
            ItemMapper.java (best guess)
        ### The error may involve com.example.demo.notes.fail.mapper.
            ItemMapper.insert-Inline
        ### The error occurred while setting parameters
        ### SQL: INSERT INTO order_item (order_id, sku) VALUES (?, ?)
        …
      (경계까지 예외가 안 왔다. 경계 로그 없음)
   --- ⓒ 그대로 던짐 → 경계에서 log.error("…", e)
      [경계 로그]
      org.springframework.dao.DuplicateKeyException:
      ### Error updating database.  Cause: … Duplicate entry '1-A' …
      ### The error may involve com.example.demo.notes.fail.mapper.
          ItemMapper.insert-Inline
      ### SQL: INSERT INTO order_item (order_id, sku) VALUES (?, ?)
        at com.example.demo.notes.fail.sc.TraceLab.saveWith(TraceLab.java:74)
        …
      Caused by: java.sql.SQLIntegrityConstraintViolationException:
        Duplicate entry '1-A' for key 'order_item.PRIMARY'
   --- ⓓ 단계 · 몇 번째 · 값을 붙여 cause 와 함께 감싸 던짐
      [경계 로그]
      com.example.demo.notes.fail.OrderSaveException: 상품 단계 실패:
        3번째 sku=A
        at com.example.demo.notes.fail.sc.TraceLab.saveWith(TraceLab.java:85)
        …
      Caused by: org.springframework.dao.DuplicateKeyException:
      ### … (ⓒ와 같은 MyBatis 메시지)
      Caused by: java.sql.SQLIntegrityConstraintViolationException: …
```

| 처리              | 무엇이 (어떤 오류) | 어디서 (어느 mapper · 어느 코드 줄)     | 몇 번째 · 어떤 값            | 롤백  |
| ----------------- | ------------------ | --------------------------------------- | ---------------------------- | ----- |
| ⓐ catch → `false` | 없음               | 없음                                    | 없음                         | 안 됨 |
| ⓑ 메시지만 로그   | 있음               | mapper · SQL은 있음, **코드 줄은 없음** | DB 메시지에 키 값(`'1-A'`)만 | 안 됨 |
| ⓒ 그대로 던짐     | 있음               | 있음 (`saveWith` 73번 줄)               | DB 메시지에 키 값만          | 됨    |
| ⓓ 감싸 던짐       | 있음               | 있음                                    | **"3번째 sku=A"**            | 됨    |

예상보다 ⓑ에 정보가 많았다. MyBatis는 예외 메시지에 `### The error may involve <mapper 이름>`과 `### SQL:`을 붙여 준다([`ErrorContext`](https://github.com/mybatis/mybatis-3/blob/mybatis-3.5.19/src/main/java/org/apache/ibatis/executor/ErrorContext.java#L104-L141)). 그래서 메시지만 찍어도 **어느 mapper, 어느 SQL**은 보인다. MySQL은 오류 메시지에 중복된 키 값까지 넣는다.

메시지를 읽을 때 두 가지를 조심한다.

- `insert-Inline`의 `-Inline`은 "따로 지정한 파라미터 맵이 없어서 MyBatis가 만든 것"이라는 이름표다([`MapperBuilderAssistant`](https://github.com/mybatis/mybatis-3/blob/mybatis-3.5.19/src/main/java/org/apache/ibatis/builder/MapperBuilderAssistant.java#L306-L309)). XML mapper에도 똑같이 붙는다. XML mapper면 `may exist in` 줄에 XML 파일 경로가 나온다.
- `The error occurred while setting parameters`는 **실행 중에 난 실패에도** 그대로 찍힌다. MyBatis가 파라미터를 넣을 때 이 문구를 적고, 실행 단계에서 바꾸지 않기 때문이다([`DefaultParameterHandler`](https://github.com/mybatis/mybatis-3/blob/mybatis-3.5.19/src/main/java/org/apache/ibatis/scripting/defaults/DefaultParameterHandler.java#L63)). 파라미터 바인딩을 의심하기 전에 `Cause:` 줄을 본다.
  그런데 ⓑ의 진짜 문제는 정보량이 아니다. **삼켰다**는 것이다. 롤백이 안 되고(3절 ④처럼 반쪽 커밋), 호출자는 성공으로 안다. 그리고 스택이 없어서 **어느 서비스의 어느 줄**에서 불렀는지는 모른다. 같은 mapper를 여러 서비스가 부르면 찾기 어렵다.

ⓓ만 "몇 번째 항목인가"를 남긴다. DB는 키 값만 알지, 그게 요청 목록의 몇 번째였는지는 모른다. 그 맥락은 **반복문을 도는 코드만 안다.** 감싸는 자리가 그래서 반복문 안이다.

> 감쌀 때 메시지에 개인정보(이름 · 연락처 · 주소)를 넣지 않는다. 로그는 오래 남고 여러 사람이 본다. 식별자(주문 번호 · 순번 · 상품 코드) 정도가 적당하다.
>
> 감싸는 메시지보다 먼저 새는 곳이 있다. **DB 오류 메시지에도 키 값이 들어간다**(위의 `Duplicate entry '1-A'`). 유일 키가 이메일 · 휴대폰 번호인 테이블이면 `log.error("…", e)` 한 줄로 개인정보가 남는다. mapper 로거를 DEBUG로 켜면 나오는 `==> Parameters:` 줄도 같다([MyBatis 로깅 문서](https://mybatis.org/mybatis-3/logging.html): SQL은 DEBUG에서 찍힌다). 운영에서 상시로 켜지 않는다.

### 8-2. 트랜잭션 로그 — 로거 이름 함정

롤백이 **언제, 왜** 결정됐는지는 트랜잭션 매니저의 DEBUG 로그에 나온다. 5절 (b)를 로그를 켜고 다시 돌린다.

**실험 준비** — 같은 `trace` 실행의 뒷부분이다(명령은 8-1 그대로). 5절 (b)(바깥 `CatchingFacade.tx`가 `@Transactional` 붙은 `TxItemService.saveAll`의 실패를 catch, 상품 A · B · A)를 테이블을 비우고 두 번 돌린다. (2-1)은 `org.springframework.transaction`만 DEBUG로, (2-2)는 `JdbcTransactionManager` DEBUG와 `transaction.interceptor` TRACE로 켠다. 로그 수준은 실행 중에 Spring Boot의 `LoggingSystem`으로 바꾸고, 끝나면 WARN으로 되돌린다. 로그 줄은 `[log] 로거 이름: 메시지` 모양이다(`FailLab`이 로그 형식을 `      [log] %logger{0}: %msg%n`으로 줄였다). `→` 줄은 바깥 메서드를 부른 쪽이 받은 것이다.

```text
   (2-1) logging.level.org.springframework.transaction=DEBUG 만 켰을 때
      [바깥] 상품 저장 실패를 잡았다: DuplicateKeyException
      → UnexpectedRollbackException: Transaction rolled back because it has …
```

**한 줄도 안 나온다.** 트랜잭션 매니저의 로그 이름은 공통 부모(`AbstractPlatformTransactionManager`)가 아니라 **실제 매니저 클래스 이름**이다([`LogFactory.getLog(getClass())`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-tx/src/main/java/org/springframework/transaction/support/AbstractPlatformTransactionManager.java#L128)). Spring Boot가 MyBatis(JDBC)용으로 만드는 매니저는 `org.springframework.jdbc.support.JdbcTransactionManager`([Boot 3.5.15 자동 설정](https://github.com/spring-projects/spring-boot/blob/v3.5.15/spring-boot-project/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/jdbc/DataSourceTransactionManagerAutoConfiguration.java#L68-L71))라서 `org.springframework.transaction` 아래가 아니다.

그러니 먼저 **매니저 빈의 클래스를 확인한다.** 설정에서 `@Bean DataSourceTransactionManager`를 직접 만드는 프로젝트가 흔한데, 그러면 이름이 `org.springframework.jdbc.datasource.DataSourceTransactionManager`라서 아래 설정도 다시 침묵한다. (`TransactionTemplate`이 롤백할 때는 `org.springframework.transaction.support.TransactionTemplate` 이름으로 [한 줄](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-tx/src/main/java/org/springframework/transaction/support/TransactionTemplate.java#L163-L167)이 나온다. 이 줄은 `@Transactional` 경로에는 없다.)

```text
   (2-2) org.springframework.jdbc.support.JdbcTransactionManager=DEBUG
         + org.springframework.transaction.interceptor=TRACE
      [log] JdbcTransactionManager: Creating new transaction with name
            [com.example.demo.notes.fail.CatchingFacade.tx]:
            PROPAGATION_REQUIRED,
            ISOLATION_DEFAULT
      …
      [log] JdbcTransactionManager: Participating in existing transaction
      [log] TransactionInterceptor: Getting transaction for
            [com.example.demo.notes.fail.svc.TxItemService.saveAll]
      [log] TransactionInterceptor: Completing transaction for
            [com.example.demo.notes.fail.svc.TxItemService.saveAll] after
            exception: org.springframework.dao.DuplicateKeyException: …
      [log] JdbcTransactionManager: Participating transaction failed - marking
            existing transaction as rollback-only
      [log] JdbcTransactionManager: Setting JDBC transaction […] rollback-only
      [바깥] 상품 저장 실패를 잡았다: DuplicateKeyException
      [log] TransactionInterceptor: Completing transaction for
            [com.example.demo.notes.fail.CatchingFacade.tx]
      [log] JdbcTransactionManager: Global transaction is marked as
            rollback-only but transactional code requested commit
      [log] JdbcTransactionManager: Initiating transaction rollback
      [log] JdbcTransactionManager: Rolling back JDBC transaction on
            Connection […]
      …
```

이 로그를 위에서 아래로 읽으면 5절 끝 "예외가 지나간 길" 그림의 (b)가 그대로 나온다.

1. `CatchingFacade.tx`가 새 트랜잭션을 시작했다.
2. `TxItemService.saveAll`이 거기에 **참여**했다.
3. 예외가 `TxItemService.saveAll`의 프록시를 지나며 끝났다(`after exception`). → **"참여 중인 트랜잭션 실패, rollback-only로 표시"**.
4. 바깥은 잡고 정상 종료 → 커밋을 요청했지만 표시가 있어 **롤백**.

`TransactionInterceptor`의 TRACE 줄은 "**어느 메서드에서** 예외가 프록시를 지났나"를 알려 준다. "왜 롤백됐지?"를 찾을 때 가장 먼저 볼 줄이다. 로그양이 많으니 운영에서 늘 켜 두지는 않고, 재현할 때 잠깐 켠다.

```properties
# 설명용 예시 (레포에 없음) — 실제 코드는 sc/TraceLab.java · run()
logging.level.org.springframework.jdbc.support.JdbcTransactionManager=DEBUG
logging.level.org.springframework.transaction.interceptor=TRACE
# 매니저를 직접 만들었다면 그 클래스 이름으로. 예:
# logging.level.org.springframework.jdbc.datasource
#   .DataSourceTransactionManager=DEBUG   (실제로는 한 줄로 쓴다)
```

`org.springframework.jdbc` 전체를 켜면 `JdbcTemplate`의 SQL 로그까지 나와서 시끄럽다.

JPA를 쓰면 매니저가 `JpaTransactionManager`(`org.springframework.orm.jpa`)라서 이름이 또 다르다.

---

## 9. 고치기 — 통합 메서드에서 실패 신호를 하나로

**바꾸기 전에 확인할 것.** 서비스의 `catch → false`는 실수로 생긴 경우도 많지만, "포인트 적립이 실패해도 주문은 받는다"처럼 **일부러 넣은 선택 단계**일 수도 있다. 장애를 겪은 뒤 누군가 넣은 코드일 수 있다. 그걸 예외로 바꾸면 예전엔 성공하던 주문이 실패한다. 매출에 바로 걸리는 변경이다. `false`와 `catch`마다 의도를 확인한다(커밋 기록 · 기획). 선택 단계라면 맞는 처리는 예외가 아니라 "원인을 남기고 넘어가기 + 나중에 보정"이다([두 번 쓰기](../dual-write/concept.md)).

아래는 **"전부 아니면 전무"가 요구일 때**의 고치기다. 서비스는 남이 만든 것이라 당장 다 고치기 어렵다. 대신 **통합 메서드가 받은 신호를 하나로 번역한다.** 메서드 안에서 난 실패는 언체크 예외 `OrderSaveException` 하나로 나가고, 단계 이름과 원인(cause)을 담는다(`FixedOrderFacade`).

```java
// FixedOrderFacade.java · placeOrder() · step() · require() · 일부
@Transactional
public void placeOrder(Order o) {
    step("주문", () -> orders.save(o.id()));
    require("상품", () -> items.saveAll(o.id(), o.skus(), o.itemStyle()));
    step("배송지", () -> delivery.save(o.id(), o.addr()));
    require("포인트", () -> points.save(o.id(), o.point()));
    require("쿠폰", () -> coupons.use(o.coupon()));
}

interface Step  { void run() throws Exception; }     // 반환값 없는 단계
interface Check { Boolean run() throws Exception; }  // Boolean 을 돌려주는 단계

/** 예외(체크 · 언체크 모두)를 단계 이름을 붙여 감싼다. cause 는 그대로 */
private static void step(String name, Step s) {
    try {
        s.run();
    } catch (Exception e) {
        throw new OrderSaveException(name, e.getClass().getSimpleName(), e);
    }
}

/** 서비스를 try 안에서 부르고, 예외는 감싸고 false 는 예외로 바꾼다 */
private static void require(String name, Check c) {
    Boolean ok;
    try {
        ok = c.run();
    } catch (Exception e) {
        throw new OrderSaveException(name, e.getClass().getSimpleName(), e);
    }
    if (!Boolean.TRUE.equals(ok)) {   // null 도 실패로 본다
        throw new OrderSaveException(name, "서비스가 false 를 돌려줬다", null);
    }
}

// OrderSaveException.java · 일부
public class OrderSaveException extends RuntimeException {   // 언체크
    public OrderSaveException(String step, String message, Throwable cause) {
        super(step + " 단계 실패: " + message, cause);
    }
}
```

**예측해 보자.** 두 가지.

1. `Step`을 `Runnable`로 바꾸면 어느 줄이 컴파일되지 않을까?
2. `require`가 람다 대신 값(`Boolean ok`)을 받게 하면, 상품 서비스가 실패를 **안 잡는**(`NO_CATCH`) 경우 호출자는 무엇을 받을까?

<details>
<summary>답</summary>

1. `step("배송지", () -> delivery.save(...))`. `delivery.save`가 `throws Exception`인데 `Runnable.run()`은 체크 예외를 던질 수 없다. [기초 08 3절 체크 · 언체크](../basics/08-exceptions.md#3-체크-예외와-언체크-예외--컴파일러가-강제하느냐)의 A와 같은 오류다. 그래서 `throws Exception`을 단 인터페이스를 따로 만들었다.
2. `DuplicateKeyException`이 **단계 이름 없이** 그대로 나간다. 롤백은 되지만 "어느 단계"가 사라진다. `require("상품", items.saveAll(...))`에서 인자 `items.saveAll(...)`은 `require`를 부르기 **전에**, 어떤 `try`에도 싸이지 않은 채 계산되기 때문이다. 아래 출력의 ⑧ (V1)이다. 이 노트의 첫 초안이 이 모양이었고, 검토에서 잡혔다.

</details>

같은 일곱 실패를 고친 메서드로 돌린다.

**실험 준비** — 3절과 같다. 경우마다 테이블을 비우고 같은 씨앗 · 주문서로, 이번엔 `FixedOrderFacade.placeOrder`를 부른다. 끝에 ⑧(상품 서비스가 `NO_CATCH`, 상품 A · B · A)을 `require`의 두 버전으로 한 번씩 더 돌린다. V1은 값을 받는 `placeOrderV1`, V2는 람다를 받는 `placeOrder`다. 출력은 3절과 같은 모양인데, `rollback-only` 열이 없고 `호출자:`가 따로 한 줄이다.

```bash
# FailLab.java → sc/SignalsLab.java · fix()
./gradlew -q failLab -Pscenario=fix
```

```text
## 고친 통합 메서드 — 같은 실패들
   새 행 = orders · order_item · delivery · point_log · 쓴 쿠폰
   대조군 (실패 없음)  (-)
      새 행 1 3 1 1 1
      호출자: 정상 반환
   ① 그대로 던짐  (주문 중복 키)
      새 행 0 0 0 0 0
      호출자: OrderSaveException: 주문 단계 실패: DuplicateKeyException
   ② throws Exception  (배송지 중복 키)
      새 행 0 0 0 0 0
      호출자: OrderSaveException: 배송지 단계 실패: DuplicateKeyException
   ③ throws Exception  (배송지 빈 값(체크 예외))
      새 행 0 0 0 0 0
      호출자: OrderSaveException: 배송지 단계 실패: Exception
   ④ catch → false  (포인트 중복 키)
      [PointService] 포인트 저장 실패
      새 행 0 0 0 0 0
      호출자: OrderSaveException: 포인트 단계 실패: 서비스가 false 를 돌려줬다
   ⑤ 반환값 == 0  (없는 쿠폰)
      [CouponService] 쓸 수 있는 쿠폰이 아니다: NOPE
      새 행 0 0 0 0 0
      호출자: OrderSaveException: 쿠폰 단계 실패: 서비스가 false 를 돌려줬다
   ⑥ 반복문 안 catch  (상품 3번째 중복)
      [ItemService] A 저장 실패, 건너뜀
      새 행 1 2 1 1 1
      호출자: 정상 반환
   ⑦ 반복문 밖 catch  (상품 3번째 중복)
      [ItemService] 상품 저장 실패
      새 행 0 0 0 0 0
      호출자: OrderSaveException: 상품 단계 실패: 서비스가 false 를 돌려줬다

## 상품 서비스가 실패를 안 잡을 때 — require 의 두 버전
   (V1) require("상품", items.saveAll(…))  — 값을 받는다
   ⑧ 상품 안 잡음  (상품 3번째 중복)
      새 행 0 0 0 0 0
      호출자: DuplicateKeyException
   (V2) require("상품", () -> items.saveAll(…))  — 람다를 받는다
   ⑧ 상품 안 잡음  (상품 3번째 중복)
      새 행 0 0 0 0 0
      호출자: OrderSaveException: 상품 단계 실패: DuplicateKeyException
```

**"전부 아니면 전무"로는 일곱 중 여섯이 롤백으로 바뀌었다.** 호출자는 "어느 단계"인지 메시지로 안다. ③의 체크 예외도 `step`이 언체크로 감싸서 롤백됐다(`rollbackFor` 없이).

번역이 돌려주지 못하는 것도 있다.

- **④는 "어디서"만 알고 "왜"는 모른다.** `false`를 번역한 예외에는 cause가 없다(`null`). 원래 예외(중복 키인지 타임아웃인지)는 서비스가 삼켰다. 남의 서비스에 할 수 있는 **가장 작은 수정**은 삼키는 `catch`의 로그를 원인째 남기는 것이다. 그리고 로그와 예외 메시지에 주문 번호를 넣어야 수천 줄 속에서 이 주문을 찾을 수 있다.

  ```java
  // 설명용 예시 (레포에 없음) — 실제 코드는 svc/PointService.java · save()
  } catch (Exception e) {
      log.warn("포인트 저장 실패 orderId={}", orderId, e);   // e 를 통째로
      return false;
  }
  ```

  [기초 08 6절 삼키기](../basics/08-exceptions.md#6-삼키면-엉뚱한-곳에서-터진다)의 규칙과 같다.

- **⑥은 그대로다.** `ItemService`가 반복문 안에서 실패를 삼키고 `true`를 돌려줬다. 통합 메서드가 받은 신호는 "성공" 하나뿐이라 번역할 것이 없다. **삼킨 실패는 바깥에서 고칠 수 없다.** PostgreSQL에서는 더 나쁘다. 다음 단계가 25P02로 실패해서 단계 이름이 **틀리게** 붙는다([6-3절 PostgreSQL에서 Java로](#6-3-postgresql에서-java로--삼킨-실패가-다음-단계에서-터진다)).
- **커밋 중의 실패는 감싸지 못한다.** BATCH flush([7-1절](#7-1-batch-실행기--숫자도-실패-위치도-달라진다))처럼 메서드가 끝난 뒤 커밋할 때 나는 실패는 `step`을 지나지 않는다.

⑥은 서비스 자체를 고쳐야 한다. 둘 중 하나다.

- 한 건이라도 실패하면 전체를 무효로 할 거라면: `catch`를 지우거나, 잡아서 몇 번째인지 붙여 다시 던진다(8-1절의 ⓓ 감싸 던짐).
- 정말로 "되는 것만 저장"이 요구라면: 그걸 **반환값으로 드러낸다**(`List<String> failedSkus` 같은 결과 객체). 그리고 통합 메서드가 그 결과를 보고 결정한다. PostgreSQL이면 저장점(6-2절)도 필요하다.

③처럼 **입력만 보고 알 수 있는 실패**(배송지 빈 값)는 번역보다 먼저, 첫 INSERT 전에 검사한다(통합 메서드 맨 앞이나 컨트롤러의 입력 검증). 그러면 반쪽 쓰기가 아예 생기지 않고, 사용자에게 "입력이 잘못됐다"(400)고 따로 알릴 수 있다.

> 이 고치기는 모든 실패를 `OrderSaveException` 하나로 감싼다. 실제 API에는 보통 `@ControllerAdvice`가 예외 **타입**으로 응답을 가른다(쿠폰 이미 사용 → 409, DB 오류 → 500). 전부 하나로 감싸면 업무 실패와 시스템 실패가 같은 응답이 된다. 경계 핸들러가 cause를 보게 하거나, 업무 예외는 감싸지 않는다. 자세한 설계는 "지금은 건너뛰어도 되는 것"에 적었다.

### 9-1. 예외로 갈까, 결과 객체로 갈까

|                | 예외                          | 결과 객체 (`Result`, 실패 목록)                                       |
| -------------- | ----------------------------- | --------------------------------------------------------------------- |
| 롤백           | 언체크면 저절로               | 직접 던진다. `setRollbackOnly()`만 하면 호출자는 성공으로 안다(5절 e) |
| 무시하기       | 어렵다 (잡지 않으면 올라간다) | 쉽다 (안 보면 끝)                                                     |
| 부분 성공 표현 | 못 한다                       | 할 수 있다                                                            |
| 위치 · 원인    | 스택 + cause                  | 직접 담아야 한다                                                      |

통합 저장처럼 **전부 아니면 전무**가 맞는 곳은 예외가 기본이다. 부분 성공이 업무 요구일 때만 결과 객체를 쓰고, 그때도 통합 메서드가 그 결과를 **반드시** 본다.

---

## 10. 할 수 있다 · PR에서 물어볼 것

**할 수 있다** — 이 노트를 끝내면 손으로 할 수 있는 것. 명령은 runbook에 있다.

- [ ] `./gradlew -q failLab -Pscenario=signals`를 돌리고, "새 행" 다섯 숫자로 일곱 경우를 "전부 롤백"과 "반쪽 커밋"으로 가른다(3절 · runbook ① signals).
- [ ] `-Pscenario=catch`의 (a) · (b) 출력을 나란히 놓고, 결과를 가른 것이 안쪽 서비스의 `@Transactional` 하나라는 걸 `rollback-only` 줄로 짚는다(5절 · runbook ③ catch).
- [ ] Docker로 두 DB를 띄워 `./sql/after-error.sh`를 돌리고, PostgreSQL 쪽에서 `COMMIT;` 아래 태그가 `ROLLBACK`인 줄을 찾는다(6-2 · runbook ④ MySQL vs PostgreSQL).
- [ ] `-Pscenario=trace -Pargs='--fl.db=mysql'` 출력의 ⓒ · ⓓ에서 마지막 `Caused by:`와 실험 패키지의 첫 `at` 줄을 찾고, "몇 번째 항목"이 ⓓ에만 남은 걸 보인다(8-1 · runbook ⑦ 로그로 실패 위치 찾기).
- [ ] `-Pscenario=fix` 출력에서 ⑧의 V1 · V2 호출자 줄을 비교하고, V1에 단계 이름이 없는 이유를 "인자는 메서드를 부르기 전에 계산된다"로 설명한다(9절 · runbook ⑧ fix).

**PR에서 물어볼 것** — 통합 저장 메서드를 리뷰할 때, 그 메서드가 부르는 서비스마다 네 가지를 순서대로 묻는다.

| 질문                                                 | 위험한 답                                               | 어느 경우                                                                 |
| ---------------------------------------------------- | ------------------------------------------------------- | ------------------------------------------------------------------------- |
| 1. 실패하면 무엇이 바깥으로 나오나?                  | `false` · `null` · 0                                    | ④ ⑤ — 통합 메서드에서 번역할 수 있다(9절)                                 |
|                                                      | `void`인데 `catch` 뒤 그냥 `return`, 또는 삼키고 `true` | ⑥ — **바깥에서 못 고친다.** 서비스를 고친다(9절)                          |
|                                                      | `new Exception(…)` 같은 체크 예외                       | ③ — 기본 설정이면 커밋                                                    |
| 2. 이 서비스에 `@Transactional`이 있고, 바깥이 잡나? | 있고 잡음                                               | 5절 (b) — 전부 롤백 + `UnexpectedRollbackException`. 체크 예외면 (d) 커밋 |
| 3. 통합 메서드는 그걸 어떻게 받나?                   | 반환값을 안 봄, `catch`하고 계속                        | ④ ⑤ ⑦, 5절 (a)                                                            |
| 4. List 반복문 안에 `try-catch`가 있나?              | 있음 (몇 건 빠진 채 `true`)                             | ⑥                                                                         |

그 밖에 물어볼 것.

- [ ] 바꾸려는 `false` · `catch`가 일부러 넣은 선택 단계인지 먼저 확인한다(9절)
- [ ] 삼키는 `catch`는 `e`를 통째로 남긴다. 메시지만 찍지 않는다(9절 · 8-1)
- [ ] 서비스에 `@Transactional`을 달거나 뗄 때, 그 서비스를 `catch`하는 바깥 코드가 있는지 본다(5절)
- [ ] 바깥에서 `setRollbackOnly()`만 하고 정상 반환하지 않는다. 호출자는 성공으로 안다(5절 e)
- [ ] 같은 클래스 안의 `this.` 호출, 다른 스레드로 넘기는 코드가 없는지 본다([트랜잭션 8-2](../transactions/concept.md#8-2-자기-호출--프록시를-안-거치면-transactional은-없는-것) · 4절)
- [ ] `if (insert(...) == 0)`을 실패 처리로 믿지 않는다. 평범한 insert의 실패는 예외다(7절)
- [ ] MySQL에서 행 수로 "바뀌었나"를 판단하면 `useAffectedRows` 설정을 확인한다(7절)
- [ ] PostgreSQL이면 SQL 오류를 잡고 계속하는 코드를 모두 찾는다. 다음 단계가 엉뚱하게 실패하거나 조용히 롤백된다(6-3)
- [ ] 예외를 감쌀 때 cause와 "몇 번째 · 무엇"을 붙인다. 개인정보는 넣지 않는다(8-1)
- [ ] 로그는 한 번만 남긴다. 던지면 경계에서, 삼키면 그 자리에서 `e`를 통째로. 층마다 찍고 다시 던지면 같은 스택이 여러 번 남는다
- [ ] 롤백 원인을 찾을 때는 매니저 빈 클래스 이름으로 DEBUG + `transaction.interceptor` TRACE를 잠깐 켠다(8-2)

**연습.** 아래 세 서비스를 표로 판정해 본다. 통합 메서드(`@Transactional`)는 반환값을 안 보고, 셋을 차례로 부른다.

```java
// 설명용 예시 (레포에 없음)
void saveMemo(long id, String memo) {            // (가)
    try { memoMapper.insert(id, memo); }
    catch (Exception e) { log.warn("메모 실패", e); return; }
}

@Transactional
void saveTags(long id, List<String> tags) {      // (나) 바깥이 catch 한다
    for (String t : tags) tagMapper.insert(id, t);
}

int saveLogs(long id, List<String> lines) {      // (다)
    int n = 0;
    for (String l : lines) n += logMapper.insert(id, l);
    return n;
}
```

<details>
<summary>답</summary>

- (가) `void` + 삼킴 → ⑥과 같다. 메모가 실패해도 나머지는 커밋된다. 통합 메서드에서는 알 길이 없다. 서비스를 고친다(다시 던지거나 결과를 돌려준다). 로그에 `e`를 남긴 건 잘했다.
- (나) 안쪽 `@Transactional` + 언체크 예외 + 바깥 catch → 5절 (b). 바깥이 잡아도 전부 롤백되고 호출자는 `UnexpectedRollbackException`을 받는다.
- (다) insert 실패는 예외라 `n`이 줄어드는 일은 없다. 예외가 그대로 나가 롤백된다(①과 같다). 반환값을 본다면 `n == lines.size()`로 비교하지만, 평범한 insert에서는 늘 같다.

</details>

---

## 11. 핵심 정리 (복습용)

<details>
<summary>1절 답 맞춰 보기 — 질문마다 확인한 것</summary>

| 질문 (절)                                  | 확인한 것                                                                           |
| ------------------------------------------ | ----------------------------------------------------------------------------------- |
| 서비스 하나가 실패하면 전부 롤백되나? (3)  | 일곱 중 **둘만**. 다섯은 실패한 몫만 빠진 채 커밋(③은 실패 앞까지만)                |
| `throws Exception`이면 커밋되나? (3-2)     | 선언은 상관없다. 던진 게 `DuplicateKeyException`이면 롤백, `new Exception`이면 커밋 |
| `false` · 0행이면? (3-3)                   | 트랜잭션에게는 성공이다. 바깥이 안 보면 커밋                                        |
| `rollbackFor = Exception.class`면? (3-4)   | 체크 예외만 고쳐진다. `false`는 그대로 커밋                                         |
| `@Transactional` 없는 서비스는 밖인가? (4) | 아니다. 바깥 트랜잭션에 참여한다                                                    |
| 바깥이 `catch`하고 계속하면? (5)           | 안쪽에 `@Transactional`이 **없으면** 커밋(반쪽)                                     |
|                                            | **있으면** `UnexpectedRollbackException`(전부 롤백)                                 |
|                                            | 있어도 안쪽이 **체크 예외**를 던지면 커밋                                           |
| mapper 예외가 rollback-only를 찍나? (5)    | 안 찍는다. 롤백 규칙에 맞는 예외가 경계를 빠져나갈 때 찍힌다                        |
| 바깥이 `setRollbackOnly()`하고 끝나면? (5) | 호출자는 **정상 반환**, DB에는 아무것도 없다                                        |
| List 5건 중 3번째가 실패하면? (6-1)        | 반복문 **안**에서 잡으면 4행, **밖**에서 잡으면 2행, 안 잡으면 0행                  |
| 실패 뒤에 계속 넣어도 되나? (6-2)          | MySQL · H2는 된다. PostgreSQL은 기본 설정에서 `COMMIT`이 `ROLLBACK`이 된다          |
| PostgreSQL에서 SQL 오류를 삼키면? (6-3)    | 다음 단계가 실패해 엉뚱한 mapper를 가리킨다. 다음 단계가 없으면 조용히 롤백         |
| insert 반환값 `== 0`으로 실패를 잡나? (7)  | 못 잡는다. 실패는 예외로 온다. 0은 "조건에 맞는 행 없음"                            |
| 같은 값으로 UPDATE하면? (7)                | MySQL 기본 설정은 1, `useAffectedRows=true`면 0                                     |
| BATCH 실행기에서는? (7-1)                  | 반환값 `-2147482646`. 실패는 다음 flush(커밋 등) 때 터진다                          |
| 실패 위치가 로그에 남나? (8-1)             | 삼키면 없다. mapper · SQL은 MyBatis가 붙인다. 몇 번째인지는 감쌀 때 직접            |
| 트랜잭션 DEBUG 로그는? (8-2)               | `org.springframework.transaction=DEBUG`로는 안 나온다. 로거는 매니저 클래스 이름    |
| 통합 메서드만 고쳐서 될까? (9)             | 일곱 중 여섯이 롤백으로. 서비스가 삼키고 `true`를 돌려주면 바깥에서 못 고친다       |

</details>

1. **코드가 롤백을 일으키는 길은 둘뿐이다.** 경계까지 나온 롤백 규칙에 맞는 예외(기본은 언체크), rollback-only 표시. `false` · 0 · `null` · 기본 설정의 체크 예외 · 로그는 전부 "성공"이다. 그 밖에 커밋 자체가 실패하는 경우(7-1 BATCH)와 DB가 트랜잭션을 깨는 경우(6-2 PostgreSQL)가 있다.
2. **`catch`는 SQL을 되돌리지 않는다.** 실패 앞까지 실행된 저장은 롤백만이 되돌린다.
3. **`@Transactional`이 없어도 참여한다.** 트랜잭션은 스레드에 붙는다. 안쪽에 `@Transactional`이 있느냐는 "바깥이 잡았을 때" 결과를 뒤집는다.
4. **DB가 실패 뒤의 동작을 정한다.** MySQL · H2는 실패한 문장만 취소한다. PostgreSQL은 기본 설정에서 트랜잭션 전체를 망가뜨린다. 삼킨 실패는 다음 단계에서 엉뚱한 mapper로 터지거나, 커밋이 조용히 롤백된다.
5. **mapper 반환값은 실패 신호가 아니다.** 실패는 예외로 오고, 0은 "조건에 맞는 행 없음"이며, 숫자는 드라이버 설정 · 실행기에 따라 바뀐다.
6. **위치는 감싸는 사람이 남긴다.** MyBatis가 mapper와 SQL을 붙여 주지만, "몇 번째 무엇"은 반복문을 도는 코드만 안다.
7. **삼킨 실패는 바깥에서 못 고친다.** 통합 메서드에서 신호를 번역하면 여섯이 롤백으로 바뀌지만, 하나는 서비스를 고쳐야 한다. 그리고 `false`가 일부러 넣은 선택 단계라면 번역은 업무 동작을 바꾼다.

## 더 보기

- [트랜잭션 8 ~ 10절](../transactions/concept.md#8-spring-transactional은-어떻게-동작하나--프록시) — 프록시 · 롤백 규칙 · 전파 (JPA판)
- [기초 08. 자바 예외](../basics/08-exceptions.md)
- [review.md](review.md) — 검토자 넷의 지적과 바뀐 결론
- [두 번 쓰기](../dual-write/concept.md) — 커밋은 됐는데 그 뒤 일이 실패하는 경우
- [외부 호출 · 장애 전파](../resilience/concept.md) — 실패가 서비스 경계를 넘어 퍼질 때
- [MyBatis-Spring 문서](https://mybatis.org/spring/sqlsession.html) — `SqlSessionTemplate`, 예외 번역

**이전 / 다음** (줄기 순서)

- 이전(부모로 돌아가기): [트랜잭션 · 동시성 8 ~ 10절](../transactions/concept.md#8-spring-transactional은-어떻게-동작하나--프록시) — 프록시 · 롤백 규칙 · 전파. 이 노트가 갈라져 나온 곳
- 다음: └ 실무 [커밋은 무엇을 기다리나](../commit/concept.md) — 같은 부모 아래 두 번째 실무 노트. 커밋 한 번의 비용이 반복문 · 큰 트랜잭션에서 보이는 모습
- 추천 경로로 이어 가면: [JPA 성능](../jpa/concept.md) — 트랜잭션 다음 기본 노트

## 지금은 건너뛰어도 되는 것

| 지금은 건너뛰어도 되는 것                                                                                                                                                     | 언제 볼까                                                                                                                                                                                                                                                                                         |
| ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `Propagation.NESTED`로 한 건씩 저장점                                                                                                                                         | PostgreSQL에서 "되는 것만 저장"이 꼭 필요할 때 → [트랜잭션 10-3](../transactions/concept.md#10-3-nested--jpa에서는-안-된다)                                                                                                                                                                       |
| `INSERT IGNORE` · `ON DUPLICATE KEY UPDATE` · `ON CONFLICT`                                                                                                                   | 중복을 예외 대신 숫자로 받고 싶을 때. 잰 값은 [review 1절 확인 실험](review.md#1-확인-실험--결론이-바뀐-것과-그대로인-것)                                                                                                                                                                         |
| pgjdbc `autosave=conservative` · 저장점 비용                                                                                                                                  | `autosave`를 운영에 켤지 정할 때(6-3은 `always`만 쟀다)                                                                                                                                                                                                                                           |
| 요청 ID(MDC)로 서비스 로그와 경계 로그 묶기                                                                                                                                   | 삼킨 로그 한 줄이 어느 요청의 것인지 찾아야 할 때                                                                                                                                                                                                                                                 |
| `@Async` · `@Scheduled` · 배치의 예외                                                                                                                                         | 경계 핸들러가 없는 곳에서 예외가 사라질 때                                                                                                                                                                                                                                                        |
| `REQUIRES_NEW` + 외래 키 락 대기                                                                                                                                              | 안쪽 새 트랜잭션이 바깥이 쥔 행을 기다리며 멈출 때 → [트랜잭션 10-2](../transactions/concept.md#10-2-requires_new--새-트랜잭션-그리고-새-커넥션)                                                                                                                                                  |
| 같은 트랜잭션에서 SIMPLE · BATCH 실행기 섞기                                                                                                                                  | "Cannot change the ExecutorType" 예외를 만날 때([`SqlSessionUtils`](https://github.com/mybatis/spring/blob/mybatis-spring-3.0.5/src/main/java/org/mybatis/spring/SqlSessionUtils.java#L161-L166))                                                                                                 |
| `<foreach>` 여러 행 INSERT                                                                                                                                                    | 반복문 대신 한 문장으로 넣을 때. 한 행이 실패하면 문장 전체가 실패한다([MySQL 8.0 `INSERT` 문서](https://dev.mysql.com/doc/refman/8.0/en/insert.html))                                                                                                                                            |
| `BatchExecutorException`의 성공 결과                                                                                                                                          | BATCH에서 어디까지 성공했는지 알아야 할 때([`getSuccessfulBatchResults()`](https://github.com/mybatis/mybatis-3/blob/mybatis-3.5.19/src/main/java/org/apache/ibatis/executor/BatchExecutorException.java#L59))                                                                                    |
| `TransactionSynchronization` · `TransactionExecutionListener`                                                                                                                 | 롤백됐다는 **사실**을 코드로 받아야 할 때(알림 · 지표). 원인 예외는 못 받는다([`afterRollback`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-tx/src/main/java/org/springframework/transaction/TransactionExecutionListener.java#L80-L85)이 받는 건 롤백 자체의 실패다) |
| 전역 [`rollbackOn = ALL_EXCEPTIONS`](https://docs.spring.io/spring-framework/docs/6.2.19/javadoc-api/org/springframework/transaction/annotation/RollbackOn.html) (Spring 6.2) | `rollbackFor`를 매번 달기 싫을 때 → [기초 08 8절 지금은 건너뛰어도 되는 것](../basics/08-exceptions.md#지금은-건너뛰어도-되는-것)                                                                                                                                                                 |
| `@ControllerAdvice` · 업무 / 시스템 예외 나누기                                                                                                                               | API 오류 응답 형식을 정할 때(9절 끝) → [예외가 HTTP 응답이 될 때](../error-response/concept.md) 4절 `@RestControllerAdvice`. 기초 08의 "내 예외 계층 설계"와 함께                                                                                                                                 |
| 커밋 예외가 원래 예외를 덮는 경우                                                                                                                                             | 로그에 "Application exception overridden by commit exception"이 보일 때([`TransactionAspectSupport`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-tx/src/main/java/org/springframework/transaction/interceptor/TransactionAspectSupport.java#L728-L742))               |
