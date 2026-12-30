# 패턴 15. SELECT * → 필요한 열만 (커버링)

> [README](../README.md) · [11 COUNT](11-count-to-exists.md) · [12 정렬과 조인 순서](12-join-order-for-sort.md) · [13 먼저 집계](13-aggregate-first.md) · [14 파생 테이블](14-derived-pushdown.md) · **15 커버링**

## 요구

> 고객 1 ~ 15,000번의 1997년 이후 주문 목록을 내려받기 파일로 만들어 주세요. 파일에 쓰는 열은 **주문 키 · 고객 번호 · 주문일** 세 개뿐입니다. 고객 번호 → 주문일 → 주문 키 순으로 정렬해요.

쓸 수 있는 것: `orders(o_custkey, o_orderdate)`에 `idx_orders_cust_date`가 있습니다.

## 1. 먼저 써 보기

`/tmp/my15.sql`에 직접 써 보세요.

## 2. 흔히 먼저 쓰는 쿼리

<details><summary>펼치기</summary>

목록 쿼리를 다른 화면에서 복사해 오면 `SELECT *`가 그대로 남아 있곤 합니다. MyBatis의 `resultMap`이 모든 열을 받게 되어 있는 경우도 같아요.

```sql
SELECT *
  FROM orders
 WHERE o_custkey BETWEEN 1 AND 15000
   AND o_orderdate >= '1997-01-01'
 ORDER BY o_custkey, o_orderdate, o_orderkey;
```

이 쿼리는 [`lab/before/15.sql`](../lab/before/15.sql)에 있어요.

</details>

## 3. 예측해 보기

결과는 35,082행입니다.

1. MySQL은 `idx_orders_cust_date`를 쓸까요?
2. `SELECT *`를 세 열로 바꾸면 무엇이 달라질까요?

## 4. 돌려 보고 문제 찾기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 15 \
  docs/notes/sql-tuning-practice/lab/before/15.sql
```

<details><summary>결과 펼치기</summary>

```text
패턴 15 — 결과: 다름 — 결과가 틀렸습니다
  내 쿼리 : 35082행 · 410.61 ms · 읽은 행 785082
  답안    : 35082행 · 44.26 ms · 읽은 행 146009
```

**"다름"은 열 수가 달라서입니다.** `SELECT *`는 열 열 개를, 답안은 세 개를 돌려줘요. 이번 패턴은 행 수와 시간 · 읽은 행을 비교합니다. 결과 열의 모양이 바뀐다는 것 자체가, `SELECT *`가 화면이 쓰지 않는 것까지 가져온다는 표시이기도 해요.

계획은 `type: ALL`, `Extra: Using where; Using filesort`입니다. 인덱스가 있는데도 테이블 75만 행을 다 읽고 따로 정렬했어요. 읽은 행 785,082는 75만 행에 결과 35,082행을 더한 값과 같습니다.

</details>

<details><summary>힌트 1</summary>

InnoDB의 보조 인덱스에는 인덱스 열과 기본 키가 들어 있습니다. `idx_orders_cust_date`에는 어떤 열이 들어 있을까요? 요구한 세 열과 비교해 보세요.

</details>

<details><summary>힌트 2</summary>

인덱스에 없는 열이 하나라도 필요하면, 인덱스에서 찾은 행마다 기본 키로 테이블 본체를 찾아가야 합니다. 3만 5천 번 찾아가느니 통째로 읽겠다고 옵티마이저가 판단한 거예요.

</details>

## 5. 고쳐 보기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 15 /tmp/my15.sql
```

"같음"이면 성공이에요.

## 6. 답안

<details><summary>답안 펼치기</summary>

```sql
SELECT o_orderkey, o_custkey, o_orderdate
  FROM orders
 WHERE o_custkey BETWEEN 1 AND 15000
   AND o_orderdate >= '1997-01-01'
 ORDER BY o_custkey, o_orderdate, o_orderkey;
```

| 읽는 열                     | 시간      | 읽은 행 | `type` / `Extra`                      |
| --------------------------- | --------- | ------- | ------------------------------------- |
| `*` (10열)                  | 410.61 ms | 785,082 | `ALL` / `Using where; Using filesort` |
| 세 열 + `o_totalprice` 하나 | 238.40 ms | 785,082 | `ALL` (같음)                          |
| 세 열 (답안)                | 44.26 ms  | 146,009 | `range` / `Using where; Using index`  |

**왜 바뀌나:** `idx_orders_cust_date`에는 `o_custkey`, `o_orderdate`와 기본 키 `o_orderkey`가 들어 있습니다. 요구한 세 열이 모두 인덱스에 있으니 테이블 본체를 찾아갈 필요가 없어요. 이것을 **커버링 인덱스**라고 하고, `EXPLAIN`의 `Using index`가 그 표시입니다. 정렬도 인덱스 순서 그대로라 `filesort`가 없어요.

답안의 읽은 행 146,009는 고객 1 ~ 15,000번의 주문을 인덱스에서 모두 훑은 몫입니다. `o_orderdate >= '1997-01-01'`은 범위 조건(`o_custkey BETWEEN …`) 뒤의 열이라, 인덱스로 범위를 좁히지 못하고 훑으면서 걸러요. 그래도 인덱스만 읽으니 빠릅니다.

**열 하나만 더해도 커버링이 깨집니다.** 표의 둘째 줄처럼 `o_totalprice` 하나를 더하면 다시 테이블 전체를 읽어요. "혹시 쓸지 몰라서" 넣은 열이 계획을 바꿉니다.

**범위가 좁으면 차이가 작습니다.** 고객 1 ~ 3,000번(결과 6,967행)으로 재면 `SELECT *`도 인덱스를 써서 23.5 ms, 세 열은 8.9 ms였어요. 옵티마이저는 찾아갈 행이 많아질수록 통째로 읽는 쪽으로 넘어갑니다.

**주의할 것:**
- 커버링은 "이 쿼리가 실제로 쓰는 열이 무엇인가"부터 따지는 습관에서 나옵니다. `resultMap`에 쓰지 않는 열을 습관처럼 넣고 있지 않은지 봅니다.
- 화면에 꼭 필요한 열이 인덱스에 없으면, 그 열을 인덱스 뒤에 붙이자고 제안할 수 있습니다. 인덱스가 커지고 쓰기 비용이 늘어나니 [체크리스트의 인덱스 제안](../checklist.md#2-dba에게-인덱스-제안하기) 순서로 숫자를 들고 갑니다.

</details>

## 할 수 있다

- [ ] 보조 인덱스에 어떤 열이 들어 있는지(인덱스 열 + 기본 키) 말할 수 있다.
- [ ] `EXPLAIN`의 `Using index`로 커버링인지 확인할 수 있다.
- [ ] 열 하나가 커버링을 깨고 계획을 바꾸는 것을 숫자로 보일 수 있다.

## 다음

15가지 패턴은 여기까지입니다. [체크리스트](../checklist.md)에서 느린 쿼리를 받았을 때 보는 순서와, SQL로 안 될 때 인덱스를 제안하는 방법을 정리합니다.
