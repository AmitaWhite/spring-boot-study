# 패턴 08. SELECT 목록의 스칼라 서브쿼리 → LATERAL (반례 포함)

> [README](../README.md) · [06 NOT IN](06-not-in-null.md) · [07 DISTINCT](07-distinct-to-exists.md) · **08 스칼라 서브쿼리** · [09 그룹별 1건](09-latest-per-group.md) · [10 페이징](10-offset-to-keyset.md)

## 요구

> 나라 번호 7인 고객마다 주문 수와 마지막 주문일을 고객 번호 순으로 보여 주세요. 주문이 없는 고객도 빠짐없이 나와야 합니다(주문 수 0, 마지막 주문일은 비움).

나라 7의 고객은 2,972명이고, 그중 972명은 주문이 없습니다. `c_nationkey`에는 인덱스가 없어요.

## 1. 먼저 써 보기

`/tmp/my08.sql`에 직접 써 보세요. 돌려주는 열은 `c_custkey, c_name, orders_n, last_date`입니다.

## 2. 흔히 먼저 쓰는 쿼리

<details><summary>펼치기</summary>

값 하나를 돌려주는 서브쿼리(스칼라 서브쿼리)를 `SELECT` 목록에 둘 놓습니다.

```sql
SELECT c.c_custkey, c.c_name,
       (SELECT COUNT(*) FROM orders o
         WHERE o.o_custkey = c.c_custkey) AS orders_n,
       (SELECT MAX(o.o_orderdate) FROM orders o
         WHERE o.o_custkey = c.c_custkey) AS last_date
  FROM customer c
 WHERE c.c_nationkey = 7
 ORDER BY c.c_custkey;
```

이 쿼리는 [`lab/before/08.sql`](../lab/before/08.sql)에 있어요. 흔히 "스칼라 서브쿼리는 고객마다 다시 돌아서 느리니, 먼저 집계한 뒤 조인하라"고 고치곤 합니다. 그 고침이 맞는지가 이번 패턴의 질문이에요.

</details>

## 3. 예측해 보기

1. 고치기 전 쿼리는 느릴까요? 서브쿼리 둘이 고객 2,972명마다 돌아갑니다.
2. "주문을 고객별로 먼저 집계한 뒤 조인"하면 빨라질까요?
3. 두 서브쿼리를 하나로 합치는 방법은 무엇일까요?

## 4. 돌려 보고 문제 찾기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 08 \
  docs/notes/sql-tuning-practice/lab/before/08.sql
```

<details><summary>결과 펼치기</summary>

```text
패턴 08 — 결과: 같음 (행 순서까지)
  내 쿼리 : 2972행 · 52.42 ms · 읽은 행 133246
  답안    : 2972행 · 38.86 ms · 읽은 행 77972
```

**생각보다 느리지 않습니다.** 고객마다 서브쿼리가 두 번 돌지만, 한 번은 `idx_orders_cust_date`에서 그 고객의 주문 몇 건(평균 약 15건)만 보면 끝나요. 시간의 큰 부분은 `c_nationkey`에 인덱스가 없어 고객 75,000명을 다 훑는 데 들어갑니다. 서브쿼리 없이 나라 7 고객만 골라 내는 쿼리도 22 ~ 26 ms가 걸렸어요.

</details>

<details><summary>힌트</summary>

두 서브쿼리는 같은 테이블 · 같은 조건(`o.o_custkey = c.c_custkey`)을 봅니다. 고객 한 명에 대해 `COUNT`와 `MAX`를 **한 번에** 구하는 서브쿼리를 `FROM` 쪽에 둘 수 있을까요? 바깥 테이블의 열을 볼 수 있는 파생 테이블이 `LATERAL`입니다(MySQL 8.0.14부터).

</details>

## 5. 고쳐 보기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 08 /tmp/my08.sql
```

