# 패턴 09. 그룹별 최신 1건 — MAX 서브쿼리 · 윈도 함수 · LATERAL

> [README](../README.md) · [06 NOT IN](06-not-in-null.md) · [07 DISTINCT](07-distinct-to-exists.md) · [08 스칼라 서브쿼리](08-scalar-subquery.md) · **09 그룹별 1건** · [10 페이징](10-offset-to-keyset.md)

## 요구

> 나라 번호 7인 고객마다 마지막 주문 **1건**을 고객 번호 순으로 보여 주세요. 같은 날 주문이 여럿이면 주문 키가 큰 것 하나만 남깁니다. 주문 없는 고객은 빼도 됩니다. 필요한 열은 고객 번호 · 주문 키 · 주문일 · 금액이에요.

## 1. 먼저 써 보기

`/tmp/my09.sql`에 직접 써 보세요. "같은 날 주문이 여럿이면"이라는 조건을 놓치지 않았는지 확인해 보세요.

## 2. 흔히 먼저 쓰는 쿼리

<details><summary>펼치기</summary>

"마지막 주문일"을 서브쿼리로 구하고, 그날의 주문을 조인으로 붙입니다.

```sql
SELECT c.c_custkey, o.o_orderkey, o.o_orderdate, o.o_totalprice
  FROM customer c
  JOIN orders o ON o.o_custkey = c.c_custkey
 WHERE c.c_nationkey = 7
   AND o.o_orderdate = (SELECT MAX(o2.o_orderdate) FROM orders o2
                         WHERE o2.o_custkey = c.c_custkey)
 ORDER BY c.c_custkey;
```

이 쿼리는 [`lab/before/09.sql`](../lab/before/09.sql)에 있어요.

</details>

## 3. 예측해 보기

나라 7에서 주문이 있는 고객은 2,000명입니다.

1. 결과는 2,000행일까요?
2. 고친 쿼리는 더 빠를까요?

## 4. 돌려 보고 문제 찾기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 09 \
  docs/notes/sql-tuning-practice/lab/before/09.sql
```

<details><summary>결과 펼치기</summary>

```text
패턴 09 — 결과: 다름 — 결과가 틀렸습니다
  내 쿼리 : 2006행 · 74.53 ms · 읽은 행 164477
  답안    : 2000행 · 87.40 ms · 읽은 행 77000
```

**6행이 더 나왔습니다.** 마지막 주문일에 주문이 두 건인 고객이 여섯 명 있어서, 그 고객들은 두 줄씩 나와요. 그중 두 명은 이렇습니다.

```text
+-----------+------------+-------------+--------------+
| c_custkey | o_orderkey | o_orderdate | o_totalprice |
+-----------+------------+-------------+--------------+
|     18082 |     878052 | 1998-01-26  |    132278.55 |
|     18082 |    1926660 | 1998-01-26  |     48295.73 |
|     23953 |    1514439 | 1998-06-03  |    251754.02 |
|     23953 |    2840163 | 1998-06-03  |    165324.41 |
+-----------+------------+-------------+--------------+
```

`o_orderdate`가 날짜(시각 없음)라서 같은 날 주문이 흔합니다. 시간은 고치기 전 쪽이 조금 빨랐어요.

</details>

<details><summary>힌트 1</summary>

"MAX와 같은 날"로는 동점을 가를 수 없습니다. "날짜 내림차순, 주문 키 내림차순으로 줄 세워 **첫 번째 하나**"라고 말하면 어떨까요?

</details>

<details><summary>힌트 2</summary>

고객마다 "줄 세워 첫 번째 하나"를 구하는 방법이 둘 있습니다. 하나는 `ROW_NUMBER() OVER (PARTITION BY … ORDER BY …)`로 순번을 매겨 1번만 남기는 것, 다른 하나는 고객마다 `ORDER BY … LIMIT 1`을 하는 `LATERAL`이에요.

</details>

## 5. 고쳐 보기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 09 /tmp/my09.sql
```

"같음"이고 2,000행이면 성공이에요.

## 6. 답안

<details><summary>답안 펼치기</summary>

```sql
SELECT c.c_custkey, x.o_orderkey, x.o_orderdate, x.o_totalprice
  FROM customer c,
       LATERAL (SELECT o.o_orderkey, o.o_orderdate, o.o_totalprice
                  FROM orders o
                 WHERE o.o_custkey = c.c_custkey
                 ORDER BY o.o_orderdate DESC, o.o_orderkey DESC
                 LIMIT 1) x
 WHERE c.c_nationkey = 7
 ORDER BY c.c_custkey;
```

