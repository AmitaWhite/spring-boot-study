# 샤딩 — 런북

[concept.md](concept.md)의 실험을 따라 하는 순서와 원본 출력이다. 출력은 2026-12-26 16시대에 아래 명령을 그대로 돌려 받은 것이다(검토를 반영하며 다시 돌렸다). 행 수 · 결과는 회차마다 같았고, 시간은 흔들렸다. 회차마다 그때의 부하 평균(`uptime`의 1분 값)을 적었다. 3-2에는 같은 날 12시대에 부하가 클 때(15 ~ 42) 돌린 회차도 남겼다.

## 준비

- Docker(OrbStack)와 받아 둔 이미지 `mysql:8.0` · `redis:7-alpine`. 새로 받는 것은 없다(compose의 `pull_policy: never`).
- 포트 127.0.0.1:18380 · 18381(MySQL 샤드 둘). Redis는 포트를 열지 않는다.
- 메모리: MySQL 한 대 768MB 상한 · 버퍼 풀 256MB, Redis 한 대 128MB 상한. 데이터는 컨테이너 메모리(tmpfs)에 있다.
- Gradle은 JDK 17로 띄우고 실험은 toolchain 21로 돈다. 레포 루트에서 친다. fish · zsh 둘 다 그대로 된다.

```bash
cd docs/notes/sharding && docker compose up -d && cd ../../..
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q --offline shardLab -Pscenario=first
```

아래에서는 `env JAVA_HOME=… ./gradlew -q --offline`을 줄여 `./gradlew -q shardLab`로 적는다. 첫 실행은 MySQL이 뜰 때까지 기다린다(30초 ~ 1분). 주문 20만 행은 처음 한 번 넣고(약 20초), 다음부터는 그대로 쓴다.

샤드에 직접 붙기(2절 · "할 수 있다"에서 쓴다):

```bash
docker exec -it shard-lab-mysql0 mysql -uroot -plab shard
docker exec -it shard-lab-mysql1 mysql -uroot -plab shard
```

| 시나리오    | 걸린 시간(이 맥) | 절 |
| ----------- | ---------------- | -- |
| `first`     | 20 ~ 40초(처음은 데이터 넣기까지) | 1 |
| `partition` | 20 ~ 40초        | 2 |
| `key`       | 1 ~ 3분          | 3 |
| `reshard`   | 수 초            | 4 |
| `cross`     | 30초 ~ 1분       | 5 |
| `id`        | 10 ~ 20초(`--shard.only=ai` · `snow`) | 6 |
| `redis`     | 10 ~ 20초        | 7 |

## 1. 먼저 찍어 보기

```bash
./gradlew -q shardLab -Pscenario=first
```

부하 평균 2.60.

```text
# shardLab first · 2026-12-26 16:18:07 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · MySQL 8.0.46 × 2 (127.0.0.1:18380 · 18381)

## 1 샤드 둘에 주문 나눠 넣기 — user_id % 2
  샤드 0: orders 99,715행
  샤드 1: orders 100,285행
  정답(두 샤드 전체를 앱에서 정렬한 최근 20개): 샤드 0에서 14개, 샤드 1에서 6개

## 1 최근 주문 20개
  방법                          받은 행  거친 행(샤드 0 · 1)  정답과 같은 것
  샤드 0에만 LIMIT 20                20               21 · 0             14/20
  샤드마다 LIMIT 10 → 합쳐 20        20              11 · 11             16/20
  샤드마다 LIMIT 20 → 합쳐 20        40              21 · 21             20/20
  (3회 돌려 처음과 다른 회차만 따로 찍는다)
```

- "거친 행"은 샤드마다 `FLUSH STATUS` 뒤 `SHOW SESSION STATUS LIKE 'Handler_read%'`의 합이다. `LIMIT 20` 한 번은 `read_key 1 + read_last 1 + read_prev 19 = 21`로 찍힌다(`mysql`로 직접 쳐서 확인).
- 정답은 두 샤드의 `(created_at, id)` 20만 행을 앱에서 전부 정렬해 얻는다.

## 2. 샤딩 전에 — 정말 필요한가

```bash
./gradlew -q shardLab -Pscenario=partition
```

부하 평균 3.25.

