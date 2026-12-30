# 패턴 13. 조인한 뒤 GROUP BY → 먼저 집계하고 조인

> [README](../README.md) · [11 COUNT](11-count-to-exists.md) · [12 정렬과 조인 순서](12-join-order-for-sort.md) · **13 먼저 집계** · [14 파생 테이블](14-derived-pushdown.md) · [15 커버링](15-covering.md)

## 요구

> 1998년 주문 금액 합계가 가장 큰 고객 10명을 보여 주세요. 고객 번호 · 이름 · 주소 · 전화번호 · 주문 수 · 금액 합계가 필요합니다. 합계가 같으면 고객 번호 순이에요.

## 1. 먼저 써 보기

`/tmp/my13.sql`에 직접 써 보세요. 돌려주는 열 이름은 `orders_n`, `amount`로 맞춥니다.

## 2. 흔히 먼저 쓰는 쿼리

<details><summary>펼치기</summary>

고객과 주문을 조인하고, 보여 줄 고객 열을 모두 `GROUP BY`에 넣습니다.

```sql
SELECT c.c_custkey, c.c_name, c.c_address, c.c_phone,
       COUNT(*) AS orders_n, SUM(o.o_totalprice) AS amount
  FROM customer c
  JOIN orders o ON o.o_custkey = c.c_custkey
 WHERE o.o_orderdate >= '1998-01-01'
 GROUP BY c.c_custkey, c.c_name, c.c_address, c.c_phone
 ORDER BY amount DESC, c.c_custkey
 LIMIT 10;
```

이 쿼리는 [`lab/before/13.sql`](../lab/before/13.sql)에 있어요.

</details>

## 3. 예측해 보기

1998년 주문은 67,234건입니다. 결과는 10명이에요.

1. 고객 정보를 몇 번 찾아갈까요? 10번 / 수만 번 중에서 골라 보세요.
2. 묶음(그룹)의 열쇠가 길어지면 무엇이 무거워질까요?

## 4. 돌려 보고 문제 찾기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 13 \
  docs/notes/sql-tuning-practice/lab/before/13.sql
```

<details><summary>결과 펼치기</summary>

```text
패턴 13 — 결과: 같음 (행 순서까지)
  내 쿼리 : 10행 · 519.46 ms · 읽은 행 132509
  답안    : 10행 · 173.03 ms · 읽은 행 30
```

`EXPLAIN`의 첫 줄은 `orders`를 날짜 인덱스로 읽고(`range`), `Using temporary; Using filesort`입니다. 1998년 주문 6만 7천 건마다 고객을 찾아가 붙이고, 이름 · 주소 · 전화번호까지 들어간 긴 열쇠로 임시 테이블에 묶은 뒤 정렬해요. 결과는 10명인데 고객 정보는 주문 수만큼 찾아갑니다.

</details>

<details><summary>힌트</summary>

금액 합계를 내는 데 고객의 이름이나 주소가 필요할까요? 합계는 `orders`만으로 낼 수 있습니다. 10명을 **먼저 고른 뒤에** 고객 정보를 붙이면 어떨까요?

</details>

## 5. 고쳐 보기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 13 /tmp/my13.sql
```

"같음"이면 성공이에요. 비회원 주문(`o_custkey`가 NULL)이 집계에 섞이지 않게 조심하세요.

## 6. 답안

<details><summary>답안 펼치기</summary>

```sql
SELECT c.c_custkey, c.c_name, c.c_address, c.c_phone, t.orders_n, t.amount
  FROM (SELECT o_custkey, COUNT(*) AS orders_n, SUM(o_totalprice) AS amount
          FROM orders
         WHERE o_orderdate >= '1998-01-01' AND o_custkey IS NOT NULL
         GROUP BY o_custkey
         ORDER BY amount DESC, o_custkey
         LIMIT 10) t
  JOIN customer c ON c.c_custkey = t.o_custkey
 ORDER BY t.amount DESC, c.c_custkey;
```

|              | 시간      | 읽은 행                  | 하는 일                                                   |
| ------------ | --------- | ------------------------ | --------------------------------------------------------- |
| 조인 후 집계 | 519.46 ms | 132,509                  | 주문 6만 7천 건마다 고객을 붙이고, 긴 열쇠로 묶어 정렬    |
| 먼저 집계    | 173.03 ms | 30 (세지 못한 일이 있음) | 주문만 고객 번호로 묶어 10명을 고르고, 고객은 10번만 찾기 |

읽은 행 30은 파생 테이블 안에서 주문 6만 7천 건을 읽은 몫이 빠진 숫자예요([02 세팅 6절](../tutorial/02-setup.md#6-checksh-쓰는-법)). 시간을 보면 일이 줄어든 것은 맞습니다.

**왜 바뀌나:** 조인은 집계할 행 수를 줄여 주지 않고, 묶음의 열쇠만 길게 만듭니다. 집계를 먼저 하면 짧은 열쇠(고객 번호)로 묶고, 조인은 결과 10행에만 하면 돼요.

**`o_custkey IS NOT NULL`을 넣은 이유:** 고치기 전 쿼리는 고객과 조인하니 비회원 주문이 저절로 빠졌습니다. 먼저 집계하면 비회원 주문이 NULL 고객 하나로 묶여요. 실제로 이 조건을 빼고 돌리면 1998년 비회원 주문 1,969건이 한 묶음이 되어 합계 1위(약 2억 8,600만)에 오르고, 조인에서 그 한 줄이 빠져 `check`가 "다름"(9행)을 보여 줍니다. 재작성할 때는 **원래 쿼리가 조인으로 걸러 내던 것**이 무엇인지 따져 봐야 합니다.

**같은 재작성이 늘 빠른 것은 아닙니다.** 이 노트의 바탕인 플레이북에서는 같은 재작성을 힌트 없이 돌리자 옵티마이저가 `GROUP BY`의 정렬을 피하려고 (고객, 날짜) 인덱스로 거의 전체를 훑어 **더 느려졌고**, `FORCE INDEX`로 날짜 인덱스를 쓰게 하고서야 빨라졌어요. 플레이북은 날짜 범위의 행 수를 실제의 두 배로 추정한 오차를 원인으로 봤습니다. 이 데이터에서도 `EXPLAIN`은 1998년 주문을 139,330행으로 추정해, 실제(67,234행)의 약 두 배였어요. 이번에는 그래도 날짜 인덱스를 골랐습니다. 재작성한 뒤에는 꼭 `EXPLAIN`과 시간을 다시 봐야 하는 이유예요.

</details>

## 할 수 있다

- [ ] `GROUP BY`에 보여 주기만 하는 긴 열이 줄줄이 들어간 쿼리를 찾을 수 있다.
- [ ] 큰 테이블만 먼저 집계해 몇 건을 고른 뒤 조인하는 모양으로 바꿀 수 있다.
- [ ] 재작성 때 원래 조인이 걸러 내던 행(NULL 등)을 따로 챙길 수 있다.
- [ ] 같은 재작성도 계획에 따라 느려질 수 있으니 다시 재야 한다는 것을 말할 수 있다.

## 다음

[패턴 14](14-derived-pushdown.md) — 파생 테이블 바깥에서 거는 조건.
