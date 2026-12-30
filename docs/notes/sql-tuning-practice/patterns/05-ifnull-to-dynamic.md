# 패턴 05. IFNULL로 쓴 선택 조건 → 동적 SQL

> [README](../README.md) · [01 함수](01-function-on-column.md) · [02 문자열과 숫자](02-string-vs-number.md) · [03 문자셋](03-charset-join.md) · [04 OR](04-or-to-union.md) · **05 IFNULL**

## 요구

> 주문 검색 화면입니다. 고객 번호 · 주문 상태 · 시작일을 받는데, 비어 있는 칸은 조건에서 빼 주세요. 결과는 최근 주문부터 50건입니다(같은 날이면 주문 키가 큰 것부터).
>
> 이번 검색: 고객 번호 **17081**, 주문 상태 **비움**, 시작일 **1996-01-01**

쓸 수 있는 것: `orders(o_custkey, o_orderdate)`에 `idx_orders_cust_date`, `orders(o_orderdate)`에 `idx_orders_date`, `orders(o_orderstatus, o_orderdate)`에 `idx_orders_status_date`가 있습니다. 돌려주는 열은 `o_orderkey, o_orderno, o_orderstatus, o_orderdate, o_totalprice`예요.

## 1. 먼저 써 보기

화면의 칸이 비었을 수도 있다는 점을 생각하면서 `/tmp/my05.sql`에 써 보세요. 이번 검색값을 넣은 SQL 한 문장이면 됩니다.

## 2. 흔히 먼저 쓰는 쿼리

<details><summary>펼치기</summary>

"값이 없으면 자기 자신과 비교해서 조건을 없앤다"는 방식입니다. SQL 하나로 모든 경우를 처리할 수 있어서 자주 보여요. Oracle의 `NVL` 습관이 넘어온 코드에서 흔합니다.

```sql
SELECT o_orderkey, o_orderno, o_orderstatus, o_orderdate, o_totalprice
  FROM orders
 WHERE o_custkey     = IFNULL(17081, o_custkey)
   AND o_orderstatus = IFNULL(NULL,  o_orderstatus)
   AND o_orderdate  >= '1996-01-01'
 ORDER BY o_orderdate DESC, o_orderkey DESC
 LIMIT 50;
```

앱에서는 `17081` · `NULL` 자리에 파라미터(`#{custKey}`, `#{status}`)가 들어갑니다. 이 쿼리는 [`lab/before/05.sql`](../lab/before/05.sql)에 있어요.

</details>

## 3. 예측해 보기

1. MySQL은 `idx_orders_cust_date`를 쓸까요? 고객 번호가 주어졌으니 쓸 것 같지 않나요?
2. 고객 17081의 1996년 이후 주문은 6건뿐입니다. `LIMIT 50`을 다 못 채우면 MySQL은 어디까지 읽을까요?
3. 고객 번호 칸도 비우면(`IFNULL(NULL, o_custkey)`), "조건 없음"과 결과가 같을까요?

## 4. 돌려 보고 문제 찾기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 05 \
  docs/notes/sql-tuning-practice/lab/before/05.sql
```

<details><summary>결과 펼치기</summary>

```text
패턴 05 — 결과: 같음 (행 순서까지)
  내 쿼리 : 6행 · 577.87 ms · 읽은 행 295092
  답안    : 6행 · 0.33 ms · 읽은 행 6
```

```text
*************************** 1. row ***************************
           id: 1
  select_type: SIMPLE
        table: orders
   partitions: NULL
         type: range
possible_keys: idx_orders_date
          key: idx_orders_date
      key_len: 3
          ref: NULL
         rows: 372056
     filtered: 1.00
        Extra: Using index condition; Using where; Backward index scan
```

`possible_keys`에 `idx_orders_cust_date`가 **아예 없습니다.** MySQL은 날짜 인덱스를 거꾸로(`Backward index scan`) 훑으면서 행마다 고객 번호를 확인했어요. 50건을 채우면 멈출 텐데, 이 고객의 주문은 6건뿐이라 끝까지 갔습니다. 1996년 이후 주문은 모두 295,092건으로, 읽은 행과 같아요.

</details>

<details><summary>힌트 1</summary>

`o_custkey = IFNULL(17081, o_custkey)`의 오른쪽을 보세요. 열(`o_custkey`)이 섞여 있습니다. 옵티마이저 눈에 이것이 "`o_custkey = 상수`"로 보일까요?

</details>

<details><summary>힌트 2</summary>

이번 검색에서 값이 들어온 칸은 고객 번호와 시작일뿐입니다. 비어 있는 칸의 조건은 SQL에 **아예 쓰지 않으면** 어떨까요? 앱에서 칸마다 조건을 붙였다 뗐다 하는 방식을 동적 SQL이라고 부릅니다.

</details>

## 5. 고쳐 보기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 05 /tmp/my05.sql
```