```text
# shardLab partition · 2026-12-26 16:24:12 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · MySQL 8.0.46 × 2 (127.0.0.1:18380 · 18381)

## 2-1 PK 에 파티션 키(created_at)가 없으면
  1503 A PRIMARY KEY must include all columns
      in the table's partitioning function
      (prefixed columns are not considered).
  PRIMARY KEY (id, created_at) 로 바꾸면 → 만들어졌다

## 2-2 orders_p — 2026년 1 ~ 12월, 달마다 50,000행 = 600,000행 (넣는 데 19.8초)
  WHERE created_at >= '2026-03-01' AND created_at < '2026-04-01'
    → partitions: p202603
  WHERE created_at >= '2026-03-15' AND created_at < '2026-05-10'
    → partitions: p202603,p202604,p202605
  WHERE YEAR(created_at) = 2026 AND MONTH(created_at) = 3
    → partitions: 13개 전부 (p202601 … pmax)
  WHERE user_id = 42
    → partitions: 13개 전부 (p202601 … pmax)

## 2-3 한 달 치(50,000행) 지우기 — DELETE vs DROP PARTITION
  (지운 행 = 서버가 센 Innodb_rows_deleted 의 차이)
  회차  DELETE 한 달    ms   지운 행   DROP PARTITION 다른 달    ms   지운 행
     1   1월 50,000행   283    50,000    2월 50,000행         178.4         0
     2   3월 50,000행   539    50,000    4월 50,000행          23.5         0
     3   5월 50,000행   303    50,000    6월 50,000행          27.7         0
  남은 행: 300,000
```

같은 명령을 두 번 더(부하 평균 3.90 · 3.66):

```text
## 2-3 한 달 치(50,000행) 지우기 — DELETE vs DROP PARTITION
  (지운 행 = 서버가 센 Innodb_rows_deleted 의 차이)
  회차  DELETE 한 달    ms   지운 행   DROP PARTITION 다른 달    ms   지운 행
     1   1월 50,000행   216    50,000    2월 50,000행         103.9         0
     2   3월 50,000행   290    50,000    4월 50,000행          46.8         0
     3   5월 50,000행   264    50,000    6월 50,000행          24.5         0
  남은 행: 300,000

## 2-3 한 달 치(50,000행) 지우기 — DELETE vs DROP PARTITION
  (지운 행 = 서버가 센 Innodb_rows_deleted 의 차이)
  회차  DELETE 한 달    ms   지운 행   DROP PARTITION 다른 달    ms   지운 행
     1   1월 50,000행   205    50,000    2월 50,000행          84.8         0
     2   3월 50,000행   256    50,000    4월 50,000행          25.8         0
     3   5월 50,000행   259    50,000    6월 50,000행          23.0         0
  남은 행: 300,000
```

- 2-3은 회차마다 다른 달을 지운다(`DELETE`는 홀수 달, `DROP PARTITION`은 짝수 달). 끝에 `orders_p`를 지운다.
- 세 번 9쌍: `DELETE` 205 ~ 539ms, `DROP PARTITION` 23.0 ~ 178.4ms. 9쌍 모두 `DROP`이 빨랐고, 9회 중 8회는 110ms 아래였다. 지운 행(`Innodb_rows_deleted`)은 늘 50,000 대 0이다.
- 같은 날 12시대(부하 평균 15 ~ 42)의 앞선 판에서는 `DROP`이 수백 ms 걸린 회차가 있었고, 한 번은 `DELETE`보다 느렸다.

직접 쳐 보기 — 샤드 0에 붙어 작은 파티션 표를 만들고 `EXPLAIN`만 본다(행이 없어도 프루닝은 보인다).

```sql
CREATE TABLE pt (
  id BIGINT NOT NULL, user_id INT NOT NULL, created_at DATETIME NOT NULL,
  PRIMARY KEY (id, created_at)
) PARTITION BY RANGE COLUMNS (created_at) (
  PARTITION p202602 VALUES LESS THAN ('2026-03-01'),
  PARTITION p202603 VALUES LESS THAN ('2026-04-01'),
  PARTITION pmax    VALUES LESS THAN (MAXVALUE)
);
EXPLAIN SELECT * FROM pt
 WHERE created_at >= '2026-03-01' AND created_at < '2026-04-01';
EXPLAIN SELECT * FROM pt WHERE MONTH(created_at) = 3;
DROP TABLE pt;
```

첫 `EXPLAIN`의 `partitions`가 `p202603`, 둘째가 `p202602,p202603,pmax`면 된다.

새 달을 넣을 파티션이 없으면 — `pmax` 없이 2 · 3월만 있는 표에 4월 행을 넣었다(샤드 1에서 직접 쳤다).

```sql
CREATE TABLE np (id BIGINT, created_at DATETIME, PRIMARY KEY (id, created_at))
  PARTITION BY RANGE COLUMNS (created_at) (
  PARTITION p202602 VALUES LESS THAN ('2026-03-01'),
  PARTITION p202603 VALUES LESS THAN ('2026-04-01'));
INSERT INTO np VALUES (1, '2026-03-31 23:59:59');
INSERT INTO np VALUES (2, '2026-04-01 00:00:00');
DROP TABLE np;
```

```text
ERROR 1526 (HY000) at line 1: Table has no partition for value from column_list
```

첫 `INSERT`는 들어가고 둘째(4월)가 1526으로 실패한다.

## 3. 샤드 키 고르기

```bash
./gradlew -q shardLab -Pscenario=key
```

부하 평균 7.31.

