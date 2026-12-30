# 패턴 10. 큰 OFFSET → 키셋 페이징

> [README](../README.md) · [06 NOT IN](06-not-in-null.md) · [07 DISTINCT](07-distinct-to-exists.md) · [08 스칼라 서브쿼리](08-scalar-subquery.md) · [09 그룹별 1건](09-latest-per-group.md) · **10 페이징**

## 요구

> 최근 주문 목록 화면입니다. 주문일 내림차순, 같은 날이면 주문 키 내림차순으로 한 페이지에 20건씩 보여 줍니다. 사용자가 25,001번째 페이지를 열었어요. 주문 키 · 주문번호 · 주문일 · 금액이 필요합니다.
>
> 바로 앞 페이지(25,000번째)의 마지막 행은 주문일 `1994-03-16`, 주문 키 `1037413`이었습니다.

쓸 수 있는 것: `orders(o_orderdate)`에 `idx_orders_date`가 있습니다. InnoDB의 보조 인덱스는 끝에 기본 키(`o_orderkey`)를 함께 담고 있어서, 이 인덱스는 `(o_orderdate, o_orderkey)` 순서로 줄 서 있는 셈이에요.

## 1. 먼저 써 보기

`/tmp/my10.sql`에 직접 써 보세요. 앞 페이지의 마지막 행을 쓸 수 있다는 점이 단서예요.

## 2. 흔히 먼저 쓰는 쿼리

<details><summary>펼치기</summary>

페이지 번호로 건너뛸 행 수를 계산합니다. (25,001 − 1) × 20 = 500,000이에요.

```sql
SELECT o_orderkey, o_orderno, o_orderdate, o_totalprice
  FROM orders
 ORDER BY o_orderdate DESC, o_orderkey DESC
 LIMIT 500000, 20;
```

이 쿼리는 [`lab/before/10.sql`](../lab/before/10.sql)에 있어요.

</details>

## 3. 예측해 보기

1. 20행을 돌려주려고 몇 행을 읽을까요?
2. 첫 페이지(`LIMIT 0, 20`)와 비교하면 얼마나 느릴까요?

## 4. 돌려 보고 문제 찾기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 10 \
  docs/notes/sql-tuning-practice/lab/before/10.sql
```

<details><summary>결과 펼치기</summary>

```text
패턴 10 — 결과: 같음 (행 순서까지)
  내 쿼리 : 20행 · 479.02 ms · 읽은 행 1250020
  답안    : 20행 · 0.61 ms · 읽은 행 20
```

20행을 위해 **125만 행**을 다뤘습니다. 같은 쿼리의 첫 페이지(`LIMIT 0, 20`)는 인덱스를 거꾸로 20건만 읽어 0.2 ms 안팎, 읽은 행 20이었어요. `EXPLAIN`을 보면 옵티마이저는 인덱스를 쓰지 않았어요.

```text
*************************** 1. row ***************************
  select_type: SIMPLE
        table: orders
         type: ALL
          key: NULL
         rows: 744112
        Extra: Using filesort
```

(`EXPLAIN … \G` 결과에서 다섯 줄만 남겼습니다.)

`OFFSET`은 건너뛸 행도 모두 읽어야 합니다. 인덱스를 거꾸로 50만 행 따라가며 행마다 본문을 찾아가느니, 테이블 75만 행을 통째로 읽어 정렬하는 편이 낫다고 본 거예요. 읽은 행 1,250,020은 테이블 75만 행에, 정렬해서 앞에서부터 꺼낸 500,020행을 더한 값과 같습니다.

</details>

<details><summary>힌트 1</summary>

앞 페이지의 마지막 행을 알고 있습니다. "그 행 **다음부터** 20건"이라고 말하면, 앞의 50만 행을 읽을 필요가 있을까요?

</details>

<details><summary>힌트 2</summary>

"다음"은 정렬 순서로 정의됩니다. 날짜가 더 이르거나, **날짜가 같으면서** 주문 키가 더 작은 행이에요. 날짜만 쓰면 `1994-03-16`의 남은 주문을 건너뜁니다.

</details>

## 5. 고쳐 보기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 10 /tmp/my10.sql
```

"같음"이고 읽은 행이 20 안팎이면 성공이에요.

## 6. 답안

<details><summary>답안 펼치기</summary>

