# 03. 인덱스를 못 타는 쿼리 패턴과 고쳐 쓰기

> SQL 파일: [`sql/03_index_killers.sql`](../sql/03_index_killers.sql)
>
> 인덱스가 **있는데도** 못 쓰는 경우가 실제로 가장 흔하다. 그리고 대부분 **쿼리만 고치면** 해결된다.
> 인덱스를 만들 권한이 없을 때 가장 먼저 쓸 수 있는 무기다.

## 공통 원리 하나

```text
 idx_orders_date (order_date 원래 값으로 정렬)
 ┌─────────────────────────────────────────────────────┐
 │ 2025-06-14 23:58 │ 2025-06-15 00:03 │ ... │ 06-16 ..│
 └─────────────────────────────────────────────────────┘
        ▲ order_date >= '06-15' AND < '06-16'
        │ → 정렬을 써서 "시작점 찾고 끝날 때까지" 읽기 가능

 DATE(order_date) = '2025-06-15'
   → 인덱스는 DATE()를 씌운 값으로 정렬돼 있지 않다
   → 항목마다 DATE()를 계산해 봐야 함 = 전부 읽기
```

**인덱스는 컬럼의 "원래 값"으로 정렬돼 있다.**
컬럼을 가공하거나(함수 · 연산), 다른 타입이나 문자셋으로 바꿔서 비교하면 그 정렬을 쓸 수 없다.
그래서 고칠 때는 **컬럼은 그대로 두고 상수 쪽을 바꾼다.**

## 먼저 예측해 보기

| #   | 질문                                                                                  |
| --- | ------------------------------------------------------------------------------------- |
| Q1  | `DATE(order_date) = '2025-06-15'`는 인덱스를 탈까?                                    |
| Q2  | 문자 컬럼 `phone`에 숫자 `01071974160`을 비교하면? 결과는 맞을까?                     |
|     | 반대로 숫자 컬럼 `customer_id`에 문자 `'777'`을 비교하면?                             |
| Q3  | 문자셋이 다른 두 테이블을 조인하면 어느 쪽 인덱스가 죽을까? 조인 방향을 바꾸면?       |
| Q4  | `LIKE 'ORD20251201%'`와 `LIKE '%0012345'`는 각각?                                     |
| Q5  | 인덱스가 각각 있는 두 컬럼을 OR로 묶으면? 한쪽만 있으면? 다른 테이블 컬럼끼리 OR이면? |

```bash
./mysql.sh < sql/03_index_killers.sql
```

---

## 패턴 1. 컬럼에 함수를 씌운다

```text
WHERE ...                                type   rows     시간
---------------------------------------  -----  -------  -----
DATE(order_date) = '2025-06-15'          index  498138   0.15초
order_date >= '2025-06-15'
  AND order_date < '2025-06-16'          range     475   0.01초
YEAR(order_date)=2025 AND MONTH(..)=6    index  498138
order_date >= '2025-06-01'
  AND order_date < '2025-07-01'          range   24990
SUBSTR(phone, 1, 7) = '0107197'          ALL     20091
phone LIKE '0107197%'                    range       2
```

- `type=index`가 나온 이유는 `COUNT(*)`라서 날짜 인덱스만 처음부터 끝까지 읽으면 됐기 때문이다(커버링 풀 스캔). `SELECT *`였다면 `ALL`이다.
- **반열린 구간** `>= 시작 AND < 다음날`이 정석이다.
  `BETWEEN '06-15' AND '06-15 23:59:59'`는 소수점 초(`DATETIME(3)` 등)가 있으면 경계가 샌다.
- 앞부분 자르기(`SUBSTR(col, 1, n)`)는 `LIKE '접두어%'`로 바꾸면 range가 된다.

### 쿼리를 못 고칠 때 — 함수 인덱스(8.0.13+)

```sql
CREATE INDEX idx_orders_day ON orders ((DATE(order_date)));
-- 괄호 두 겹 필수
```

```text
DATE(order_date) = '2025-06-15'   →  ref  idx_orders_day  rows 475
```

