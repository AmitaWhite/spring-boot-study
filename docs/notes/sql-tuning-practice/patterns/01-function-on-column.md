# 패턴 01. 인덱스 열에 함수 쓰기 → 범위 조건으로

> [README](../README.md) · **01 함수** · [02 문자열과 숫자](02-string-vs-number.md) · [03 문자셋](03-charset-join.md) · [04 OR](04-or-to-union.md) · [05 IFNULL](05-ifnull-to-dynamic.md)

패턴 1 ~ 5는 공통점이 있습니다. **인덱스는 있는데, 조건을 쓰는 방식 때문에 옵티마이저가 그 인덱스를 못 씁니다.** 고치는 방향도 같아요. 인덱스 열은 가공하지 않고 그대로 두고, 바꿀 것은 상수 쪽에서 바꿉니다.

## 요구

> 1996년 3월에 들어온 주문이 몇 건이고, 금액 합계는 얼마인지 알려 주세요.

쓸 수 있는 것: `orders.o_orderdate`(DATE)에 인덱스 `idx_orders_date`가 있습니다.

## 1. 먼저 써 보기

아래를 펼치기 전에 직접 써 보세요. 파일로 저장해 두면 뒤에서 `check`로 맞춰 볼 수 있어요.

```bash
# 편집기로 /tmp/my01.sql 을 만들어 쿼리를 적습니다
# 접속해서 바로 돌려 봐도 됩니다
bash docs/notes/sql-tuning-practice/lab/lab.sh sql
```

## 2. 흔히 먼저 쓰는 쿼리

<details><summary>펼치기</summary>

"1996년 3월"을 그대로 옮기면 이렇게 쓰게 됩니다. 날짜를 `YYYYMM` 글자로 바꿔 비교해요.

```sql
SELECT COUNT(*) AS orders_n, SUM(o_totalprice) AS total
  FROM orders
 WHERE DATE_FORMAT(o_orderdate, '%Y%m') = '199603';
```

`YEAR(o_orderdate) = 1996 AND MONTH(o_orderdate) = 3`이나 `LEFT(o_orderdate, 7) = '1996-03'`도 같은 무리입니다. 이 쿼리는 [`lab/before/01.sql`](../lab/before/01.sql)에 있어요.

</details>

## 3. 예측해 보기

1. 결과는 맞을까요?
2. MySQL은 `idx_orders_date`를 쓸까요?
3. 읽은 행은 몇 개쯤일까요? 3월 주문 수(약 1만) / 전체 주문 수(75만) 중에서 골라 보세요.

## 4. 돌려 보고 문제 찾기

`check`에 고치기 전 쿼리를 넣으면, 답안과 나란히 숫자가 나옵니다.

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 01 \
  docs/notes/sql-tuning-practice/lab/before/01.sql
```

<details><summary>결과 펼치기</summary>

```text
패턴 01 — 결과: 같음 (행 순서까지)
  내 쿼리 : 1행 · 262.70 ms · 읽은 행 750000
  답안    : 1행 · 17.41 ms · 읽은 행 9510
```

결과는 맞지만 **75만 행을 다 읽었습니다.** 계획을 보면 이유가 보여요.

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh q "EXPLAIN
SELECT COUNT(*), SUM(o_totalprice) FROM orders
 WHERE DATE_FORMAT(o_orderdate, '%Y%m') = '199603'\G"
```

```text
*************************** 1. row ***************************
           id: 1
  select_type: SIMPLE
        table: orders
   partitions: NULL
         type: ALL
possible_keys: NULL
          key: NULL
      key_len: NULL
          ref: NULL
         rows: 744112
     filtered: 100.00
        Extra: Using where
```

`type: ALL`은 테이블 전체를 읽는다는 뜻이고, `possible_keys: NULL`은 쓸 수 있는 인덱스가 하나도 없다는 뜻입니다.

</details>

<details><summary>힌트 1</summary>

인덱스 `idx_orders_date`는 `o_orderdate` 값의 순서로 줄 서 있습니다. `DATE_FORMAT(o_orderdate, …)`의 결과도 그 순서로 줄 서 있을까요? MySQL은 그것을 알 수 있을까요?

</details>

<details><summary>힌트 2</summary>

"3월"을 열을 바꾸지 않고 말하면 어떻게 될까요? "3월 1일 이상, 4월 1일 미만"입니다.

</details>

## 5. 고쳐 보기

