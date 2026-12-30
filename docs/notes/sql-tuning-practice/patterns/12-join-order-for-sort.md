# 패턴 12. 조인 결과를 정렬해 몇 건만 → 정렬 열이 있는 테이블부터 읽기

> [README](../README.md) · [11 COUNT](11-count-to-exists.md) · **12 정렬과 조인 순서** · [13 먼저 집계](13-aggregate-first.md) · [14 파생 테이블](14-derived-pushdown.md) · [15 커버링](15-covering.md)

## 요구

> 자동차(`AUTOMOBILE`) 업종 고객의 최근 주문 20건을 보여 주세요. 주문일 내림차순, 같은 날이면 주문 키 내림차순입니다. 주문 키 · 주문일 · 금액 · 고객 번호 · 고객 이름이 필요해요.

쓸 수 있는 것: `orders(o_orderdate)`에 `idx_orders_date`가 있습니다. `c_mktsegment`에는 인덱스가 없고, 자동차 업종은 고객의 약 20%예요.

## 1. 먼저 써 보기

`/tmp/my12.sql`에 직접 써 보세요.

## 2. 흔히 먼저 쓰는 쿼리

<details><summary>펼치기</summary>

```sql
SELECT o.o_orderkey, o.o_orderdate, o.o_totalprice, c.c_custkey, c.c_name
  FROM customer c
  JOIN orders o ON o.o_custkey = c.c_custkey
 WHERE c.c_mktsegment = 'AUTOMOBILE'
 ORDER BY o.o_orderdate DESC, o.o_orderkey DESC
 LIMIT 20;
```

이 쿼리는 [`lab/before/12.sql`](../lab/before/12.sql)에 있어요. 이 쿼리 자체는 이상한 곳이 없습니다. 문제는 옵티마이저가 고르는 순서예요.

</details>

## 3. 예측해 보기

1. `LIMIT 20`이 있으니 20건쯤 읽고 끝날까요?
2. MySQL은 `customer`와 `orders` 중 어느 쪽부터 읽을까요?

## 4. 돌려 보고 문제 찾기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 12 \
  docs/notes/sql-tuning-practice/lab/before/12.sql
```

<details><summary>결과 펼치기</summary>

```text
패턴 12 — 결과: 같음 (행 순서까지)
  내 쿼리 : 20행 · 371.14 ms · 읽은 행 219133
  답안    : 20행 · 0.71 ms · 읽은 행 175
```

```text
*************************** 1. row ***************************
  select_type: SIMPLE
        table: c
         type: ALL
          key: NULL
         rows: 74548
        Extra: Using where; Using temporary; Using filesort
*************************** 2. row ***************************
  select_type: SIMPLE
        table: o
         type: ref
          key: idx_orders_cust_date
         rows: 14
        Extra: NULL
```

(`EXPLAIN … \G` 결과에서 여섯 줄씩만 남겼습니다.)

`customer`를 먼저 다 읽고, 자동차 업종 고객 14,881명의 주문을 **전부** 붙인 뒤에 정렬해서 20건을 골랐어요. 첫 줄의 `Using temporary; Using filesort`가 그 표시입니다. 정렬 기준(`o_orderdate`)이 두 번째로 읽는 테이블에 있으면, `LIMIT`이 있어도 조인을 다 끝내야 정렬할 수 있어요.

</details>

<details><summary>힌트 1</summary>

`orders`를 `idx_orders_date`로 **최근 것부터** 읽으면서 고객의 업종을 확인하면 어떨까요? 자동차 업종이 20%라면, 20건을 채우려면 주문을 몇 건쯤 보면 될까요?

</details>

<details><summary>힌트 2</summary>

`STRAIGHT_JOIN`은 `FROM`에 쓴 순서대로 조인하라는 지시입니다. `FROM orders o STRAIGHT_JOIN customer c ON …`처럼 씁니다.

</details>

## 5. 고쳐 보기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 12 /tmp/my12.sql
```

"같음"이고 읽은 행이 수백이면 성공이에요.

## 6. 답안

<details><summary>답안 펼치기</summary>

```sql
-- 이유: 고객 업종에 인덱스가 없고 자동차 업종이 20%라,
--       최근 주문부터 보면 금방 20건이 찹니다
SELECT o.o_orderkey, o.o_orderdate, o.o_totalprice, c.c_custkey, c.c_name
  FROM orders o
  STRAIGHT_JOIN customer c ON c.c_custkey = o.o_custkey
 WHERE c.c_mktsegment = 'AUTOMOBILE'
 ORDER BY o.o_orderdate DESC, o.o_orderkey DESC
 LIMIT 20;
```

|           | 시간      | 읽은 행 | 계획                                                                          |
| --------- | --------- | ------- | ----------------------------------------------------------------------------- |
| 고치기 전 | 371.14 ms | 219,133 | 고객 전체 → 자동차 업종 고객의 주문 전부 → 정렬 → 20건                        |
| 고친 후   | 0.71 ms   | 175     | 주문을 날짜 인덱스로 최근부터 거꾸로 → 행마다 고객 업종 확인 → 20건 차면 멈춤 |

**왜 바뀌나:** 정렬 열이 있는 테이블을 인덱스 순서로 먼저 읽으면, 결과가 이미 정렬된 순서로 나옵니다. 그래서 20건을 채우는 순간 멈출 수 있어요. 고친 쪽 `EXPLAIN`에는 `Backward index scan`만 있고 `Using filesort`가 없습니다.

**힌트는 데이터가 바뀌어도 순서를 고정합니다.** 같은 힌트를 조건이 아주 드문 경우에 쓰면 이렇게 됩니다. 업종 대신 고객 이름 하나(`c.c_name = 'Customer#000017081'`, 주문 14건)로 바꿔 쟀어요.

|                                | 시간           | 읽은 행   |
| ------------------------------ | -------------- | --------- |
| 힌트 없음 (`customer`부터)     | 30.86 ms       | 75,028    |
| `STRAIGHT_JOIN` (`orders`부터) | **2426.96 ms** | 1,477,828 |

20건이 차지 않으니 주문 75만 건을 끝까지 거꾸로 읽으며 고객을 찾아갔어요. 옵티마이저가 처음에 `customer`부터 읽은 데는 이유가 있었던 거예요. 힌트를 넣을 때는 이렇게 합니다.
- SQL에 **왜 넣었는지** 주석을 남깁니다(답안의 첫 두 줄).
- 조건이 화면 입력에 따라 크게 바뀌는 쿼리에는 넣지 않습니다.
- 팀이나 DBA의 규칙에서 힌트가 허용되는지 먼저 확인합니다.

</details>

## 할 수 있다

- [ ] `ORDER BY … LIMIT`이 느릴 때 `EXPLAIN` 첫 줄의 `Using temporary; Using filesort`와 정렬 열의 테이블을 확인할 수 있다.
- [ ] `STRAIGHT_JOIN`으로 정렬 열이 있는 테이블부터 읽게 만들 수 있다.
- [ ] 같은 힌트가 조건에 따라 수천 배 느려질 수 있다는 것을 숫자로 말하고, 힌트를 넣을 때 남길 것을 안다.

## 다음

[패턴 13](13-aggregate-first.md) — 조인한 뒤 `GROUP BY` 하는 쿼리.