**쿼리에 쓴 식과 인덱스 식이 글자 그대로 같아야** 쓰인다(패턴 5에서 다시 확인한다).
인덱스를 직접 만들 수 없다면 이것이 "제안 인덱스"다. 쿼리를 고칠 수 있다면 그쪽이 먼저다.

## 패턴 2. 타입이 다른 값과 비교한다 (암묵적 형 변환)

```text
WHERE ...                   type  key                  rows
--------------------------  ----  -------------------  -----
phone = 01071974160 (숫자)  ALL   NULL                 20091
phone = '01071974160'       ref   idx_customer_phone       1
customer_id = '777' (문자)  ref   idx_orders_customer     31
```

```text
SHOW WARNINGS;
Warning 1739  Cannot use ref access on index 'idx_customer_phone'
              due to type or collation conversion on field 'phone'
```

- **문자 컬럼 = 숫자** → MySQL은 둘 다 **숫자(실수)로 바꿔서** 비교한다.
  컬럼 쪽을 바꾸니 인덱스를 쓰지 못한다. 경고 1739가 증거다.
- **숫자 컬럼 = 문자** → 상수 `'777'`만 숫자로 바뀐다. 컬럼은 그대로라서 문제없다.
- 방향을 외우기보다 **EXPLAIN 후 `SHOW WARNINGS`에서 1739를 찾는 습관**을 들이자.

### 성능만의 문제가 아니다 — 결과가 틀린다

```text
SELECT '010-1234-5678' = 10       → 1 (참!)
SELECT '01012345678' = 1012345678 → 1 (참!)
```

문자열을 숫자로 바꿀 때 MySQL은 앞에서부터 숫자로 읽을 수 있는 데까지만 읽는다.
`'010-1234-5678'` → `10`, `'01012345678'` → `1012345678`(앞자리 0이 사라진다).
그래서 **엉뚱한 행이 함께 나올 수 있다.** 전화번호 · 우편번호 · 코드값처럼 숫자로 보이는 문자 컬럼에서 자주 터진다.

## 패턴 3. 콜레이션·문자셋이 다른 컬럼끼리 조인

### 3-1. 같은 utf8mb4, 콜레이션만 다르다 → 에러

```text
customer.customer_code   utf8mb4_0900_ai_ci
t_collate.customer_code  utf8mb4_general_ci

SELECT ... JOIN t_collate t ON t.customer_code = c.customer_code;
ERROR 1267: Illegal mix of collations
```

`COLLATE`로 맞추면 에러는 사라진다. 하지만 **`COLLATE`를 붙인 쪽의 인덱스는 죽는다.**

```text
ON t.code = c.code COLLATE general_ci   ← c를 변환
  c  index   (c를 전부 훑음)
  t  eq_ref  PRIMARY  ref=func

ON t.code COLLATE 0900_ai_ci = c.code   ← t를 변환
  t  index   (t를 전부 훑음)
  c  eq_ref  uk_customer_code  ref=func
```

옵티마이저는 **변환된 쪽을 바깥(드라이빙)으로 돌려서 전부 읽고, 변환되지 않은 쪽의 인덱스로 찾아 들어가는** 계획을 짠다.
`ref=func`는 "식의 결과값으로 찾는다"는 뜻이다.

### 3-2. utf8mb3(옛 utf8) 레거시 테이블과 조인 → 티 나지 않게 느려진다

에러가 나지 않아서 더 위험한 경우다. 오래된 시스템에서 흔하다.

```text
customer.customer_code         utf8mb4 / utf8mb4_0900_ai_ci
customer_legacy.customer_code  utf8mb3 / utf8mb3_general_ci (PK)
```

**① 바깥이 utf8mb4, 안쪽이 utf8mb3** — 안쪽 PK를 못 쓴다.

```text
-> Inner hash join (l.customer_code = c.customer_code)
     (actual time=7.65..16.7 rows=202)
    -> Table scan on l  (actual rows=20000)       ← 레거시 전부
    -> Hash
        -> Filter: (c.region = '제주')  (actual rows=202)
            -> Table scan on c

Warning 1739  Cannot use ref access on index 'PRIMARY'
```