```text
# shardLab key · 2026-12-26 16:19:30 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · MySQL 8.0.46 × 2 (127.0.0.1:18380 · 18381)

## 3-1 새 주문 10,000건이 어느 샤드로 가나 (샤드별 Innodb_rows_inserted 차이)
  샤드 키 · 나누는 법                      샤드 0    샤드 1
  (참고) 기존 20만 행을 created_at 범위로   130,319    69,681  ← 계산
  created_at 범위 (7월 1일 경계)                 0    10,000
  user_id % 2                                4,966     5,034
  user_id % 2, 사용자 42가 20%               5,961     4,039
  (계산) 같은 데이터를 user_id % 16 으로
         가장 큰 샤드 2,495 (25%) · 가장 작은 샤드 463

## 3-2 주문 40,000건을 user_id % N 으로 논리 샤드 N개에 (서버 둘에 번갈아)
   찾기 300번의 한 번당 ms — 중앙값 / p99
  N   user_id로   order_no로(차례로)    order_no로(동시에)  보낸 쿼리
  2   0.94 / 3.9         1.90 / 5.0         1.22 / 4.8     2
  4   0.56 / 2.1         2.25 / 7.2         1.05 / 2.9     4
  8   0.55 / 1.8        4.33 / 12.0         1.51 / 4.3     8
  16  0.73 / 2.7       11.71 / 36.0         2.18 / 6.5    16
  (예열 1회 뒤 3회 × 300번을 모은 값. user_id로는 쿼리 1개)
```

3-2만 두 번 더(`-Pargs='--shard.only=scatter'`, 부하 평균 5.84 · 5.95):

```text
## 3-2 주문 40,000건을 user_id % N 으로 논리 샤드 N개에 (서버 둘에 번갈아)
   찾기 300번의 한 번당 ms — 중앙값 / p99
  N   user_id로   order_no로(차례로)    order_no로(동시에)  보낸 쿼리
  2   0.63 / 1.5         1.23 / 3.0         0.87 / 2.0     2
  4   0.52 / 1.8         2.07 / 7.5         1.07 / 3.4     4
  8   0.51 / 1.8        4.07 / 11.1         1.36 / 4.4     8
  16  0.63 / 2.8        9.96 / 32.6         2.00 / 6.2    16
  (예열 1회 뒤 3회 × 300번을 모은 값. user_id로는 쿼리 1개)

## 3-2 주문 40,000건을 user_id % N 으로 논리 샤드 N개에 (서버 둘에 번갈아)
   찾기 300번의 한 번당 ms — 중앙값 / p99
  N   user_id로   order_no로(차례로)    order_no로(동시에)  보낸 쿼리
  2   0.53 / 1.3         1.04 / 2.3         0.75 / 1.5     2
  4   0.59 / 1.4         2.30 / 5.4         1.10 / 2.8     4
  8   0.53 / 1.9        4.38 / 11.3         1.34 / 3.7     8
  16  0.57 / 2.0        9.15 / 21.3         1.80 / 4.8    16
  (예열 1회 뒤 3회 × 300번을 모은 값. user_id로는 쿼리 1개)
```

이 세 번에서 N=16의 동시 묻기는 1.80 ~ 2.18ms, N=2의 1.8 ~ 2.4배다. 같은 날 12시대에 부하가 클 때 돌린 세 판(검토 전 런북에 실었던 것)은 이랬다.

```text
## 3-2 (부하 평균 31 ~ 42, 12:24, -Pscenario=key 의 3-2)
  N   user_id로   order_no로(차례로)    order_no로(동시에)  보낸 쿼리
  2   0.86 / 29.3        1.76 / 52.2        1.18 / 40.1     2
  4   1.27 / 5.5        5.45 / 29.9        2.27 / 12.7     4
  8   1.34 / 5.9       11.75 / 43.8        3.57 / 19.8     8
  16  1.66 / 25.6      31.24 / 358.3        7.37 / 87.9    16
## 3-2 (부하 평균 15 안팎, 12:10)
  N   user_id로   order_no로(차례로)    order_no로(동시에)  보낸 쿼리
  2   0.51 / 1.1         1.02 / 2.3         0.73 / 1.5     2
  4   0.50 / 1.0         1.99 / 3.4         0.89 / 1.7     4
  8   0.66 / 1.5        5.38 / 12.3         1.54 / 3.3     8
  16  0.51 / 1.5        7.87 / 22.3         1.72 / 4.7    16
## 3-2 (부하 평균 32 ~ 42, 12:28)
  N   user_id로   order_no로(차례로)    order_no로(동시에)  보낸 쿼리
  2   2.39 / 8.9        5.06 / 15.6        3.31 / 12.9     2
  4   2.23 / 21.2        9.20 / 84.2        4.21 / 65.7     4
  8   1.56 / 8.1       13.76 / 55.3        4.29 / 22.9     8
  16  1.97 / 9.9      34.83 / 121.0        7.93 / 43.4    16
```