"같음"이면 성공이에요. 2,972행이 아니라 2,000행이 나왔다면 주문 없는 고객이 빠진 겁니다.

## 6. 답안

<details><summary>답안 펼치기</summary>

```sql
SELECT c.c_custkey, c.c_name, x.orders_n, x.last_date
  FROM customer c,
       LATERAL (SELECT COUNT(*) AS orders_n, MAX(o.o_orderdate) AS last_date
                  FROM orders o
                 WHERE o.o_custkey = c.c_custkey) x
 WHERE c.c_nationkey = 7
 ORDER BY c.c_custkey;
```

| 쓰는 법                              | 결과               | 시간      | 읽은 행                      |
| ------------------------------------ | ------------------ | --------- | ---------------------------- |
| 스칼라 서브쿼리 둘                   | 2,972행            | 52.42 ms  | 133,246                      |
| `LATERAL` 하나                       | 2,972행            | 38.86 ms  | 77,972                       |
| 먼저 집계 + `JOIN`                   | **2,000행 (틀림)** |           |                              |
| 먼저 집계 + `LEFT JOIN` + `COALESCE` | 2,972행            | 249.81 ms | 77,000 (세지 못한 일이 있음) |

**`LATERAL`로 합치면 조금 줄어듭니다.** 고객마다 주문을 두 번 보던 것이 한 번이 되어 읽은 행이 줄었어요. 시간 차이는 크지 않습니다. 고객 75,000명을 훑는 몫이 그대로이기 때문이에요.

**"먼저 집계 후 조인"은 이번에는 더 나빴습니다.** 집계 쪽은 나라 7과 상관없는 고객까지 **주문 75만 행 전체**를 묶어야 해서 250 ms가 걸렸어요. 읽은 행은 77,000으로 적게 나왔지만, 이것은 파생 테이블을 만들며 읽은 75만 행이 `ROWS_EXAMINED`에 들어가지 않기 때문입니다([02 세팅 6절](../tutorial/02-setup.md#6-checksh-쓰는-법)). `EXPLAIN`의 `DERIVED` 줄에 `rows: 744112`가 보여요.

**결과도 조심해야 합니다.** 집계 결과를 그냥 `JOIN`하면 주문이 없는 고객 972명이 사라져 2,000행이 됩니다. `LEFT JOIN`으로 고객을 남기고, 주문 수는 `COALESCE(x.orders_n, 0)`으로 0을 채워야 해요. 스칼라 서브쿼리와 `LATERAL (… COUNT(*) …)`은 주문이 없으면 0을 돌려주니 이 문제가 없습니다.

**언제 바꾸나:**
- 바깥 행이 수만 건 안팎이고 서브쿼리 안이 인덱스를 타면, 스칼라 서브쿼리는 그대로 둬도 됩니다.
- 같은 테이블을 보는 서브쿼리가 둘 이상이면 `LATERAL` 하나로 합치면 읽는 양이 줄어요.
- 바깥 행이 아주 많거나(전체 고객 대부분), 서브쿼리 안이 인덱스를 못 타면 그때 "먼저 집계"를 재 봅니다. 집계는 필요 없는 그룹까지 다 만든다는 점을 기억하세요.

</details>

## 할 수 있다

- [ ] 스칼라 서브쿼리의 비용을 "바깥 행 수 × 인덱스 조회 한 번"으로 어림할 수 있다.
- [ ] 같은 테이블을 보는 서브쿼리 여럿을 `LATERAL` 하나로 합칠 수 있다.
- [ ] "먼저 집계 후 조인"이 필요 없는 그룹까지 만든다는 것과, `JOIN`이 짝 없는 행을 지운다는 것을 숫자로 보일 수 있다.
- [ ] 읽은 행은 적은데 시간이 긴 쿼리를 보면 `DERIVED` 줄을 확인할 수 있다.

## 다음

[패턴 09](09-latest-per-group.md) — 그룹마다 최신 1건 뽑기.
