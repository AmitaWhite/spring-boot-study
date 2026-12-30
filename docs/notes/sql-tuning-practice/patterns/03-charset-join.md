# 패턴 03. 문자셋이 다른 열끼리 조인 → 변환을 반대쪽으로

> [README](../README.md) · [01 함수](01-function-on-column.md) · [02 문자열과 숫자](02-string-vs-number.md) · **03 문자셋** · [04 OR](04-or-to-union.md) · [05 IFNULL](05-ifnull-to-dynamic.md)

## 요구

> 브랜드 `Brand#13` 부품의 예전 시스템 재고를 부품 코드 순으로 보여 주세요. 부품 코드 · 부품 이름 · 창고 · 수량이 필요합니다.

쓸 수 있는 것:
- `part.p_brand`에 인덱스 `idx_part_brand`, `part.p_code`에 유일 키 `uk_part_code`가 있습니다.
- `legacy_stock.ls_p_code`에 인덱스 `idx_stock_code`가 있습니다.
- `legacy_stock`은 예전 시스템에서 넘어온 테이블이라는 설정입니다([손본 것 ⑤](../tutorial/02-setup.md#4-손본-것)).

## 1. 먼저 써 보기

`/tmp/my03.sql`에 직접 써 보세요. 쓰기 전에 두 테이블을 `SHOW CREATE TABLE`로 열어 보는 것도 좋은 습관이에요.

## 2. 흔히 먼저 쓰는 쿼리

<details><summary>펼치기</summary>

부품 코드끼리 그대로 조인합니다.

```sql
SELECT p.p_code, p.p_name, s.ls_warehouse, s.ls_qty
  FROM part p
  JOIN legacy_stock s ON s.ls_p_code = p.p_code
 WHERE p.p_brand = 'Brand#13'
 ORDER BY p.p_code;
```

이 쿼리는 [`lab/before/03.sql`](../lab/before/03.sql)에 있어요.

</details>

## 3. 예측해 보기

`Brand#13` 부품은 3,976개이고, 그중 2,362개에 재고 행이 있습니다.

1. MySQL은 어느 테이블부터 읽을까요? 브랜드로 좁힌 `part`일까요, `legacy_stock`일까요?
2. 읽은 행은 몇 개쯤일까요? 1만 안팎 / 12만 안팎 중에서 골라 보세요.

## 4. 돌려 보고 문제 찾기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 03 \
  docs/notes/sql-tuning-practice/lab/before/03.sql
```

<details><summary>결과 펼치기</summary>

```text
패턴 03 — 결과: 같음 (행 순서까지)
  내 쿼리 : 2362행 · 230.38 ms · 읽은 행 122362
  답안    : 2362행 · 24.97 ms · 읽은 행 10314
```

`EXPLAIN`을 보면 순서가 예상과 반대입니다.

```text
*************************** 1. row ***************************
           id: 1
  select_type: SIMPLE
        table: s
   partitions: NULL
         type: ALL
possible_keys: idx_stock_code
          key: NULL
      key_len: NULL
          ref: NULL
         rows: 60282
     filtered: 100.00
        Extra: Using temporary; Using filesort
*************************** 2. row ***************************
           id: 1
  select_type: SIMPLE
        table: p
   partitions: NULL
         type: eq_ref
possible_keys: uk_part_code,idx_part_brand
          key: uk_part_code
      key_len: 42
          ref: tpch.s.ls_p_code
         rows: 1
     filtered: 5.00
        Extra: Using index condition; Using where
```

`legacy_stock` 6만 행을 통째로 읽고, 한 행마다 `part`를 유일 키로 찾아가서 브랜드를 확인합니다. 6만 + 6만에 정렬할 2,362행을 더하면 읽은 행 122,362와 맞아요. `SHOW WARNINGS`에는 이런 경고가 있습니다.

`Cannot use ref access on index 'idx_stock_code' due to type or collation conversion on field 'ls_p_code'`

</details>

<details><summary>힌트 1</summary>

두 열의 문자셋을 열 단위로 봅니다.

```sql
SELECT table_name, column_name, character_set_name
  FROM information_schema.columns
 WHERE table_schema = 'tpch' AND column_name IN ('p_code', 'ls_p_code');
```

</details>

<details><summary>힌트 2</summary>

utf8mb3와 utf8mb4를 비교할 때 MySQL은 **더 넓은 utf8mb4 쪽으로** 바꿉니다. 그러면 바뀌는 것은 어느 열일까요? 그 열의 인덱스는 쓸 수 있을까요? 바꾸는 쪽을 내가 정해 주면 어떻게 될까요?

</details>

## 5. 고쳐 보기

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh check 03 /tmp/my03.sql
```

"같음"이고 읽은 행이 1만 안팎이면 성공입니다.

## 6. 답안

<details><summary>답안 펼치기</summary>

```sql
SELECT p.p_code, p.p_name, s.ls_warehouse, s.ls_qty
  FROM part p
  JOIN legacy_stock s ON s.ls_p_code = CONVERT(p.p_code USING utf8mb3)
 WHERE p.p_brand = 'Brand#13'
 ORDER BY p.p_code;
```

|           | 시간      | 읽은 행 | 계획                                                                                      |
| --------- | --------- | ------- | ----------------------------------------------------------------------------------------- |
| 고치기 전 | 230.38 ms | 122,362 | `legacy_stock` 전체(`ALL`) → `part`를 유일 키로 6만 번                                    |
| 고친 후   | 24.97 ms  | 10,314  | `part`를 브랜드 인덱스로 3,976행(`ref`) → `legacy_stock`을 `idx_stock_code`로 찾기(`ref`) |

**왜 바뀌나:** `s.ls_p_code = p.p_code`에서 MySQL은 utf8mb3인 `ls_p_code`를 utf8mb4로 바꿔서 비교합니다. 바뀌는 쪽이 `legacy_stock`의 열이니, `idx_stock_code`로는 찾아갈 수 없어요. 그래서 옵티마이저는 `legacy_stock`을 먼저 통째로 읽고, 바뀌지 않는 `part`의 인덱스를 쓰는 순서를 골랐습니다. `CONVERT(p.p_code USING utf8mb3)`로 변환을 `part` 쪽 값에 걸면 `ls_p_code`는 그대로 남아 인덱스가 다시 살아나고, 브랜드로 좁힌 `part`부터 읽는 순서가 됩니다.

고친 쪽 `EXPLAIN`의 첫 줄 `Extra`에는 `Using filesort`가 남아 있어요. 브랜드 인덱스 순서는 부품 코드 순서가 아니라서 3,976행을 따로 정렬하기 때문입니다.

**주의할 것:**
- utf8mb4를 utf8mb3로 바꾸면 이모지 같은 4바이트 글자는 표현할 수 없습니다. 부품 코드처럼 영문과 숫자만 들어가는 열에서만 이렇게 고칩니다.
- 근본 고침은 테이블의 문자셋을 맞추는 것입니다. SQL로 우회한 뒤에도 DBA에게 함께 알려요.
- 문자셋이 같아도 콜레이션(글자를 비교하는 규칙)만 다르면 비슷한 일이 생기거나 `Illegal mix of collations` 오류가 납니다.

</details>

## 할 수 있다

- [ ] 조인이 느릴 때 두 조인 열의 문자셋 · 콜레이션을 열 단위로 확인할 수 있다.
- [ ] `EXPLAIN`에서 예상과 다른 조인 순서를 보고 "한쪽 인덱스를 못 쓰고 있다"고 의심할 수 있다.
- [ ] `CONVERT(… USING …)`로 변환을 원하는 쪽에 걸고, 그렇게 해도 되는 조건을 말할 수 있다.

## 다음

[패턴 04](04-or-to-union.md) — 여러 테이블에 걸친 `OR`.
