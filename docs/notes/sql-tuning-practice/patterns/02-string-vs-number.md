# 패턴 02. 문자열 열을 숫자와 비교 → 열의 타입과 모양에 맞추기

> [README](../README.md) · [01 함수](01-function-on-column.md) · **02 문자열과 숫자** · [03 문자셋](03-charset-join.md) · [04 OR](04-or-to-union.md) · [05 IFNULL](05-ifnull-to-dynamic.md)

## 요구

> 주문번호 123456번 주문을 보여 주세요. 화면에서는 주문번호를 숫자로 입력받습니다.

쓸 수 있는 것: `orders.o_orderno`에 유일 키 `uk_orders_no`가 있습니다. 이 열은 [02 세팅의 손본 것 ①](../tutorial/02-setup.md#4-손본-것)에서 만든 것이에요.

## 1. 먼저 써 보기

`/tmp/my02.sql`에 직접 써 보세요. 돌려주는 열은 `o_orderkey, o_orderno, o_custkey, o_orderdate, o_totalprice`입니다. 쓰기 전에 [04 테이블 특성 6절](../tutorial/04-profile.md#6-타입과-문자셋--같은-값인데-모양이-다른-곳)에서 이 열의 타입과 값의 예를 다시 봐도 좋아요.

## 2. 흔히 먼저 쓰는 쿼리

<details><summary>펼치기</summary>

화면에서 받은 숫자를 그대로 넣습니다. Java에서 `Long`이나 `int`로 바인딩해도 똑같은 SQL이 됩니다.

```sql
SELECT o_orderkey, o_orderno, o_custkey, o_orderdate, o_totalprice
  FROM orders
 WHERE o_orderno = 123456;
```

이 쿼리는 [`lab/before/02.sql`](../lab/before/02.sql)에 있어요.

</details>

## 3. 예측해 보기

1. 이 쿼리는 주문을 찾을까요? 저장된 값은 `0000123456`처럼 앞이 0으로 채워져 있습니다.
2. 유일 키가 있으니 1행만 읽고 끝날까요?
3. 따옴표만 붙인 `WHERE o_orderno = '123456'`은 어떨까요?

## 4. 돌려 보고 문제 찾기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 02 \
  docs/notes/sql-tuning-practice/lab/before/02.sql
```

<details><summary>결과 펼치기</summary>

```text
패턴 02 — 결과: 같음 (행 순서까지)
  내 쿼리 : 1행 · 243.04 ms · 읽은 행 750000
  답안    : 1행 · 0.21 ms · 읽은 행 1
```

주문은 찾았지만 75만 행을 다 읽었습니다. 계획과 경고를 함께 봐요.

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh sql
```

```sql
EXPLAIN SELECT o_orderkey, o_orderno, o_custkey, o_orderdate, o_totalprice
  FROM orders WHERE o_orderno = 123456\G
SHOW WARNINGS\G
```

```text
*************************** 1. row ***************************
           id: 1
  select_type: SIMPLE
        table: orders
   partitions: NULL
         type: ALL
possible_keys: uk_orders_no
          key: NULL
      key_len: NULL
          ref: NULL
         rows: 744112
     filtered: 10.00
        Extra: Using where
```

`possible_keys`에는 `uk_orders_no`가 있는데 `key`는 NULL입니다. 후보로는 봤지만 쓰지 못했다는 뜻이에요. 이유는 `SHOW WARNINGS`의 경고 두 줄에 나옵니다.

- `Cannot use ref access on index 'uk_orders_no' due to type or collation conversion on field 'o_orderno'`
- `Cannot use range access on index 'uk_orders_no' due to type or collation conversion on field 'o_orderno'`

"`o_orderno` 열에 타입 변환이 끼어서 인덱스로 찾아갈 수 없다"는 말입니다.

</details>

<details><summary>힌트 1</summary>

문자열과 숫자를 비교하면 MySQL은 둘 다 **실수(double)로 바꿔서** 비교합니다. 그러면 `'123456'`, `'0000123456'`, `' 123456'`, `'123456abc'`가 모두 숫자 123456과 같아질 수 있어요. 인덱스에서 "여기"라고 한 자리를 짚을 수 있을까요?

</details>

<details><summary>힌트 2</summary>

반대로 열이 숫자이고 상수가 문자열이면(`o_custkey = '17081'`) 상수 하나만 숫자로 바꾸면 됩니다. 이번에는 어느 쪽을 바꿔야 할까요? 그리고 바꾼 상수는 **저장된 모양**과 같아야 해요.

</details>

## 5. 고쳐 보기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 02 /tmp/my02.sql
```

"같음"이고 읽은 행이 1이면 성공입니다. "다름"(0행)이 나왔다면 3번 예측을 다시 보세요.

## 6. 답안

<details><summary>답안 펼치기</summary>

```sql
SELECT o_orderkey, o_orderno, o_custkey, o_orderdate, o_totalprice
  FROM orders
 WHERE o_orderno = '0000123456';
```

|           | 시간      | 읽은 행 | `type` / `key`           |
| --------- | --------- | ------- | ------------------------ |
| 고치기 전 | 243.04 ms | 750,000 | `ALL` / 없음             |
| 고친 후   | 0.21 ms   | 1       | `const` / `uk_orders_no` |

**왜 바뀌나:** 문자열 열을 숫자와 비교하면 열의 값을 하나하나 숫자로 바꿔 봐야 합니다. 앞이 0이든 공백이든 같은 숫자가 될 수 있으니, 정렬된 인덱스에서 한 자리를 찾아갈 수 없어요. 상수를 문자열로 주면 열은 그대로이고, 유일 키에서 한 행(`const`)으로 바로 갑니다.

**따옴표만 붙이면 안 됩니다.** 직접 세어 보면 이렇게 나와요.

| 조건                                     | 찾은 행 |
| ---------------------------------------- | ------- |
| `o_orderno = 123456` (숫자)              | 1       |
| `o_orderno = '123456'` (따옴표만)        | **0**   |
| `o_orderno = '0000123456'` (저장된 모양) | 1       |

숫자 비교는 `0000123456`을 123456으로 바꿔서 우연히 맞았던 거예요. 문자열 비교는 글자를 그대로 맞추니, 저장된 10자리 모양과 같아야 합니다. 그래서 고칠 때는 **타입과 모양 둘 다** 맞춥니다. 앱에서 `String.format("%010d", n)`처럼 모양을 맞춰 넘기거나, SQL에서 `LPAD('123456', 10, '0')`처럼 상수 쪽에서 맞춰요. 상수 쪽 함수는 한 번만 계산되니 인덱스를 막지 않습니다.

**반대 방향은 괜찮습니다.** `o_custkey`(INT)에 `'17081'`(문자열)을 넣으면 상수만 숫자로 바뀌어 `ref` / `idx_orders_cust_date`로 14행을 읽었어요.

**주의할 것:**
- 숫자로 비교하면 결과가 틀릴 수도 있습니다. 숫자 문자열이 16자리를 넘으면 실수로 바뀌면서 끝자리가 뭉개져, 다른 행과 같다고 판정될 수 있어요. `SELECT '12345678901234567' = 12345678901234568`을 돌려 보면 끝자리가 다른데도 1(같음)이 나옵니다. 둘 다 문자열로 비교하면 0이에요.
- MyBatis라면 파라미터의 Java 타입을 열 타입(String)에 맞추는 것이 바른 고침입니다. `#{orderNo}`에 `Long`을 넘기면 SQL에는 숫자로 들어갑니다.

</details>

## 할 수 있다

- [ ] 숫자처럼 생긴 문자열 열(주문번호 · 사번 · 우편번호 · `YYYYMMDD` 날짜)을 숫자와 비교하는 곳을 찾을 수 있다.
- [ ] `possible_keys`에는 있는데 `key`가 NULL일 때 `SHOW WARNINGS`로 이유를 볼 수 있다.
- [ ] 상수를 열의 타입과 저장된 모양 둘 다에 맞춰 고칠 수 있다.
- [ ] 숫자 열에 문자열 상수를 넣는 반대 방향은 인덱스를 막지 않는 이유를 말할 수 있다.

## 다음

[패턴 03](03-charset-join.md) — 문자셋이 다른 열끼리 조인하면 생기는 일.