윈도 함수로 쓰면 이렇습니다. 이것도 `check`가 "같음"이었어요.

```sql
SELECT c_custkey, o_orderkey, o_orderdate, o_totalprice
  FROM (SELECT c.c_custkey, o.o_orderkey, o.o_orderdate, o.o_totalprice,
               ROW_NUMBER() OVER (PARTITION BY c.c_custkey
                                  ORDER BY o.o_orderdate DESC,
                                           o.o_orderkey DESC) AS rn
          FROM customer c
          JOIN orders o ON o.o_custkey = c.c_custkey
         WHERE c.c_nationkey = 7) t
 WHERE rn = 1
 ORDER BY c_custkey;
```

| 쓰는 법                      | 결과               | 시간      | 읽은 행                      |
| ---------------------------- | ------------------ | --------- | ---------------------------- |
| `MAX` 서브쿼리               | **2,006행 (틀림)** | 74.53 ms  | 164,477                      |
| `LATERAL … LIMIT 1`          | 2,000행            | 87.40 ms  | 77,000 (세지 못한 일이 있음) |
| `ROW_NUMBER()`               | 2,000행            | 122.34 ms | 4,000 (세지 못한 일이 있음)  |
| `LATERAL` + `o_custkey DESC` | 2,000행            | 72.36 ms  | 77,000 (세지 못한 일이 있음) |

**이 데이터에서는 셋의 시간이 크게 다르지 않습니다.** 패턴 08처럼 고객 75,000명을 훑는 몫이 커서예요. 그래서 이 패턴의 고침은 속도보다 **결과를 바로잡는 것**이 먼저입니다.

**셋의 차이:**
- `MAX` 방식은 동점이 있으면 여러 줄이 나옵니다. 동점을 가르려면 쿼리가 더 복잡해져요.
- `LATERAL`은 고객마다 그 고객의 주문(평균 약 15건)만 보고 1건을 고릅니다. `EXPLAIN`에 `Using filesort`가 보이는데, 고객 한 명의 주문 열몇 건을 정렬하는 것이라 부담이 작아요.
  - 인덱스 `(o_custkey, o_orderdate)` 뒤에는 기본 키 `o_orderkey`가 붙어 있어서, 고객 한 명 안에서는 이미 날짜 · 주문 키 순서입니다. 그래도 이 환경(MySQL 8.0.46)에서는 정렬을 했어요. `EXPLAIN ANALYZE`에 `Sort: … limit input to 1 row(s)`가 나오고, 고객마다 주문을 평균 9.8행 읽었습니다(주문 없는 고객까지 넣은 평균).
  - `ORDER BY`를 `o.o_custkey DESC, o.o_orderdate DESC, o.o_orderkey DESC`로 바꾸면 인덱스 순서와 같아져서, 정렬 없이 인덱스를 거꾸로 1건만 읽습니다(`Backward index scan`, 고객마다 1행 이하). 고객 번호는 고객 한 명 안에서 모두 같으니 결과는 그대로예요. 시간은 85 ~ 88 ms에서 72 ms 안팎으로 줄었습니다. 읽은 행은 둘 다 77,000으로 같은데, `LATERAL` 안에서 읽은 행을 `ROWS_EXAMINED`가 세지 못해서예요.
- 윈도 함수는 나라 7 고객의 주문을 **모두** 만들고 순번을 매긴 뒤에 1번만 남깁니다. 그룹이 클수록 불리해요. 읽은 행이 4,000으로 작게 나온 것은 파생 테이블 안에서 읽은 행이 `ROWS_EXAMINED`에 들어가지 않기 때문입니다([02 세팅 6절](../tutorial/02-setup.md#6-checksh-쓰는-법)).
- "최근 3건"이 필요하면 `LATERAL`은 `LIMIT 3`, 윈도 함수는 `rn <= 3`으로 바꾸면 됩니다. `MAX`로는 할 수 없어요.
- 전체 순위나 누적 합처럼 그룹 안의 모든 행이 필요하면 윈도 함수가 맞습니다.

</details>

## 할 수 있다

- [ ] "그룹별 최신 1건"에서 동점이 생길 수 있는지 데이터로 확인할 수 있다.
- [ ] `LATERAL … ORDER BY … LIMIT 1`과 `ROW_NUMBER()`로 동점을 가른 1건을 뽑을 수 있다.
- [ ] 세 방식의 장단점(동점 · N건 · 그룹 크기)을 말할 수 있다.

## 다음

[패턴 10](10-offset-to-keyset.md) — 큰 `OFFSET` 페이징.
