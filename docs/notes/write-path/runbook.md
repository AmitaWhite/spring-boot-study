# 쓰기 경로 런북 — 실험을 직접 돌려 보기

[concept.md](concept.md)의 숫자를 만든 실험을 처음부터 다시 돌리는 절차다. 명령, 전체 출력, 걸리는 시간, 그리고 결과가 흔들리는 이유를 적었다.

> **먼저 읽으면 좋은 것**
>
> - [concept.md](concept.md) — 이 런북의 결과를 해석한 본문. 특히 2-6절의 고정한 설정
> - [05. 데이터베이스](../basics/05-database.md) — 페이지 · 버퍼 풀 · B+Tree
> - 용어가 막히면 [용어집](../basics/glossary.md)

> **이 런북의 출력은 어느 실행인가** — 여기 붙인 출력은 concept의 숫자를 만든 실행이다. 다만 측정이 끝난 뒤 두 가지를 바꿨다.
>
> - **출력 모양.** 몇 실험은 출력 줄이 80칸을 넘어서 열 이름과 간격을 줄였고, 실험 코드의 출력문도 같게 고쳤다. 원본 출력을 스크립트로 다시 그린 것이고 숫자는 그대로다. 7절 doublewrite 1회차에는 fsync 열이 없다(2회차부터 더한 열이다).
> - **옵션 둘.** 검토 뒤 `--wp.iowait` · `--wp.mysqld`를 더했다(4절 끝). 주지 않으면 출력이 바뀌지 않는다.
>
> 바뀐 코드로 PostgreSQL · 동시성 실험을 다시 돌려 숫자가 같은 범위로 나오는지 확인했다(11절 끝).

## 목차

