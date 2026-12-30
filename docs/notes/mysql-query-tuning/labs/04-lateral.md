# 04. LATERAL과 건수 비례 지연

> SQL 파일: [`sql/04_lateral.sql`](../sql/04_lateral.sql)
>
> 실제 증상: 기존 목록 쿼리에 "항목마다 최근 N건"을 LATERAL로 붙였더니,
> **목록 70건이면 0.8초, 1,700건이면 20초**가 걸렸다. 시간이 건수에 거의 정비례한다.
> 이 실습에서 그 증상을 재현하고(0.98초 / 24.3초), 원인을 짚고, 쿼리를 고쳐서 **0.13초**까지 줄인다.

## 이 실습의 모델

```text
기존 쿼리 : 상품 목록  product  WHERE product_id <= @n  (@n으로 건수 조절)
추가 부분 : 상품마다 최근 주문 3건  orders (상품당 약 250건)

SELECT p.*, r.*
FROM product p
JOIN LATERAL (
  SELECT ... FROM orders o
  WHERE o.product_id = p.product_id     ← 연결 컬럼 (바깥 행 값)
  ORDER BY o.order_date DESC            ← 정렬 컬럼
  LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;
```

> **LATERAL이란?** FROM 절의 서브쿼리(파생 테이블) 안에서 **앞에 나온 테이블의 컬럼을 참조**할 수 있게 해 주는 키워드다(MySQL 8.0.14+).
> "바깥 행마다 이 서브쿼리를 다시 돌려라"라는 뜻이 된다. Oracle 12c+의 `LATERAL`·`CROSS APPLY`, PostgreSQL의 `LATERAL`과 같은 개념이다.

## 먼저 예측해 보기

| #   | 질문                                                                                          |
| --- | --------------------------------------------------------------------------------------------- |
| Q1  | `@n = 70`일 때 EXPLAIN ANALYZE에서 안쪽 노드의 `loops`는?                                     |
| Q2  | 연결 컬럼 인덱스(B)만 있을 때 70 → 500 → 1,700건이면 시간은 몇 배씩?                          |
| Q3  | 연결 컬럼 인덱스가 없으면(A1) 70 · 500 · 1,700건은 각각 몇 초? 사례 수치와 비교하면?          |
| Q4  | `(product_id, order_date)` 인덱스를 만들면 1회 비용은 몇 분의 1이 될까? 만들기만 하면 끝일까? |
| Q5  | `ROW_NUMBER()` 버전은 LATERAL보다 빠를까 느릴까?                                              |

```bash
./mysql.sh < sql/04_lateral.sql     # 약 40초 (A1 1,700건이 24초)
```

---

## 1. 왜 건수에 비례하나 — `loops`

```text
바깥: product 70행
┌───────┐
│ p=1   │──▶ 안쪽 서브쿼리 실행 ①  orders에서 p=1의 최근 3건
│ p=2   │──▶ 안쪽 서브쿼리 실행 ②  orders에서 p=2의 최근 3건
│ ...   │        ...
│ p=70  │──▶ 안쪽 서브쿼리 실행 ⑦⓪
└───────┘
전체 시간 ≈ 기존 쿼리 시간 + 바깥 행 수 × (안쪽 1회 비용)
```

EXPLAIN ANALYZE에서 이렇게 보인다(B, 70건).

```text
-> Nested loop inner join  (actual time=0.938..54.5 rows=210 loops=1)
    -> Invalidate materialized tables (row from p)  (rows=70)
        -> Index range scan on p using PRIMARY  (rows=70)
    -> Table scan on r  (actual time=0.772..0.772 rows=3 loops=70)
        -> Materialize (invalidate on row from p)
             (actual time=0.77..0.77 rows=3 loops=70)
            -> Limit: 3 row(s)
                -> Sort: o.order_date DESC, limit input to 3 ...
                     (actual time=0.76..0.76 rows=3 loops=70)
                    -> Index lookup on o using idx_orders_product
                         (product_id=p.product_id)
                         (actual time=0.0898..0.709 rows=252 loops=70)
```