여섯 번 모두 같은 모양이다. `user_id`로는 N과 상관없이 비슷하고, 차례로 물으면 N에 비례하고, 동시에 물어도 N과 함께 는다. 부하가 클 때(12시대 세 판) N=16 동시는 1.7 ~ 7.9ms, N=2의 2.4 ~ 6.2배였다. 이 맥은 4코어에 MySQL 두 대가 함께 돌아서 동시에 보낸 쿼리끼리 CPU를 다툰 몫도 섞였다.

- 3-1의 샤드별 건수는 두 샤드의 `SHOW GLOBAL STATUS LIKE 'Innodb_rows_inserted'`를 넣기 전후로 뺀 값이다. 표 `new_orders`는 줄마다 비운다.
- 3-2는 스키마 `sg<N>_<번호>`를 만들어 쓰고 끝에 지운다.

## 4. 다시 나누기

```bash
./gradlew -q shardLab -Pscenario=reshard
```

```text
# shardLab reshard · 2026-12-26 16:21:55 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · MySQL 8.0.46 × 2 (127.0.0.1:18380 · 18381)

## 4 지금: user_id % 2 로 샤드 둘에 주문 200,000행 · 사용자 10,000명
  바꾸는 법                   옮길 행    비율   최소  옮긴 뒤 서버별 몫(%)
  user_id % 2 → % 3          133,707   66.9%  33.3%  33 · 33 · 33
  user_id % 2 → % 4           99,794   49.9%  50.0%  25 · 25 · 25 · 25
  슬롯 16개, 서버 2 → 3       74,944   37.5%  33.3%  31 · 31 · 37
  슬롯 16개, 서버 2 → 4       99,769   49.9%  50.0%  25 · 25 · 25 · 25
  (최소 = 서버마다 고르게 나눴다면 새 서버 몫만큼은 어차피 옮겨야 하는 비율)
  (슬롯 = 처음부터 user_id % 16 으로 나눠 슬롯 0-7 은 서버 0, 8-15 는 서버 1)
  슬롯으로 서버 셋: 서버 0 = 슬롯 0-4, 서버 1 = 8-12, 새 서버 = 5-7 · 13-15
```

행을 실제로 옮기지는 않는다. 두 샤드의 `SELECT user_id, COUNT(*) … GROUP BY user_id`로 사용자별 주문 수를 받아, 사는 곳이 바뀌는 사용자의 주문을 더한다. 슬롯 방식은 새 서버에 슬롯을 몇 개 주느냐로 비율이 정해진다. 서버 셋에서 새 서버에 6개를 준 것은 고른 것이다(5개면 31.3%).

## 5. 샤드를 넘으면 깨지는 것

```bash
./gradlew -q shardLab -Pscenario=cross
# page · unique · topk · tx 중 골라서
./gradlew -q shardLab -Pscenario=cross -Pargs='--shard.only=page'
```

부하 평균 5.13.

