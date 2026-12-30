# 패턴 04. 여러 테이블에 걸친 OR → UNION

> [README](../README.md) · [01 함수](01-function-on-column.md) · [02 문자열과 숫자](02-string-vs-number.md) · [03 문자셋](03-charset-join.md) · **04 OR** · [05 IFNULL](05-ifnull-to-dynamic.md)

## 요구

> 주문 검색창 하나로 고객 이메일이나 주문번호, 둘 중 무엇을 넣어도 주문을 찾게 해 주세요. 이번에는 사용자가 이메일 `cust17081@example.test`와 주문번호 `0001234567`을 함께 넣었습니다. 주문 키 순으로 주문 키 · 주문번호 · 이메일 · 주문일을 보여 줍니다.

쓸 수 있는 것: `customer.c_email`에 유일 키 `uk_customer_email`, `orders.o_orderno`에 유일 키 `uk_orders_no`, `orders(o_custkey, o_orderdate)`에 인덱스 `idx_orders_cust_date`가 있습니다. 비회원 주문은 이번 요구에서 빼도 됩니다(고객과 조인해서 이메일을 보여 주니까요).

## 1. 먼저 써 보기

`/tmp/my04.sql`에 직접 써 보세요.

## 2. 흔히 먼저 쓰는 쿼리

<details><summary>펼치기</summary>

요구를 그대로 `OR`로 옮깁니다.

```sql
SELECT o.o_orderkey, o.o_orderno, c.c_email, o.o_orderdate
  FROM orders o
  JOIN customer c ON c.c_custkey = o.o_custkey
 WHERE c.c_email = 'cust17081@example.test'
    OR o.o_orderno = '0001234567'
 ORDER BY o.o_orderkey;
```

이 쿼리는 [`lab/before/04.sql`](../lab/before/04.sql)에 있어요.

</details>

## 3. 예측해 보기

두 조건 모두 유일 키가 있는 열입니다. 고객 17081의 주문은 14건이에요.

1. 결과는 몇 행일까요?
2. 읽은 행은 몇 개쯤일까요? 수십 / 수만 / 백만 넘게 중에서 골라 보세요.

## 4. 돌려 보고 문제 찾기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 04 \
  docs/notes/sql-tuning-practice/lab/before/04.sql
```

<details><summary>결과 펼치기</summary>

```text
패턴 04 — 결과: 같음 (행 순서까지)
  내 쿼리 : 15행 · 1183.18 ms · 읽은 행 1477828
  답안    : 15행 · 0.69 ms · 읽은 행 45
```

결과 15행(고객 17081의 주문 14건 + 주문번호로 찾은 1건)을 얻으려고 **147만 행**을 읽었습니다. 1초가 넘게 걸렸어요.

```text
*************************** 1. row ***************************
           id: 1
  select_type: SIMPLE
        table: o
   partitions: NULL
         type: index
possible_keys: uk_orders_no,idx_orders_cust_date
          key: PRIMARY
      key_len: 4
          ref: NULL
         rows: 744112
     filtered: 100.00
        Extra: Using where
*************************** 2. row ***************************
           id: 1
  select_type: SIMPLE
        table: c
   partitions: NULL
         type: eq_ref
possible_keys: PRIMARY,uk_customer_email
          key: PRIMARY
      key_len: 4
          ref: tpch.o.o_custkey
         rows: 1
     filtered: 100.00
        Extra: Using where
```

`orders`를 기본 키 순서로 처음부터 끝까지 읽고(`type: index`, 75만 행), 고객이 있는 주문마다 `customer`를 찾아가서(727,828번) 그제야 `OR`을 판정합니다. 750,000 + 727,828 = 1,477,828로, 읽은 행과 같아요.

</details>

<details><summary>힌트 1</summary>

`orders`부터 읽는다고 해 봅시다. `c.c_email = …`은 `orders`를 좁히는 데 쓸 수 있을까요? 반대로 `customer`부터 읽으면 `o.o_orderno = …`은요? `OR`은 둘 중 **하나만 맞아도** 되니, 한쪽 조건만으로는 아무 행도 미리 버릴 수 없습니다.

</details>

<details><summary>힌트 2</summary>

"이메일로 찾은 주문"과 "주문번호로 찾은 주문"을 따로 구해서 합치면 어떨까요? 각각은 자기 유일 키로 바로 찾을 수 있습니다.

</details>

## 5. 고쳐 보기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 04 /tmp/my04.sql
```

