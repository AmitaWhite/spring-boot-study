# 캐시 런북 — 실험을 직접 돌려 보기

[concept.md](concept.md)의 숫자를 만든 실험을 다시 돌리는 절차다. 명령, 출력, 걸리는 시간, 결과가 흔들리는 곳을 적었다.

> **먼저 읽으면 좋은 것**
>
> - [concept.md](concept.md) — 이 런북의 결과를 해석한 본문. 특히 concept 2-5절의 실험 장치와 함정
> - [지연 측정 노트](../latency/concept.md) — 열린 루프 부하와 coordinated omission. 8 · 9절의 측정 방법
> - 용어가 막히면 [용어집](../basics/glossary.md#캐시)

> **이 런북의 출력은 어느 실행인가**
>
> - 모두 2026-12-15 22시 26분께부터 23시 2분께까지 한 번에 이어서 돌렸다. hit → proxy → key → nulls → serial → evict → stampede → policy → cost → outage 순서다. 시나리오마다 새 JVM이다.
> - 표는 한 줄이 100칸을 넘는 것이 많아, 여기에는 **열 일부와 일부 줄만** 옮겼다. 줄인 곳에는 `…`를 적었다. 전체 출력은 실행하면 터미널에 나온다.
> - 반복 횟수는 절마다 적었다. 대부분 **1번**이다. 그 앞에 같은 코드(일부는 고치기 전)로 돌린 스모크 실행이 있어서, 흔들림은 두 실행을 비교해 적었다. 순서를 래치로 강제한 실험(evict 타임라인)과 셈(DB 조회 수)은 다시 돌려도 같은 값이 나온다. 시간을 재는 실험(stampede · outage · cost)은 흔들린다. 흔들림은 절마다 적었다.

## 목차

- [0. 준비](#0-준비)
- [1. 무엇을 고정했나](#1-무엇을-고정했나)
- [2. hit — 적중률 시뮬레이션](#2-hit--적중률-시뮬레이션)
- [3. proxy — 안 걸리는 호출 · MyBatis 1차 캐시](#3-proxy--안-걸리는-호출--mybatis-1차-캐시)
- [4. key — 키 실수](#4-key--키-실수)
- [5. nulls — 없는 것과 빈 것](#5-nulls--없는-것과-빈-것)
- [6. serial — 직렬화](#6-serial--직렬화)
- [7. evict — 지우는 순서](#7-evict--지우는-순서)
- [8. stampede — 스탬피드](#8-stampede--스탬피드)
- [9. policy — Redis 교체 정책](#9-policy--redis-교체-정책)
- [10. outage — Redis 장애](#10-outage--redis-장애)
- [11. cost — 명령 비용](#11-cost--명령-비용)
- [12. 문제 해결](#12-문제-해결)
- [13. 걸린 시간 · 정리](#13-걸린-시간--정리)
- [14. 검토 뒤 확인 실험](#14-검토-뒤-확인-실험)
  - [14-1. 타임아웃만 줄인 조건의 성공 2%는 무엇인가 — 1초 · 150ms로](#14-1-타임아웃만-줄인-조건의-성공-2는-무엇인가--1초--150ms로)
  - [14-2. stop 기본값의 회복 15초는 다시 나오나](#14-2-stop-기본값의-회복-15초는-다시-나오나)
  - [14-3. 교체 정책 — 상한을 키 2만 개로](#14-3-교체-정책--상한을-키-2만-개로)
  - [14-4. XFetch를 세 번 더](#14-4-xfetch를-세-번-더)

---

## 0. 준비

**필요한 것**

- Docker. 이 맥은 OrbStack이다. Docker Desktop도 된다.
- 이미지 두 개 **한 번 받기**. 이 노트는 Redis 7.4.9 · MySQL 8.0.46이다.

  ```bash
  docker pull redis:7-alpine
  ```

  ```bash
  docker pull mysql:8.0
  ```

- 라이브러리 두 개를 처음 한 번 받는다. `spring-boot-starter-data-redis`와 `mybatis-spring-boot-starter` 3.0.5다. `src/cache` 소스 세트에만 들어가고, 레포 앱(`src/main`)에는 들어가지 않는다. 처음 실행할 때 Gradle이 받는다(`--offline` 없이 한 번).
- Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다 — 이 프로젝트의 공통 규칙이다.
- 호스트 포트는 `127.0.0.1`의 18379(Redis) · 18306(MySQL) · 18080(outage의 Tomcat)만 쓴다. 8080은 쓰지 않는다.
- 다른 무거운 프로그램을 끈다. stampede · outage · cost는 시간을 잰다.

이 문서의 명령은 레포 루트(클론한 폴더, `build.gradle`이 있는 곳)에서 실행한다. fish · zsh 모두에서 도는 `env` 형태를 쓴다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q cacheLab -Pscenario=hit
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q cacheLab ...`으로 적는다.

**`cacheLab`이 하는 일**

- 컨테이너 `cache-lab-redis`(메모리 512MB) · `cache-lab-mysql`(1.5GB, 데이터는 tmpfs)이 떠 있지 않으면 새로 띄우고, 떠 있으면 다시 쓴다.
  - Redis: `FLUSHALL`로 비우고, `maxmemory 0` · `noeviction`으로 되돌리고, 통계를 지운다.
  - MySQL: `products` 테이블을 지우고 10만 행을 다시 넣는다(약 2초).
- 시나리오의 `main`을 부른다. 시나리오 안의 조건마다 Spring 컨텍스트를 새로 띄운다.
- 컨테이너는 끝나도 남겨 둔다. 지우는 법은 13절.

**옵션** — `-Pargs='--ca.이름=값 …'`으로 준다. 따옴표는 fish · zsh 모두 작은따옴표.

| 옵션                    | 기본                         | 쓰는 곳                                                                       |
| ----------------------- | ---------------------------- | ----------------------------------------------------------------------------- |
| `--ca.part`             | `all`                        | evict(`timeline` · `stats`), stampede(`grid` · `defense` · `jitter` · `lock`) |
| `--ca.writes`           | `300`                        | evict 통계의 쓰기 수                                                          |
| `--ca.expiries`         | `5`                          | stampede의 만료 횟수                                                          |
| `--ca.only`             | (전부)                       | outage에서 돌릴 조건 번호(`1,3`), stampede defense의 조건 이름(`xfetch`)      |
| `--ca.ttl`              | `10000`                      | stampede jitter의 TTL(ms)                                                     |
| `--ca.tick`             | `10000`                      | hit의 "표본+1초 시계" 한 칸(요청 수)                                          |
| `--ca.s` · `--ca.sizes` | `0.6,0.8,1.0,1.2` · `1,5,20` | hit의 Zipf 지수 · 캐시 크기(%)                                                |
| `--ca.fit`              | `5000`                       | policy에서 maxmemory에 들어갈 키 수                                           |

## 1. 무엇을 고정했나

- **조건마다 새 Spring 컨텍스트.** 한 조건의 캐시 · 커넥션 풀 · JIT 상태가 다음 조건에 섞이지 않게 한다. 대신 조건마다 1 ~ 3초씩 시작 시간이 든다.
- **조건마다 Redis `FLUSHALL`.** evict는 조건마다 MySQL 10만 행도 다시 넣는다(쓰기가 `version`을 올려서).
- **DB 조회는 JDBC에 나간 것만 센다.** MyBatis `StatementHandler`에서 센다. 1차 캐시에서 답한 것은 빠진다(concept 2-5절).
- **열린 루프 부하기가 제 시각에 못 보내면 그 실행은 버린다.** stampede · outage 표 끝의 `송신 지연` 칸이 그 판정이다. p99가 1ms를 넘거나, 최대가 요청 간격의 5배를 넘으면 `← 부하기가 밀림, 이 실행은 버린다`가 붙는다. 처음에는 맥의 잠든 스레드가 5.5ms 늦게 깨어 50회/초 실행 하나가 버려졌다. 일찍 깨우는 여유를 3ms에서 10ms로 늘리고 다시 돌렸다.
- **stampede의 서버 스레드는 플랫폼 스레드 200개.** 가상 스레드로 돌리면, `synchronized` 안에서 DB를 기다리는 코드(로컬 캐시의 `sync=true`)가 캐리어 스레드를 붙잡아(pinning) 상관없는 요청까지 멈출 수 있다. 서버 흉내로는 Tomcat처럼 플랫폼 스레드를 쓴다.

## 2. hit — 적중률 시뮬레이션

```bash
./gradlew -q cacheLab -Pscenario=hit
```

Docker를 쓰지 않는다. 약 30초. 출력(일부 열):

```text
s    크기     정적 상위 k    LRU   표본 LRU(5)  표본+1초 시계  FIFO
0.6  1%          15.2        5.4      5.3           4.8          4.8
0.6  5%          29.6       16.1     16.0          15.3         14.5
0.8  5%          50.5       36.9     36.6          35.2         33.3
1.0  1%          61.9       50.6     50.2          47.1         46.5
1.0  5%          75.2       66.5     66.1          65.5         62.6
1.0  20%         86.7       81.2     80.9          80.9         78.0
1.2  5%          91.9       88.6     88.4          88.4         86.4
…
(이론 확인) s=1.0, 크기 1%: 상위 1,000개가 차지하는 확률 = 61.9%
```

값은 씨앗 3개의 중앙값이다. 실제 출력에는 `(최소~최대)`가 붙는데, 모든 칸에서 0.2%p 안이었다. 씨앗이 같으면 몇 번을 돌려도 같은 값이 나온다(스모크 실행과 최종 실행이 소수 첫째 자리까지 같았다).

뒤에 scan 오염 표가 붙는다. 1만 요청 창마다의 적중률이다.

```text
창(1만 요청)       LRU  표본 LRU    FIFO
scan 전 1         66.4      65.8    62.5
scan 뒤 1         57.1      57.0    57.1
scan 뒤 2         66.0      65.3    61.9
```

## 3. proxy — 안 걸리는 호출 · MyBatis 1차 캐시

```bash
./gradlew -q cacheLab -Pscenario=proxy
```

약 7초. 같은 id를 100번 부른다. 로컬 캐시.

```text
호출 방법                                    DB 조회  결과
바깥에서 프록시로 public 메서드                    1  정상
같은 클래스 안에서 this.pub() (자기 호출)        100  정상
자기 자신을 주입받아 self.pub()                    1  정상
private 메서드 (같은 클래스가 부름)              100  정상
protected 메서드 (바깥에서 프록시로)               1  정상
package-private 메서드 (바깥에서 프록시로)         1  정상
final 메서드 (바깥에서 프록시로)                   0  NullPointerException: …
                                               … "this.mapper" is null

트랜잭션 밖: DB 조회 2번, 같은 객체(==)? false
트랜잭션 안: DB 조회 1번, 같은 객체(==)? true
```

셈이라 흔들리지 않는다. 스모크 실행과 같았다.

## 4. key — 키 실수

```bash
./gradlew -q cacheLab -Pscenario=key
```

약 17초. Redis와 로컬(`simple`) 두 번 돈다. Redis 쪽(비고는 줄임):

```text
경우                                      DB 조회  오류  비고
(a) 인자 없는 메서드 둘, 같은 캐시              1     1  ClassCastException: …
(a') 순서를 바꿔 featured() 먼저                1     1  ClassCastException: …
(b1) toString 없는 조건 객체 · 1,000번          0  1000  IllegalStateException…
(b2) record 조건 객체 · 1,000번                10     0
(b3) toString 에 요청 시각 · 1,000번         1000     0
(c) 키에 userId 빠짐 · 사용자 100명             1     0  남의 결과 받음 99명
(c') 키에 userId 넣음 · 사용자 100명          100     0  남의 결과 받음 0명
Redis 키 개수: 1112  예:
  home::* 1개, 첫 키: home::SimpleKey []
  searchR::* 10개, 첫 키: searchR::SearchRecord[category=cat-4, limit=5]
  …
```

로컬 쪽은 (b1)만 다르다: `1000  0` — 오류 없이 1,000번 조회.

## 5. nulls — 없는 것과 빈 것

```bash
./gradlew -q cacheLab -Pscenario=nulls
```

약 1.6분(조건마다 10,000번 조회). 출력:

```text
설정                                       DB 조회  오류    키
null 캐싱 켬 (Boot 기본 cache-null-values=true)  1000     0  1000
null 캐싱 끔 + unless="#result == null"         10000     0     0
null 캐싱 끔, unless 없음                       10000 10000     0  IllegalArg…
빈 리스트 결과 (null 캐싱 끔)                    1000     0  1000

덤: TTL 설정 없이 null 이 캐시된 키 product::2000000 의 TTL = -1
덤: TTL 5초로 바꾸면, null 이 캐시된 id 에 행을 넣은 뒤 조회에 보이기까지 5.1초
```

마지막 줄은 50ms마다 다시 조회해서 잰다. 최종 실행은 5.1초였다. 스모크 실행의 값은 출력을 남기지 않아 확인할 수 없다.

## 6. serial — 직렬화

```bash
./gradlew -q cacheLab -Pscenario=serial
```

약 1.4분. 시간은 대부분 크기 · 속도 표(데우기 5만 번 뒤 2만 번 × 5회)다. 출력(비고는 줄임):

```text
값                  직렬화기                   바이트 Redis 메모리  µs/왕복
Product 1개         JDK 직렬화 (Boot 기본)        350         448     11.3
Product 1개         JSON (GenericJackson2Json 기본) -           -        -
Product 1개         JSON + JavaTimeModule         161         256      5.2
List<Product> 100개 JDK 직렬화 (Boot 기본)      7,911       8,256    212.2
List<Product> 100개 JSON (GenericJackson2Json 기본) -           -        -
List<Product> 100개 JSON + JavaTimeModule      16,955      20,544    253.8
```

**µs는 흔들린다.** 같은 날 몇 시간 앞선 스모크 실행에서는 9.2 · 4.1 · 190.1 · 241.1µs였다. 두 실행의 차이는 5 ~ 27%였다. 바이트 · Redis 메모리는 같았다. 순서(JSON이 하나짜리는 빠르고 목록은 느리다)는 두 실행이 같았다.

이어서 버전 표 · 타입 없는 JSON · Spring 안의 동작이 나온다. concept 6-2 ~ 6-4절에 그대로 옮겼다. `redis-cli --scan`의 키는 `--no-raw`로 찍어서 JDK 직렬화 바이트가 `"\xac\xed\x00\x05t\x00\x06user:1"`처럼 보인다.

## 7. evict — 지우는 순서

```bash
./gradlew -q cacheLab -Pscenario=evict
```

약 14분. 타임라인(몇 초)과 통계(나머지)를 따로 돌릴 수 있다: `-Pargs='--ca.part=timeline'` · `--ca.part=stats`. 통계의 쓰기 수는 `--ca.writes=40`처럼 줄일 수 있다(40이면 약 2분).

타임라인 출력:

```text
T1 DB→DEL, 늦게 온 채우기: 낡음 — 캐시 v0 가격 1407 / DB v1 가격 7777
T2 같은 순서 + lease: lease 받음 true, 늦은 채우기 거절됨,
   캐시 null / DB v1|8888
T3 DB→SET, 두 쓰기의 SET 순서가 뒤집힘: 캐시 v1|100 / DB v2|200
T4 DB→SET + 버전 비교 SET: 캐시 v4|200 / DB v4|200
T5 상품 7 가격을 1 로 고치고 상품 캐시만 지움: 상품 조회 1,
   목록 조회 속 같은 상품 1259 (목록 키 TTL -1)
```

래치로 순서를 강제해서 매번 같다(스모크 실행과 같았다).

통계 출력(쓰기 300번):

```text
조건                                          자연  지연 주입  DEL 전 / 뒤
DEL → DB 갱신(커밋)                        181/300    259/300  300 / 0
DB 갱신(커밋) → DEL                          0/300      0/300    0 / 300
같은 메서드 @Transactional+@CacheEvict, 기본 order
                                             0/300      0/300    0 / 300
같은 메서드, 캐시가 바깥(order 0 < 100)      0/300      0/300    0 / 300
같은 메서드, 트랜잭션이 바깥(order 200 > 100)
                                             0/300      0/300  300 / 0
바깥 @Transactional → 다른 빈의 @CacheEvict  1/300    236/300  300 / 0
위 + transactionAware()                      0/300      0/300    0 / 300
AFTER_COMMIT 이벤트에서 DEL                  0/300      0/300    0 / 300
지연 이중 삭제 (DEL → DB → 50ms → DEL)       0/300      0/300  300 / 300
지연 이중 삭제 (DEL → DB → 5ms → DEL)        0/300     67/300  300 / 300
@CachePut 뒤 바깥 트랜잭션 롤백: 롤백 33번 중
  커밋된 적 없는 값이 캐시에 남은 것 33번
```

(긴 조건 이름 둘은 줄을 나눴다.)

**흔들리는 곳.** 0이 아닌 칸은 스레드 타이밍에 달려 있다. 쓰기 40번으로 돌린 스모크 실행에서는 첫 줄이 17/40 · 34/40(43% · 85%), 300번에서는 60% · 86%였다. "바깥 @Transactional → 다른 빈"의 지연 주입은 34/40(85%) 대 236/300(79%), 5ms 이중 삭제는 13/40(33%) 대 67/300(22%)이었다. 0인 칸은 두 실행 모두 0이었다. "실제 DEL" 칸은 판정 방법을 고친 뒤의 300번 실행에서만 쟀다(처음에는 "evict 때 트랜잭션이 열려 있었나"로 쟀는데, `transactionAware`가 미룬 지우기를 잡지 못했다).

## 8. stampede — 스탬피드

```bash
./gradlew -q cacheLab -Pscenario=stampede
```

약 5분. 부분만 돌리려면 `--ca.part=grid` · `defense` · `jitter` · `lock`, 만료 횟수는 `--ca.expiries=2`. `defense` 중 몇 조건만은 `--ca.only=xfetch`처럼 준다(이름: `plain` · `sync` · `lock` · `logical` · `xfetch` · `two`. `sync`는 Redis · 로컬 · `lockingRedisCacheWriter` 세 줄을 함께 돈다).

격자 출력(열 일부):

```text
λ(회/초)      T          λ×T  조회/만료      p99     최대  동시 DB  풀 대기
100           50ms         5        6.0   54.1ms   58.8ms        6        0
100           200ms       20       21.0    307ms    412ms       10       11
500           50ms        25       29.4   84.6ms    169ms       10       24
500           200ms      100      102.0  1,654ms  2,022ms       10       91
500 (풀 100)  200ms      100      102.4    203ms    294ms      100       44
```

막는 법(열 일부):

```text
조건                                 조회/만료      p99     최대   옆 p99  옛 값
방어 없음 (@Cacheable, Redis)            102.0  1,653ms  2,019ms   0.91ms      0
sync=true, Redis                         102.6  1,655ms  2,019ms   0.94ms      0
sync=true, 로컬(simple)                    1.0    178ms    219ms   0.27ms      0
sync=true, lockingRedisCacheWriter         1.0    218ms    235ms    217ms      0
직접: 키별 SET NX 락 + 20ms 재확인         1.0    189ms    226ms   0.93ms      0
직접: 논리적 만료(옛 값 주며 1명 갱신)     1.0   1.02ms    204ms   0.82ms    505
직접: XFetch(β=1)                          2.4   1.00ms    204ms   0.99ms      0
  … 송신 지연 최대 15.5ms ← 부하기가 밀림, 이 실행은 버린다
sync=true, 로컬, 서버 2대                  2.0    175ms    203ms        -      -
```

XFetch 줄은 버리고 그 조건만 다시 돌렸다(약 30초).

```bash
./gradlew -q cacheLab -Pscenario=stampede \
  -Pargs='--ca.part=defense --ca.only=xfetch'
```

```text
직접: XFetch(β=1)                          3.6   1.07ms    206ms   1.07ms      0
  … 송신 지연 p99 0.00ms · 최대 2.26ms
```

TTL 지터(초당 DB 조회, 0 ~ 23초 전체):

```text
초        0    1    2    3    4    5    6    7    8    9   10   11
고정      0    0    0    0    0    0    0    0    0  954   46    0
±20%      0    0    0    0    0    0    0   91  265  239  248  151

초       12   13   14   15   16   17   18   19   20   21   22   23
고정      0    0    0    0    0    0    0  370  630    0    0    0
±20%      6    0    0    0   45  116  156  221  184  150  101   26
```

남은 잠금:

```text
잠금 키 TTL: -1 (−1 = 만료 없음)
캐시에 있는 키 조회: 5초 안에 안 끝남 (5.0초)
잠금 키를 지우자 41ms 뒤 끝남
```

**흔들리는 곳.** 조회 수는 만료 2번으로 돌린 스모크 실행과 비슷했다(102.5 대 102.0 등). 최대 지연은 풀 크기가 정해서 두 실행 모두 약 2,020ms였다. **서버 2대 줄은 스모크 실행에서 27.0이었다.** 두 번째 앱이 데우기 전이라 처음 조회가 섞였다. 두 앱 모두 먼저 채우게 고친 뒤 2.0이 나왔다. 논리적 만료 · XFetch도 처음에는 옆 요청(다른 키)이 같은 경로로 가서 다른 키의 갱신까지 세었다(101.0 · 103.5). 옆 요청을 만료 없는 경로로 돌리고 다시 쟀다.

## 9. policy — Redis 교체 정책

```bash
./gradlew -q cacheLab -Pscenario=policy
```

약 1.3분. 출력(열 일부):

```text
빈 Redis used_memory 1069KB, 키 하나 MEMORY USAGE 1072B
  → maxmemory 6304KB (키 약 5000개 예상)
정책                       적중률  키 수   쫓겨남  SET 실패
noeviction (Redis 기본)     66.4%   4930        0    100691
allkeys-lru                 62.7%   4907   110086         0
allkeys-lfu                 71.2%   4907    86121         0
volatile-lru, TTL 없는 키   66.4%   4930        0    100685
volatile-lru, 모든 키 TTL   62.1%   4741   111535         0

noeviction 으로 꽉 찬 Redis, @Cacheable 로 새 상품 100개 조회
성공 0 · 실패 100 · DB 조회 100번
  · 예외 RedisSystemException ← OOM command not allowed …
```

실제 출력의 각 줄 끝에는 scan 뒤 창 적중률(%)과 요청 속도(초당 46,000 ~ 53,000)가 더 붙는다. scan 뒤 1 · 2 · 3 · 5 · 10번째 창:

```text
noeviction                  66.0 66.3 65.9 66.3 66.6
allkeys-lru                 52.9 62.7 61.9 60.9 61.1
allkeys-lfu                 70.8 71.2 71.1 71.7 71.3
volatile-lru, TTL 없는 키   66.1 66.3 65.8 66.3 66.4
volatile-lru, 모든 키 TTL   51.6 60.4 62.7 61.0 61.0
```

**흔들리는 곳.** 스모크 실행의 allkeys-lru는 62.5%, 최종은 62.7%였다. LFU · noeviction은 같았다. 덤은 스모크 실행에서 `성공 84 · 실패 16`이었다. 상한을 "지금 쓰는 양"과 같게 걸었더니 몇 개는 들어갔다. 상한을 그 절반으로 걸게 고친 뒤 100번 모두 실패했다.

LRU 시계 가설은 시뮬레이션으로 확인했다(약 10초씩).

```bash
./gradlew -q cacheLab -Pscenario=hit \
  -Pargs='--ca.s=1.0 --ca.sizes=5 --ca.tick=50000'
```

```text
--ca.tick=10000:  표본+1초 시계 65.5 (65.5~65.6)
--ca.tick=50000:  표본+1초 시계 63.4 (63.4~63.4)
```

## 10. outage — Redis 장애

```bash
./gradlew -q cacheLab -Pscenario=outage
```

약 11분. 조건 하나가 1분 남짓이다(60초 + 시작 · 데우기). 몇 조건만 돌리려면 `--ca.only=1,3`(1부터 센 번호). 출력의 표(열 일부, 설정 이름 줄임):

```text
장애   설정            회/초  장애 중 성공  p50       p99  /ping p99  동시  회복
PAUSE  ① 기본             50        100% 10,133ms 19,856ms  15,838ms  1003   1초
PAUSE  ② 300ms            50          2%    307ms    314ms    2.26ms    20   1초
PAUSE  ③ + 폴백           50        100%    618ms    628ms    1.48ms    32   1초
PAUSE  ③ + 폴백          150        100%    616ms    625ms    1.11ms    95   1초
PAUSE  ③ + 폴백          300        100%    615ms    624ms    0.95ms   190   1초
stop   ① 기본             50        100% 24,273ms 33,664ms  29,647ms  1693  15초
stop   ③ + 폴백           50        100%    620ms    629ms    1.58ms    32  14초
stop   ④ + REJECT         50        100%   8.67ms   9.79ms    0.97ms     1   0초
PAUSE  ④ + REJECT         50        100%    618ms    628ms    1.34ms    32   0초
```

실제 줄 끝에는 "DB 최대/초"(0 ~ 907)와 송신 판정이 붙는다. 표 아래에 조건 여섯의 2초 창 시간선이 나온다. stop ①:

```text
 8~10초     100%    1.95ms    1.19ms     0
10~12초 ■   100%  33,860ms    2.18ms     0
14~16초 ■   100%  30,402ms  29,841ms     0
28~30초 ■   100%  16,971ms  16,785ms     0
30~32초     100%  15,062ms  14,866ms     0
42~44초     100%   3,037ms   3,008ms     0
44~46초     100%   1,057ms   1,040ms  1000
46~48초     100%    2.36ms    1.02ms     0
```

칸은 성공% · p99 · `/ping` p99 · DB 조회 수다. 다시 붙은 44 ~ 46초에 DB 조회 1,000번이 몰린다.

stop ③ · ④는 장애가 끝난 뒤에도 30초 동안 2초마다 DB 조회가 약 100번 이어진다. 다시 뜬 Redis가 비어서, 상품 1,000개를 차례로(초당 50개) 다시 채우는 중이다. ④는 44초쯤 p99가 9.7ms에서 11.5ms로 바뀌는데, 이때 다시 연결돼 캐시 읽기 · 쓰기 왕복이 더해진 것으로 보인다.

**출력에 섞이는 것.** ② 조건은 요청마다 예외가 나서 Tomcat이 `ERROR … Servlet.service() … QueryTimeoutException` 로그와 스택을 찍는다. 표 줄(`PAUSE` · `stop`으로 시작)과 시간선만 보면 된다.

**흔들리는 곳.** 처음 실행에서 ③ 50회/초가 송신 판정에 걸려 버렸다(맥이 잠든 부하기 스레드를 5.5ms 늦게 깨움). 일찍 깨우는 여유를 늘리고 다시 돌렸다. 스모크 실행(③ PAUSE 50회/초)의 p99는 634ms, 최종 628ms였다. "회복"은 응답 회복(1초 창의 성공 100% · p99 100ms 아래)이다. Redis에 다시 붙은 때와 다를 수 있다(④는 0초지만 다시 붙은 것은 44초쯤). 회복 시간은 재연결 백오프에 달려 있다. stop ①만 한 번 더 돌려 15초가 다시 나왔다(14-2절). 나머지는 1번이라 범위를 말할 수 없다.

## 11. cost — 명령 비용

```bash
./gradlew -q cacheLab -Pscenario=cost
```

약 20초. 출력:

```text
일                                             걸린 시간  옆 PING 최대
아무것도 안 함 (1초, 옆 PING 중앙값 0.58ms)            -        1.53ms
GET 100B 값, 2,000번 (한 번의 중앙값)             0.29ms        1.51ms
GET 1MB 값, 20번 (한 번의 중앙값)                 2.59ms        3.36ms
키 100개: GET 을 하나씩 100번                     29.9ms        0.91ms
키 100개: MGET 한 번                              0.66ms        1.17ms
키 100개: GET 100개를 한꺼번에(파이프라인)        2.83ms        1.47ms
KEYS k:*  (키 100,000개 → 100,000개)              67.9ms        25.2ms
SCAN COUNT 1000 끝까지 (101번 호출)                120ms        1.09ms
KEYS k:*  (키 1,000,000개 → 1,000,000개)           610ms         367ms
SCAN COUNT 1000 끝까지 (1,000번 호출)            1,156ms        2.81ms
DEL 원소 100만 개 set                              121ms         120ms
UNLINK 원소 100만 개 set (지우기는 뒤에서)        0.94ms        1.08ms
```

**흔들리는 곳.** 스모크 실행과 비교하면 KEYS 100만 개 582 → 610ms · 옆 348 → 367ms, DEL 120 → 121ms, MGET 0.70 → 0.66ms였다. 6% 안이다. 순서는 같았다.

## 12. 문제 해결

- **`Cannot connect to the Docker daemon`** — Docker가 꺼져 있다. OrbStack이면 `orb start`.
- **포트가 이미 쓰인다**(`18379` · `18306` · `18080`) — 앞 실행이 남긴 컨테이너는 다시 쓰니 괜찮다. 다른 프로그램이 쓰고 있으면 그 프로그램을 끄거나 `Box.java`의 포트를 바꾼다.
- **MySQL이 뜨는 데 오래 걸린다** — 컨테이너를 새로 띄우면 초기화가 있어서 시간이 든다. `cacheLab`이 JDBC로 `SELECT 1`이 될 때까지 최대 3분 기다리고, 넘으면 `docker logs` 끝 30줄을 보여 주며 멈춘다.
- **outage가 중간에 멈춰 Redis가 꺼진 채 남았다** — `docker start cache-lab-redis`. 다음 실행의 `Box.up()`도 다시 켠다.
- **표 끝에 `← 부하기가 밀림, 이 실행은 버린다`** — 부하기가 제 시각에 못 보냈다. 다른 프로그램을 끄고 다시 돌린다.
- **outage 출력에 Lettuce 경고 · 스택이 섞인다** — 실험 앱은 `io.lettuce` 로그를 끈다. 그래도 보이면 Spring이 아닌 곳(Netty)에서 나온 것이다. 표 줄만 보면 된다.
- **첫 실행에 `Could not resolve …`** — 라이브러리를 아직 안 받았다. `--offline` 없이 한 번 돌린다.

## 13. 걸린 시간 · 정리

최종 실행의 시나리오별 시간(Gradle 시작 포함):

| 시나리오 | 시간   |
| -------- | ------ |
| hit      | 31초   |
| proxy    | 7초    |
| key      | 17초   |
| nulls    | 1.6분  |
| serial   | 1.4분  |
| evict    | 13.7분 |
| stampede | 4.9분  |
| policy   | 1.3분  |
| cost     | 20초   |
| outage   | 11.3분 |

모두 합쳐 약 35분.

컨테이너 지우기 — 다른 노트의 컨테이너는 건드리지 않는다.

```bash
docker rm -f cache-lab-redis cache-lab-mysql
```

MySQL 데이터는 tmpfs(메모리)라 컨테이너와 함께 사라진다. 볼륨은 만들지 않는다.

## 14. 검토 뒤 확인 실험

세 검토자의 지적 중 몇 분짜리 실험으로 가를 수 있는 것을 다시 돌렸다(2026-12-16 2시 8분 ~ 2시 15분, 하나씩 차례로). 검토 전체는 [review.md](review.md)에 있다.

### 14-1. 타임아웃만 줄인 조건의 성공 2%는 무엇인가 — 1초 · 150ms로

검토자 셈: ②에서 성공하는 것은 장애의 처음과 끝에 걸친 요청이라, 성공 수는 "타임아웃 × 초당 요청"에 비례한다. 타임아웃을 1초로 늘리면 약 5%가 나와야 한다. `SPRING_DATA_REDIS_TIMEOUT`이 실험 설정(기본 속성)을 덮는다.

```bash
env SPRING_DATA_REDIS_TIMEOUT=1s ./gradlew -q cacheLab \
  -Pscenario=outage -Pargs='--ca.only=2'
```

```text
PAUSE  ② 타임아웃 300ms   50회/초  성공 5%  p50 1,009ms  p99 1,114ms
```

라벨은 코드에 박혀 있어 "300ms"로 찍히지만 값은 1초로 돌았다(예외 `Command timed out after 1 second(s)`). 예상대로 5%다. 9-3절의 처음 설명("PAUSE를 보내는 동안의 요청")은 버렸다.

③의 "타임아웃 × 2"도 150ms로 확인했다.

```bash
env SPRING_DATA_REDIS_TIMEOUT=150ms ./gradlew -q cacheLab \
  -Pscenario=outage -Pargs='--ca.only=3'
```

```text
PAUSE  ③ 300ms + 오류는 로그만(폴백)  50회/초  성공 100%  p50 321ms
                                              p99 330ms
```

여기서도 라벨은 300ms지만 값은 150ms다. 2 × 150ms + 약 20ms다. 300ms일 때(618ms)와 같은 셈이다.

### 14-2. stop 기본값의 회복 15초는 다시 나오나

```bash
./gradlew -q cacheLab -Pscenario=outage -Pargs='--ca.only=6'
```

```text
stop  ① 기본  성공 100%  p50 24,222ms  p99 33,671ms  /ping p99 29,616ms
              동시 1692  회복 15초  DB 최대/초 1000
44~46초  p99 813ms  DB 조회 1000
46~48초  p99 5.63ms
```

처음 실행(p99 33,664ms · 회복 15초 · 동시 1693)과 거의 같다. 재연결은 이번에도 44 ~ 46초 창이었다. 지수 백오프 셈(끊긴 때 + 약 32.8초 ≈ 43초)과 맞는다.

### 14-3. 교체 정책 — 상한을 키 2만 개로

검토자 질문: `allkeys-lru`가 낮은 것과 LFU가 높은 것은 캐시가 작을 때만인가.

```bash
./gradlew -q cacheLab -Pscenario=policy -Pargs='--ca.fit=20000'
```

```text
maxmemory 21999KB (키 약 20000개 예상)
정책                         적중률  키 수   쫓겨남  SET 실패
noeviction (Redis 기본)       81.1%  19648        0    56,685
allkeys-lru                   80.4%  19625   58,539         0
allkeys-lfu                   82.9%  19625   51,192         0
volatile-lru, TTL 없는 키     81.0%  19648        0    56,763
volatile-lru, 모든 키 TTL 1시간 80.0%  18960   59,700         0
```

같은 크기의 시뮬레이션(시계 한 칸 5만 요청, 씨앗 3개).

```bash
./gradlew -q cacheLab -Pscenario=hit \
  -Pargs='--ca.s=1.0 --ca.sizes=20 --ca.tick=50000'
```

```text
크기  정적 상위 k   LRU   표본 LRU(5)  표본+1초 시계  FIFO
20%       86.7     81.2      80.9          80.5        78.0
```

Redis `allkeys-lru` 80.4%와 0.1%p 차이다. 5%일 때 실제로 들어간 키(약 4,900개)에 맞춘 크기도 다시 돌렸다.

```bash
./gradlew -q cacheLab -Pscenario=hit \
  -Pargs='--ca.s=1.0 --ca.sizes=4.7,4.9 --ca.tick=50000'
```

```text
크기  정적 상위 k   LRU   표본 LRU(5)  표본+1초 시계  FIFO
4.7%      74.7     65.9      65.5          62.7        62.0
4.9%      75.0     66.3      65.9          63.2        62.4
```

Redis `allkeys-lru`(62.7%)와 시계 5만 요청(4.9%에서 63.2%)의 차이는 0.5%p다. 10-2절의 "4%p 낮다"를 "3.6%p, 대부분 시계로 설명된다"로 고쳤다.

### 14-4. XFetch를 세 번 더

```bash
./gradlew -q cacheLab -Pscenario=stampede \
  -Pargs='--ca.part=defense --ca.only=xfetch'
```

```text
회  조회/만료     p50     p99    최대  옆 p99  옛 값  송신 지연 최대
1        3.8  0.53ms  8.43ms  216ms  4.31ms     0  30.1ms ← 버림
2        3.6  0.48ms  2.62ms  206ms  1.96ms     0  6.90ms
3        3.6  0.50ms  1.49ms  207ms  1.37ms     0  6.13ms
```

조회/만료와 최대는 다시 나왔다. p99는 1.07 ~ 2.62ms로 흔들린다. 8-4절에 적었다.