```text
# shardLab cross · 2026-12-26 16:21:58 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · MySQL 8.0.46 × 2 (127.0.0.1:18380 · 18381)

## 5-1 최근 주문 목록 size 20 — 샤드 둘에서 한 쪽(page) 만들기
  쪽    방법             받은 행  거친 행(샤드 0 · 1)  정답    ms
  1     전체 OFFSET          40              21 · 21  같다   3.5 · 2.6 · 2.1
  1     샤드마다 절반        20              11 · 11  다르다 1.9 · 1.9 · 2.3
  1     keyset               40              21 · 21  같다   2.3 · 2.7 · 3.1
  10    전체 OFFSET         400            201 · 201  같다   6.3 · 5.5 · 5.0
  10    샤드마다 절반        20            101 · 101  다르다 2.5 · 2.0 · 2.1
  10    keyset               40              21 · 21  같다   3.6 · 3.6 · 3.7
  100   전체 OFFSET       4,000        2,001 · 2,001  같다   29 · 30 · 17
  100   샤드마다 절반        20        1,001 · 1,001  다르다 2.5 · 2.5 · 2.2
  100   keyset               40              21 · 21  같다   3.4 · 3.5 · 3.4
  1000  전체 OFFSET      40,000      20,001 · 20,001  같다   217 · 174 · 155
  1000  샤드마다 절반        20      10,001 · 10,001  다르다 6.6 · 6.3 · 6.3
  1000  keyset               40              21 · 21  같다   3.6 · 3.9 · 3.3
  2500  전체 OFFSET     100,000      50,001 · 50,001  같다   357 · 358 · 348
  2500  샤드마다 절반        20      25,001 · 25,001  다르다 14 · 14 · 14
  2500  keyset               40              21 · 21  같다   3.0 · 3.2 · 3.1
  (ms: 예열 1회 뒤 3회. 두 샤드의 SELECT 를 차례로 받는 데까지, 합치기 빼고)
  (샤드마다 절반 = 각 샤드에서 OFFSET/2 를 건너뛰고 10행씩)

## 5-2 이메일 유니크 — 샤드 키 user_id, 샤드마다 UNIQUE KEY (email)
  가입 user_id=1 (샤드 1) kim@example.com → OK
  가입 user_id=2 (샤드 0) kim@example.com → OK
  두 샤드에서 email = 'kim@example.com' 인 행: 1 + 1

## 5-2 고친 꼴 — 조회 표 email_index(email PK)에 먼저 넣는다
   이 표는 이메일로 나눈다: crc32(email) % 2 = 샤드 0
  가입 user_id=1: email_index OK → users(샤드 1) OK
  가입 user_id=2: email_index 1062 Duplicate entry 'kim@example.com'
      for key 'email_index.PRIMARY'

## 5-3 가장 많이 팔린 상품 5개 — 샤드 둘
  샤드 0의 TOP 5: 3(622) 2(602) 4(596) 1(586) 5(571)
  샤드 1의 TOP 5: 10(629) 6(614) 9(604) 7(598) 8(578)
  (가) 샤드마다 TOP 5 → 합쳐 TOP 5 (받은 행 10)
      10(629) 3(622) 6(614) 9(604) 2(602)
  (나) 샤드마다 상품별 개수 전부 → 합쳐 TOP 5 (받은 행 2,012)
      11(800) 10(629) 3(622) 6(614) 9(604)
  상품 11: 샤드 0에서 386, 샤드 1에서 414

## 5-4 계좌 1(샤드 1) → 계좌 2(샤드 0)로 10,000원 이체
   샤드 1 커밋 → (샤드 0 커밋 전에) 이체 프로세스를 kill -9
  회차  샤드 0 열린 트랜잭션    계좌 1      계좌 2          합
        (죽이기 전 → 뒤)
     1  1 → 0              990,000   1,000,000   1,990,000
     2  1 → 0              990,000   1,000,000   1,990,000
     3  1 → 0              990,000   1,000,000   1,990,000
  (처음 합 2,000,000)
```

5-1만 두 번 더(`--shard.only=page`, 부하 평균 5.61 · 5.68, 머리 줄은 뺐다):

```text
## 5-1 최근 주문 목록 size 20 — 샤드 둘에서 한 쪽(page) 만들기
  쪽    방법             받은 행  거친 행(샤드 0 · 1)  정답    ms
  1     전체 OFFSET          40              21 · 21  같다   4.4 · 2.5 · 2.5
  1     샤드마다 절반        20              11 · 11  다르다 2.2 · 2.4 · 2.2
  1     keyset               40              21 · 21  같다   2.4 · 2.3 · 2.0
  10    전체 OFFSET         400            201 · 201  같다   16 · 6.4 · 5.4
  10    샤드마다 절반        20            101 · 101  다르다 2.6 · 2.6 · 2.9
  10    keyset               40              21 · 21  같다   4.1 · 3.9 · 5.5
  100   전체 OFFSET       4,000        2,001 · 2,001  같다   35 · 25 · 17
  100   샤드마다 절반        20        1,001 · 1,001  다르다 3.0 · 2.8 · 4.0
  100   keyset               40              21 · 21  같다   4.5 · 3.6 · 3.6
  1000  전체 OFFSET      40,000      20,001 · 20,001  같다   216 · 204 · 212
  1000  샤드마다 절반        20      10,001 · 10,001  다르다 8.6 · 6.8 · 7.9
  1000  keyset               40              21 · 21  같다   3.8 · 5.1 · 3.7
  2500  전체 OFFSET     100,000      50,001 · 50,001  같다   399 · 372 · 416
  2500  샤드마다 절반        20      25,001 · 25,001  다르다 15 · 19 · 23
  2500  keyset               40              21 · 21  같다   4.4 · 4.9 · 4.3
  (ms: 예열 1회 뒤 3회. 두 샤드의 SELECT 를 차례로 받는 데까지, 합치기 빼고)
  (샤드마다 절반 = 각 샤드에서 OFFSET/2 를 건너뛰고 10행씩)

## 5-1 최근 주문 목록 size 20 — 샤드 둘에서 한 쪽(page) 만들기
  쪽    방법             받은 행  거친 행(샤드 0 · 1)  정답    ms
  1     전체 OFFSET          40              21 · 21  같다   4.3 · 3.4 · 2.8
  1     샤드마다 절반        20              11 · 11  다르다 3.6 · 2.5 · 2.3
  1     keyset               40              21 · 21  같다   3.1 · 2.5 · 2.6
  10    전체 OFFSET         400            201 · 201  같다   9.1 · 8.3 · 7.0
  10    샤드마다 절반        20            101 · 101  다르다 2.9 · 2.7 · 2.8
  10    keyset               40              21 · 21  같다   4.4 · 3.7 · 4.6
  100   전체 OFFSET       4,000        2,001 · 2,001  같다   35 · 35 · 23
  100   샤드마다 절반        20        1,001 · 1,001  다르다 2.9 · 2.6 · 2.6
  100   keyset               40              21 · 21  같다   3.7 · 4.4 · 3.7
  1000  전체 OFFSET      40,000      20,001 · 20,001  같다   354 · 235 · 206
  1000  샤드마다 절반        20      10,001 · 10,001  다르다 10 · 8.3 · 7.8
  1000  keyset               40              21 · 21  같다   3.7 · 4.5 · 3.2
  2500  전체 OFFSET     100,000      50,001 · 50,001  같다   392 · 368 · 369
  2500  샤드마다 절반        20      25,001 · 25,001  다르다 15 · 14 · 14
  2500  keyset               40              21 · 21  같다   3.1 · 3.4 · 3.3
  (ms: 예열 1회 뒤 3회. 두 샤드의 SELECT 를 차례로 받는 데까지, 합치기 빼고)
  (샤드마다 절반 = 각 샤드에서 OFFSET/2 를 건너뛰고 10행씩)
```

