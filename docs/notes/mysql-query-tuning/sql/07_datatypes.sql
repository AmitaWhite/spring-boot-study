-- ===========================================================================
-- 07. 데이터 타입 — 문자열 길이 · 바이트 · 인덱스 한도 · 문자셋
-- ===========================================================================
-- (1) 무엇을 보려는가
--   - VARCHAR(n) 의 n 은 "글자 수", 저장·인덱스 한도는 "바이트"로 계산된다
--   - CHAR 와 VARCHAR 의 저장·비교 차이 (뒤쪽 공백)
--   - 왜 다들 VARCHAR(255) 를 쓰나 — 길이 바이트 1/2, 767 바이트 한도의 역사
--   - utf8mb4 에서 인덱스 key_len 이 어떻게 계산되나
--   - 선언 길이를 크게 잡으면 실제로 느려지나 (측정)
--   - 콜레이션이 바꾸는 비교 결과, 이모지, 한글이 깨지는 원리
--
-- (2) 실행 전에 예측해 볼 질문
--   Q1. VARCHAR(10) 에 한글 10글자가 들어갈까? 몇 바이트일까?
--   Q2. 'ab' = 'ab  ' (뒤에 공백 둘) 은 참일까?
--   Q3. utf8mb4 VARCHAR(255) 컬럼의 인덱스 key_len 은 얼마일까?
--   Q4. 같은 데이터를 VARCHAR(30) 과 VARCHAR(3000) 에 넣고 정렬하면
--       어느 쪽이 느릴까?
--   Q5. 'Jose' 와 'José' 를 UNIQUE 컬럼에 둘 다 넣을 수 있을까?
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- 1. 글자 수 vs 바이트 수
-- ---------------------------------------------------------------------------
SELECT CHAR_LENGTH('서울') AS chars, LENGTH('서울') AS bytes,
       CHAR_LENGTH('abc')  AS chars2, LENGTH('abc') AS bytes2;
-- utf8mb4: 영문 1바이트, 한글 3바이트, 이모지 4바이트

DROP TABLE IF EXISTS dt_len;
CREATE TABLE dt_len (v VARCHAR(10));
INSERT INTO dt_len VALUES ('가나다라마바사아자차');    -- 10글자 30바이트: OK
INSERT INTO dt_len VALUES ('가나다라마바사아자차카');  -- 11글자: 에러 1406
SELECT v, CHAR_LENGTH(v), LENGTH(v) FROM dt_len;
-- STRICT 모드(8.0 기본)라 에러. STRICT 가 꺼진 옛 서버는 "경고 + 잘라서 저장"
SELECT @@sql_mode;

-- ---------------------------------------------------------------------------
-- 2. CHAR vs VARCHAR — 뒤쪽 공백
-- ---------------------------------------------------------------------------
DROP TABLE IF EXISTS dt_pad;
CREATE TABLE dt_pad (c CHAR(5), v VARCHAR(5));
INSERT INTO dt_pad VALUES ('ab  ', 'ab  ');
SELECT CONCAT('[', c, ']') AS c, CONCAT('[', v, ']') AS v,
       LENGTH(c) AS c_len, LENGTH(v) AS v_len
FROM dt_pad;
-- CHAR 는 저장할 때 공백을 채우고, 읽을 때 뒤쪽 공백을 지운다
-- VARCHAR 는 넣은 그대로

-- 비교는 콜레이션이 정한다
--   8.0 기본 utf8mb4_0900_ai_ci 는 NO PAD → 뒤 공백도 다른 글자
--   예전 기본 utf8mb4_general_ci 는 PAD SPACE → 뒤 공백 무시
SELECT 'ab' = 'ab  ' AS `0900_ai_ci`,
       _utf8mb4'ab' COLLATE utf8mb4_general_ci = 'ab  ' AS general_ci;
SELECT collation_name, pad_attribute
FROM information_schema.collations
WHERE collation_name IN ('utf8mb4_0900_ai_ci', 'utf8mb4_general_ci');

-- ---------------------------------------------------------------------------
-- 3. 길이 바이트와 key_len
-- ---------------------------------------------------------------------------
-- VARCHAR 는 값 앞에 "길이"를 적는다. 행에 저장할 때, 최대 바이트가
-- 255 이하면 1바이트, 넘으면 2바이트. utf8mb4 는 글자당 최대 4바이트라
--   VARCHAR(63) → 63×4 = 252 → 길이 1바이트
--   VARCHAR(64) → 64×4 = 256 → 길이 2바이트
-- 그런데 EXPLAIN 의 key_len 은 이 구분 없이 "항상 +2" 로 계산한다
--   key_len = 글자 수 × 4 + 2 (+1 NULL 허용)
-- 예측해 보고 결과와 맞춰 보자
DROP TABLE IF EXISTS dt_keylen;
CREATE TABLE dt_keylen (
  id   INT PRIMARY KEY,
  a63  VARCHAR(63)  NOT NULL,
  a64  VARCHAR(64)  NOT NULL,
  b255 VARCHAR(255) NOT NULL,
  n255 VARCHAR(255) NULL,
  KEY ix_a63 (a63), KEY ix_a64 (a64), KEY ix_b255 (b255), KEY ix_n255 (n255)
);
EXPLAIN SELECT id FROM dt_keylen WHERE a63  = 'x';  -- 63×4+2   = 254
EXPLAIN SELECT id FROM dt_keylen WHERE a64  = 'x';  -- 64×4+2   = 258
EXPLAIN SELECT id FROM dt_keylen WHERE b255 = 'x';  -- 255×4+2  = 1022
EXPLAIN SELECT id FROM dt_keylen WHERE n255 = 'x';  -- +1(NULL) = 1023