- `Materialize (invalidate on row from p)`: 바깥 `p`의 행이 바뀔 때마다 안쪽 결과를 버리고 **다시 만든다**.
- `loops=70`: 70번 다시 만들었다.
- 1회 비용 0.77ms × 70 ≈ 54ms. 맨 위 줄의 54.5ms와 맞는다.

**진단에서 먼저 볼 것: `loops` = 바깥 건수인 노드를 찾고, 그 노드의 1회 시간을 본다.**

## 2. 네 가지 경우 — 안쪽에서 몇 건을 읽느냐

| 경우 | 안쪽 orders의 인덱스                             | 1회 동작                                                   |
| ---- | ------------------------------------------------ | ---------------------------------------------------------- |
| A1   | 연결 컬럼 인덱스 없음, 날짜 인덱스만             | 최근 주문부터 거꾸로 훑다가 이 상품 주문이 3건 나오면 멈춤 |
| A2   | 쓸 인덱스가 전혀 없음                            | 매번 50만 건 풀 스캔 + 정렬                                |
| B    | `(product_id)` — 연결 컬럼만                     | 이 상품 주문 ~250건 읽고 정렬, 3건                         |
| C′   | `(product_id, order_date)` + ORDER BY 한 줄 수정 | 인덱스를 거꾸로 3건만 읽고 끝                              |

### 측정 결과

```text
                 70건     500건    1,700건   1회 비용   1회 읽는 행
──────────────  ───────  ───────  ────────  ─────────  ───────────
A1 날짜 역순     0.98초   6.57초   24.29초   약 14ms    약 5,900~6,500
A2 풀 스캔      (10건 1.76초, 30건 5.38초)   약 175ms   500,000
B  연결 컬럼     0.06초   0.40초    0.99초   0.6~0.8ms  약 250 + 정렬
C′ 복합+수정     0.02초   0.05초    0.13초   약 0.07ms  3
D  ROW_NUMBER    0.06초     -       1.36초   (반복 없음)
```

```text
1,700건 기준 (막대 하나 = 약 1초)
A1  ████████████████████████  24.29
B   █                          0.99
D   █▍                         1.36
C′  ▏                          0.13
```

- **A1이 사례의 증상과 거의 같다**(0.98초 / 24.3초 vs 0.8초 / 20초). 날짜 인덱스를 거꾸로 훑으며 "이 상품 주문이 3건 나올 때까지" 평균 6천 건을 읽는다.
- A1이 그나마 A2보다 나은 이유: 최근 순으로 훑으니 대개 6천 건 안에 3건이 나온다. 주문이 드문 상품이면 훨씬 오래 훑는다. 그래서 **데이터 분포에 따라 들쑥날쑥**하다.
- B는 매번 250건을 읽어 정렬한다. 70 → 500 → 1,700에 0.06 → 0.40 → 0.99초로 **정비례**한다.

## 3. 제안 인덱스 — 만들기만 하면 끝일까?

```sql
CREATE INDEX idx_orders_product_date ON orders (product_id, order_date);
```

상수 값으로 찾으면 기대대로 동작한다.

```text
WHERE o.product_id = 5 ORDER BY o.order_date DESC LIMIT 3;
-> Limit: 3 row(s)  (actual rows=3)
    -> Index lookup on o using idx_orders_product_date
         (product_id=5) (reverse)  (actual rows=3)
```

그런데 **LATERAL 안(바깥 행 값으로 찾기)에서는 Sort가 그대로 남았다.**

```text
-> Sort: o.order_date DESC, limit input to 3 row(s) per chunk
    -> Index lookup on o using idx_orders_product
         (product_id=p.product_id)  (actual rows=252 loops=70)
```

새 인덱스를 두고도 옛 `(product_id)` 인덱스로 250건을 읽어 정렬했다. `FORCE INDEX`를 줘도 Sort는 남았다.
MySQL 8.0 옵티마이저는 **바깥 참조로 찾을 때 "이 인덱스 순서가 곧 ORDER BY 순서"라는 것을 알아보지 못한다.**

### 고침: ORDER BY에 연결 컬럼을 붙인다 (쿼리 한 줄)