- 세 번 × 3회: 1000쪽 전체 OFFSET 155 ~ 354ms, keyset 3.2 ~ 5.1ms. 받은 행 · 거친 행 · 정답 여부는 회차마다 같았다.
- 5-4는 자식 JVM(`ShardLab --shard.scenario=transfer-child`)이 두 샤드에 트랜잭션을 열고 샤드 1만 커밋한 뒤 `COMMITTED shard1`을 찍는다. 부모가 그 줄을 보자마자 `Process.destroyForcibly()`(macOS에서 SIGKILL)로 죽인다. "열린 트랜잭션"은 샤드 0의 `information_schema.innodb_trx` 행 수다.

## 6. 전역 ID

```bash
./gradlew -q shardLab -Pscenario=id
# 6-1만 · 6-2만
./gradlew -q shardLab -Pscenario=id -Pargs='--shard.only=ai'
./gradlew -q shardLab -Pscenario=id -Pargs='--shard.only=snow'
```

부하 평균 3.31.

```text
# shardLab id · 2026-12-26 16:26:56 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · MySQL 8.0.46 × 2 (127.0.0.1:18380 · 18381)

## 6-1 샤드마다 AUTO_INCREMENT — 주문 3건씩
  샤드 0: id [1, 2, 3]
  샤드 1: id [1, 2, 3]

## 6-1 띄워 세기 — auto_increment_increment = 2, offset = 샤드 번호 + 1
  샤드 0: id [1, 3, 5]
  샤드 1: id [2, 4, 6]
## 6-1 샤드를 셋으로 — increment = 3 으로 바꾸고, 새 샤드는 offset = 3
  샤드 0: 이어서 id [7, 10, 13]
  샤드 1: 이어서 id [8, 11, 14]
  새 샤드: id [3, 6, 9]

## 6-2 Snowflake 모양 ID — 서버 번호 1, 한 스레드에서 1,000,000개
  예: 130209723336101888
    = 시각 31044417223 ms (2026-12-26T16:26:57.223) | 서버 1 | 순번 0
  시계               지킴    ms     중복  거꾸로  순번 대기  시계 대기(ms)
  그대로             예        249        0       0       244          0
  그대로             예        251        0       0       243          0
  그대로             예        244        0       0       244          0
  50만 번째에 -10ms  아니오    244    43154       1       243          0
      되감긴 폭 10ms · 순번 2193 → 꽉 채웠다면 10 × 4,096 + 2193 + 1 = 43,154
  50만 번째에 -10ms  예        254        0       0       244         10
  50만 번째에 -10ms  아니오    244    41248       1       244          0
      되감긴 폭 10ms · 순번 287 → 꽉 채웠다면 10 × 4,096 + 287 + 1 = 41,248
  50만 번째에 -10ms  예        254        0       0       244         10
  50만 번째에 -10ms  아니오    244    41248       1       244          0
      되감긴 폭 10ms · 순번 287 → 꽉 채웠다면 10 × 4,096 + 287 + 1 = 41,248
  50만 번째에 -10ms  예        284        0       0       244         10
  (중복 = 이미 나온 값, 거꾸로 = 바로 앞 ID 보다 작은 것)
```

6-2만 두 번 더(`--shard.only=snow`, 부하 평균 3.68 · 3.79):

