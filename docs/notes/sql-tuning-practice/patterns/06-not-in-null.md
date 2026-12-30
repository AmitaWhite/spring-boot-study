# 패턴 06. NOT IN (서브쿼리) → NOT EXISTS

> [README](../README.md) · **06 NOT IN** · [07 DISTINCT](07-distinct-to-exists.md) · [08 스칼라 서브쿼리](08-scalar-subquery.md) · [09 그룹별 1건](09-latest-per-group.md) · [10 페이징](10-offset-to-keyset.md)

패턴 6 ~ 10은 서브쿼리 · 그룹별 1건 · 페이징을 다룹니다. 이 구간에는 **고쳐도 빨라지지 않는 경우**가 섞여 있어요. 그래도 결과가 맞는지, 뜻이 잘 드러나는지 때문에 고칠 이유가 있는 경우를 함께 봅니다. 이번 패턴은 속도보다 **결과가 틀리는 것**이 먼저예요.

## 요구

> 자동차(`AUTOMOBILE`) 업종 고객 중 주문을 한 번도 하지 않은 고객을 고객 번호 순으로 보여 주세요. 고객 번호와 이름이 필요합니다.

쓸 수 있는 것: `orders(o_custkey, o_orderdate)`에 `idx_orders_cust_date`가 있습니다. `c_mktsegment`에는 인덱스가 없어요.

## 1. 먼저 써 보기

