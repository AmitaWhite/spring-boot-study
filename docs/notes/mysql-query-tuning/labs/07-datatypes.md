# 07. 데이터 타입 — 글자 수, 바이트, 인덱스 한도, 문자셋

> SQL 파일: [`sql/07_datatypes.sql`](../sql/07_datatypes.sql)
>
> "왜 다들 `VARCHAR(255)`를 쓰지?", "`VARCHAR(191)`은 뭐지?", "한글이 `ì„œìš¸`로 깨졌다" —
> 이 질문들은 전부 **글자 수와 바이트의 차이**에서 나온다.

## 이 실습에서 볼 것

- `VARCHAR(n)`의 n은 **글자 수**다. 저장 한도와 인덱스 한도는 **바이트**로 계산된다
- CHAR와 VARCHAR의 차이, 그리고 콜레이션이 정하는 **뒤쪽 공백 비교**
- EXPLAIN `key_len` 계산법
- 767바이트와 `VARCHAR(255)` / `VARCHAR(191)`의 역사, 지금의 한도 3072
- 선언 길이를 크게 잡으면 정말 느려지나 — **측정**
- 콜레이션이 UNIQUE에 주는 영향, 이모지, 한글이 깨지는 원리

## 먼저 예측해 보기

| #   | 질문                                                                            |
| --- | ------------------------------------------------------------------------------- |
| Q1  | `VARCHAR(10)`에 한글 10글자가 들어갈까? 몇 바이트일까?                          |
| Q2  | `'ab' = 'ab  '`(뒤에 공백 둘)은 참일까?                                         |
| Q3  | utf8mb4 `VARCHAR(255) NOT NULL` 컬럼 인덱스의 `key_len`은?                      |
| Q4  | 같은 데이터를 `VARCHAR(30)`과 `VARCHAR(3000)`에 넣고 정렬하면 어느 쪽이 느릴까? |
| Q5  | `'Jose'`와 `'José'`를 UNIQUE 컬럼에 둘 다 넣을 수 있을까?                       |

```bash
./mysql.sh < sql/07_datatypes.sql
```

---

## 1. 글자 수 vs 바이트 수

```text
              CHAR_LENGTH  LENGTH(바이트)
'서울'                  2             6
'abc'                   3             3
'좋아요😀'              4            13
```

utf8mb4에서 영문 · 숫자는 1바이트, 한글은 3바이트, 이모지는 4바이트다.

```text
CREATE TABLE dt_len (v VARCHAR(10));
INSERT ... '가나다라마바사아자차'      → OK  (10글자, 30바이트)
INSERT ... '가나다라마바사아자차카'    → ERROR 1406 Data too long
```

- **n은 글자 수**다. 한글 10글자도 들어간다(Oracle의 `VARCHAR2(10)`은 기본이 **바이트**라 한글 3글자까지만 들어간다).
- 에러가 나는 건 `sql_mode`에 `STRICT_TRANS_TABLES`가 있어서다(8.0 기본). 이게 꺼진 옛 서버는 **경고만 내고 잘라서 저장**한다. 데이터가 에러 없이 잘린다.

## 2. CHAR vs VARCHAR — 뒤쪽 공백

```text
CREATE TABLE dt_pad (c CHAR(5), v VARCHAR(5));
INSERT INTO dt_pad VALUES ('ab  ', 'ab  ');

c       v        c_len  v_len
[ab]    [ab  ]       2      4
```

- CHAR는 저장할 때 공백을 채우고, **읽을 때 뒤쪽 공백을 지운다.**
- VARCHAR는 넣은 그대로다.

비교 결과는 **콜레이션**이 정한다.

```text
SELECT 'ab' = 'ab  ';
utf8mb4_0900_ai_ci (8.0 기본)   → 0   NO PAD   (공백도 글자)
utf8mb4_general_ci (예전 기본)  → 1   PAD SPACE (뒤 공백 무시)
```

5.7에서 8.0으로 올리면서 기본 콜레이션이 바뀌었다. 그래서 **같은 쿼리의 결과가 달라질 수 있다.**
"코드값 뒤에 공백이 붙어 들어온 데이터"가 있는 시스템이라면 특히 주의한다.