"같음"이고 읽은 행이 수십이면 성공이에요.

## 6. 답안

<details><summary>답안 펼치기</summary>

```sql
SELECT o.o_orderkey, o.o_orderno, c.c_email, o.o_orderdate
  FROM orders o
  JOIN customer c ON c.c_custkey = o.o_custkey
 WHERE c.c_email = 'cust17081@example.test'
UNION
SELECT o.o_orderkey, o.o_orderno, c.c_email, o.o_orderdate
  FROM orders o
  JOIN customer c ON c.c_custkey = o.o_custkey
 WHERE o.o_orderno = '0001234567'
 ORDER BY o_orderkey;
```

|           | 시간       | 읽은 행   | 계획                                                                                                      |
| --------- | ---------- | --------- | --------------------------------------------------------------------------------------------------------- |
| 고치기 전 | 1183.18 ms | 1,477,828 | `orders` 전체 → 행마다 `customer` → `OR` 판정                                                             |
| 고친 후   | 0.69 ms    | 45        | 위: 이메일 유일 키로 고객 1명(`const`) → 그 고객 주문 14건(`ref`) / 아래: 주문번호 유일 키로 1건(`const`) |

**왜 바뀌나:** `OR`의 두 조건이 서로 다른 테이블에 있으면, 어느 테이블을 먼저 읽어도 한쪽 조건으로는 범위를 좁힐 수 없습니다. 조인 결과를 다 만든 뒤에야 판정할 수 있어서 전체를 읽게 돼요. `UNION`으로 나누면 위아래가 각자 자기 인덱스로 시작합니다.

마지막 `ORDER BY o_orderkey`는 합친 결과 전체에 걸립니다. `UNION` 뒤에서는 `o.`처럼 테이블 이름을 붙이지 않고 결과 열 이름으로 씁니다.

**`UNION`과 `UNION ALL`:** `UNION`은 겹치는 행을 지우려고 임시 테이블을 씁니다(`EXPLAIN`의 `UNION RESULT` 줄, `Using temporary`). 겹칠 수 없다고 확신하면 `UNION ALL`이 더 쌉니다. 하지만 이 요구는 겹칠 수 있어요. 주문번호를 `0000123456`으로 바꾸면 그 주문이 고객 17081의 주문이기도 해서, 직접 세어 보면 `UNION`은 14행, `UNION ALL`은 같은 주문이 두 번 나와 15행입니다.

**같은 테이블의 `OR`은 그대로 둬도 됩니다.** `customer`에서 `c_email = … OR c_phone = …`처럼 한 테이블의 두 열에 각각 인덱스가 있으면, MySQL이 두 인덱스로 따로 찾아 합칩니다. `EXPLAIN`에 `type: index_merge`, `Extra: Using union(uk_customer_email,idx_customer_phone)`이 보이고, 읽은 행은 2였어요. 이럴 때는 `UNION`으로 바꿀 필요가 없습니다.

</details>

## 할 수 있다

- [ ] `OR`의 두 조건이 다른 테이블에 있는지 같은 테이블에 있는지 구분할 수 있다.
- [ ] 다른 테이블에 걸친 `OR`을 `UNION`으로 나누고, 합친 결과에 `ORDER BY`를 걸 수 있다.
- [ ] `UNION`과 `UNION ALL` 중 무엇을 쓸지 "겹칠 수 있는가"로 고를 수 있다.
- [ ] `EXPLAIN`의 `index_merge`를 보고 그대로 둬도 되는 `OR`을 알아볼 수 있다.

## 다음

[패턴 05](05-ifnull-to-dynamic.md) — "값이 오면 걸고, 안 오면 무시"하는 검색 조건.