- [0. 준비](#0-준비)
- [1. 출력 읽는 법](#1-출력-읽는-법)
- [2. 무엇을 고정했나](#2-무엇을-고정했나)
- [3. structure — 다 메모리에 들어갈 때](#3-structure--다-메모리에-들어갈-때)
- [4. knee — 버퍼 풀을 넘을 때](#4-knee--버퍼-풀을-넘을-때)
- [5. concurrency — 스레드 수](#5-concurrency--스레드-수)
- [6. jpa — save()로 저장하기](#6-jpa--save로-저장하기)
- [7. flush — flush 방식 · doublewrite · 커밋](#7-flush--flush-방식--doublewrite--커밋)
- [8. storage — 저장소 세 가지](#8-storage--저장소-세-가지)
- [9. pg — PostgreSQL](#9-pg--postgresql)
- [10. 문제 해결](#10-문제-해결)
- [11. 한 번에 전부 돌리기 · 걸린 시간](#11-한-번에-전부-돌리기--걸린-시간)
- [12. 정리](#12-정리)

---

## 0. 준비

**필요한 것**

- JDK는 Gradle 툴체인이 알아서 쓴다 (JDK 21). Gradle 자체는 JDK 17로 띄운다 — 이 프로젝트의 공통 규칙이다.
- Docker와 **이미 받아 둔** `mysql:8.0` · `postgres:18-alpine` 이미지. 없으면 받아야 하는데(다운로드), 이 런북은 받는 명령을 적지 않는다.
- 추가 라이브러리는 없다. PostgreSQL의 `pgstattuple` 확장은 이미지 안에 들어 있다.
- 포트 **3314**(MySQL)를 쓴다. PostgreSQL은 포트를 열지 않고 컨테이너 안의 `psql`로 다룬다. 다른 노트의 3307 ~ 3312, 그리고 8080과 겹치지 않는다.
- 디스크 여유 약 2GB. 실험마다 컨테이너와 볼륨을 새로 만들고 끝나면 지운다.

이 문서의 명령은 레포 루트(클론한 폴더, `build.gradle`이 있는 곳)에서 실행한다. 매번 `JAVA_HOME`을 붙이기 번거로우면 fish · zsh 모두에서 도는 `env` 형태를 쓴다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q writePathLab -Pscenario=structure
```

아래에서는 짧게 `./gradlew -q writePathLab ...`으로 적는다.

**파일 구성**

```text
src/main/java/com/example/demo/notes/writepath/
├── WritePathLab.java       진입점. -Pscenario=... 로 실험 고르기
├── common/
│   ├── Box.java            MySQL 컨테이너 띄우기 · 지우기 · 고정 설정
│   ├── Ids.java            PK 다섯 가지와 생성기 (UUIDv7 · TSID)
│   ├── Loader.java         표 만들기 · 1,000행씩 넣기
│   ├── Snap.java           InnoDB · VM 디스크 카운터 한 묶음
│   ├── Db.java             더티 페이지 내보내기 · 버퍼 풀 세기
│   ├── CommitLoop.java     한 행 자동 커밋 반복
│   ├── Opt.java · Text.java
└── lab/
    ├── StructureLab        3절
    ├── KneeLab             4절 (FlushLab · StorageLab도 이걸 쓴다)
    ├── ConcurrencyLab      5절
    ├── JpaLab · jpa/       6절 (엔티티 다섯 · 작은 Spring 앱)
    ├── FlushLab            7절
    ├── StorageLab          8절
    └── PgLab               9절
```

**컨테이너는 실험이 알아서 만든다.** `pk-lab`(MySQL)을 띄우고, 실험이 끝나면 컨테이너와 볼륨 `pk-data`를 지운다. 실험마다 버퍼 풀 · flush 방식 · 저장소가 달라서 매번 새로 띄운다. 띄우는 데 20 ~ 30초 걸린다.

---

## 1. 출력 읽는 법

| 출력의 말                   | 뜻                                                                   | 어디서                                                                                                    |
| --------------------------- | -------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------- |
| PK 리프                     | PK(클러스터드) 인덱스의 맨 아래 페이지 수                            | `mysql.innodb_index_stats`의 `n_leaf_pages` (`ANALYZE TABLE` 뒤)                                          |
| 채움                        | 버퍼 풀에 있는 그 인덱스 페이지의 데이터 바이트 ÷ (페이지 수 × 16KB) | `information_schema.INNODB_BUFFER_PAGE`                                                                   |
| 분할                        | 페이지 분할 횟수. 오른쪽 끝에 새 페이지를 여는 것도 센다             | `INNODB_METRICS`의 `index_page_splits` (기본으로 꺼져 있어 실험이 켠다)                                   |
| 읽기/INSERT                 | 버퍼 풀에 없어 디스크에서 읽은 횟수 ÷ 넣은 행 수                     | `Innodb_buffer_pool_reads`                                                                                |
| r                           | PK 리프 ÷ 버퍼 풀 안 PK 페이지 수. 1을 넘으면 표가 버퍼 풀보다 크다  | (분할 + 1) ÷ 끝에서 센 버퍼 풀 안 PK 페이지. 분할은 서버 전체 값이라 PK만 있는 표에서만 PK 리프 수와 같다 |
| 쓴 페이지/1천행             | 그 구간에 내보낸 데이터 페이지 수 ÷ 1,000행                          | `Innodb_pages_written`                                                                                    |
| redo                        | redo 로그에 쓴 바이트                                                | `Innodb_os_log_written`                                                                                   |
| 데이터 페이지 · doublewrite | 내보낸 페이지 수 × 16KB                                              | `Innodb_pages_written` · `Innodb_dblwr_pages_written`                                                     |
| 디스크(cgroup)              | 이 컨테이너가 실제로 디스크에 쓴 바이트                              | 컨테이너 안 `/sys/fs/cgroup/io.stat`의 `wbytes`                                                           |
| FLUSH                       | VM 디스크(`vdb`)가 받은 캐시 비우기 요청 수. **VM 전체** 값이다      | `/proc/diskstats`                                                                                         |
| 읽기 µs                     | 데이터 파일 읽기 한 번의 평균 시간                                   | `performance_schema.file_summary_by_instance`                                                             |
| 페이지 캐시                 | 이 컨테이너가 쥐고 있는 OS 파일 캐시                                 | `/sys/fs/cgroup/memory.stat`의 `file`                                                                     |

"행 하나당 바이트"는 **넣는 동안 + 더티 페이지를 다 내보낼 때까지**를 합친 값이다. 실험은 끝에서 `innodb_max_dirty_pages_pct=0`으로 더티 페이지를 다 내보내고(knee 계열은 최대 180초, 구조 실험은 120초), 그다음 카운터를 읽는다.

---

## 2. 무엇을 고정했나

모든 MySQL 실험은 `Box.BASE`의 설정으로 띄운다. 이유는 concept 2-6절에 있다.

```text
--skip-log-bin
--performance-schema=ON
--innodb-flush-method=O_DIRECT
--innodb-change-buffering=none
--innodb-adaptive-hash-index=OFF
--innodb-io-capacity=2000
--innodb-io-capacity-max=4000
--innodb-redo-log-capacity=1G
```

여기에 실험마다 버퍼 풀 크기 등을 덧붙인다(뒤에 붙인 값이 이긴다). 컨테이너 메모리는 1.5GB(tmpfs만 2.5GB)다.

설정이 실제로 걸렸는지 실험 중에 보려면 이렇게 한다.

```bash
docker exec pk-lab mysql -uroot -ppk \
  -e "SHOW VARIABLES LIKE 'innodb_flush_method'"
```

---

## 3. structure — 다 메모리에 들어갈 때

concept 3절. 버퍼 풀 1GB, PK 다섯 가지 × 100만 행, 보조 인덱스 `(user_id)` 있음. 한 번에 약 3분 20초.

```bash
./gradlew -q writePathLab -Pscenario=structure
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== structure — PK 종류별 페이지 채움 · 인덱스 크기 (버퍼 풀 1GB, 1,000,000행)
   버퍼 풀 1,024 MB

   PK                 넣기(초)  PK 리프  채움  PK(MB) 보조(MB) 채움 파일(MB)
   ① auto_increment      24.5    9,435   92%     148       37   63%      196
   ② 시간순 BIGINT       24.9    9,435   92%     148       37   63%      196
   ③ UUIDv7              27.5   10,001   92%     157       47   69%      216
   ④ UUIDv4              30.4   14,114   65%     254       47   69%      312
   ⑤ UUIDv4 문자열       32.4   15,996   65%     288       79   69%      380

   PK                 분할(두 인덱스)  쓴 페이지 B/행  redo B/행
   ① auto_increment           11,485             214        253
   ② 시간순 BIGINT            11,485             225        244
   ③ UUIDv7                   12,578             251        276
   ④ UUIDv4                   16,707             422        397
   ⑤ UUIDv4 문자열            20,424             565        488
   채움 = 버퍼 풀에 있는 그 인덱스 페이지의 데이터 바이트 ÷ (페이지 수 × 16KB)
   쓴 페이지 · redo = 넣는 동안 + 더티 페이지를 다 내보낼 때까지, 행 하나당
   (structure 199.6초)
```

시드를 바꾼 두 번째 실행(순서도 거꾸로)이다.

```bash
./gradlew -q writePathLab -Pscenario=structure \
  -Pargs='--wp.seed=30 --wp.kinds=v4char,v4,v7,tsid,ai'
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== structure — PK 종류별 페이지 채움 · 인덱스 크기 (버퍼 풀 1GB, 1,000,000행)
   버퍼 풀 1,024 MB

   PK                 넣기(초)  PK 리프  채움  PK(MB) 보조(MB) 채움 파일(MB)
   ⑤ UUIDv4 문자열       33.1   16,040   65%     288       78   70%      376
   ④ UUIDv4              30.7   14,161   65%     255       45   72%      312
   ③ UUIDv7              27.3   10,001   92%     157       45   72%      212
   ② 시간순 BIGINT       24.6    9,435   92%     148       38   63%      196
   ① auto_increment      23.8    9,435   92%     148       38   63%      196

   PK                 분할(두 인덱스)  쓴 페이지 B/행  redo B/행
   ⑤ UUIDv4 문자열            20,414             606        488
   ④ UUIDv4                   16,663             434        396
   ③ UUIDv7                   12,490             257        275
   ② 시간순 BIGINT            11,493             229        244
   ① auto_increment           11,493             232        253
   채움 = 버퍼 풀에 있는 그 인덱스 페이지의 데이터 바이트 ÷ (페이지 수 × 16KB)
   쓴 페이지 · redo = 넣는 동안 + 더티 페이지를 다 내보낼 때까지, 행 하나당
   (structure 199.7초)
```

- **리프 수와 채움은 거의 같다.** ① · ② · ③의 리프 수는 두 번 모두 한 장도 다르지 않았다. 순서대로 채우면 행 값과 상관없이 같은 모양이 된다.
- **넣기(초)와 쓴 바이트는 조금 흔들린다.** 배경에서 페이지를 내보내는 시점이 매번 다르기 때문이다.
- **분할(두 인덱스)**은 PK와 보조 인덱스의 분할을 합친 수다. ①에서도 1만 번이 넘는다(concept 3절).

---

## 4. knee — 버퍼 풀을 넘을 때

concept 4절. 버퍼 풀 64MB, PK만 둔 표, 150만 행(한 종류당 360초 상한). 5만 행마다 기록하고, 출력에는 15만 행마다 찍는다.

```bash
./gradlew -q writePathLab -Pscenario=knee \
  -Pargs='--wp.kinds=ai,v7,v4,tsid,v4char'
```

출력을 읽기 전에 두 가지를 알아 둔다.

- **예측(1−1/r) 열은 무작위 PK(④⑤)에만 뜻이 있다.** ①③도 r이 1을 넘으면서 예측 열이 0.8까지 오르지만 실측은 0이다. 순서대로 넣으면 버퍼 풀에 없는 리프를 만날 일이 없어서 이 식이 맞지 않는다.
- **r의 분모(버퍼 풀 안 PK 페이지 수)는 실험 끝에 한 번 센 값이다.** 그 순간 버퍼 풀에 무엇이 있었는지에 따라 회차마다 다르다(④ 3,444 ~ 3,880장). r과 예측이 그만큼 흔들린다.

1회차 (다섯 종류, 15분):

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== knee — 버퍼 풀 64M, volume · O_DIRECT · PK만

   ① auto_increment — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 2,845개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.50   41096         0.00            0              8.9
        30   1.00   43642         0.00            0              6.3
        45   1.49   37713         0.00         0.33              8.4
        60   1.99   45454         0.00         0.50              7.6
        75   2.49   44388         0.00         0.60             10.4
        90   2.99   41856         0.00         0.67             11.2
       105   3.49   42520         0.00         0.71              9.2
       120   3.98   45889         0.00         0.75             11.5
       135   4.48   44259         0.00         0.78             11.0
       150   4.98   39963         0.00         0.80             11.1

   ③ UUIDv7 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 2,891개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.52   41527         0.00            0              4.7
        30   1.04   40502         0.00         0.04             11.4
        45   1.56   39524         0.00         0.36             16.3
        60   2.08   36954         0.00         0.52              9.7
        75   2.60   38903         0.00         0.62              7.6
        90   3.12   40241         0.00         0.68              8.1
       105   3.64   41931         0.00         0.73             12.4
       120   4.16   38359         0.00         0.76             16.0
       135   4.68   37470         0.00         0.79             18.8
       150   5.20   37340         0.00         0.81             12.2

   ④ UUIDv4 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 3,804개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.56   33589         0.00            0              9.6
        30   1.11   10817         0.08         0.10            122.9
        45   1.68    3283         0.32         0.41            508.9
        60   2.22    2088         0.50         0.55            736.5
        75   2.78    1647         0.60         0.64            830.4
        90   3.36    1610         0.68         0.70            889.4

   ② 시간순 BIGINT — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 2,867개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.49   45332         0.00            0              4.7
        30   0.99   45700         0.00            0              8.5
        45   1.48   44943         0.00         0.33              8.9
        60   1.98   44919         0.00         0.49              9.3
        75   2.47   39784         0.00         0.60             15.0
        90   2.97   44869         0.00         0.66              8.6
       105   3.46   43690         0.00         0.71             17.6
       120   3.95   44951         0.00         0.75              8.6
       135   4.45   43417         0.00         0.78             16.0
       150   4.94   43789         0.00         0.80             10.2

   ⑤ UUIDv4 문자열 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 3,869개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.62   36804         0.00            0              9.8
        30   1.24    7374         0.13         0.19            204.2
        45   1.88    2391         0.41         0.47            643.9
        60   2.48    1857         0.57         0.60            806.4
        75   3.13    1647         0.66         0.68            876.0
        90   3.75    1570         0.73         0.73            918.3

   PK                 넣은 행  걸린 초  마지막 r  분할   파일(MB)  읽기 µs/회
   ① auto_increment  1,500,000    36.0     4.98  14,166      232         29
   ③ UUIDv7          1,500,000    39.3     5.20  15,024      244         29
   ④ UUIDv4          1,012,000   360.4     3.78  14,361      268         24
   ② 시간순 BIGINT   1,500,000    34.4     4.94  14,166      232         35
   ⑤ UUIDv4 문자열     953,000   360.6     3.98  15,400      288         24

   행 하나당 바이트 (넣기 + 더티 페이지를 다 내보낼 때까지)
   PK                  redo   데이터 페이지  doublewrite  디스크(cgroup)
   ① auto_increment     198            178          176             750
   ③ UUIDv7             206            188          186             789
   ④ UUIDv4             372           8368         7703           18556
   ② 시간순 BIGINT      189            178          176             742
   ⑤ UUIDv4 문자열      429           8910         8232           19828
   (knee 904.1초)
```

2회차와 3회차는 ①③④만, 순서를 바꿔 돌렸다.

```bash
./gradlew -q writePathLab -Pscenario=knee -Pargs='--wp.kinds=v4,ai,v7'
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== knee — 버퍼 풀 64M, volume · O_DIRECT · PK만

   ④ UUIDv4 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 3,444개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.63   33854         0.00            0             16.1
        30   1.25   15368         0.08         0.20            111.3
        45   1.85    3956         0.31         0.46            471.4
        60   2.48    2245         0.51         0.60            742.7
        75   3.08    1733         0.60         0.68            821.8
        90   3.70    1601         0.67         0.73            883.9

   ① auto_increment — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 2,673개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.53   47131         0.00            0              6.8
        30   1.06   46701         0.00         0.06              8.9
        45   1.59   45096         0.00         0.37              8.2
        60   2.12   45783         0.00         0.53              9.2
        75   2.65   39015         0.00         0.62             12.5
        90   3.18   46369         0.00         0.69              9.1
       105   3.71   47199         0.00         0.73              9.2
       120   4.24   46655         0.00         0.76             12.4
       135   4.77   45810         0.00         0.79              9.7
       150   5.30   45919         0.00         0.81             10.9

   ③ UUIDv7 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 3,002개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.50   42068         0.00            0              8.4
        30   1.00   41199         0.00         0.00              7.0
        45   1.50   41039         0.01         0.33              7.8
        60   2.00   41931         0.00         0.50              8.1
        75   2.50   38555         0.00         0.60              8.8
        90   3.00   39849         0.00         0.67              8.8
       105   3.50   38766         0.00         0.71             17.4
       120   4.00   41829         0.00         0.75             12.0
       135   4.50   42255         0.00         0.78             10.8
       150   5.00   35218         0.00         0.80             15.9

   PK                 넣은 행  걸린 초  마지막 r  분할   파일(MB)  읽기 µs/회
   ④ UUIDv4          1,028,000   360.5     4.24  14,586      272         23
   ① auto_increment  1,500,000    33.0     5.30  14,166      232         28
   ③ UUIDv7          1,500,000    37.0     5.00  15,024      244         30

   행 하나당 바이트 (넣기 + 더티 페이지를 다 내보낼 때까지)
   PK                  redo   데이터 페이지  doublewrite  디스크(cgroup)
   ④ UUIDv4             372           8460         7803           18753
   ① auto_increment     198            178          176             751
   ③ UUIDv7             206            188          185             791
   (knee 474.0초)
```

```bash
./gradlew -q writePathLab -Pscenario=knee -Pargs='--wp.kinds=v7,v4,ai'
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== knee — 버퍼 풀 64M, volume · O_DIRECT · PK만

   ③ UUIDv7 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 3,094개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.49   40325         0.00            0              9.5
        30   0.97   43214         0.00            0              8.3
        45   1.46   42387         0.00         0.31             11.3
        60   1.94   38272         0.00         0.49              9.0
        75   2.43   43745         0.00         0.59             13.4
        90   2.91   42191         0.00         0.66              8.6
       105   3.40   41081         0.00         0.71              9.1
       120   3.88   37548         0.00         0.74             13.4
       135   4.37   41571         0.00         0.77             11.2
       150   4.86   43649         0.00         0.79              9.9

   ④ UUIDv4 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 3,880개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.55   39800         0.00            0              6.4
        30   1.10   14952         0.06         0.09             99.3
        45   1.65    3736         0.32         0.39            496.4
        60   2.19    2087         0.50         0.54            733.4
        75   2.74    1784         0.61         0.63            834.1
        90   3.30    1596         0.69         0.70            883.5

   ① auto_increment — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 3,195개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.44   47186         0.00            0              6.2
        30   0.89   46899         0.00            0              8.0
        45   1.33   45953         0.00         0.25              8.2
        60   1.77   46885         0.00         0.44              8.4
        75   2.22   40127         0.00         0.55             15.9
        90   2.66   44484         0.00         0.62              9.2
       105   3.10   45916         0.00         0.68             10.3
       120   3.55   44191         0.00         0.72             10.0
       135   3.99   47979         0.00         0.75              9.1
       150   4.43   47629         0.00         0.77             11.4

   PK                 넣은 행  걸린 초  마지막 r  분할   파일(MB)  읽기 µs/회
   ③ UUIDv7          1,500,000    36.4     4.86  15,024      244         29
   ④ UUIDv4          1,035,000   360.3     3.79  14,700      276         24
   ① auto_increment  1,500,000    32.9     4.43  14,166      232         33

   행 하나당 바이트 (넣기 + 더티 페이지를 다 내보낼 때까지)
   PK                  redo   데이터 페이지  doublewrite  디스크(cgroup)
   ③ UUIDv7             206            188          185             789
   ④ UUIDv4             373           8487         7826           18820
   ① auto_increment     198            178          176             752
   (knee 476.8초)
```

- **회차마다 예측과 실측의 차이가 다르다.** 2회차는 30만 행에서 예측 0.20 대 실측 0.08, 45만 행에서 0.46 대 0.31로 차이가 컸다. concept 4-3절의 표는 중앙값끼리 비교한 것이다.
- **쓴 페이지/1천행이 ①③에서 4 ~ 19 사이로 흔들린다.** 배경 쓰기가 5만 행 구간 경계와 맞지 않아서다. 합계(행 하나당 바이트)는 3회 모두 1% 안에서 같았다.

보조 인덱스를 붙인 실행이다(concept 4-5절).

```bash
./gradlew -q writePathLab -Pscenario=knee \
  -Pargs='--wp.kinds=ai,v4 --wp.secondary=true'
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== knee — 버퍼 풀 64M, volume · O_DIRECT · 보조 인덱스

   ① auto_increment — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 245개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   6.84   35194         0.00         0.85              8.3
        30  13.69   37106         0.00         0.93             18.0
        45  21.39   35659         0.01         0.95             22.1
        60  27.41   35427         0.00         0.96             20.8
        75  34.78   33227         0.00         0.97             12.1
        90  42.71   32551         0.00         0.98             34.3
       105  48.86   29785         0.00         0.98             36.0
       120  54.85   30684         0.00         0.98             35.1
       135  61.71   30325         0.00         0.98             30.9
       150  69.63   25320         0.01         0.99             53.9

   ④ UUIDv4 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 1,582개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   1.65   29056         0.00         0.39             17.3
        30   3.27    5812         0.22         0.69            301.6
        45   4.70    2260         0.51         0.79            810.3
        60   6.47    1205         0.73         0.85           1217.5
        75   7.97    1070         0.86         0.87           1353.9

   PK                 넣은 행  걸린 초  마지막 r  분할   파일(MB)  읽기 µs/회
   ① auto_increment  1,500,000    46.2    69.63  17,059      284         37
   ④ UUIDv4            800,000   361.3     8.44  13,350      252         24

   행 하나당 바이트 (넣기 + 더티 페이지를 다 내보낼 때까지)
   PK                  redo   데이터 페이지  doublewrite  디스크(cgroup)
   ① auto_increment     255            418          416            1364
   ④ UUIDv4             455          11312        10345           24978
   (knee 437.4초)
```

```bash
./gradlew -q writePathLab -Pscenario=knee \
  -Pargs='--wp.kinds=ai,v4 --wp.secondary=true --wp.cb=all'
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== knee — 버퍼 풀 64M, volume · O_DIRECT · 보조 인덱스 · change buffer all

   ① auto_increment — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 183개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   9.16   37983         0.00         0.89              5.1
        30  18.33   39633         0.00         0.95              7.6
        45  28.63   36616         0.00         0.97             10.9
        60  36.70   35051         0.00         0.97             15.7
        75  46.56   27507         0.00         0.98             29.4
        90  57.18   28207         0.00         0.98             33.1
       105  65.41   27646         0.00         0.98             36.1
       120  73.44   35418         0.00         0.99             27.2
       135  82.61   32030         0.00         0.99             34.2
       150  93.24   23399         0.01         0.99             53.6

   ④ UUIDv4 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 2,120개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   1.21   31801         0.00         0.17              9.5
        30   2.41    5788         0.20         0.58            292.5
        45   3.52    2217         0.51         0.72            818.2
        60   4.82    1345         0.70         0.79           1205.5
        75   5.98    1144         0.81         0.83           1348.1

   PK                 넣은 행  걸린 초  마지막 r  분할   파일(MB)  읽기 µs/회
   ① auto_increment  1,500,000    46.7    93.24  17,062      284         35
   ④ UUIDv4            821,000   360.7     6.49  13,759      260         30

   행 하나당 바이트 (넣기 + 더티 페이지를 다 내보낼 때까지)
   PK                  redo   데이터 페이지  doublewrite  디스크(cgroup)
   ① auto_increment     255            416          414            1362
   ④ UUIDv4             461          11564        10464           25552
   (knee 439.7초)
```

- **이 두 실행의 r과 예측 열은 부풀어 있다.** r의 분자는 `index_page_splits`인데, 이 카운터는 서버 전체의 **모든 인덱스**의 분할을 센다. 보조 인덱스가 있으면 보조 인덱스의 분할이 섞인다. ①의 끝 r 69.63은 PK만 세면 약 58(PK 리프 약 14,167 ÷ 245장)이고, ④도 8.44가 아니라 약 7.2다. concept 4-5절은 r 대신 읽기/INSERT만 쓴다.
- **보조 인덱스가 버퍼 풀을 많이 차지해서** 버퍼 풀 안 **PK** 페이지가 ①은 245장, ④는 1,582장밖에 안 남았다. ①은 그래도 순서대로라 읽기가 거의 없다.

### 검토 뒤 확인 — 무엇이 시간을 먹나 (concept 4-6절)

검토에서 "④가 느린 것은 읽기가 아니라 doublewrite 쪽 fsync 때문"이라는 지적을 받고 돌렸다. ④ 90만 행을 doublewrite 설정만 바꿔 넣는다. `--wp.iowait=true`는 적재가 끝난 순간 InnoDB 파일 종류마다 기다린 시간을 찍고, `--wp.mysqld=`는 모든 컨테이너에 mysqld 설정을 덧붙인다(쉼표로 여러 개).

- **파일 I/O 대기는 MySQL이 뜬 뒤부터의 합계다.** 모든 스레드(배경 스레드 포함)가 기다린 시간을 더한 것이라, 행 하나의 실제 시간보다 클 수 있다. 첫 줄의 ① 표는 ①의 컨테이너에서, 그다음 표는 ④의 컨테이너에서 센 값이다.
- **fsync/천행**은 그 파일에 보낸 fsync 수 ÷ 넣은 행 수 × 1,000이다. doublewrite 파일의 fsync는 0으로 나온다. 그 fsync가 데이터 파일 쪽으로 잡히는 것으로 보이지만 확인하지 않았다.

8.0 기본(묶음 4장), ①과 함께 1회:

```bash
./gradlew -q writePathLab -Pscenario=knee \
  -Pargs='--wp.kinds=ai,v4 --wp.rows=900000 --wp.iowait=true'
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== knee — 버퍼 풀 64M, volume · O_DIRECT · PK만

   적재 중 파일 I/O 대기 (performance_schema, 행 하나당 µs)
   doublewrite_pages=4 · write_io_threads=4
   파일 종류             읽기 µs   쓰기 µs  fsync µs  fsync/천행
   innodb_log_file            0.0       0.7       8.6         3.2
   innodb_data_file           0.1       1.2       6.9         3.1
   innodb_dblwr_file          0.0       0.2       0.0         0.0
   innodb_temp_file           0.0       0.0       0.0         0.0

   ① auto_increment — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 2,878개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.49   41529         0.00            0              8.2
        30   0.98   39733         0.00            0              9.7
        45   1.48   35605         0.01         0.32              8.2
        60   1.97   43098         0.00         0.49             10.9
        75   2.46   41881         0.00         0.59              9.5
        90   2.95   41488         0.00         0.66              8.0

   적재 중 파일 I/O 대기 (performance_schema, 행 하나당 µs)
   doublewrite_pages=4 · write_io_threads=4
   파일 종류             읽기 µs   쓰기 µs  fsync µs  fsync/천행
   innodb_data_file           7.8      38.6     320.5       127.1
   innodb_log_file            0.0       1.9     251.5        79.0
   innodb_dblwr_file          0.0      13.7       0.0         0.0
   innodb_temp_file           0.0       0.0       0.0         0.0

   ④ UUIDv4 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 3,724개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.57   31820         0.00            0             12.1
        30   1.15   12451         0.08         0.13            111.4
        45   1.72    2804         0.31         0.42            489.6
        60   2.29    1851         0.50         0.56            745.2
        75   2.84    1585         0.60         0.65            832.9
        90   3.42    1399         0.67         0.71            882.8

   PK                 넣은 행  걸린 초  마지막 r  분할   파일(MB)  읽기 µs/회
   ① auto_increment    900,000    22.5     2.95   8,500      144         39
   ④ UUIDv4            900,000   315.1     3.42  12,717      240         24

   행 하나당 바이트 (넣기 + 더티 페이지를 다 내보낼 때까지)
   PK                  redo   데이터 페이지  doublewrite  디스크(cgroup)
   ① auto_increment     198            182          179             761
   ④ UUIDv4             367           7563         6935           16830
   (knee 367.5초)
```

doublewrite 끔, 3회:

```bash
./gradlew -q writePathLab -Pscenario=knee \
  -Pargs='--wp.kinds=v4 --wp.rows=900000 --wp.iowait=true --wp.dblwr=OFF'
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== knee — 버퍼 풀 64M, volume · O_DIRECT · PK만

   적재 중 파일 I/O 대기 (performance_schema, 행 하나당 µs)
   doublewrite_pages=0 · write_io_threads=4
   파일 종류             읽기 µs   쓰기 µs  fsync µs  fsync/천행
   innodb_data_file           7.0      19.8      16.4         3.1
   innodb_log_file            0.0       1.2      37.2         6.7
   innodb_temp_file           0.0       0.0       0.0         0.0

   ④ UUIDv4 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 3,058개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.70   32056         0.00            0              7.2
        30   1.40   32667         0.04         0.29             63.9
        45   2.07   19508         0.35         0.52            389.7
        60   2.80   14339         0.53         0.64            591.8
        75   3.47   12200         0.64         0.71            711.9
        90   4.15   11607         0.71         0.76            789.2

   PK                 넣은 행  걸린 초  마지막 r  분할   파일(MB)  읽기 µs/회
   ④ UUIDv4            900,000    49.5     4.15  12,680      240         20

   행 하나당 바이트 (넣기 + 더티 페이지를 다 내보낼 때까지)
   PK                  redo   데이터 페이지  doublewrite  디스크(cgroup)
   ④ UUIDv4             336           6323            0            6995
   (knee 62.8초)
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== knee — 버퍼 풀 64M, volume · O_DIRECT · PK만

   적재 중 파일 I/O 대기 (performance_schema, 행 하나당 µs)
   doublewrite_pages=0 · write_io_threads=4
   파일 종류             읽기 µs   쓰기 µs  fsync µs  fsync/천행
   innodb_data_file           6.9      19.7      17.6         3.1
   innodb_log_file            0.0       1.2      37.5         6.6
   innodb_temp_file           0.0       0.0       0.0         0.0

   ④ UUIDv4 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 3,032개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.71   36421         0.00            0              7.6
        30   1.40   34928         0.04         0.29             76.3
        45   2.09   19108         0.35         0.52            386.7
        60   2.80   13886         0.52         0.64            590.2
        75   3.49   11962         0.64         0.71            710.0
        90   4.19   10744         0.71         0.76            776.7

   PK                 넣은 행  걸린 초  마지막 r  분할   파일(MB)  읽기 µs/회
   ④ UUIDv4            900,000    50.1     4.19  12,706      240         20

   행 하나당 바이트 (넣기 + 더티 페이지를 다 내보낼 때까지)
   PK                  redo   데이터 페이지  doublewrite  디스크(cgroup)
   ④ UUIDv4             336           6317            0            6989
   (knee 63.6초)
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== knee — 버퍼 풀 64M, volume · O_DIRECT · PK만

   적재 중 파일 I/O 대기 (performance_schema, 행 하나당 µs)
   doublewrite_pages=0 · write_io_threads=4
   파일 종류             읽기 µs   쓰기 µs  fsync µs  fsync/천행
   innodb_data_file           6.9      19.7      17.3         3.1
   innodb_log_file            0.0       1.2      36.7         6.6
   innodb_temp_file           0.0       0.0       0.0         0.0

   ④ UUIDv4 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 2,727개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.79   39143         0.00            0              7.6
        30   1.58   35792         0.05         0.37             84.1
        45   2.33   20373         0.35         0.57            386.4
        60   3.13   13433         0.52         0.68            568.8
        75   3.89   12694         0.64         0.74            703.1
        90   4.67   10626         0.70         0.79            776.9

   PK                 넣은 행  걸린 초  마지막 r  분할   파일(MB)  읽기 µs/회
   ④ UUIDv4            900,000    49.4     4.67  12,731      240         20

   행 하나당 바이트 (넣기 + 더티 페이지를 다 내보낼 때까지)
   PK                  redo   데이터 페이지  doublewrite  디스크(cgroup)
   ④ UUIDv4             336           6322            0            6994
   (knee 62.7초)
```

묶음 128장(8.4 기본), 3회. 2회차는 ①과 함께 돌렸다:

```bash
./gradlew -q writePathLab -Pscenario=knee \
  -Pargs='--wp.kinds=v4 --wp.rows=900000 --wp.iowait=true
          --wp.mysqld=--innodb-doublewrite-pages=128'
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== knee — 버퍼 풀 64M, volume · O_DIRECT · PK만

   적재 중 파일 I/O 대기 (performance_schema, 행 하나당 µs)
   doublewrite_pages=128 · write_io_threads=4
   파일 종류             읽기 µs   쓰기 µs  fsync µs  fsync/천행
   innodb_data_file           6.9      21.2      31.0         5.2
   innodb_log_file            0.0       1.3      50.8        12.1
   innodb_dblwr_file          0.0       1.6       0.0         0.0
   innodb_temp_file           0.0       0.0       0.1         0.0

   ④ UUIDv4 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 3,820개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.56   38234         0.00            0             13.7
        30   1.12   28164         0.05         0.10             86.2
        45   1.67   12447         0.37         0.40            433.2
        60   2.22   10756         0.53         0.55            588.8
        75   2.78    8847         0.64         0.64            756.2
        90   3.34    8818         0.71         0.70            817.8

   PK                 넣은 행  걸린 초  마지막 r  분할   파일(MB)  읽기 µs/회
   ④ UUIDv4            900,000    67.0     3.34  12,775      240         20

   행 하나당 바이트 (넣기 + 더티 페이지를 다 내보낼 때까지)
   PK                  redo   데이터 페이지  doublewrite  디스크(cgroup)
   ④ UUIDv4             337           6683         6667           14094
   (knee 79.2초)
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== knee — 버퍼 풀 64M, volume · O_DIRECT · PK만

   적재 중 파일 I/O 대기 (performance_schema, 행 하나당 µs)
   doublewrite_pages=128 · write_io_threads=4
   파일 종류             읽기 µs   쓰기 µs  fsync µs  fsync/천행
   innodb_log_file            0.0       0.5       6.6         3.3
   innodb_data_file           0.1       0.6       0.9         0.4
   innodb_dblwr_file          0.0       0.0       0.0         0.0
   innodb_temp_file           0.0       0.0       0.0         0.0

   ① auto_increment — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 2,832개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.50   46048         0.00            0              4.4
        30   1.00   46440         0.00         0.00              9.8
        45   1.50   47590         0.00         0.33              9.2
        60   2.00   47331         0.00         0.50              9.1
        75   2.50   45622         0.00         0.60              9.3
        90   3.00   43347         0.00         0.67              9.3

   적재 중 파일 I/O 대기 (performance_schema, 행 하나당 µs)
   doublewrite_pages=128 · write_io_threads=4
   파일 종류             읽기 µs   쓰기 µs  fsync µs  fsync/천행
   innodb_data_file           6.9      21.4      30.7         5.1
   innodb_log_file            0.0       1.2      50.5        11.9
   innodb_dblwr_file          0.0       1.6       0.0         0.0
   innodb_temp_file           0.0       0.0       0.0         0.0

   ④ UUIDv4 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 4,014개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.53   39722         0.00            0              6.7
        30   1.06   28908         0.05         0.06             89.4
        45   1.59   12496         0.37         0.37            408.2
        60   2.12   10441         0.54         0.53            615.7
        75   2.64    8883         0.63         0.62            733.2
        90   3.18    8428         0.71         0.69            828.1

   PK                 넣은 행  걸린 초  마지막 r  분할   파일(MB)  읽기 µs/회
   ① auto_increment    900,000    19.9     3.00   8,500      144         44
   ④ UUIDv4            900,000    66.6     3.18  12,778      240         20

   행 하나당 바이트 (넣기 + 더티 페이지를 다 내보낼 때까지)
   PK                  redo   데이터 페이지  doublewrite  디스크(cgroup)
   ① auto_increment     198            182          179             750
   ④ UUIDv4             337           6693         6677           14114
   (knee 114.5초)
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== knee — 버퍼 풀 64M, volume · O_DIRECT · PK만

   적재 중 파일 I/O 대기 (performance_schema, 행 하나당 µs)
   doublewrite_pages=128 · write_io_threads=4
   파일 종류             읽기 µs   쓰기 µs  fsync µs  fsync/천행
   innodb_data_file           6.9      21.2      31.9         5.2
   innodb_log_file            0.0       1.2      51.3        11.6
   innodb_dblwr_file          0.0       1.5       0.0         0.0
   innodb_temp_file           0.0       0.0       0.0         0.0

   ④ UUIDv4 — 버퍼 풀 64MB, 버퍼 풀 안 PK 페이지 3,801개
     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행
        15   0.56   39597         0.00            0             13.7
        30   1.12   28501         0.05         0.11             85.7
        45   1.67   11981         0.38         0.40            427.4
        60   2.25   10358         0.54         0.56            604.2
        75   2.80    8640         0.64         0.64            752.6
        90   3.35    8605         0.71         0.70            812.4

   PK                 넣은 행  걸린 초  마지막 r  분할   파일(MB)  읽기 µs/회
   ④ UUIDv4            900,000    67.5     3.35  12,717      240         20

   행 하나당 바이트 (넣기 + 더티 페이지를 다 내보낼 때까지)
   PK                  redo   데이터 페이지  doublewrite  디스크(cgroup)
   ④ UUIDv4             336           6693         6677           14110
   (knee 80.5초)
```

- **읽기/INSERT는 세 설정이 같다**(90만 행 0.67 ~ 0.71). 걸린 초는 315.1 · 약 50 · 약 67초로 갈렸다.
- **같은 설정의 3회는 걸린 초가 1% 안에서 같았다**(끔 49.4 ~ 50.1, 128장 66.6 ~ 67.5).
- **r이 설정마다 다른 것**(90만 행 3.18 ~ 4.67)은 분모인 버퍼 풀 안 PK 페이지 수(2,727 ~ 4,014장)가 다르게 잡혀서다. 끔에서 유독 작게 잡힌 이유는 확인하지 않았다. 읽기/INSERT 자체는 같았으니, 이 실험에서는 r 대신 읽기/INSERT를 비교한다.

---

## 5. concurrency — 스레드 수

concept 5절. 버퍼 풀 1GB, PK만, 합계 60만 행을 스레드 1 · 4 · 8개로. 약 2분.

```bash
./gradlew -q writePathLab -Pscenario=concurrency
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== concurrency — 스레드 수와 PK (버퍼 풀 1GB, PK만, 합계 600,000행)
   autoinc_lock_mode 2

   PK               스레드     행/초  PK 페이지   채움
   ① auto_increment      1     49331    5,669      92%
   ① auto_increment      4    128665    6,094      86%
   ① auto_increment      8    156883    6,280      83%
   ③ UUIDv7              1     48142    6,012      92%
   ③ UUIDv7              4    113297    7,914      70%
   ③ UUIDv7              8    142260    8,677      64%
   ④ UUIDv4              1     41121    8,492      65%
   ④ UUIDv4              4     94345    8,507      65%
   ④ UUIDv4              8    121589    8,505      65%
   PK 페이지 · 채움 = 버퍼 풀에 있는 PK 인덱스 페이지 (다 들어가는 크기라 전부)
   (concurrency 106.0초)
```

스레드마다 커넥션과 생성기를 따로 둔다(시드 29 + 스레드 번호). 실행 사이에 표를 지우고 더티 페이지를 내보낸다.

---

## 6. jpa — save()로 저장하기

concept 6절. 버퍼 풀 512MB. MySQL 컨테이너를 띄운 뒤, `writepath` 프로필의 작은 Spring 앱(`lab/jpa/WpJpaApp`)을 그 주소로 띄운다. 웹 서버는 띄우지 않는다. 약 2분 20초.

```bash
./gradlew -q writePathLab -Pscenario=jpa
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== jpa — save() 로 100,000개, batch_size 50 (버퍼 풀 512MB)
   방식                             초   행/초 JDBC 문장     INSERT     SELECT
   ① IDENTITY                     53.1    1884   100,000    100,000          0
   ④ @UuidGenerator(RANDOM)        5.2   19340     2,000      2,000      2,000
   ③ v7 직접 (Persistable 없음)   45.6    2193   102,000      2,000    102,000
   ③ v7 직접 + Persistable         4.6   21972     2,000      2,000      2,000
   ② 시간순 BIGINT + Persistable   4.1   24476     2,000      2,000      2,000
   id 열: ① bigint · ④ binary(16) · ③ binary(16) · ③ binary(16) · ② bigint
   JDBC 문장 = Hibernate 가 준비한 문장 · INSERT · SELECT = 서버가 받은 문장
   (jpa 142.0초)
```

- **데모 앱의 설정과 섞이지 않게** datasource · JPA 설정을 모두 명령줄 인자로 넘긴다(`application.properties`의 H2 설정보다 우선한다). `@Profile("writepath")` 덕에 데모 앱의 컴포넌트 스캔이 이 패키지의 빈을 주워 가지 않는다.
- **Hibernate 문장**은 Hibernate 통계의 `getPrepareStatementCount()`, **서버 INSERT · SELECT**는 전후 `SHOW GLOBAL STATUS`의 `Com_insert` · `Com_select` 차이다.

배치마다 끼는 SELECT를 찾은 확인은 실험 코드 밖에서 했다. MySQL의 general log를 켜고, JDBC로 50행 배치 세 번과 한 행 INSERT를 보낸 뒤 `mysql.general_log`를 문장별로 셌다(concept 6-3절의 출력).

```sql
SET GLOBAL log_output = 'TABLE', general_log = ON;
-- ... JDBC로 배치를 보낸 뒤
SET GLOBAL general_log = OFF;
SELECT LEFT(CONVERT(argument USING utf8mb4), 50) s, COUNT(*)
  FROM mysql.general_log WHERE command_type = 'Query' GROUP BY s;
```

---

## 7. flush — flush 방식 · doublewrite · 커밋

concept 7절. 세 부분이고 한 번에 약 23분 걸린다. 부분만 돌리려면 `--wp.parts=A`(또는 `B`, `C`, `AB` …).

```bash
./gradlew -q writePathLab -Pscenario=flush
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== flush — innodb_flush_method · doublewrite (버퍼 풀 64MB, PK만)

   (A) 1,000,000행, fsync 방식 vs O_DIRECT
   PK                방식          초  읽기/INSERT  읽기 µs  캐시(MB)
   ① auto_increment  fsync       22.5         0.00       39       253
   ① auto_increment  O_DIRECT    22.2         0.00       31        43
   ④ UUIDv4          fsync      360.6         0.65        8       266
   ④ UUIDv4          O_DIRECT   325.0         0.72       24        38

   (B) ④ UUIDv4 800,000행, doublewrite 에 따라 행 하나당 바이트
   doublewrite      초  redo   데이터    사본  디스크
   ON            197.5   361     6609    6131   14792
   DETECT_ONLY   201.1   362     6614    6141    9444
   OFF            39.4   334     5520       0    6192
   사본 = doublewrite · 디스크 = cgroup 쓰기 · 모두 행 하나당 바이트

   (C) 한 행 자동 커밋 15초
   방식                커밋 수  p50 µs  p99 µs    fsync    FLUSH 디스크 B
   fsync                  8373    1660    3050     1.04     2.05     8574
   fsync + fdatasync      8361    1669    2946     1.03     2.04     8567
   O_DIRECT               8259    1685    3113     1.03     2.04     8794
   O_DIRECT_NO_FSYNC      8228    1692    3069     1.03     2.04     8811
   fsync · FLUSH · 디스크 B = 커밋 하나당 Innodb_data_fsyncs · VM 디스크(vdb)의
   FLUSH 요청(VM 전체) · 이 컨테이너가 디스크에 쓴 바이트
   (flush 1380.3초)
```

doublewrite 부분(B)만 두 번 더 돌렸다. 이때부터 fsync 열을 더했다.

```bash
./gradlew -q writePathLab -Pscenario=flush -Pargs='--wp.parts=B'
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== flush — innodb_flush_method · doublewrite (버퍼 풀 64MB, PK만)

   (B) ④ UUIDv4 800,000행, doublewrite 에 따라 행 하나당 바이트
   doublewrite      초  redo   데이터    사본  디스크 fsync/천행
   ON            231.0   363     6766    6221   15130      184.1
   DETECT_ONLY   220.0   363     6793    6273    9710      183.9
   OFF            40.4   334     5569       0    6235        8.7
   사본 = doublewrite · 디스크 = cgroup 쓰기 · 모두 행 하나당 바이트
   (flush 533.8초)
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== flush — innodb_flush_method · doublewrite (버퍼 풀 64MB, PK만)

   (B) ④ UUIDv4 800,000행, doublewrite 에 따라 행 하나당 바이트
   doublewrite      초  redo   데이터    사본  디스크 fsync/천행
   ON            212.6   363     6651    6156   14885      180.7
   DETECT_ONLY   211.5   362     6632    6140    9484      180.3
   OFF            41.9   335     5558       0    6224        8.7
   사본 = doublewrite · 디스크 = cgroup 쓰기 · 모두 행 하나당 바이트
   (flush 506.5초)
```

- **(A)의 페이지 캐시**는 실험 끝에 컨테이너가 쥐고 있던 OS 캐시다. fsync 방식이면 버퍼 풀(64MB)보다 훨씬 크다.
- **(B)의 doublewrite는 `OFF`로 가거나 `OFF`에서 돌아올 때 재시작이 필요하다.** `ON` · `DETECT_ONLY` 사이는 8.0.30부터 실행 중에 바꿀 수 있지만, 조건을 같게 하려고 설정마다 컨테이너를 새로 띄운다.
- **(C)의 FLUSH는 VM 전체 값이다.** 다른 컨테이너가 디스크를 쓰고 있으면 늘어난다. 측정 중에는 이 실험 말고 돌던 컨테이너가 없었다.

---

## 8. storage — 저장소 세 가지

concept 8절. named volume · bind mount(`build/pk-bind`) · tmpfs. 한 번에 약 9분.

```bash
./gradlew -q writePathLab -Pscenario=storage
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== storage — named volume · bind mount · tmpfs (redo 512MB, 적재 800,000행)
   계기 맞추기: 256MB 를 썼더니 cgroup 256.0 MB · vdb 256.0 MB

   저장소        커밋 p50 µs   p99 µs  커밋/초  FLUSH/커밋
   volume               1784     3382      519        2.05
   bind                  819     1633     1161           -
   tmpfs                 374      496     2650           -

   저장소   PK                     초  파일(MB)    분할  redo B/행 페이지 B/행
   volume   ① auto_increment     18.6       128   7,555        198         183
   bind     ① auto_increment     19.1       128   7,555        195         184
   tmpfs    ① auto_increment     13.3       128   7,555        198         182
   volume   ④ UUIDv4            226.0       216  11,400        363        6747
   bind     ④ UUIDv4             69.3       216  11,379        347        5957
   tmpfs    ④ UUIDv4             19.5       216  11,302        327        5407
   분할 = index_page_splits (PK만 있는 표라 PK 리프 수와 거의 같다)
   (storage 538.3초)
```

- **계기 맞추기**는 named volume에 `dd`로 256MB를 `O_DIRECT`로 쓰고 cgroup · VM 디스크 카운터와 비교한 것이다.
- **FLUSH/커밋은 volume에서만 센다.** bind와 tmpfs는 VM 디스크(`vdb`)를 지나지 않는다.
- **bind mount 폴더**는 실험이 만들고 끝나면 지운다. 실험이 중간에 죽으면 `build/pk-bind`가 남는다(12절).
- **knee와 같은 측정을 쓰지만 redo가 512MB**라서 4절의 숫자와 직접 비교하지 않는다.

---

## 9. pg — PostgreSQL

concept 9절. 컨테이너 `pk-pg`(볼륨 `pk-pgdata`)를 띄우고, 컨테이너 안의 `psql`로 다룬다. 약 1분.

```bash
./gradlew -q writePathLab -Pscenario=pg
```

```text
mysql:8.0 · postgres:18-alpine · CPU 8개 · JVM 21.0.10

== pg — PostgreSQL 18, 100,000행 × 10번, shared_buffers 64MB
   PostgreSQL 18.4

   PK                          초  힙 MB  PK MB PK 리프   밀도   WAL B  FPI 천
   ① bigserial                9.5    150     21   2,733    90%     249     0.0
   ④ gen_random_uuid() (v4)  12.0    159     37   4,774    72%     406     2.3
   ③ uuidv7()                10.1    159     30   3,832    90%     264     0.0
   밀도 = pgstatindex 의 avg_leaf_density · WAL B = 행 하나당 WAL 바이트
   FPI 천 = CHECKPOINT 뒤 한 번 넣는 동안 통째로 쓴 페이지 (천 장)
   (pg 49.9초)
```

- `shared_buffers=64MB` · `max_wal_size=2GB` · `checkpoint_timeout=30min` · `autovacuum=off`로 띄운다.
- 10만 행을 넣기 전마다 `CHECKPOINT`를 하고, 전후 `pg_stat_wal`의 `wal_fpi` · `wal_bytes`를 읽는다.
- 행 값은 `random()` · `md5()`로 서버 안에서 만든다. MySQL 실험과 행 모양(`user_id` · `created_at` · `payload` 100자)은 같지만 값을 만드는 방법은 다르다.
- 실험 중에 들어가 보려면 이렇게 한다.

```bash
docker exec -it pk-pg psql -U postgres
```

---

## 10. 문제 해결

| 증상                                    | 흔한 원인                                 | 해 볼 것                                                 |
| --------------------------------------- | ----------------------------------------- | -------------------------------------------------------- |
| `port is already allocated`             | 앞 실행이 죽어 `pk-lab`이 남았다          | 12절의 정리 명령                                         |
| `MySQL 이 3분 안에 뜨지 않았다`         | 노트북이 바쁘거나 Docker가 꺼져 있다      | `docker ps`, Docker를 켜고 다시                          |
| tmpfs 실험이 메모리 부족으로 죽는다     | VM 메모리가 작다(이 노트는 4GB)           | OrbStack 설정에서 메모리를 늘리거나 `--wp.rows`를 줄인다 |
| knee의 ④가 concept보다 훨씬 빠르다      | 저장소나 flush 방식이 다르다(concept 8절) | 2절의 설정이 걸렸는지 확인                               |
| knee의 ①이 중간에 느려진다              | 다른 프로그램이 디스크를 쓴다             | 다른 컨테이너를 멈추고 다시                              |
| jpa가 H2 오류를 낸다                    | datasource 인자가 안 넘어갔다             | `JpaLab`의 `run(...)` 인자 확인                          |
| `Schema "PERFORMANCE_SCHEMA" not found` | 위와 같다 (H2에 붙었다)                   | 위와 같다                                                |

---

## 11. 한 번에 전부 돌리기 · 걸린 시간

```bash
./gradlew -q writePathLab -Pscenario=all > run1.txt 2>&1
```

`all`은 일곱 실험을 차례로 한 번씩 돌린다(knee는 기본값인 ①③④만). 약 50분(flush 23분 · storage 9분 · knee 8분 · structure 3분 · jpa · concurrency 각 2분 · pg 1분).

concept의 숫자를 만든 실행 순서와 걸린 시간이다(2026-12-12).

| 순서    | 실행                               | 걸린 시간         |
| ------- | ---------------------------------- | ----------------- |
| 1       | knee 1회차 (다섯 종류)             | 904.1초           |
| 2       | structure 시드 29                  | 199.6초           |
| 3       | knee 2회차                         | 474.0초           |
| 4       | structure 시드 30                  | 199.7초           |
| 5       | knee 3회차                         | 476.8초           |
| 6       | knee 보조 인덱스                   | 437.4초           |
| 7       | knee 보조 인덱스 + change buffer   | 439.7초           |
| 8       | jpa                                | 142.0초           |
| 9       | concurrency                        | 106.0초           |
| 10      | flush                              | 1,380.3초         |
| 11      | storage                            | 538.3초           |
| 12      | pg                                 | 49.9초            |
| 13 · 14 | flush (B)만 두 번                  | 533.8초 · 506.5초 |
| 15      | 검토 뒤 확인: 묶음 4장 (①④)        | 367.5초           |
| 16 · 17 | 끔 · 묶음 128장                    | 62.8 · 79.2초     |
| 18 · 19 | 묶음 128장 (①④) · 끔               | 114.5 · 63.6초    |
| 20 · 21 | 묶음 128장 · 끔                    | 80.5 · 62.7초     |
| 22      | 바뀐 코드로 다시: pg · concurrency | 49.1 · 105.9초    |

22번은 측정 뒤에 고친 코드로 다시 돌린 것이다. pg는 v4 밀도 71%(원래 72%) · WAL 406B/행(같음), concurrency는 UUIDv7 8스레드 채움 63%(원래 64%)로 같은 범위였다([review.md](review.md) 7절).

**한 번 돌리는 동안 다른 랩을 돌리거나 다시 컴파일하지 않는다.** 컨테이너 이름(`pk-lab`)과 포트가 같아서 두 실행이 겹치면 서로의 컨테이너를 지운다. 같은 디스크를 쓰므로 시간도 흔들린다.

**기록하지 못한 조건** — 측정 중 노트북이 전원에 연결돼 있었는지, 맥에서 다른 앱이 무엇을 하고 있었는지는 적어 두지 않았다.

---

## 12. 정리

실험은 끝나면 자기 컨테이너와 볼륨을 지운다. 중간에 멈췄다면 손으로 지운다.

```bash
docker rm -f pk-lab pk-pg
```

```bash
docker volume rm pk-data pk-pgdata
```

```bash
rm -rf build/pk-bind
```

남은 것이 없는지 본다. 아무것도 안 나오면 된다.

```bash
docker ps -a --filter name=pk- --format '{{.Names}}'
```