## 3. key_len 읽는 법

```text
컬럼                        key_len   계산
VARCHAR(63)  NOT NULL         254     63×4 + 2
VARCHAR(64)  NOT NULL         258     64×4 + 2
VARCHAR(255) NOT NULL        1022    255×4 + 2
VARCHAR(255) NULL            1023    255×4 + 2 + 1(NULL 표시)
INT                             4
BIGINT                          8
DATETIME                        5
```

**key_len = 최대 글자 수 × 문자셋 최대 바이트 + 2(길이) + 1(NULL 허용이면)**

> **행 저장에서는 길이가 1바이트 또는 2바이트다.** 최대 바이트가 255 이하면 1바이트, 넘으면 2바이트다.
> 그래서 utf8mb4 `VARCHAR(63)`(252바이트)은 1바이트, `VARCHAR(64)`(256바이트)는 2바이트를 쓴다.
> 하지만 EXPLAIN의 key_len은 이 구분 없이 **항상 2**로 계산한다. 이번 측정에서 처음 예측(253)과 달라서 확인한 사실이다.

### 쓸모: 복합 인덱스를 몇 번째 컬럼까지 썼나

02 실습의 `idx_status_date (status, order_date)`는 `key_len 47`이었다.

```text
status VARCHAR(10) NOT NULL = 10×4 + 2 = 42
order_date DATETIME NOT NULL           =  5
                                         ──
                                         47  → 두 컬럼 모두 "찾기"에 씀
key_len 42였다면 → status만 쓰고 날짜는 거르기만 했다는 뜻
```

## 4. 767, 255, 191 — 숫자의 역사

```text
옛 InnoDB (ROW_FORMAT=COMPACT/REDUNDANT): 인덱스 키 한 컬럼당 767바이트

utf8(=utf8mb3) VARCHAR(255)  255×3 =  765 ≤ 767  OK   ← 255가 관습이 된 이유
utf8mb4        VARCHAR(255)  255×4 = 1020 > 767  ERROR 1071
utf8mb4        VARCHAR(191)  191×4 =  764 ≤ 767  OK   ← 191이 보이는 이유

5.7.7+ 기본 DYNAMIC: 3072바이트
utf8mb4        VARCHAR(768)  768×4 = 3072        OK
utf8mb4        VARCHAR(769)  769×4 = 3076        ERROR 1071 (max 3072)
```

실측 에러:

```text
CREATE TABLE ... (v VARCHAR(255), KEY (v)) ROW_FORMAT=COMPACT CHARSET=utf8mb4;
ERROR 1071 (42000): Specified key was too long; max key length is 767 bytes

CREATE TABLE ... (v VARCHAR(769), KEY (v));
ERROR 1071 (42000): Specified key was too long; max key length is 3072 bytes
```

정리하면 `VARCHAR(255)`는 "utf8(3바이트) 시절에 **인덱스를 걸 수 있는 최대 길이**"였다. 지금(utf8mb4 + DYNAMIC)은 큰 의미가 없는 관습이다.
`VARCHAR(191)`은 utf8mb4로 넘어가던 시기에 COMPACT 한도를 맞추려던 흔적이다.

### 긴 컬럼은 앞부분만 — prefix index

```text
CREATE TABLE dt_dyn (v VARCHAR(2000), KEY ix_v (v(100)));
EXPLAIN ... WHERE v = 'x';
type ref  key ix_v  key_len 403  Extra Using where
                    (100×4 + 2 + 1)
```

`Using where`: 인덱스로 후보를 찾은 다음 **원본 값으로 다시 비교**한다. 인덱스에 앞 100글자만 있기 때문이다.
그래서 커버링이 되지 않고 정렬에도 쓰지 못한다.

### 행 전체 한도 65,535바이트

```text
CREATE TABLE dt_row (a VARCHAR(10000), b VARCHAR(10000));   -- utf8mb4
ERROR 1118 (42000): Row size too large. The maximum row size ... is 65535.
```