-- 복합 인덱스에서 key_len 은 "몇 번째 컬럼까지 썼나"를 알려준다
-- (02 실습의 idx_status_date key_len 47 = status 42 + date 5)

-- ---------------------------------------------------------------------------
-- 4. 767 바이트와 VARCHAR(255), VARCHAR(191)의 역사
-- ---------------------------------------------------------------------------
-- 옛 InnoDB(ROW_FORMAT=COMPACT/REDUNDANT): 인덱스 키 한 컬럼당 767바이트.
--   utf8(=utf8mb3) VARCHAR(255) → 255×3 = 765 ≤ 767  OK  ← 255 가 관습인 이유
--   utf8mb4        VARCHAR(255) → 255×4 = 1020 > 767 에러
--   utf8mb4        VARCHAR(191) → 191×4 = 764 ≤ 767  OK  ← 191 이 보이는 이유
-- 5.7.7 부터 기본 DYNAMIC → 한도 3072 바이트. 8.0 은 DYNAMIC 이 기본

-- 4-1. COMPACT + utf8mb4 255 → ERROR 1071
DROP TABLE IF EXISTS dt_compact;
CREATE TABLE dt_compact (v VARCHAR(255), KEY (v))
  ROW_FORMAT=COMPACT CHARSET=utf8mb4;
-- 4-2. COMPACT + utf8mb4 191 → OK
CREATE TABLE dt_compact (v VARCHAR(191), KEY (v))
  ROW_FORMAT=COMPACT CHARSET=utf8mb4;
DROP TABLE dt_compact;
-- 4-3. COMPACT + utf8mb3 255 → OK (경고: utf8mb3 는 폐기 예정)
CREATE TABLE dt_compact (v VARCHAR(255), KEY (v))
  ROW_FORMAT=COMPACT CHARSET=utf8mb3;
DROP TABLE dt_compact;

-- 4-4. DYNAMIC(기본) 의 한도 3072: 768×4 = 3072 OK, 769×4 = 3076 에러
DROP TABLE IF EXISTS dt_dyn;
CREATE TABLE dt_dyn (v VARCHAR(769), KEY (v));
CREATE TABLE dt_dyn (v VARCHAR(768), KEY (v));
DROP TABLE dt_dyn;

-- 4-5. 긴 컬럼은 앞부분만 인덱스(prefix index)로
CREATE TABLE dt_dyn (v VARCHAR(2000), KEY ix_v (v(100)));
EXPLAIN SELECT * FROM dt_dyn WHERE v = 'x';  -- 403 = 100×4+2+1(NULL)
-- 대가: Extra 가 Using where — 인덱스로 후보를 찾고 원본 값으로 다시
--   비교한다. 커버링 불가, 정렬에도 못 쓴다
DROP TABLE dt_dyn;

-- 4-6. 행 전체 한도 65,535 바이트 (선언 최대치로 계산)
--   utf8mb4 VARCHAR(10000) 두 개 = 80,000 바이트 → ERROR 1118
DROP TABLE IF EXISTS dt_row;
CREATE TABLE dt_row (a VARCHAR(10000), b VARCHAR(10000));

-- ---------------------------------------------------------------------------
-- 5. 선언 길이를 크게 잡으면 느려지나? — 같은 데이터로 측정
-- ---------------------------------------------------------------------------
DROP TABLE IF EXISTS dt_s30, dt_s3000;
CREATE TABLE dt_s30   (id INT PRIMARY KEY, v VARCHAR(30));
CREATE TABLE dt_s3000 (id INT PRIMARY KEY, v VARCHAR(3000));
INSERT INTO dt_s30   SELECT order_id, order_no FROM orders;
INSERT INTO dt_s3000 SELECT order_id, order_no FROM orders;

-- 디스크 크기: 같다 (실제 길이만큼만 저장)
ANALYZE TABLE dt_s30, dt_s3000;
SELECT table_name, ROUND(data_length / 1024 / 1024, 1) AS data_mb
FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_name IN ('dt_s30', 'dt_s3000');