```sql
WHERE o.product_id = p.product_id
ORDER BY o.product_id DESC, o.order_date DESC   -- ← 이 줄만
LIMIT 3
```

`product_id`는 안쪽에서 어차피 한 값이라 **결과 순서는 똑같다.**
그런데 ORDER BY 모양이 인덱스 `(product_id, order_date)`와 같아져서 옵티마이저가 알아본다.

```text
-> Limit: 3 row(s)  (actual time=0.07..0.0707 rows=3 loops=1700)
    -> Index lookup on o using idx_orders_product_date
         (product_id=p.product_id) (reverse)
         (actual time=0.07..0.0704 rows=3 loops=1700)
```

Sort가 사라지고, 1회에 **3행**만 읽는다. 1,700건 0.99초(B) → **0.13초**.
A1(사례 상황)과 비교하면 24.29초 → 0.13초, **약 190배**다.

> **실무에서의 의미.** 인덱스 제안만으로는 효과가 없을 수 있다.
> 제안서에 **"인덱스 + 이 쿼리 수정"을 세트로**, 그리고 수정 전후 EXPLAIN ANALYZE를 함께 붙여야 한다.

## 4. ROW_NUMBER()로 바꾸면?

"그룹마다 상위 N건"은 윈도 함수로도 쓸 수 있다.

```sql
SELECT ...
FROM (
  SELECT o.*, ROW_NUMBER() OVER (PARTITION BY o.product_id
                                 ORDER BY o.order_date DESC) AS rn
  FROM orders o
  WHERE o.product_id <= @n          -- 바깥 조건을 안에서 먼저 걸었다
) x
JOIN product p ON p.product_id = x.product_id
WHERE x.rn <= 3;
```

```text
1,700건: 1.36초
-> Filter: (x.rn <= 3)  (actual rows=5100)
    -> Table scan on x  (actual rows=425090)
        -> Materialize  (actual time=1176..1176 rows=425090)
            -> Window aggregate: row_number() ...
                -> Sort: o.product_id, o.order_date DESC
                     (actual rows=425090)
                    -> Table scan on o  (actual rows=500000)
```

- 반복(loops)은 없다. 대신 **해당 상품의 주문 42만 건 전부에 번호를 매긴 뒤** 3건씩만 남긴다.
- 그룹당 250건 중 3건만 필요한 이 경우에는 불리하다(1.36초, B보다 느림).
- 70건일 때는 범위가 좁아서(`idx_orders_product` range, 17,627행) 0.06초.
- **언제 유리한가**: 그룹당 행이 적고 대부분을 쓸 때, 또는 안쪽에 쓸 인덱스가 없을 때(A2처럼 매번 풀 스캔하는 것보다 한 번 정렬이 낫다).

## 5. "기존 쿼리 탓인가, 내가 추가한 부분 탓인가" 가르는 절차

실제로 그대로 쓸 수 있는 순서다.

```text
1) 같은 조건 · 같은 건수로 "추가 부분을 뺀 원래 쿼리"를 잰다    → t0
2) 추가 부분을 넣은 쿼리를 잰다                                 → t1
   t1 - t0 이 대부분이면 추가 부분이 범인
3) 건수를 2~3단계로 바꿔(70 · 500 · 1700) t1을 잰다
   정비례하면 "바깥 행마다 반복되는" 부분이 있다
   기울기(늘어난 시간 ÷ 늘어난 건수) = 1회 비용
4) EXPLAIN ANALYZE에서 loops = 바깥 건수인 노드를 찾는다
5) 그 노드의 1회 비용을 줄인다
   - 안쪽 (연결 컬럼, 정렬 컬럼) 인덱스 제안 + ORDER BY 수정
   - ROW_NUMBER()로 반복 자체를 없애기 (그룹당 행이 적을 때)
   - 그 컬럼이 정말 행마다 필요한가 (화면·요구 재확인)
```

이 실습의 1,700건(B 상태):

```text
t0 원래 쿼리           0.00초  (actual 0.696ms)
t1 LATERAL 추가 후     0.95초  (loops=1700, 1회 0.55ms)
→ 추가 부분이 99.9%
```