실제 데이터가 아니라 **선언한 최대치**로 계산한다(10,000 × 4 × 2 = 80,000).

## 5. 선언 길이를 크게 잡으면 느려지나? — 측정

같은 데이터(주문번호 50만 개, 18글자)를 `VARCHAR(30)`과 `VARCHAR(3000)` 테이블에 넣었다.

```text
                      VARCHAR(30)   VARCHAR(3000)
디스크 크기               36.5MB        36.5MB
정렬 (ORDER BY v DESC LIMIT 1 OFFSET 400000)
  1회                     0.48초        0.56초
  2회                     0.56초        0.57초
```

옵티마이저 트레이스(`filesort_summary`)로 정렬 계획 숫자를 보면:

```text
                         VARCHAR(30)   VARCHAR(3000)
key_size (계획상 최대)          489          48009
max_rows_per_buffer             423              4
sort_mode            <varlen_sort_key, packed_additional_fields>
chunks spilled to disk          160            162
```

- 계획 숫자는 **100배 차이**가 난다. 선언 최대치로 계산하기 때문이다.
- 그런데 `varlen_sort_key`(가변 길이 정렬 키, 8.0.2+)라서 실제 버퍼에는 **실제 길이만큼만** 들어간다. 디스크로 넘친 청크 수(160 vs 162)와 시간이 거의 같다.
- **결론: 8.0에서는 선언 길이 자체로 느려지지 않는다.**

그래도 길이를 "필요한 만큼" 잡는 이유는 이렇다.

1. 인덱스 한도(3072바이트)와 행 한도(65,535바이트)가 **선언치로** 계산된다.
2. 길이 제약 자체가 **잘못된 데이터를 막는 검증**이다.
3. 5.7 이하, MEMORY 엔진 임시 테이블, 일부 드라이버 · ORM 버퍼는 선언 최대치로 메모리를 잡는다.

> 옵티마이저 트레이스는 `performance_schema` 없이 세션 단위로 켤 수 있다.
> `SET optimizer_trace='enabled=on'` → 쿼리 → `SELECT trace FROM information_schema.optimizer_trace`. [08 실습](08-stats-hints.md)에서 비용 비교에도 쓴다.

## 6. 콜레이션 — 대소문자·악센트 무시가 UNIQUE에도 적용된다

```text
SELECT 'a' = 'A', 'e' = 'é';     → 1, 1   (ci = case-insensitive,
                                           ai = accent-insensitive)

CREATE TABLE dt_uk (name VARCHAR(20) PRIMARY KEY);
INSERT 'Jose'  → OK
INSERT 'José'  → ERROR 1062 Duplicate entry 'José' for key 'PRIMARY'
INSERT 'JOSE'  → ERROR 1062 Duplicate entry 'JOSE' for key 'PRIMARY'
```

검색만 무시하는 게 아니라 **같은 값으로 취급**한다. 구분이 필요하면 컬럼 콜레이션을 `utf8mb4_0900_as_cs`나 `utf8mb4_bin`으로 지정한다.
단, 03 실습처럼 조인 상대와 콜레이션이 다르면 인덱스를 못 탈 수 있다.

## 7. utf8mb3에는 이모지가 안 들어간다

```text
INSERT INTO dt_emoji (m4) VALUES ('좋아요😀');   → OK (13바이트)
INSERT INTO dt_emoji (m3) VALUES ('좋아요😀');
ERROR 1366 (HY000): Incorrect string value: '\xF0\x9F\x98\x80' for column 'm3'
```