```text
## 6-2 Snowflake 모양 ID — 서버 번호 1, 한 스레드에서 1,000,000개
  예: 130209745985343488
    = 시각 31044422623 ms (2026-12-26T16:27:02.623) | 서버 1 | 순번 0
  시계               지킴    ms     중복  거꾸로  순번 대기  시계 대기(ms)
  그대로             예        248        0       0       244          0
  그대로             예        245        0       0       244          0
  그대로             예        246        0       0       244          0
  50만 번째에 -10ms  아니오    277    43093       1       243          0
      되감긴 폭 10ms · 순번 2132 → 꽉 채웠다면 10 × 4,096 + 2132 + 1 = 43,093
  50만 번째에 -10ms  예        254        0       0       243         10
  50만 번째에 -10ms  아니오    244    41248       1       244          0
      되감긴 폭 10ms · 순번 287 → 꽉 채웠다면 10 × 4,096 + 287 + 1 = 41,248
  50만 번째에 -10ms  예        257        0       0       244         10
  50만 번째에 -10ms  아니오    296    43730       1       239          0
      되감긴 폭 10ms · 순번 2769 → 꽉 채웠다면 10 × 4,096 + 2769 + 1 = 43,730
  50만 번째에 -10ms  예        260        0       0       244         10
  (중복 = 이미 나온 값, 거꾸로 = 바로 앞 ID 보다 작은 것)

## 6-2 Snowflake 모양 ID — 서버 번호 1, 한 스레드에서 1,000,000개
  예: 130209770199060480
    = 시각 31044428396 ms (2026-12-26T16:27:08.396) | 서버 1 | 순번 0
  시계               지킴    ms     중복  거꾸로  순번 대기  시계 대기(ms)
  그대로             예        248        0       0       244          0
  그대로             예        248        0       0       243          0
  그대로             예        266        0       0       243          0
  50만 번째에 -10ms  아니오    251    43911       1       228          0
      되감긴 폭 10ms · 순번 3181 → 꽉 채웠다면 10 × 4,096 + 3181 + 1 = 44,142
  50만 번째에 -10ms  예        259        0       0       244         10
  50만 번째에 -10ms  아니오    247    41248       1       244          0
      되감긴 폭 10ms · 순번 287 → 꽉 채웠다면 10 × 4,096 + 287 + 1 = 41,248
  50만 번째에 -10ms  예        254        0       0       244         10
  50만 번째에 -10ms  아니오    260    41248       1       244          0
      되감긴 폭 10ms · 순번 287 → 꽉 채웠다면 10 × 4,096 + 287 + 1 = 41,248
  50만 번째에 -10ms  예        254        0       0       244         10
  (중복 = 이미 나온 값, 거꾸로 = 바로 앞 ID 보다 작은 것)
```

- 6-1의 "새 샤드"는 샤드 0 안의 새 표 `t_ai_new`로 흉내 냈다. 띄워 세기는 세션 변수(`SET SESSION auto_increment_increment …`)로 건다.
- 6-2의 중복 수는 시계를 되감은 10ms 동안 생성기가 이미 낸 id 수다. 매 ms 4,096개를 꽉 채워 냈다면 `10 × 4,096 + 되감길 때의 순번 + 1`이고, 순번은 4,095까지라 45,056(= 11 × 4,096)을 못 넘는다. 위 세 번 9회는 41,248 ~ 43,911개였다. 8회는 식과 같았다.
- 셋째 판 첫 회는 43,911로 식(44,142)보다 적다. 순번 대기가 228번으로 다른 회(243 · 244)보다 적다. 생성기가 바빠 어느 ms를 꽉 채우지 못하면 되감긴 10ms 동안 낸 id가 적어 중복도 적다. 같은 날 12시대(부하 평균 30 안팎) 판에서는 19,683 · 21,255개까지 내려갔다.
- 41,248이 자주 나온다. 생성기가 첫 ms부터 꽉 채우면 50만 번째 id는 늘 123번째 ms의 순번 287이다(50만 = 122 × 4,096 + 288).
- "지킴"은 9회 모두 중복 0, 시계 대기 10ms다. 시계 그대로 100만 개는 244 ~ 266ms.

"할 수 있다"의 예외 판 — `next()`의 `guard` 블록 안을 `throw new IllegalStateException("시계가 뒤로 갔다");`로 바꾸고 `-Pargs='--shard.only=snow --shard.reps=1'`로 돌렸다(줄을 골랐다).

```text
  50만 번째에 -10ms  아니오    249    43075       1       242          0
      되감긴 폭 10ms · 순번 2114 → 꽉 채웠다면 10 × 4,096 + 2114 + 1 = 43,075
Exception in thread "main" java.lang.IllegalStateException: 시계가 뒤로 갔다

FAILURE: Build failed with an exception.
```

지킴 없는 줄은 그대로 찍히고, 지키는 판에서 예외로 멈춘다.

## 7. Redis Cluster

```bash
cd docs/notes/sharding && docker compose --profile redis up -d && cd ../../..
./gradlew -q shardLab -Pscenario=redis
```

