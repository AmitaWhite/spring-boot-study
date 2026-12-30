# 패턴 14. 파생 테이블 바깥 조건 → 안쪽에 직접 쓰기

> [README](../README.md) · [11 COUNT](11-count-to-exists.md) · [12 정렬과 조인 순서](12-join-order-for-sort.md) · [13 먼저 집계](13-aggregate-first.md) · **14 파생 테이블** · [15 커버링](15-covering.md)

## 먼저 알아둘 것 — MySQL 8.0.22부터는 대부분 자동입니다

파생 테이블(인라인 뷰, `FROM (SELECT …) t`) 바깥에 건 조건을 MySQL이 안쪽으로 밀어 넣어 주는 기능이 있습니다. **파생 테이블 조건 푸시다운**(derived condition pushdown)이라고 하고, 8.0.22부터 기본으로 켜져 있어요. 이 노트의 MySQL은 8.0.46입니다(`SELECT VERSION();`).

얼마나 차이가 나는지 먼저 봅니다. 고객별 집계에서 고객 한 명을 꺼내는 쿼리예요.

```sql
SELECT *
  FROM (SELECT o_custkey, COUNT(*) AS orders_n, SUM(o_totalprice) AS amount
          FROM orders GROUP BY o_custkey) t
 WHERE t.o_custkey = 17081;
```

|                                                                                  | 시간       | 하는 일                                                    |
| -------------------------------------------------------------------------------- | ---------- | ---------------------------------------------------------- |
| 푸시다운 켜짐 (기본)                                                             | 0.21 ms    | 안쪽에서 `o_custkey = 17081`로 14건만 집계                 |
| 푸시다운 끔 (`/*+ NO_DERIVED_CONDITION_PUSHDOWN(t) */`, 8.0.21 이하와 같은 동작) | 1448.32 ms | 고객 5만 명을 모두 집계해 임시 테이블을 만든 뒤 1건을 찾음 |

운영 DB가 8.0.22보다 낮으면 이 쿼리는 1.4초짜리입니다. 버전부터 확인하세요. 이 패턴은 **자동으로 밀어 넣어도 소용없는 경우**를 다룹니다.

## 요구

> 월별 주문 집계에서 1996년 3월 한 달만 보여 주세요. 결과는 `ym`(`YYYY-MM`) · `orders_n` · `amount`입니다. 월별 집계는 다른 화면에서도 쓰는 모양이라 그대로 두고 싶다고 합니다.

## 1. 먼저 써 보기

`/tmp/my14.sql`에 직접 써 보세요. 월별 집계 모양(`DATE_FORMAT(o_orderdate, '%Y-%m') AS ym … GROUP BY ym`)은 그대로 써도 됩니다.

## 2. 흔히 먼저 쓰는 쿼리

<details><summary>펼치기</summary>

월별 집계를 파생 테이블로 두고, 바깥에서 달을 고릅니다.

```sql
SELECT ym, orders_n, amount
  FROM (SELECT DATE_FORMAT(o_orderdate, '%Y-%m') AS ym,
               COUNT(*) AS orders_n, SUM(o_totalprice) AS amount
          FROM orders
         GROUP BY ym) t
 WHERE ym = '1996-03';
```

이 쿼리는 [`lab/before/14.sql`](../lab/before/14.sql)에 있어요.

</details>

## 3. 예측해 보기

1. 푸시다운이 켜져 있으니, `ym = '1996-03'`은 안쪽으로 밀려 들어갈까요?
2. 밀려 들어가면 `idx_orders_date`를 쓸 수 있을까요? [패턴 01](01-function-on-column.md)을 떠올려 보세요.

## 4. 돌려 보고 문제 찾기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 14 \
  docs/notes/sql-tuning-practice/lab/before/14.sql
```

<details><summary>결과 펼치기</summary>

```text
패턴 14 — 결과: 같음 (행 순서까지)
  내 쿼리 : 1행 · 264.11 ms · 읽은 행 750001
  답안    : 1행 · 23.12 ms · 읽은 행 1
```

`EXPLAIN`의 `DERIVED` 줄은 이렇습니다.

```text
  select_type: DERIVED
        table: orders
         type: ALL
         rows: 744112
        Extra: Using where