MySQL의 옛 `utf8`은 실은 **3바이트까지만** 담는 반쪽 UTF-8(utf8mb3)이다. 4바이트 문자(이모지, 일부 한자)를 못 넣는다.
새 테이블은 utf8mb4로 만든다. 레거시 mb3 테이블과 조인할 때의 문제는 [03 실습 패턴 3](03-index-killers.md#3-2-utf8mb3옛-utf8-레거시-테이블과-조인--티-나지-않게-느려진다)에 있다.

## 8. 보너스: 한글이 `ì„œìš¸`로 깨지는 원리

이 실습 환경을 만들다가 실제로 겪은 일이다. 컨테이너 안 `mysql` 클라이언트가 latin1로 접속해서, 처음 넣은 데이터의 한글이 전부 깨졌다.

```text
SELECT HEX('서울');                       → EC849CEC9AB8  (6바이트)

이 6바이트를 latin1 글자 6개로 "잘못" 읽으면
EC→ì  84→„  9C→œ  EC→ì  9A→š  B8→¸      → ì„œìš¸

그 6글자를 다시 utf8mb4로 저장하면       → 13바이트 (이중 인코딩)
```

```text
클라이언트 (utf8mb4 바이트를 보냄)
     │  EC 84 9C EC 9A B8
     ▼
서버: "이 연결은 latin1이랬지" → 글자 6개 ì „ œ ì š ¸ 로 해석
     │  utf8mb4 컬럼에 저장하려고 각 글자를 utf8mb4로 변환
     ▼
저장: C3AC E2809E C593 C3AC C5A1 C2B8  (13바이트, 깨진 채로 "정상" 저장)
```

- 원인은 거의 항상 **연결 문자셋**(`character_set_client`)이다.
- 확인: `SHOW SESSION VARIABLES LIKE 'character_set_c%';`
- 이 저장소는 `my.cnf`의 `[client] default-character-set = utf8mb4`와 `mysql.sh`의 `--default-character-set=utf8mb4`로 막았다.
- JDBC라면 연결 URL의 `characterEncoding`, `connectionCollation` 설정이 같은 역할을 한다.

---

## 예측 채점

| #   | 답                                                                              |
| --- | ------------------------------------------------------------------------------- |
| Q1  | 들어간다. 10글자 = 30바이트. n은 글자 수                                        |
| Q2  | 8.0 기본 콜레이션(NO PAD)에서는 거짓(0). 예전 general_ci(PAD SPACE)에서는 참(1) |
| Q3  | 1022 (= 255×4 + 2). NULL 허용이면 1023                                          |
| Q4  | 거의 같다(0.48~0.56초 vs 0.56~0.57초). 계획 숫자만 100배 차이                   |
| Q5  | 못 넣는다. `0900_ai_ci`에서는 'Jose' = 'José' = 'JOSE'                          |

## 다른 엔진에서는

| 주제             | MySQL 8.0            | Oracle                                          | PostgreSQL                   |
| ---------------- | -------------------- | ----------------------------------------------- | ---------------------------- |
| `VARCHAR(n)`의 n | 글자 수              | `VARCHAR2(n)`: 기본 **바이트**(`n CHAR`로 글자) | 글자 수                      |
| 빈 문자열 `''`   | `''`와 NULL은 다름   | **`''` = NULL**                                 | 다름                         |
| 대소문자 비교    | 기본 무시(`_ci`)     | 기본 구분                                       | 기본 구분(`ILIKE`, `citext`) |
| 문자열 최대      | 행 65,535바이트 한도 | 4000/32767바이트                                | 1GB(TOAST)                   |

- Oracle에서 온 사람이 가장 많이 걸리는 것이 **`'' = NULL`** 과 **대소문자 무시**다. MySQL에서는 `WHERE code = 'abc'`가 `'ABC'`도 찾는다.
- Impala/Hive의 `STRING`에는 길이 제한이 거의 없다. Parquet 파일 안에서는 사전 인코딩 · 압축되므로 선언 길이가 저장에 영향을 주지 않는다.

## 실제로 쓸 때

- [ ] 조인 키 양쪽의 **타입 · 길이 · 문자셋 · 콜레이션**을 맞춰 본다(03 실습)
- [ ] EXPLAIN `key_len`으로 복합 인덱스를 몇 번째 컬럼까지 썼는지 읽는다
- [ ] 한글이 깨지면 데이터보다 먼저 **연결 문자셋**을 확인한다
- [ ] 5.7 → 8.0 전환 시스템에서 문자열 비교 결과가 달라졌다면 **콜레이션의 PAD 속성**을 의심한다