MySQL은 mb3를 **mb4로 올려서**(더 넓은 쪽으로) 비교한다. 그래서 mb3 쪽 컬럼이 변환되고, 그쪽 PK가 죽는다.
8.0.18부터는 해시 조인이 대신 들어와서 이 규모에서는 16.7ms로 버틴다.
그러나 레거시 쪽이 수백만 건이면 **매번 전부 읽는다.**

**② 방향을 바꾸면** (바깥이 mb3, 안쪽이 mb4) — 안쪽 `uk_customer_code`를 쓴다.
안쪽 컬럼은 변환되지 않기 때문이다.

**③ 고침** — 상수 쪽(바깥 값)을 **안쪽 컬럼의 문자셋으로** 내린다.

```sql
ON l.customer_code = CONVERT(c.customer_code USING utf8mb3)
```

```text
-> Nested loop inner join  (actual time=0.108..8.39 rows=202)
    -> Filter: (c.region = '제주')  (actual rows=202)
    -> Single-row index lookup on l using PRIMARY
         (customer_code=convert(c.customer_code using utf8mb3))
         (actual rows=1 loops=202)
```

16.7ms → 8.4ms. 레거시 테이블이 클수록 차이가 커진다.
단, 바깥 값에 mb3로 표현할 수 없는 문자(이모지 등)가 있으면 변환 결과가 달라질 수 있다. 코드값처럼 영숫자만 있는 키에 쓴다.

> **확인하는 쿼리** — 조인 키 양쪽의 문자셋 · 콜레이션을 한 번에 본다.
>
> ```sql
> SELECT table_name, column_name, character_set_name, collation_name
> FROM information_schema.columns
> WHERE table_schema = DATABASE() AND column_name = 'customer_code';
> ```

## 패턴 4. LIKE 앞에 `%`

```text
WHERE order_no LIKE ...                 type   rows     시간
--------------------------------------  -----  -------  -----
'ORD20251201%'                          range      471
'%0012345'                              index  497908   0.25초
'ORD20251221%' AND LIKE '%0012345'      range      465
```

- 앞이 고정이면 range, 앞이 `%`면 전부 읽는다.
- 업무 규칙으로 **앞부분을 알 수 있다면 조건을 하나 더 붙이자.** 주문번호에 날짜가 들어 있다면 기간을 아는 경우가 많다. 그러면 range로 범위를 좁힌 다음 그 안에서 `%`를 거른다.
- 뒷부분 검색이 정말 필요하면 함수 인덱스(아래)나 역순 컬럼, 전문 검색(FULLTEXT)을 검토한다.

## 패턴 5. 함수 인덱스는 "같은 식"에만 쓰인다

```sql
CREATE INDEX idx_email_domain
  ON customer ((SUBSTRING_INDEX(email, '@', -1)));
```

```text
WHERE ...                                       type  rows
----------------------------------------------  ----  -----
email LIKE '%@kakao.com'                        ALL   20091
SUBSTRING_INDEX(email, '@', -1) = 'kakao.com'   ref    5000
```

뜻은 같아도 식이 다르면 쓰이지 않는다. 함수 인덱스를 제안할 때는 **그 식을 쓰도록 쿼리도 함께 바꿔야 한다.**

## 패턴 6. OR

```text
WHERE ...                              type         rows
-------------------------------------  -----------  ------
customer_id = 777 OR product_id = 1234 index_merge     287
  Using union(idx_orders_customer, idx_orders_product)
customer_id = 777 OR status = 'REFUND' ALL          497908
```

- 양쪽 컬럼에 모두 인덱스가 있으면 **index_merge**: 각각 찾아서 합친다.
- 한쪽이라도 인덱스가 없으면 그쪽을 찾으려고 어차피 전부 읽어야 한다. 그래서 통째로 ALL이 된다.

### 서로 다른 테이블 컬럼끼리 OR → UNION으로 쪼갠다

```sql
-- 나쁨: 고객 코드 또는 주문번호로 찾기
WHERE c.customer_code = 'C000777' OR o.order_no = 'ORD202512210012345'
```