```sql
SELECT o_orderkey, o_orderno, o_orderdate, o_totalprice
  FROM orders
 WHERE o_orderdate < '1994-03-16'
    OR (o_orderdate = '1994-03-16' AND o_orderkey < 1037413)
 ORDER BY o_orderdate DESC, o_orderkey DESC
 LIMIT 20;
```

| 쓰는 법                                                        | 결과     | 시간      | 읽은 행                  |
| -------------------------------------------------------------- | -------- | --------- | ------------------------ |
| `LIMIT 500000, 20`                                             | 맞음     | 479.02 ms | 1,250,020                |
| 지연 조인 (아래)                                               | 맞음     | 123.29 ms | 60 (세지 못한 일이 있음) |
| 키셋 (답안)                                                    | 맞음     | 0.61 ms   | 20                       |
| 키셋을 `(o_orderdate, o_orderkey) < ('1994-03-16', 1037413)`로 | 맞음     | 899.90 ms | 500,020                  |
| 키셋을 `o_orderdate < '1994-03-16'`만으로                      | **틀림** | 3.81 ms   | 20                       |

**왜 빨라지나:** 키셋 페이징(keyset pagination)은 "어디서부터"를 인덱스의 값으로 알려 줍니다. MySQL은 `idx_orders_date`에서 `(1994-03-16, 1037413)` 자리로 바로 가서 거꾸로 20건만 읽어요(`range`, `Backward index scan`).

**행 생성자는 조심합니다.** `(a, b) < (x, y)`는 짧고 뜻도 같지만, 이 데이터에서는 범위로 쓰이지 않았어요. `EXPLAIN`을 보면 `type: index`로 인덱스를 처음부터 훑으며 조건을 확인했고, 50만 행을 읽어 0.9초가 걸렸습니다. `a < x OR (a = x AND b < y)`로 풀어 써야 합니다.

**정렬 키는 유일해야 합니다.** 날짜만으로 키셋을 만들면 `1994-03-16`의 주문 337건 중 앞 페이지에 다 나오지 못한 것들을 건너뛰어, 결과가 틀립니다. 그래서 주문 키를 뒤에 붙여 줄 세우는 순서를 하나로 정했어요.

**지연 조인(deferred join):** 페이지 번호로 바로 가야 하는 화면이라면, 건너뛰는 일을 인덱스 안에서만 하게 만들 수 있습니다.

```sql
SELECT o.o_orderkey, o.o_orderno, o.o_orderdate, o.o_totalprice
  FROM (SELECT o_orderkey FROM orders
         ORDER BY o_orderdate DESC, o_orderkey DESC
         LIMIT 500000, 20) k
  JOIN orders o ON o.o_orderkey = k.o_orderkey
 ORDER BY o.o_orderdate DESC, o.o_orderkey DESC;
```

안쪽은 주문 키만 필요해서 인덱스만 50만 행 훑고(`Using index`), 본문은 20건만 찾아갑니다. 123 ms로 네 배쯤 빨라졌지만 여전히 50만 행을 지나가요. 읽은 행이 60으로 나온 것은 파생 테이블 안에서 읽은 행이 `ROWS_EXAMINED`에 들어가지 않기 때문입니다([02 세팅 6절](../tutorial/02-setup.md#6-checksh-쓰는-법)). `EXPLAIN`의 `DERIVED` 줄에 `rows: 500020`이 보여요.

**키셋의 한계:** "25,001번째 페이지로 바로 가기"는 할 수 없습니다. 앞 페이지의 마지막 값을 알아야 하니까요. "다음" 버튼, 무한 스크롤, 대량 내려받기 · 일괄 처리에 맞습니다. 페이지 번호가 꼭 필요하면 지연 조인이 현실적인 타협이에요.

</details>

## 할 수 있다

- [ ] 큰 `OFFSET`이 건너뛸 행을 모두 읽는다는 것을 읽은 행으로 보일 수 있다.
- [ ] 앞 페이지의 마지막 값으로 키셋 조건을 `a < x OR (a = x AND b < y)` 모양으로 쓸 수 있다.
- [ ] 정렬 키가 유일하지 않으면 키셋이 행을 빠뜨리는 이유를 말할 수 있다.
- [ ] 페이지 번호가 필요한 화면에서 지연 조인을 쓸 수 있다.

## 다음

패턴 6 ~ 10은 여기까지입니다. 패턴 11 ~ 15(존재 확인 · 정렬 · 집계 · 파생 테이블 · 읽는 열)는 다음 묶음에서 이어져요.