기울기도 같은 결론이다. B에서 70 → 1,700건(+1,630)에 0.06 → 0.99초(+0.93초)면 1회 약 0.57ms다.

> 운영 DB에서 `EXPLAIN ANALYZE`를 돌리기 어렵다면 1~3단계는 **그냥 실행 시간**으로도 할 수 있다.
> 처음에는 작은 건수부터 시작한다. [01 실습 §5](01-explain.md#5-explain-analyze는-실제로-실행한다)의 주의 사항을 참고한다.

---

## 예측 채점

| #   | 답                                                                                                      |
| --- | ------------------------------------------------------------------------------------------------------- |
| Q1  | 70. 안쪽 노드 전부 `loops=70`                                                                           |
| Q2  | 0.06 → 0.40 → 0.99초. 건수에 정비례(약 7배, 약 2.5배)                                                   |
| Q3  | 0.98 / 6.57 / 24.29초. 사례의 0.8초 / 20초와 같은 모양                                                  |
| Q4  | 만들기만 해서는 Sort가 남는다(0.04초, 1회 250행). ORDER BY에 연결 컬럼을 붙여야 1회 3행, 1,700건 0.13초 |
| Q5  | 이 데이터에서는 느리다(1,700건 1.36초). 반복은 없지만 42만 건을 정렬한다                                |

## 다른 엔진에서는

| 엔진       | 같은 기능                                        | 참고                                                  |
| ---------- | ------------------------------------------------ | ----------------------------------------------------- |
| Oracle     | `CROSS APPLY` / `OUTER APPLY` / `LATERAL` (12c+) | 그 이전에는 스칼라 서브쿼리 또는 `ROW_NUMBER()`       |
| PostgreSQL | `LATERAL` (9.3+)                                 | 같은 구조. `Nested Loop` + `loops=N`으로 보인다       |
| SQL Server | `CROSS APPLY`                                    | 원조 격                                               |
| Impala     | 없음                                             | 분산 엔진이라 행 단위 반복이 맞지 않는다. 윈도 함수로 |

- "바깥 행마다 반복"은 LATERAL만의 문제가 아니다. **SELECT 절의 스칼라 서브쿼리**, **상관 서브쿼리**(`WHERE EXISTS (... 바깥 컬럼 ...)`), **행마다 부르는 사용자 함수**도 같은 모양(건수 비례)으로 느려진다. 진단법도 같다.
- PostgreSQL은 인덱스 `(product_id, order_date)`만 있으면 LATERAL 안에서도 대개 바로 `Index Scan Backward`를 고른다. 위 ORDER BY 우회는 MySQL 8.0 옵티마이저의 특성이다.

## 실제로 쓸 때

- [ ] 시간이 건수에 비례하면 → **반복되는 부분**(LATERAL, 스칼라 · 상관 서브쿼리, 함수)을 찾는다
- [ ] t0 / t1 / 건수 2~3단계 측정값을 표로 만든다. 그것만으로 "내가 추가한 부분이 원인"이라는 근거가 된다
- [ ] 인덱스를 제안할 때는 **(연결 컬럼, 정렬 컬럼)** 순서로, **쿼리 수정과 세트로**, 전후 EXPLAIN을 첨부한다
- [ ] 제안서 예시:

```text
[인덱스 제안] orders (product_id, order_date)
- 대상 쿼리: 상품 목록 + 상품별 최근 주문 3건 (LATERAL)
- 현재: 목록 1,700건 24.3초. 안쪽이 1,700회 반복, 1회 약 6천 행
- 제안 후(개발 DB 검증): 0.13초. 1회 3행, 정렬 없음
- 쿼리 수정 동반: ORDER BY o.product_id DESC, o.order_date DESC
- 영향: 인덱스 크기 12.5MB(개발 DB 실측, 50만 건),
        INSERT 시 B+Tree 하나 추가 갱신
- 기존 (product_id) 인덱스는 새 인덱스의 앞부분과 겹치므로 정리 후보
```