```text
-> Nested loop inner join  (actual time=66..1391 rows=32 loops=1)
    -> Covering index scan on c using uk_customer_code
         (actual rows=20000 loops=1)                 ← 고객 전부
    -> Filter: (c.code = .. OR o.order_no = ..)
        -> Index lookup on o using idx_orders_customer
             (actual rows=25 loops=20000)            ← 2만 번
```

조건이 두 테이블에 걸쳐 있으면 어느 한쪽에서 시작해서 좁힐 수가 없다. 그래서 **조인 전체를 만든 뒤 거른다.** 1.39초가 걸렸다.

```sql
-- 고침: 각 조건이 자기 인덱스로 시작하게 쪼갠다
SELECT ... WHERE c.customer_code = 'C000777'
UNION
SELECT ... WHERE o.order_no = 'ORD202512210012345'
```

```text
-> Table scan on <union temporary>  (actual time=0.163..0.166 rows=32)
    -> Union materialize with deduplication
        -> Index lookup on o using idx_orders_customer
             (customer_id='777')  (actual rows=31)
        -> Rows fetched before execution  (actual rows=1)
```

1.39초 → **0.00초**.
`UNION`은 중복을 없앤다. 두 조건에 동시에 걸리는 행이 없다고 확신할 때만 `UNION ALL`(더 빠름)을 쓴다.

---

## 예측 채점

| #   | 답                                                                                                 |
| --- | -------------------------------------------------------------------------------------------------- |
| Q1  | 못 탄다(전부 읽기, 0.15초). 반열린 구간으로 고치면 range 475건, 0.01초                             |
| Q2  | 문자 컬럼 = 숫자 → ALL + 경고 1739, 결과도 틀릴 수 있음. 숫자 컬럼 = 문자 → 문제없음(ref)          |
| Q3  | **변환되는 쪽**(mb3, 또는 COLLATE를 붙인 쪽)의 인덱스가 죽는다. 방향을 바꾸면 반대쪽 인덱스가 산다 |
| Q4  | 접두어 고정은 range 471, 앞 `%`는 전부 읽기(0.25초)                                                |
| Q5  | 둘 다 인덱스 → index_merge, 한쪽만 → ALL, 다른 테이블끼리 → 1.39초. UNION으로 0.00초               |

## 다른 엔진에서는

- **Oracle**: 함수를 씌우면 못 타는 것은 같다. 함수 기반 인덱스(FBI)가 MySQL 함수 인덱스의 원조다.
  문자 컬럼 = 숫자 비교도 Oracle은 **컬럼을 `TO_NUMBER`로 바꿔서** 같은 문제가 난다. 게다가 숫자로 못 바꾸는 값이 있으면 `ORA-01722` 에러가 난다.
- **PostgreSQL**: 타입이 다르면 대개 에러(`operator does not exist: text = integer`)를 낸다. 말없이 바꾸지 않는다. 표현식 인덱스로 MySQL 함수 인덱스와 같은 일을 한다.
- **Impala**: 인덱스가 없다. 같은 원리가 **파티션 컬럼**에 적용된다.
  `WHERE year = 2025`는 폴더를 건너뛰지만(프루닝), `WHERE CAST(year AS STRING) = '2025'`처럼 가공하면 프루닝이 안 될 수 있다. `EXPLAIN`의 `partitions=` 숫자로 확인한다.

## 실제로 쓸 때

- [ ] WHERE · ON에서 **컬럼 쪽에 함수 · 연산 · 형 변환**이 있는지 본다. 있으면 상수 쪽으로 옮긴다
- [ ] EXPLAIN 후 `SHOW WARNINGS`에서 **1739**(type or collation conversion)를 찾는다
- [ ] 조인 키는 양쪽 **타입 · 문자셋 · 콜레이션**을 `information_schema.columns`로 대조한다
- [ ] 다른 테이블끼리 OR → UNION 분리를 먼저 시도한다
- [ ] 쿼리를 고칠 수 없을 때만 함수 인덱스를 제안한다. **쿼리에 쓴 식과 똑같은 식으로**