`/tmp/my01.sql`을 고친 뒤 맞춰 봅니다.

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 01 /tmp/my01.sql
```

결과가 "같음"이고, 읽은 행이 1만 행 안팎으로 줄면 성공이에요.

## 6. 답안

<details><summary>답안 펼치기</summary>

```sql
SELECT COUNT(*) AS orders_n, SUM(o_totalprice) AS total
  FROM orders
 WHERE o_orderdate >= '1996-03-01'
   AND o_orderdate <  '1996-04-01';
```

|           | 시간      | 읽은 행 | `type` / `key`              |
| --------- | --------- | ------- | --------------------------- |
| 고치기 전 | 262.70 ms | 750,000 | `ALL` / 없음                |
| 고친 후   | 17.41 ms  | 9,510   | `range` / `idx_orders_date` |

시간은 이 맥에서 잰 값이라 기계마다 다릅니다. 읽은 행은 거의 같게 나와요.

**왜 바뀌나:** 인덱스는 열의 값 그대로 정렬돼 있습니다. `DATE_FORMAT(o_orderdate, …)`는 그 값을 가공한 결과라서, MySQL은 이 결과가 인덱스에서 어디부터 어디까지인지 알 수 없어요. 그래서 75만 행에 함수를 하나씩 적용해 봅니다. 반면 `o_orderdate >= … AND o_orderdate < …`는 열이 그대로라, 인덱스에서 3월 1일 자리로 바로 가서 4월 1일 앞에서 멈춥니다.

**주의할 것:**
- 끝 조건은 `<= '1996-03-31'`보다 **`< '1996-04-01'`(다음 날 미만)**이 안전합니다. 열이 `DATETIME`이면 `<= '1996-03-31'`은 3월 31일 0시만 포함하고, 그날 낮의 주문을 놓쳐요. `< 다음 날`은 타입이 바뀌어도 그대로 맞습니다.
- 같은 원리로 `o_totalprice * 1.1 > 100000`은 `o_totalprice > 100000 / 1.1`로 바꿉니다. 계산을 상수 쪽으로 옮기는 거예요.
- 고친 쿼리도 17ms가 걸린 것은 `SUM(o_totalprice)` 때문에 인덱스로 찾은 9,510행마다 테이블 본체를 한 번씩 찾아가기 때문입니다. 이것까지 줄이는 방법은 패턴 15(커버링)에서 다룹니다.

</details>

## 더 해 보기

> 전화번호가 `25-`로 시작하는 고객(나라 번호 25)이 몇 명인지 세어 주세요. `customer.c_phone`에 인덱스 `idx_customer_phone`이 있습니다.

`LEFT(c_phone, 2) = '25'`로 쓰면 어떻게 될까요? 함수를 쓰지 않고 쓰는 방법을 찾아보세요. 이 문제는 답안 파일이 없으니 `EXPLAIN`과 `lab.sh q`로 직접 비교합니다.

<details><summary>답 펼치기</summary>

`c_phone LIKE '25-%'`입니다. 앞부분이 고정된 `LIKE`는 MySQL이 범위 조건으로 바꿔 인덱스에서 `25-` 자리부터 읽습니다. 이 맥에서 잰 값은 이렇습니다.

| 조건                      | 시간     | 읽은 행 | `type` / `key`                 |
| ------------------------- | -------- | ------- | ------------------------------ |
| `LEFT(c_phone, 2) = '25'` | 13.89 ms | 75,000  | `index` / `idx_customer_phone` |
| `c_phone LIKE '25-%'`     | 1.25 ms  | 2,942   | `range` / `idx_customer_phone` |

`LEFT` 쪽도 `key`에 인덱스 이름이 보이지만, `type: index`는 인덱스를 **처음부터 끝까지** 훑었다는 뜻이에요(75,000행). 인덱스가 테이블보다 작아서 고른 것일 뿐, 자리를 찾아간 것이 아닙니다. `key`만 보지 말고 `type`과 `rows`를 함께 보세요. `'%25'`처럼 앞이 `%`인 `LIKE`도 시작 자리를 알 수 없어 같은 처지가 됩니다.

</details>

## 할 수 있다

- [ ] `WHERE`에서 인덱스 열을 감싼 함수 · 계산을 찾을 수 있다.
- [ ] 날짜 조건을 "시작 이상, 다음 날(다음 달) 미만"의 범위로 바꿀 수 있다.
- [ ] `EXPLAIN`의 `type: ALL`과 `possible_keys: NULL`이 뜻하는 것을 말할 수 있다.
- [ ] 앞이 고정된 `LIKE`는 인덱스를 타고, 앞이 `%`이면 못 탄다는 것을 안다.

## 다음

[패턴 02](02-string-vs-number.md) — 문자열 열을 숫자와 비교하면 생기는 일.