`/tmp/my06.sql`에 직접 써 보세요. [04 테이블 특성 2절](../tutorial/04-profile.md#2-null--비어-있을-수-있는-열)에서 본 `orders`의 NULL을 떠올려 보면 좋아요.

## 2. 흔히 먼저 쓰는 쿼리

<details><summary>펼치기</summary>

"주문 목록에 없는 고객"을 그대로 옮깁니다.

```sql
SELECT c_custkey, c_name
  FROM customer
 WHERE c_mktsegment = 'AUTOMOBILE'
   AND c_custkey NOT IN (SELECT o_custkey FROM orders)
 ORDER BY c_custkey;
```

이 쿼리는 [`lab/before/06.sql`](../lab/before/06.sql)에 있어요.

</details>

## 3. 예측해 보기

[03 엔티티 3절](../tutorial/03-entities.md#3-관계의-종류--11인가-1n인가-nm인가)에서 주문 없는 고객이 25,002명이었습니다. 업종은 다섯 가지가 고르게 나뉘어요.

1. 결과는 몇 행일까요?
2. 고친 쿼리는 더 빠를까요?

## 4. 돌려 보고 문제 찾기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 06 \
  docs/notes/sql-tuning-practice/lab/before/06.sql
```

<details><summary>결과 펼치기</summary>

```text
패턴 06 — 결과: 다름 — 결과가 틀렸습니다
  내 쿼리 : 0행 · 216.77 ms · 읽은 행 75000
  답안    : 4975행 · 71.04 ms · 읽은 행 84906
```

**0행입니다.** 주문 없는 자동차 업종 고객은 4,975명인데 한 명도 나오지 않았어요. 오류도 나지 않습니다.

읽은 행은 고친 쪽보다 적게 나왔지만 시간은 세 배예요. 고치기 전 쿼리는 `orders` 75만 행을 인덱스로 훑어 서브쿼리 결과를 먼저 만드는데(`EXPLAIN`의 `SUBQUERY` 줄, `type: index`, `rows: 744112`), 그렇게 만드는 동안 읽은 행은 `ROWS_EXAMINED`에 들어가지 않습니다([02 세팅 6절](../tutorial/02-setup.md#6-checksh-쓰는-법)).

</details>

<details><summary>힌트 1</summary>

`x NOT IN (1, 2, NULL)`은 `x <> 1 AND x <> 2 AND x <> NULL`과 같습니다. `x <> NULL`은 참일까요, 거짓일까요? 참도 거짓도 아닌 NULL이면 `AND` 전체는 어떻게 될까요?

</details>

<details><summary>힌트 2</summary>

`SELECT o_custkey FROM orders`에는 비회원 주문의 NULL이 22,172개 섞여 있습니다. "이 고객의 주문이 **있는가**"를 묻는 다른 방법은 무엇일까요?

</details>

## 5. 고쳐 보기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 06 /tmp/my06.sql
```

"같음"이고 4,975행이면 성공이에요.

## 6. 답안

<details><summary>답안 펼치기</summary>

```sql
SELECT c.c_custkey, c.c_name
  FROM customer c
 WHERE c.c_mktsegment = 'AUTOMOBILE'
   AND NOT EXISTS (SELECT 1 FROM orders o WHERE o.o_custkey = c.c_custkey)
 ORDER BY c.c_custkey;
```

| 쓰는 법                                         | 결과           | 시간      | 계획                                                                    |
| ----------------------------------------------- | -------------- | --------- | ----------------------------------------------------------------------- |
| `NOT IN (SELECT o_custkey …)`                   | **0행 (틀림)** | 216.77 ms | `orders` 전체로 서브쿼리 결과를 만든 뒤 고객마다 확인                   |
| `NOT EXISTS (…)`                                | 4,975행        | 71.04 ms  | 고객마다 `idx_orders_cust_date`로 첫 주문이 있는지만 확인(`Not exists`) |
| `LEFT JOIN orders … WHERE o.o_orderkey IS NULL` | 4,975행        | 70.12 ms  | `NOT EXISTS`와 같음                                                     |
| `NOT IN (… WHERE o_custkey IS NOT NULL)`        | 4,975행        | 229.35 ms | 맞지만 서브쿼리 결과를 다 만드는 것은 그대로                            |

**왜 틀리나:** `IN`은 목록에서 같은 값을 못 찾았는데 목록에 NULL이 하나라도 있으면, 거짓이 아니라 NULL을 돌려줍니다. "NULL은 혹시 이 값일지도 모른다"고 보는 거예요. 그래서 주문 없는 고객에게도 `NOT IN`의 결과는 NULL이 되고, `WHERE`는 참인 행만 남기니 모두 걸러집니다. `NOT EXISTS`는 "조건에 맞는 행이 있는가"만 묻기 때문에 NULL에 흔들리지 않아요.

**왜 빨라지나:** `NOT EXISTS`와 `LEFT JOIN … IS NULL`은 MySQL이 안티 조인(antijoin, 짝이 **없는** 행만 남기는 조인)으로 바꿉니다. `EXPLAIN`의 `Extra`에 `Not exists`가 보이면, 고객마다 인덱스에서 주문을 하나 찾는 순간 멈춘다는 뜻이에요.

**주의할 것:**
- 지금 NULL이 없는 열이라도 NULL을 허용하면 언젠가 들어옵니다. `NOT IN (서브쿼리)`는 그날부터 결과가 0이 돼요. 습관처럼 `NOT EXISTS`를 씁니다.
- `NOT IN`을 꼭 써야 하면 서브쿼리에 `WHERE 열 IS NOT NULL`을 붙입니다. 결과는 맞지만 이 데이터에서는 빨라지지 않았어요.
- `NOT IN (1, 2, 3)`처럼 상수 목록이면 이 문제는 없습니다. 목록에 NULL을 직접 넣지 않는 한요.

</details>

## 할 수 있다

- [ ] `NOT IN (서브쿼리)`를 보면 서브쿼리 열이 NULL을 허용하는지부터 확인할 수 있다.
- [ ] NULL이 섞인 목록에서 `NOT IN`이 0행이 되는 이유를 `<> NULL`로 설명할 수 있다.
- [ ] `NOT EXISTS`와 `LEFT JOIN … IS NULL`로 같은 결과를 낼 수 있다.
- [ ] `EXPLAIN`의 `Not exists`를 보고 안티 조인임을 알아볼 수 있다.

## 다음

[패턴 07](07-distinct-to-exists.md) — 조인한 뒤 `DISTINCT`로 중복을 지우는 쿼리.