```

`Using where`가 있으니 조건은 안쪽으로 **밀려 들어갔어요.** 하지만 `ym`은 `DATE_FORMAT(o_orderdate, '%Y-%m')`이라, 밀려 들어간 조건은 `DATE_FORMAT(o_orderdate, '%Y-%m') = '1996-03'`이 됩니다. 패턴 01과 같은 모양이라 인덱스를 못 쓰고 75만 행을 다 읽어요.

푸시다운을 끄고(`NO_DERIVED_CONDITION_PUSHDOWN(t)`) 재면 571.60 ms였습니다. 끈 쪽은 모든 달을 묶은 뒤 고르고, 켠 쪽은 행을 거른 뒤 묶으니 켠 쪽이 두 배쯤 빠르긴 해요. 그래도 테이블 전체를 읽는 것은 같습니다.

</details>

<details><summary>힌트</summary>

바깥 조건이 **가공된 열**(`ym`)에 걸리면, MySQL은 그 가공까지 함께 밀어 넣습니다. 가공하지 않은 `o_orderdate`로 같은 뜻의 조건을 쓸 수 있을까요? 그 조건은 안쪽에 직접 써야 해요.

</details>

## 5. 고쳐 보기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 14 /tmp/my14.sql
```

"같음"이고 20 ms 안팎이면 성공이에요.

## 6. 답안

<details><summary>답안 펼치기</summary>

```sql
SELECT ym, orders_n, amount
  FROM (SELECT DATE_FORMAT(o_orderdate, '%Y-%m') AS ym,
               COUNT(*) AS orders_n, SUM(o_totalprice) AS amount
          FROM orders
         WHERE o_orderdate >= '1996-03-01' AND o_orderdate < '1996-04-01'
         GROUP BY ym) t;
```

|                           | 시간      | 읽은 행                 | `DERIVED` 줄의 `type` / `key` |
| ------------------------- | --------- | ----------------------- | ----------------------------- |
| 바깥에서 `ym = '1996-03'` | 264.11 ms | 750,001                 | `ALL` / 없음                  |
| 푸시다운 끔               | 571.60 ms | 1 (세지 못한 일이 있음) | `ALL` / 없음                  |
| 안쪽에 날짜 범위 (답안)   | 23.12 ms  | 1 (세지 못한 일이 있음) | `range` / `idx_orders_date`   |

답안의 읽은 행 1은 파생 테이블 안에서 9,510행을 읽은 몫이 빠진 숫자예요([02 세팅 6절](../tutorial/02-setup.md#6-checksh-쓰는-법)). `EXPLAIN`의 `DERIVED` 줄에 `rows: 9510`이 보입니다. 첫 줄은 같은 파생 테이블인데도 750,001로 셌고, 똑같이 전체를 읽는 둘째 줄은 1로 나왔어요. 계획에 따라 세기도 하고 빼기도 하니, 파생 테이블이 있는 쿼리는 읽은 행보다 시간과 `EXPLAIN`을 함께 봅니다.

**왜 바뀌나:** 안쪽에 쓴 `o_orderdate >= … AND o_orderdate < …`는 가공하지 않은 열이라 날짜 인덱스로 3월만 읽습니다. 월별 집계의 모양은 그대로이고, 거르는 조건만 바뀌었어요.

**푸시다운이 안 되는 경우:** MySQL 매뉴얼은 이런 경우를 듭니다. 이때도 조건을 안쪽에 직접 씁니다.
- 파생 테이블 안에 `LIMIT`이 있을 때
- 조건에 서브쿼리가 있을 때
- 파생 테이블이 외부 조인의 안쪽 테이블일 때
- 두 번 이상 참조되는 CTE일 때
- `UNION`이 있는 파생 테이블(8.0.29부터는 됩니다)

이 목록은 플레이북이 매뉴얼에서 옮긴 것이고, 이 노트에서는 하나씩 재 보지 않았습니다.

</details>

## 할 수 있다

- [ ] 운영 DB의 버전을 확인하고, 8.0.22 미만이면 파생 테이블 바깥 조건을 안쪽에 직접 쓸 수 있다.
- [ ] `EXPLAIN`의 `DERIVED` 줄에서 조건이 밀려 들어갔는지(`Using where`)와 인덱스를 쓰는지 확인할 수 있다.
- [ ] 가공된 열에 건 바깥 조건은 밀려 들어가도 인덱스를 못 쓴다는 것을 알고, 원래 열로 바꿔 안쪽에 쓸 수 있다.

## 다음

[패턴 15](15-covering.md) — 필요한 열만 읽기(커버링).
