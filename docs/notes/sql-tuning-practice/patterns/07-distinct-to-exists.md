# 패턴 07. JOIN + DISTINCT → EXISTS

> [README](../README.md) · [06 NOT IN](06-not-in-null.md) · **07 DISTINCT** · [08 스칼라 서브쿼리](08-scalar-subquery.md) · [09 그룹별 1건](09-latest-per-group.md) · [10 페이징](10-offset-to-keyset.md)

## 요구

> 1998년 7월 이후 주문에서 `Brand#13` 부품을 산 적이 있는 고객을 고객 번호 순으로 보여 주세요. 고객 번호와 이름이 필요합니다.

필요한 것은 **고객** 목록이고, 주문이나 부품의 열은 보여 주지 않습니다. 고객 → 주문 → 주문 줄 → 부품으로 이어지는 길은 [03 엔티티의 ERD](../tutorial/03-entities.md#4-erd-그리기)에서 확인하세요.

## 1. 먼저 써 보기

`/tmp/my07.sql`에 직접 써 보세요.

## 2. 흔히 먼저 쓰는 쿼리

<details><summary>펼치기</summary>

네 테이블을 이어 붙이면 고객 한 명이 주문 줄마다 여러 번 나오니, `DISTINCT`로 지웁니다.

```sql
SELECT DISTINCT c.c_custkey, c.c_name
  FROM customer c
  JOIN orders   o ON o.o_custkey  = c.c_custkey
  JOIN lineitem l ON l.l_orderkey = o.o_orderkey
  JOIN part     p ON p.p_partkey  = l.l_partkey
 WHERE p.p_brand = 'Brand#13'
   AND o.o_orderdate >= '1998-07-01'
 ORDER BY c.c_custkey;
```

이 쿼리는 [`lab/before/07.sql`](../lab/before/07.sql)에 있어요.

</details>

## 3. 예측해 보기

교과서에는 "존재 여부만 볼 때는 `JOIN` + `DISTINCT` 대신 `EXISTS`를 쓰면 빨라진다"고 나오곤 합니다. 그런데 MySQL 8은 `EXISTS` · `IN` 서브쿼리를 스스로 세미 조인(semijoin, 짝이 **있는** 행을 한 번씩만 남기는 조인)으로 바꿔서, 두 쿼리가 비슷한 계획이 되는 경우가 많아요.

1. 이 데이터에서 `EXISTS`로 바꾸면 빨라질까요, 비슷할까요?
2. `EXISTS` 대신 `c.c_custkey IN (SELECT o.o_custkey …)`로 쓰면 어떨까요?

## 4. 돌려 보고 문제 찾기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 07 \
  docs/notes/sql-tuning-practice/lab/before/07.sql
```

<details><summary>결과 펼치기</summary>

```text
패턴 07 — 결과: 같음 (행 순서까지)
  내 쿼리 : 1463행 · 246.93 ms · 읽은 행 245309
  답안    : 1463행 · 122.55 ms · 읽은 행 97712
```

결과는 같고, 고치기 전 쪽이 두 배쯤 느립니다. 두 번 더 돌려도 241 ms 대 120 ms 안팎으로 같았어요. 계획을 나란히 보면 읽는 순서는 비슷합니다.

|      | 고치기 전 (`JOIN` + `DISTINCT`)                            | 답안 (`EXISTS`)                                                           |
| ---- | ---------------------------------------------------------- | ------------------------------------------------------------------------- |
| 시작 | `orders`를 날짜 인덱스로 10,315행                          | 같음                                                                      |
| 다음 | 주문마다 `customer`를 찾고(`eq_ref`) → `lineitem` → `part` | `lineitem` → `part`까지 가서 고객 번호만 모아 중복을 지움(`MATERIALIZED`) |
| 끝   | 임시 테이블로 중복 지우기                                  | 남은 고객 1,463명만 `customer`에서 찾기                                   |

차이는 **고객 테이블을 언제 붙이느냐**예요. `DISTINCT` 쪽은 주문마다 고객을 먼저 붙이고 끝에 가서 중복을 지웁니다. `EXISTS` 쪽은 고객 번호의 중복을 먼저 지운 뒤 고객을 붙여요.

</details>

<details><summary>힌트</summary>

`SELECT` 목록에 필요한 것이 고객 열뿐이라면, 주문 · 주문 줄 · 부품은 "있는지" 확인하는 데만 쓰입니다. 그 뜻을 그대로 SQL로 쓰면 어떻게 될까요?

</details>

## 5. 고쳐 보기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 07 /tmp/my07.sql
```

"같음"이면 성공입니다. 이번 패턴은 숫자보다 **뜻이 드러나는지**를 봐 주세요.

## 6. 답안

<details><summary>답안 펼치기</summary>

```sql
SELECT c.c_custkey, c.c_name
  FROM customer c
 WHERE EXISTS (SELECT 1
                 FROM orders   o
                 JOIN lineitem l ON l.l_orderkey = o.o_orderkey
                 JOIN part     p ON p.p_partkey  = l.l_partkey
                WHERE o.o_custkey = c.c_custkey
                  AND p.p_brand = 'Brand#13'
                  AND o.o_orderdate >= '1998-07-01')
 ORDER BY c.c_custkey;
```

| 쓰는 법                                 | 시간      | 읽은 행 |
| --------------------------------------- | --------- | ------- |
| `JOIN` + `DISTINCT`                     | 246.93 ms | 245,309 |
| `EXISTS (…)`                            | 122.55 ms | 97,712  |
| `c.c_custkey IN (SELECT o.o_custkey …)` | 125.50 ms | 97,712  |

`EXISTS`와 `IN`은 같은 세미 조인 계획이 되어 숫자도 같았습니다.

**이 데이터에서는 두 배 차이가 났지만, 늘 그런 것은 아닙니다.** 이 노트의 바탕인 플레이북은 다른 데이터에서 같은 재작성을 쟀는데, 세 방식이 100 ~ 260 ms 사이를 오가며 차이가 없었어요. 옵티마이저가 고르는 순서와 데이터 모양에 따라 결과가 달라집니다. "`EXISTS`로 바꾸면 빨라진다"를 규칙으로 외우기보다, **바꾼 뒤 직접 재는 것**이 규칙이에요.

**그래도 `EXISTS`를 권하는 이유:**
- "산 적이 있는가"라는 뜻이 SQL에 그대로 드러납니다.
- `SELECT` 목록에 다른 테이블의 열(예: `o.o_orderdate`)을 실수로 넣어 `DISTINCT`가 중복을 못 지우는 일을 막아요. 서브쿼리 안의 열은 바깥으로 나올 수 없으니까요.

**확인하지 못한 것:** 같은 두 쿼리를 `EXPLAIN ANALYZE`로 재면 154 ms 대 137 ms로 차이가 훨씬 작게 나왔습니다. 그냥 실행할 때와 차이가 나는 이유는 이 노트에서 밝히지 못했어요. 시간을 잴 때는 한 가지 방법만 믿지 말고, `check.sh`처럼 그냥 실행해서 여러 번 재는 쪽을 기준으로 삼습니다.

</details>

## 할 수 있다

- [ ] "있는지만 보면 되는" 조인을 찾아 `EXISTS`로 바꿀 수 있다.
- [ ] MySQL 8이 `EXISTS` · `IN`을 세미 조인으로 바꾼다는 것을 `EXPLAIN`의 `MATERIALIZED` 줄로 확인할 수 있다.
- [ ] 재작성의 효과는 데이터마다 다르니 직접 재야 한다는 것을 숫자로 말할 수 있다.

## 다음

[패턴 08](08-scalar-subquery.md) — `SELECT` 목록의 스칼라 서브쿼리.