-- 정렬: 옵티마이저 트레이스로 정렬 계획 수치 보기
--   (performance_schema 없이도 된다. 세션 단위)
SET optimizer_trace = 'enabled=on';
SELECT id, v FROM dt_s30   ORDER BY v DESC LIMIT 1 OFFSET 400000;
SELECT JSON_EXTRACT(trace, '$**.filesort_summary') AS fs
FROM information_schema.optimizer_trace\G
SELECT id, v FROM dt_s3000 ORDER BY v DESC LIMIT 1 OFFSET 400000;
SELECT JSON_EXTRACT(trace, '$**.filesort_summary') AS fs
FROM information_schema.optimizer_trace\G
SET optimizer_trace = 'enabled=off';
-- 읽는 법: key_size·max_rows_per_buffer 는 "선언 최대치"로 잡은 계획 값.
--   그런데 sort_mode 가 varlen_sort_key(가변 길이 정렬 키, 8.0.20+) 라서
--   실제 버퍼에는 실제 길이만큼 들어간다 → spilled 청크 수가 거의 같다

-- 시간 비교 (두 번씩)
SELECT id, v FROM dt_s30   ORDER BY v DESC LIMIT 1 OFFSET 400000;
SELECT id, v FROM dt_s3000 ORDER BY v DESC LIMIT 1 OFFSET 400000;
SELECT id, v FROM dt_s30   ORDER BY v DESC LIMIT 1 OFFSET 400000;
SELECT id, v FROM dt_s3000 ORDER BY v DESC LIMIT 1 OFFSET 400000;
-- 결론: 8.0 에선 선언 길이 자체로 느려지지는 않는다.
--   그래도 "필요한 만큼"으로 잡는 이유: 위 4의 인덱스 한도, 4-6 의 행 한도,
--   그리고 길이 제약 자체가 잘못된 데이터를 막는 검증이기 때문.
--   (5.7 이하, MEMORY 엔진 임시 테이블, 일부 드라이버/ORM 버퍼는
--    선언 최대치로 메모리를 잡는다)
DROP TABLE dt_s30, dt_s3000;

-- ---------------------------------------------------------------------------
-- 6. 콜레이션: 대소문자 · 악센트 무시가 UNIQUE 에도 적용된다
-- ---------------------------------------------------------------------------
SELECT 'a' = 'A' AS case_ci, 'e' = 'é' AS accent_ai;
DROP TABLE IF EXISTS dt_uk;
CREATE TABLE dt_uk (name VARCHAR(20) PRIMARY KEY);
INSERT INTO dt_uk VALUES ('Jose');
INSERT INTO dt_uk VALUES ('José');   -- ERROR 1062 중복!
INSERT INTO dt_uk VALUES ('JOSE');   -- ERROR 1062 중복!
-- 구분해야 하면 컬럼 콜레이션을 utf8mb4_0900_as_cs 또는 utf8mb4_bin 으로.
-- 단, 03 실습처럼 조인 상대와 콜레이션이 다르면 인덱스를 못 탈 수 있다

-- ---------------------------------------------------------------------------
-- 7. utf8mb3 에는 이모지가 안 들어간다
-- ---------------------------------------------------------------------------
DROP TABLE IF EXISTS dt_emoji;
CREATE TABLE dt_emoji (m3 VARCHAR(10) CHARSET utf8mb3,
                       m4 VARCHAR(10) CHARSET utf8mb4);
INSERT INTO dt_emoji (m4) VALUES ('좋아요😀');   -- OK
INSERT INTO dt_emoji (m3) VALUES ('좋아요😀');   -- ERROR 1366
SELECT m4, CHAR_LENGTH(m4), LENGTH(m4) FROM dt_emoji;

-- ---------------------------------------------------------------------------
-- 8. 보너스: 한글이 ì„œìš¸ 로 깨지는 원리 (이 실습 준비 중 실제로 겪음)
-- ---------------------------------------------------------------------------
-- '서울' 의 utf8mb4 바이트 6개를 latin1 글자로 "잘못" 읽으면
SELECT HEX('서울') AS utf8_bytes,
       CONVERT(BINARY CONVERT('서울' USING utf8mb4) USING latin1) AS as_latin1;
-- 그걸 다시 utf8mb4 로 저장하면 6바이트가 13바이트가 된다 (이중 인코딩)
SELECT LENGTH(CONVERT(CONVERT(BINARY '서울' USING latin1) USING utf8mb4))
       AS double_encoded_bytes;
-- 원인은 대개 "클라이언트 연결 문자셋". 확인:
SHOW SESSION VARIABLES LIKE 'character_set_c%';
-- 이 저장소는 my.cnf [client] 와 mysql.sh 의 --default-character-set 로 막았다

-- ---------------------------------------------------------------------------
-- 정리
-- ---------------------------------------------------------------------------
DROP TABLE IF EXISTS dt_len, dt_pad, dt_keylen, dt_uk, dt_emoji, dt_row;