"같음"이고 읽은 행이 6이면 성공이에요.

## 6. 답안

<details><summary>답안 펼치기</summary>

```sql
SELECT o_orderkey, o_orderno, o_orderstatus, o_orderdate, o_totalprice
  FROM orders
 WHERE o_custkey    = 17081
   AND o_orderdate >= '1996-01-01'
 ORDER BY o_orderdate DESC, o_orderkey DESC
 LIMIT 50;
```

MyBatis로는 이렇게 씁니다. 값이 있는 칸만 조건이 붙어요.

```xml
<select id="searchOrders" resultType="Order">
  SELECT o_orderkey, o_orderno, o_orderstatus, o_orderdate, o_totalprice
    FROM orders
  <where>
    <if test="custKey != null">AND o_custkey = #{custKey}</if>
    <if test="status != null">AND o_orderstatus = #{status}</if>
    <if test="fromDate != null">AND o_orderdate &gt;= #{fromDate}</if>
  </where>
   ORDER BY o_orderdate DESC, o_orderkey DESC
   LIMIT 50
</select>
```

|           | 시간      | 읽은 행 | `type` / `key`                                                |
| --------- | --------- | ------- | ------------------------------------------------------------- |
| 고치기 전 | 577.87 ms | 295,092 | `range` / `idx_orders_date` (1996년 이후를 거꾸로 전부)       |
| 고친 후   | 0.33 ms   | 6       | `range` / `idx_orders_cust_date` (고객 17081의 1996년 이후만) |

**왜 바뀌나:** `o_custkey = IFNULL(17081, o_custkey)`는 오른쪽에 열이 섞여 있어서, 옵티마이저가 "`o_custkey = 상수`"로 보지 못합니다. 그래서 `(o_custkey, o_orderdate)` 인덱스가 후보에서 빠졌어요. 고친 쿼리는 고객 번호가 상수라서, 인덱스에서 "고객 17081, 1996-01-01 이후" 구간만 거꾸로 읽고 끝납니다. 정렬도 인덱스 순서 그대로라 따로 하지 않아요.

**결과가 틀리기도 합니다.** 고객 번호 칸까지 비우면 조건은 `o_custkey = o_custkey`가 됩니다. 그런데 `o_custkey`가 NULL인 비회원 주문은 `NULL = NULL`이 참이 아니라서 빠져요. 1998년 7월 이후 주문으로 세어 보면 이렇습니다.

| 조건                                              | 행 수  |
| ------------------------------------------------- | ------ |
| 날짜 조건만                                       | 10,315 |
| 날짜 조건 + `o_custkey = IFNULL(NULL, o_custkey)` | 10,025 |

비회원 주문 290건이 오류 없이 사라졌습니다. "조건 없음"을 뜻했는데 결과가 줄어든 거예요. 패턴 06(`NOT IN`)에서 NULL 때문에 생기는 일을 하나 더 봅니다.

**`(값 IS NULL OR 열 = 값)` 모양은 이 실험에서는 괜찮았습니다.** 같은 검색을 아래처럼 쓰면 `check`가 "같음", 0.35 ms, 읽은 행 6으로 답안과 같았어요. MySQL이 상수 부분(`17081 IS NULL`)을 먼저 계산해 조건을 정리하기 때문입니다. `EXPLAIN` 뒤 `SHOW WARNINGS`로 MySQL이 다시 쓴 쿼리를 보면, `WHERE`에 `o_custkey = 17081`과 날짜 조건만 남아 있어요. 다만 이 측정은 값을 SQL에 글자로 넣었을 때입니다. 앱에서 바인딩할 때도 같은지는 자기 환경에서 `EXPLAIN`으로 확인하세요.

```sql
 WHERE (17081 IS NULL OR o_custkey = 17081)
   AND (NULL IS NULL OR o_orderstatus = NULL)
   AND o_orderdate >= '1996-01-01'
```

그래도 칸이 많아지면 계획을 읽기 어려워지고, 비회원 주문처럼 NULL이 섞인 열에서는 결과를 따로 따져 봐야 합니다. 동적 SQL이 가장 분명해요.

</details>

## 할 수 있다

- [ ] `열 = IFNULL(값, 열)`, `열 = COALESCE(값, 열)` 모양을 찾고, 인덱스를 막는 이유를 말할 수 있다.
- [ ] 같은 모양이 NULL이 있는 열에서 결과를 줄인다는 것을 숫자로 보일 수 있다.
- [ ] MyBatis `<where>` · `<if>`로 값이 있는 조건만 붙이는 동적 SQL을 쓸 수 있다.
- [ ] `LIMIT`을 다 못 채우는 검색이 인덱스를 끝까지 읽게 되는 이유를 말할 수 있다.

## 다음

패턴 1 ~ 5는 여기까지입니다. [패턴 06](06-not-in-null.md)부터는 서브쿼리 · 그룹별 1건 · 페이징을 다룹니다.