```text
# shardLab redis · 2026-12-26 16:22:42 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS

# redis-cli 7.4.9 · 마스터 3대, 복제본 없음

## 7-1 슬롯 16384개를 세 대가 나눠 맡는다 (CLUSTER NODES)
  redis1: 슬롯 0 - 5460
  redis2: 슬롯 5461 - 10922
  redis3: 슬롯 10923 - 16383

## 7-2 키 → 슬롯 (CLUSTER KEYSLOT) · 자바로 계산한 CRC16 % 16384
  user:1           슬롯 10778 (자바 10778) → redis2
  user:2           슬롯  6777 (자바  6777) → redis2
  user:3           슬롯  2648 (자바  2648) → redis1
  {user:1}:cart    슬롯 10778 (자바 10778) → redis2
  {user:1}:orders  슬롯 10778 (자바 10778) → redis2

## 7-3 redis1 에 붙은 클러스터 모드 아닌 클라이언트 (redis-cli, -c 없이)
  > SET user:4 hello
  MOVED 15039 192.168.156.6:6379
## 7-3 같은 명령을 -c(클러스터 모드)로
  > SET user:4 hello
  OK

## 7-4 여러 키를 한 명령에 (-c)
  > MGET user:1 user:4     (redis2 · redis3)
  CROSSSLOT Keys in request don't hash to the same slot
  > MGET user:1 user:2     (둘 다 redis2, 슬롯 10778 · 6777)
  CROSSSLOT Keys in request don't hash to the same slot
  > MSET {user:1}:cart c1 {user:1}:orders o1
  OK
  > MGET {user:1}:cart {user:1}:orders
  c1 · o1

## 7-5 키 100,000개가 어디로 가나 (자바 CRC16 으로 계산)
  user:%d            쓰인 슬롯 16,120
      {redis1=33359, redis2=33289, redis3=33352}
  {shop:1}:item:%d   쓰인 슬롯      1
      {redis1=100000, redis2=0, redis3=0}
```

- 처음 실행에서 `redis-cli --cluster create <세 IP>:6379 --cluster-replicas 0 --cluster-yes`로 클러스터를 만든다. 이미 `cluster_state:ok`면 건너뛴다.
- `MOVED` 뒤의 IP는 컨테이너 네트워크 주소라 띄울 때마다 바뀐다.
- `redis-cli -c`를 터미널에서 직접 치면 `-> Redirected to slot …` 줄이 더 보인다. 실험은 출력을 파이프로 받아서 그 줄이 없다.

직접 쳐 보기:

```bash
docker exec shard-lab-redis1 redis-cli CLUSTER KEYSLOT 'user:1'
docker exec shard-lab-redis1 redis-cli -c MGET '{cart:7}:a' '{cart:7}:b'
```

## 증상에서 절로

운영에서 본 증상으로 노트의 절을 찾는다. 절 번호는 [concept.md](concept.md)의 것이다.

| 증상 | 확인 | 절 |
| --- | --- | --- |
| 목록 첫 쪽에 최신 글이 빠져 있다 | 샤드마다 `LIMIT size`를 가져오나, `size / 샤드 수`인가 | 1 |
| 파티션 표인데 한 달 조회가 느리다 | `EXPLAIN`의 `partitions` 칸. 조건이 `YEAR(col)`처럼 함수로 감싸였나 | 2-1 |
| 샤드 하나만 CPU · 디스크가 바쁘다 | 샤드별 `Innodb_rows_inserted` · 행 수. 범위 키인가, 큰 키 하나인가 | 3-1 |
| 주문 번호 검색이 샤드를 늘린 뒤 느려지고 풀이 마른다 | 그 칸이 샤드 키인가. 보낸 쿼리 수 = 샤드 수인가 | 3-2 |
| 뒤 쪽 목록에서 앱 메모리 · 응답 시간이 튄다 | 샤드마다 `LIMIT OFFSET + size`를 받고 있나. keyset으로 되나 | 5-1 |
| 같은 이메일 계정이 둘 | 유니크 칸으로 나눈 조회 표가 있나 | 5-2 |
| 통계 화면의 순위가 DB에서 직접 센 것과 다르다 | 샤드별 TOP k를 합쳤나 | 5-3 |
| 이체 · 정산 합계가 맞지 않는다 | 한 요청이 두 샤드에 커밋하나. 중간에 죽으면? | 5-4 |
| 샤드를 합치거나 옮기다 `Duplicate entry` for PRIMARY | id가 샤드마다 AUTO_INCREMENT인가 | 6-1 |
| 가끔 `Duplicate entry`, 서버 시계 조정 시각 근처 | id 생성기가 시계 되감기 · 서버 번호 겹침을 막나 | 6-2 |
| Redis `MOVED` · `CROSSSLOT` 오류 | 클러스터 모드 클라이언트인가. 여러 키 명령에 해시 태그가 있나 | 7 |

## 정리

```bash
cd docs/notes/sharding && docker compose --profile redis down -v && cd ../../..
# 아무것도 안 나오면 된다
docker ps -a --filter name=shard-lab --format '{{.Names}}'
```

`--profile redis`를 빼면 Redis 컨테이너가 남는다. 데이터는 tmpfs라 내리면 사라진다. 이미지는 지우지 않는다.
