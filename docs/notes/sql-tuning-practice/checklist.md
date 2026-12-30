# 체크리스트 — 느린 쿼리를 받았을 때 보는 순서와, 인덱스를 제안하는 법

> [README](README.md) · [1부 튜토리얼](tutorial/01-datasets.md) · [2부 패턴](patterns/01-function-on-column.md) · **체크리스트**

15가지 패턴을 다 풀었다면, 이 장은 그것을 **순서**로 묶습니다. 실제로 느린 쿼리를 받았을 때 무엇부터 볼지, SQL로 안 될 때 DBA에게 무엇을 들고 갈지 정리해요. 숫자는 모두 이 노트의 데이터에서 잰 것입니다.

## 1. 튜닝 순서

느린 쿼리를 받으면 이 순서로 봅니다.

| 순서 | 볼 것                                                                                                                                                                      | 이 노트에서                                                                                                          |
| ---- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------- |
| 1    | `SELECT VERSION();`으로 버전을 확인합니다. 8.0.22 미만이면 파생 테이블 조건 푸시다운을, 8.0.14 미만이면 `LATERAL`을, 8.0.18 미만이면 `EXPLAIN ANALYZE`를 기대하지 않습니다 | [패턴 14](patterns/14-derived-pushdown.md)                                                                           |
| 2    | `SHOW CREATE TABLE` · 인덱스 · 값 분포로 테이블 특성을 봅니다. 한 행이 무엇인지, NULL이 어디 있는지, 값이 몰렸는지                                                         | [튜토리얼 03](tutorial/03-entities.md) · [04](tutorial/04-profile.md)                                                |
| 3    | `EXPLAIN` → `SHOW WARNINGS`로 계획과 변환 경고를 봅니다. `possible_keys`에는 있는데 `key`가 NULL이면 경고부터                                                              | [패턴 02](patterns/02-string-vs-number.md) · [03](patterns/03-charset-join.md)                                       |
| 4    | 가능하면 `EXPLAIN ANALYZE`로 실제 행 수와 반복 횟수(`loops`)를 봅니다. 추정과 실제가 크게 다른 곳이 의심할 곳이에요                                                        | [튜토리얼 04 4절](tutorial/04-profile.md#4-선택도--조건-하나가-얼마나-걸러-내나)                                     |
| 5    | `WHERE`에서 인덱스 열이 가공 · 변환되지 않는지 봅니다                                                                                                                      | [패턴 01 ~ 05](patterns/01-function-on-column.md)                                                                    |
| 6    | 서브쿼리의 **결과가 맞는지**부터 봅니다. NULL · 동점 · 짝 없는 행                                                                                                          | [패턴 06](patterns/06-not-in-null.md) · [08](patterns/08-scalar-subquery.md) · [09](patterns/09-latest-per-group.md) |
| 7    | `LIMIT`이 있는데 읽는 행이 많으면 정렬과 페이징을 봅니다                                                                                                                   | [패턴 10](patterns/10-offset-to-keyset.md) · [12](patterns/12-join-order-for-sort.md)                                |
| 8    | 집계와 파생 테이블에서 조건이 어디서 걸리는지 봅니다                                                                                                                       | [패턴 13](patterns/13-aggregate-first.md) · [14](patterns/14-derived-pushdown.md)                                    |
| 9    | `SELECT` 목록에서 쓰지 않는 열을 뺍니다                                                                                                                                    | [패턴 15](patterns/15-covering.md)                                                                                   |
| 10   | 고친 뒤 다시 재고, **결과 행 수와 내용이 전과 같은지** 비교합니다(`check.sh`가 하는 일)                                                                                    | [튜토리얼 02 6절](tutorial/02-setup.md#6-checksh-쓰는-법)                                                            |
| 11   | SQL로 안 되면 아래 제안서로 DBA에게 인덱스를 제안합니다                                                                                                                    | 이 장 2절                                                                                                            |

이 노트에서 직접 본 것 중 꼭 기억할 것을 모으면 이렇습니다.
- **결과가 틀리는 고침이 빠른 고침보다 먼저입니다.** `NOT IN`의 0행(패턴 06), `MAX`의 동점(패턴 09), 집계 뒤 `JOIN`에서 빠진 고객(패턴 08), 비회원 주문 묶음(패턴 13)은 모두 오류 없이 틀렸어요.
- **같은 재작성도 데이터와 계획에 따라 효과가 다릅니다.** 패턴 07은 플레이북의 데이터와 결과가 달랐고, 패턴 11의 "없음" 경우는 `EXISTS`가 조금 느렸어요. 고친 뒤에는 늘 다시 잽니다.
- **힌트는 순서를 고정합니다.** 패턴 12의 `STRAIGHT_JOIN`은 조건이 드물어지자 0.71 ms가 2,426.96 ms가 됐어요.
- **읽은 행은 일을 다 세지 못할 때가 있습니다.** 파생 테이블 · 구체화한 서브쿼리가 있으면 시간과 `EXPLAIN`을 함께 봅니다.

## 2. DBA에게 인덱스 제안하기

SQL을 고쳐서 안 되는 경우가 있습니다. 정확한 개수가 꼭 필요한 `COUNT`이거나, 조건 열에 인덱스가 아예 없을 때예요. 그때는 DBA가 바로 판단할 수 있게 **숫자 다섯 가지**를 들고 갑니다. 얼마나 자주 도는지, 지금 얼마나 느린지, 읽는 행 대비 돌려주는 행, 인덱스가 있으면 어떻게 되는지, 그리고 비용이에요.

### 제안서 틀

예시는 [패턴 11](patterns/11-count-to-exists.md)의 쿼리를 "정확한 건수가 꼭 필요하다"고 바꾼 경우입니다.

| 항목                  | 쓸 내용                                         | 예시                                                                 |
| --------------------- | ----------------------------------------------- | -------------------------------------------------------------------- |
| 대상 SQL              | MyBatis 매퍼 ID와 실제 SQL                      | `SELECT COUNT(*) FROM orders WHERE o_clerk = ? AND o_orderdate >= ?` |
| 호출 빈도             | 화면 · 배치에서 하루 몇 번, 또는 통계(아래 3절) | 담당자 화면을 열 때마다 1번(가정)                                    |
| 지금 계획             | `EXPLAIN` · `EXPLAIN ANALYZE` 결과              | `type: ALL`, 75만 행 전체, 304.74 ms                                 |
| 읽는 행 / 돌려주는 행 | `ROWS_EXAMINED` 대 결과                         | 750,000 / 조건에 맞는 187행                                          |
| 제안 인덱스           | DDL과 열 순서의 이유                            | `(o_clerk, o_orderdate)` — 같음(`=`) 조건 열이 앞, 범위 조건 열이 뒤 |
| 기대 효과             | 실제로 잰 근거(아래)                            | `Covering index range scan`, 0.37 ms, 읽은 행 187                    |
| 비용                  | 크기, 쓰기 부담, 기존 인덱스와 겹치는지         | 약 23.6MB(기본 키 120.6MB), 주문을 넣을 때마다 인덱스 하나를 더 고침 |

### 인덱스를 만들지 않고 효과를 재는 법 — 보이지 않는 인덱스

MySQL 8의 **보이지 않는 인덱스**(`INVISIBLE`)는 만들어 두어도 옵티마이저가 쓰지 않습니다. 내 세션에서만 보이게 켜고 재면, 다른 쿼리에 영향을 주지 않고 효과를 볼 수 있어요. 운영 DB에서 개발자가 직접 만들 수는 없으니, 검증 DB에서 DBA에게 부탁하거나 이 노트 같은 로컬 복제본에서 재현합니다.

이 노트의 데이터에서 직접 해 봤습니다.

```sql
-- 1. 보이지 않게 만듭니다
ALTER TABLE orders
  ADD INDEX idx_orders_clerk_date (o_clerk, o_orderdate) INVISIBLE;

-- 2. 그냥 재면 쓰지 않습니다 (304.74 ms, 읽은 행 750,000)
SELECT COUNT(*) FROM orders
 WHERE o_clerk = 'Clerk#000000123' AND o_orderdate >= '1997-01-01';

-- 3. 내 세션에서만 보이게 켜고 다시 잽니다 (0.37 ms, 읽은 행 187)
SET SESSION optimizer_switch = 'use_invisible_indexes=on';

-- 4. 끝나면 되돌리고 지웁니다
SET SESSION optimizer_switch = 'use_invisible_indexes=off';
ALTER TABLE orders DROP INDEX idx_orders_clerk_date;
```

3번에서 `EXPLAIN FORMAT=TREE`는 `Covering index range scan on orders using idx_orders_clerk_date`를 보여 줬어요. 효과가 확인되면 DBA가 `ALTER TABLE orders ALTER INDEX idx_orders_clerk_date VISIBLE;`로 공개합니다.

크기는 `mysql.innodb_index_stats`의 `size`(페이지 수) × 16KB로 구했습니다. 인덱스를 만든 뒤 통계를 다시 모으려고 `ANALYZE TABLE orders`를 돌렸더니, `orders`의 행 수 추정이 744,112에서 741,083으로 바뀌었어요. 추정치는 이렇게 통계를 모을 때마다 움직입니다. 따라 해 본 뒤에는 이 노트의 `EXPLAIN` 숫자와 조금 다를 수 있어요. 처음 상태로 돌리고 싶으면 `lab.sh load`로 다시 넣습니다.

## 3. 근거 모으기 — 어떤 쿼리가 얼마나 도는지

권한이 있으면 performance_schema의 다이제스트 요약(같은 모양의 SQL을 묶은 통계)으로 "얼마나 자주 · 얼마나 오래 · 얼마나 읽는지"를 한 번에 볼 수 있습니다.

```sql
SELECT LEFT(DIGEST_TEXT, 34) AS sql_start, COUNT_STAR AS calls,
       ROUND(AVG_TIMER_WAIT/1e9, 1) AS avg_ms,
       ROUND(SUM_ROWS_EXAMINED/COUNT_STAR) AS examined,
       ROUND(SUM_ROWS_SENT/COUNT_STAR) AS sent
  FROM performance_schema.events_statements_summary_by_digest
 WHERE SCHEMA_NAME = 'tpch'
   AND DIGEST_TEXT LIKE 'SELECT COUNT ( * ) > ? AS `has_row`%'
 ORDER BY SUM_TIMER_WAIT DESC LIMIT 3;
```

패턴 11을 `check`로 몇 번 돌린 뒤의 결과입니다.

```text
+------------------------------------+-------+--------+----------+------+
| sql_start                          | calls | avg_ms | examined | sent |
+------------------------------------+-------+--------+----------+------+
| SELECT COUNT ( * ) > ? AS `has_row |     7 |  303.9 |   750000 |    1 |
+------------------------------------+-------+--------+----------+------+
```

1행을 돌려주려고 평균 75만 행을 읽는다는 것이 한 줄에 보입니다. 이런 조회 권한이 없으면 DBA에게 "이 SQL의 다이제스트 통계를 볼 수 있을까요"라고 묻는 것부터 시작하면 돼요.

## 4. 복합 인덱스의 열 순서

- **같음(`=`) 조건 열을 앞에, 범위 조건(`>`, `<`, `BETWEEN`, `LIKE 'abc%'`) 열을 뒤에** 둡니다. 범위 조건 뒤의 열은 범위를 좁히는 데 쓰이지 못해요. [패턴 15](patterns/15-covering.md)에서 `(o_custkey, o_orderdate)`에 `o_custkey BETWEEN …`을 걸자, `o_orderdate` 조건은 좁히지 못하고 146,009행을 훑으며 걸렀습니다.
- **`ORDER BY`까지 인덱스로 처리하려면 같음 조건 다음에 정렬 열**을 둡니다. 예: `WHERE o_orderstatus = ? ORDER BY o_orderdate` → `(o_orderstatus, o_orderdate)`. 이 노트의 `idx_orders_status_date`가 이 모양이에요.
- **자주 읽는 열을 뒤에 더 붙이면 커버링**이 됩니다. 대신 인덱스가 커지고 쓰기 비용이 늘어요.
- **기존 인덱스와 앞부분이 같으면 합칠 수 있는지** 봅니다. `(a)`가 있는데 `(a, b)`를 만들면 `(a)`는 대개 필요 없어져요. 새 인덱스 대신 기존 인덱스 뒤에 열을 붙이자고 제안할 수도 있습니다.
- **값 종류가 적다고 무조건 나쁜 것은 아닙니다.** 주문 상태는 값이 셋뿐이지만 P(2.6%)를 찾을 때는 잘 듣습니다([튜토리얼 04 3절](tutorial/04-profile.md#3-분포--고르게-퍼졌나-몰렸나)). 어떤 값으로 찾는지가 중요해요.

## 할 수 있다

- [ ] 느린 쿼리를 받으면 버전 → 테이블 특성 → `EXPLAIN` · 경고 → 패턴 순서로 볼 수 있다.
- [ ] 고친 뒤 결과가 같은지와 계획 · 시간을 다시 확인할 수 있다.
- [ ] 숫자 다섯 가지(빈도 · 지금 시간 · 읽는 행 대 돌려주는 행 · 기대 효과 · 비용)로 인덱스 제안서를 쓸 수 있다.
- [ ] 보이지 않는 인덱스로 다른 쿼리에 영향 없이 효과를 잴 수 있다.
- [ ] 복합 인덱스의 열 순서를 같음 · 범위 · 정렬 · 커버링 기준으로 정할 수 있다.
