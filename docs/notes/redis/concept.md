# Redis를 하나 더 알 때 — 한 스레드 · 큰 키 · 타임아웃 · 비동기 복제 · 장애 조치에서 잃는 쓰기

> **실무 노트** — 캐시로 쓰던 Redis가 **서비스 전체를 붙잡거나, 성공한 쓰기를 잃는 장면**을 잰다. 부모는 [캐시 노트](../cache/concept.md)다. 그 노트가 `@Cacheable` · `KEYS` · 큰 키 `DEL` · Redis 장애를 캐시 쪽에서 쟀고, 이 노트는 Redis 자체로 한 걸음 들어간다. 느린 명령을 어떻게 찾는지, Lettuce 커넥션 하나가 무엇을 같이 묶는지, 그리고 레플리카(마스터를 베끼는 Redis)가 있을 때 "OK를 받은 쓰기"가 어디까지 안전한지. 캐시 노트를 끝낸 뒤 본다.

Redis는 빠르다는데, 명령 하나 때문에 다른 서버의 요청까지 멈출 수 있을까?
`HGETALL` 한 번이 왜 장애 보고서에 나올까? 느린 명령은 어디서 찾나?
`spring.data.redis.timeout`을 안 적으면 몇 초를 기다릴까? 타임아웃 예외가 난 `SET`은 Redis에 들어갔을까?
마스터에 쓰고 레플리카에서 바로 읽으면 보일까?
`SET`이 OK를 돌려줬는데, 장애 조치(마스터가 죽어 레플리카가 마스터 자리를 넘겨받는 일) 뒤에 그 값이 없을 수 있을까? `WAIT`을 쓰면 막을 수 있을까?

모두 **"Redis는 명령을 한 줄로 하나씩 처리하고, 레플리카에는 나중에 보낸다"** 는 두 성질에서 나온다. 이 노트는 Docker로 Redis 넷(혼자 도는 것 하나, 마스터 하나, 레플리카 둘)을 띄워 일부러 붙잡고, 죽이고, 끊어 본다.

실무와의 거리: 2 · 3절의 "느린 명령 찾기"는 Redis 지연 알람을 받았을 때 바로 쓴다. 4절의 타임아웃과 커넥션 공유는 Spring Boot 기본값 그대로 쓰는 코드라면 이미 해당된다. 5 ~ 7절은 Redis에 캐시가 아닌 것(세션, 락, 재고, 중복 방지 키)을 넣을 때 "잃어도 되나"를 정하는 근거다.

절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/redis`](../../../src/redis/java/com/example/demo/notes/redis/README.md).

> **먼저 읽으면 좋은 것**
>
> - [캐시 노트 11절](../cache/concept.md#11-redis-명령의-값--redis는-빠르다의-범위) **(가장 중요)** — `KEYS` · `SCAN` · 큰 키 `DEL` · `UNLINK`를 옆 `PING`으로 잰 표. 2 · 3절은 그 표를 다시 재지 않고, 찾는 법과 앱 쪽에서 보이는 모습만 더한다
> - [캐시 노트 9절](../cache/concept.md#9-redis가-죽으면-서비스도-죽나) — Lettuce 기본 타임아웃 60초 때문에 Redis가 멈추면 서비스가 멈추던 장면. 4절이 그 타임아웃의 출처와 그 뒤를 본다
> - [복제 지연 노트 2-3절](../replication/concept.md#2-3-그래서-생기는-약속의-빈칸--read-your-writes) · [9절](../replication/concept.md#9-세미-동기-복제는-해결책인가) — MySQL 복제의 read-your-writes와 세미 동기. 5 · 7절이 Redis에서 같은 모양을 만난다
> - 용어가 막히면 [용어집](../basics/glossary.md)

환경: MacBook Pro 2018(Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15.8.3 · Redis 7.4.9(`redis:7-alpine`, `redis-server --version` 출력 `v=7.4.9 … malloc=jemalloc-5.3.0`) · OrbStack(맥에서 Docker를 돌리는 도구)의 컨테이너 · JDK 21(Corretto 21.0.10) · Spring Boot 3.5.15 · Spring Data Redis 3.5.12 · Lettuce 6.6.0. 영속화(RDB · AOF)는 껐다. 2026-12-26에 쟀다. 시나리오마다 **2번** 돌렸고, 두 번의 값이 다르면 범위로 적었다. **잴 때 같은 맥에서 다른 실험(MySQL · Kafka 컨테이너)이 돌고 있었다.** 맥 부하(1분 평균)가 5.5 ~ 15.9였고, 출력 첫 줄에 그 값을 남겼다. 그래서 "몇 ms"는 흔들린다. 이 노트가 기대는 것은 **크기 차이가 수십 배 나는 비교**와 **있다 · 없다로 갈리는 결과**다. "답 펼치기"의 출력은 runbook의 원본에서 줄여 옮겼다.

## 목차

1. [먼저 적어 보기](#1-먼저-적어-보기)
2. [명령은 한 번에 하나 — 느린 명령 찾기](#2-명령은-한-번에-하나--느린-명령-찾기)
3. [큰 키 — 재기 · 읽기 · 지우기](#3-큰-키--재기--읽기--지우기)
4. [앱 쪽 — 타임아웃과 커넥션 하나](#4-앱-쪽--타임아웃과-커넥션-하나)
5. [레플리카는 나중에 받는다](#5-레플리카는-나중에-받는다)
6. [장애 조치에서 사라지는 쓰기](#6-장애-조치에서-사라지는-쓰기)
7. [WAIT — 몇 대가 받았는지만 알려 준다](#7-wait--몇-대가-받았는지만-알려-준다)
8. [메모리가 차면](#8-메모리가-차면)
9. [운영에서 확인할 것](#9-운영에서-확인할-것)
10. [할 수 있다 · PR에서 물어볼 것](#10-할-수-있다--pr에서-물어볼-것)
11. [핵심 정리 · 지금은 건너뛰어도 되는 것](#11-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 먼저 적어 보기

읽기 전에 아래 질문에 답을 적는다. 단어 하나여도 된다. 답은 각 절의 결과에 있고, [11절](#11-핵심-정리--지금은-건너뛰어도-되는-것)에서 한 번에 맞춰 본다.

1. 키 50만 개인 Redis에 `KEYS *`를 보내는 동안, **다른 연결**이 1ms마다 보내는 `GET`은 최대 몇 ms를 기다릴까? `SCAN`으로 바꾸면? (2절)
2. 필드 100만 개 해시를 `DEL`하면 몇 ms가 걸릴까? 원소 100만 개 **리스트**는? (3절)
3. `spring.data.redis.timeout`을 적지 않은 Spring Boot 앱에서 Redis 명령은 몇 초까지 기다릴까? 타임아웃 예외가 난 `SET`의 값은 Redis에 있을까? (4절)
4. 마스터에 `SET`하고 OK를 받자마자 레플리카에서 `GET`하면, 1,000번 중 몇 번 옛 값을 읽을까? (5절)
5. 마스터가 OK를 돌려준 쓰기가, 레플리카를 승격한 뒤 사라지는 일이 있을까? 있다면 어떤 조건에서? (6절)
6. `WAIT 1 1000`이 0을 돌려주면 그 쓰기는 마스터에서 되돌려질까? (7절)

---

## 2. 명령은 한 번에 하나 — 느린 명령 찾기

Redis는 명령을 실행하는 스레드가 하나다(메모리 해제처럼 뒤에서 돕는 스레드는 따로 있다). 명령 하나가 300ms 걸리면 그동안 들어온 **모든 연결의** 명령이 줄을 선다. 다른 서버, 다른 API, 다른 서비스의 요청도 마찬가지다.

캐시 노트 11절이 이것을 옆 연결의 `PING`으로 쟀다. 키 100만 개의 `KEYS`에서 옆 `PING`이 367ms를 기다렸고, `SCAN`은 2.81ms였다. 이 절은 같은 현상을 **앱이 보는 지연**과 **Redis가 남기는 기록**으로 다시 본다.

실험은 키 50만 개(`DEBUG POPULATE 500000`, 시험용 키를 한 번에 채우는 명령)를 넣는다. 한 연결로 일을 시키고, 다른 연결로는 1ms마다 `GET`을 보낸다. 앞 `GET`이 늦어져도 다음 `GET`을 미루지 않고(열린 루프), 지연은 "보냈어야 할 시각"부터 잰다([지연 측정 노트](../latency/concept.md#5-조정된-누락--측정기가-서버를-봐주면)의 방법).

> **예측.** 일하는 동안 보낸 옆 `GET`의 **최대** 지연을 적는다. `KEYS *` · `DEBUG SLEEP 0.3`(Redis를 0.3초 재우는 시험용 명령) · `SCAN … COUNT 1000`을 끝까지. 셋 중 가장 오래 걸리는 것은 무엇이고, 옆을 가장 오래 붙잡는 것은 무엇일까?

```bash
./gradlew -q redisLab -Pscenario=slow
```

<details>
<summary>답 펼치기</summary>

```text
                         걸린 시간       옆 GET     p50        max
아무것도 안 함 (1초)     1007.26ms   1,008개    0.79ms     2.46ms
KEYS *                    854.14ms     854개    1.77ms   235.54ms
DEBUG SLEEP 0.3           302.33ms     302개  151.00ms   301.60ms
SCAN COUNT 1000 끝까지    866.08ms     866개    0.90ms    39.97ms
   SCAN 500번 호출 · 키 500,001개 · 한 번의 최대 40.38ms
```

(1번째 출력. 2번째는 `KEYS` max 230.55ms, `SCAN` max 31.40ms였다.)

- **`KEYS`가 옆을 230 ~ 236ms 붙잡았다.** 걸린 시간(854 ~ 953ms)은 그보다 훨씬 길다. Redis가 키를 다 찾는 데 230ms쯤 쓰고, 나머지는 키 50만 개를 보내고 받는 시간이다. 옆 `GET`의 p50이 1 ~ 2ms인 것도 그래서다. 대부분의 `GET`은 전송 시간 동안 보냈다.
- **`SCAN`은 `KEYS`와 비슷하게(또는 더) 오래 걸리지만 옆을 붙잡는 시간은 31 ~ 40ms였다.** 500번에 나눠 묻기 때문이다. 이 값은 캐시 노트(2.81ms)보다 크다. 이번 측정 때 맥이 바빴다(부하 5.5). 한 번의 호출이 40ms까지 늘어났다.
- **`DEBUG SLEEP 0.3`은 옆 `GET`의 절반이 150ms 넘게 기다렸다.** Redis가 아무 일도 받지 않는 0.3초 동안 보낸 `GET`이 모두 남은 시간만큼 기다린다. 그래서 p50이 멈춘 시간의 절반이다.

</details>

### 2-1. 어디서 찾나 — `SLOWLOG`와 `LATENCY`

앱의 지연 그래프만 보면 "Redis가 느리다"까지만 안다. **어떤 명령이** 느렸는지는 Redis가 기록한다.

- **`SLOWLOG`**: 실행에 `slowlog-log-slower-than`(기본 10,000µs = 10ms)보다 오래 걸린 명령을 최근 `slowlog-max-len`(기본 128)개 남긴다. 시간은 **Redis 안에서 실행한 시간**만이다. 응답을 보내는 시간, 줄 서서 기다린 시간은 들어가지 않는다.
- **`LATENCY`**: 지연 모니터. `latency-monitor-threshold`가 기본 0(꺼짐)이다. 켜면 그보다 긴 사건을 종류별로 기록한다.

> **예측.** 같은 실험 뒤 `SLOWLOG GET`에 몇 개가 남았을까? `SCAN` 500번은 남을까? 기록된 `KEYS`의 시간은 854ms일까?

```bash
docker exec redis-lab-solo redis-cli SLOWLOG GET 3
docker exec redis-lab-solo redis-cli LATENCY LATEST
```

<details>
<summary>답 펼치기</summary>

```text
## (3) redis-cli SLOWLOG GET 3
1) 1) (integer) 541
   2) (integer) 1798270608
   3) (integer) 300295
   4) 1) "DEBUG"
      2) "SLEEP"
      3) "0.3"
   5) "192.168.215.1:48962"
   6) ""
2) 1) (integer) 540
   2) (integer) 1798270607
   3) (integer) 231771
   4) 1) "KEYS"
      2) "*"
   …
## (4) redis-cli SLOWLOG LEN
(integer) 2
## (5) redis-cli LATENCY LATEST
1) 1) "command"
   2) (integer) 1798270608
   3) (integer) 300
   4) (integer) 300
```

항목 하나는 번호 · 시각(유닉스 초) · **걸린 µs** · 명령과 인자 · 클라이언트 주소 · 이름이다.

- `KEYS *`는 **231,771µs = 232ms**로 남았다. 앱이 잰 854ms가 아니다. 옆 `GET`의 최대(236ms)와 맞는다. 옆을 붙잡는 시간은 `SLOWLOG`의 숫자 쪽이다.
- 1번째에는 둘(`DEBUG SLEEP` · `KEYS`)만 남았다. 2번째에는 `SCAN 0 COUNT 1000` 하나가 16,871µs로 더 남았다(셋). 바쁜 맥에서 한 번이 10ms를 넘은 것이다. 나머지 499번은 남지 않았다.
- 번호가 540번대다. `SLOWLOG RESET`은 목록을 비우지만 번호는 이어 간다.
- `LATENCY LATEST`는 사건 종류(`command` = 명령 실행)마다 마지막과 최대만 남긴다. 두 번 모두 최대 300ms였다. 어느 명령인지는 알려 주지 않는다. 그건 `SLOWLOG`가 한다.
- 클라이언트 주소가 `192.168.215.1`(Docker의 게이트웨이)이다. 실제 운영에서는 이 칸이 어느 서버가 보낸 명령인지 알려 준다. `CLIENT SETNAME`으로 이름을 붙여 두면 6번 칸에 나온다.

</details>

**읽을 것.** Redis 지연 알람을 받으면 `SLOWLOG GET 10`을 먼저 본다. 128개만 남으므로 늦게 보면 지워진다. 관리형 Redis(예: ElastiCache)는 콘솔에 같은 목록이 있다(문서, 재지 않음). 운영에서 `KEYS`를 쓰는 코드 · 스크립트는 `SCAN`으로 바꾼다. `@CacheEvict(allEntries = true)`도 기본 설정에서는 안에서 `KEYS`를 쓴다([캐시 노트 11절](../cache/concept.md#11-redis-명령의-값--redis는-빠르다의-범위)).

> **해 볼 것.** `-Pargs='--redis.keys=1000000'`으로 키를 두 배로 늘려 돌리기 전에 `SLOWLOG`의 `KEYS` 시간을 적는다. 두 배가 될까?

---

## 3. 큰 키 — 재기 · 읽기 · 지우기

**큰 키**는 값 하나가 큰 키다. 원소가 수백만 개인 해시 · 리스트 · 셋, 수 MB짜리 문자열. 2절의 한 스레드 성질 때문에, 그 키를 통째로 다루는 명령 하나가 2절의 `KEYS`처럼 옆을 붙잡는다.

실험은 작은 키 1만 개 옆에 해시 `big:hash`(필드 100만 개, 필드 · 값 모두 9바이트)와 리스트 `big:list`(원소 100만 개)를 만든다.

### 3-1. 크기 재기

큰 키는 찾는 것부터 일이다. 도구가 둘 있다.

- **`redis-cli --bigkeys`**: `SCAN`으로 키를 돌며 종류별로 원소가 가장 많은 키를 알려 준다.
- **`MEMORY USAGE 키`**: 그 키가 차지하는 바이트. 기본은 원소 5개를 표본으로 보고 어림한다(`SAMPLES 5`). `SAMPLES 0`이면 전부 센다.

```text
MEMORY USAGE big:hash 기본(SAMPLES 5)    64,388,720 B   2.58ms · SAMPLES 0    64,388,720 B  314.82ms
MEMORY USAGE big:list 기본(SAMPLES 5)    11,080,368 B   1.06ms · SAMPLES 0    11,080,368 B    0.90ms
MEMORY USAGE small:1  기본(SAMPLES 5)            72 B   0.80ms · SAMPLES 0            72 B    0.98ms
-------- summary -------
Sampled 10003 keys in the keyspace!
Biggest   list found "big:list" has 1000000 items
Biggest   hash found "big:hash" has 1000000 fields
…
```

같은 100만 개인데 해시는 64MB, 리스트는 11MB다. 담는 방식(인코딩)이 다르다. 같은 키를 따로 만들어 `OBJECT ENCODING`으로 물으니 해시는 `hashtable`, 리스트는 `quicklist`였다(runbook 단서). 해시는 필드가 `hash-max-listpack-entries`(이 Redis에서 512)를 넘으면 필드마다 항목을 따로 할당한다. 리스트는 원소 수백 개를 작은 덩어리(listpack) 하나에 묶는다. `DEBUG OBJECT big:list`로 보니 덩어리가 1,346개(`ql_nodes`)였다.

**함정: `MEMORY USAGE … SAMPLES 0`도 큰 명령이다.** 해시에서 315 · 415ms가 걸렸다. 그동안 Redis는 다른 일을 못 한다. 크기를 재려다 장애를 낼 수 있다. 운영에서는 기본(표본)을 쓴다. 이 실험은 필드 크기가 모두 같아서 표본 값이 정확히 맞았다. 크기가 들쭉날쭉한 실제 데이터에서는 어림이 빗나갈 수 있다(재지 않음).

### 3-2. 통째로 읽기와 지우기

> **예측.** 옆 연결이 1ms마다 `GET`을 보내는 동안 아래를 한다. 옆 `GET`의 최대 지연이 100ms를 넘는 것에 표시한다.
> `HGETALL big:hash` · `HSCAN … COUNT 1000` 끝까지 · `DEL big:hash` · `UNLINK big:hash` · `DEL big:list`

```bash
./gradlew -q redisLab -Pscenario=bigkey
```

<details>
<summary>답 펼치기</summary>

```text
## (3) 통째로 읽기 — 옆 연결은 1ms마다 GET
   필드 1,000,000개 · 응답 30,019,974 바이트 · 받는 쪽 2585ms
HGETALL big:hash         걸린   2604.67ms · 옆 GET 2,604개  p50    39.20ms  max  1076.72ms
HSCAN COUNT 1000 끝까지  걸린   2586.67ms · 옆 GET 2,587개  p50     1.19ms  max    35.00ms
## (4) 지우기
DEL big:hash             걸린   1233.71ms · 옆 GET 1,234개  p50   615.49ms  max  1231.53ms
UNLINK big:hash          걸린     28.80ms · 옆 GET    29개  p50     1.83ms  max    13.68ms
DEL(lazyfree) big:hash   걸린      3.83ms · 옆 GET     4개  p50     0.73ms  max     2.32ms
DEL big:list             걸린      3.18ms · 옆 GET     3개  p50     1.69ms  max     2.69ms
UNLINK big:list          걸린      4.06ms · 옆 GET     4개  p50     0.61ms  max     0.90ms
## (5) SLOWLOG — Redis 안에서 걸린 시간
   1,067,567 µs  HGETALL big:hash
   1,227,328 µs  DEL big:hash
      11,758 µs  UNLINK big:hash
```

(1번째 출력. 2번째는 `HGETALL` 옆 max 1,114.61ms, `DEL big:hash` 353.95ms(`SLOWLOG` 353,250µs), `UNLINK big:hash` 2.31ms, `DEL big:list` 3.46ms, `HSCAN` 옆 max 443.59ms였다. 2번째는 맥 부하가 9.7로 더 바빴다.)

- **`HGETALL` 한 번이 Redis를 1.07초 세웠다.** 응답이 30MB다. Redis가 응답을 만드는 1초 남짓 동안 옆 `GET`이 모두 기다렸다(max 1,077 · 1,115ms). 앱 쪽은 30MB를 받아 맵으로 만드느라 2.6 · 5.6초가 걸렸다.
- **`HSCAN`은 같은 양을 1,000번에 나눠 읽는다.** 옆 max가 35ms였다. 2번째의 444ms는 `SLOWLOG`를 보면 `HSCAN` 한 번이 95ms까지 걸린 바쁜 순간이 있었다. 그래도 `HGETALL`의 1초보다는 짧다.
- **해시 100만 개 `DEL`은 0.35 ~ 1.23초 걸렸다. 리스트 100만 개 `DEL`은 3 ~ 4ms였다.** 원소 수가 같아도 지우는 비용은 메모리 조각 수에 비례한다. 해시는 100만 개 넘는 조각을, 리스트는 덩어리 1,346개를 풀면 된다(3-1절의 인코딩). 시간이 조각 수에 비례한다는 것은 **추론**이다(조각 수를 바꿔 가며 재지는 않았다). "원소가 많다 = 지우기 느리다"가 아니다. 크기를 잴 때 `MEMORY USAGE`가 해시 64MB · 리스트 11MB로 갈린 것과 같은 이유다.
- **`UNLINK`는 키만 떼어 내고 메모리 해제를 뒤 스레드(lazyfree, 게으른 해제)에 넘긴다.** 12 ~ 29ms였다(`SLOWLOG` 11.8ms가 한 번 남았다).
- **`lazyfree-lazy-user-del yes`이면 `DEL`도 `UNLINK`처럼 동작한다.** 1.5 ~ 3.8ms였다. 기본은 `no`다(실측 `CONFIG GET`). 코드의 `DEL`을 모두 바꾸기 어려울 때 설정 한 줄로 바꾸는 길이다.

</details>

**큰 키는 지우기 전에 만들지 않는 것이 먼저다.** 한 사용자의 모든 것을 해시 하나에 넣거나, 끝없이 `RPUSH`만 하는 키는 언젠가 큰 키가 된다. 키를 쪼개거나(`user:{id}:…`), 리스트를 `LTRIM`으로 자르거나, TTL을 둔다. 읽을 때는 `HGETALL` 대신 필요한 필드만(`HMGET`) 읽거나 `HSCAN`으로 나눈다.

> **해 볼 것.** `-Pargs='--redis.fields=200000'`으로 필드를 5분의 1로 줄여 돌리기 전에 `DEL big:hash`의 `SLOWLOG` 시간을 적는다. 5분의 1이 될까?

---

## 4. 앱 쪽 — 타임아웃과 커넥션 하나

[캐시 노트 9절](../cache/concept.md#9-redis가-죽으면-서비스도-죽나)에서 Redis가 20초 멈추자 상관없는 `/ping`까지 15.8초를 기다렸다. 원인은 Lettuce의 기본 명령 타임아웃 60초였다. 그 60초가 어디서 오는지, 타임아웃을 짧게 하면 무엇이 남는지 본다.

**Lettuce**는 Spring Boot가 기본으로 쓰는 Redis 클라이언트다. Spring Data Redis의 `LettuceConnectionFactory`는 기본으로 **커넥션 하나를 앱 전체가 함께 쓴다**(`shareNativeConnection = true`). 명령을 보내고 답을 기다리지 않은 채 다음 명령을 같은 TCP 연결에 이어 보낸다. 답은 보낸 순서대로 돌아온다.

실험은 웹 서버 없는 작은 Spring Boot 앱이 자동 설정으로 만든 `StringRedisTemplate`을 쓴다.

> **예측.**
> (1) `spring.data.redis.timeout`을 적지 않으면 명령 타임아웃은? `RedisProperties.getTimeout()`은 무엇을 돌려줄까?
> (2) `timeout=500ms`로 두고 Redis가 2초 멈춘 동안 `GET`하면 어떤 예외가 날까? 이름을 적는다.
> (3) 같은 장면에서 `SET k new`가 타임아웃 예외로 끝났다. Redis가 깨어난 뒤 `GET k`는 `old`일까 `new`일까?

```bash
./gradlew -q redisLab -Pscenario=timeout
```

<details>
<summary>답 펼치기</summary>

```text
## (1) spring.data.redis.timeout 을 안 적었을 때
RedisProperties.getTimeout()           = null
LettuceClientConfiguration 명령 타임아웃 = PT1M
LettuceConnectionFactory 커넥션 공유     = true
## (2) timeout=500ms · 다른 연결이 DEBUG SLEEP 2 를 보낸 직후 GET k
509ms 뒤 예외
  org.springframework.dao.QueryTimeoutException: Redis command timed out
    io.lettuce.core.RedisCommandTimeoutException: Command timed out after 500 millisecond(s)
## (3) 같은 장면에서 SET k new — 예외가 난 쓰기는 들어갔나
SET: 517ms 뒤 QueryTimeoutException
Redis 가 깨어난 뒤 GET k = new
```

(2번째는 530ms · 527ms 뒤 같은 예외, 같은 `new`였다.)

- **기본값은 Boot가 아니라 Lettuce에서 온다.** Boot의 `RedisProperties.timeout`은 기본값이 없다(`null`, 설정 메타데이터에도 `defaultValue`가 없다). Boot는 값이 있을 때만 `commandTimeout`을 넣는다(`LettuceConnectionConfiguration.applyProperties`, 소스 155 ~ 157행). 넣지 않으면 Spring Data Redis의 `LettuceClientConfiguration`이 Lettuce의 `RedisURI.DEFAULT_TIMEOUT`(60초)을 쓴다(소스 186행). 그래서 `PT1M`이다.
- **예외는 Spring의 `QueryTimeoutException`이고, 원인으로 Lettuce의 `RedisCommandTimeoutException`이 붙는다.** `LettuceExceptionConverter`가 바꾼다(소스 67 ~ 68행). 로그에서 찾을 이름은 둘이다.
- **타임아웃 예외가 난 `SET`도 Redis에는 들어갔다.** 타임아웃은 앱이 **기다리기를 그만둔 것**이지 명령을 취소한 것이 아니다. 명령은 이미 Redis로 갔고, Redis는 깨어나서 실행했다. 그러니 "타임아웃 나면 재시도"는 같은 쓰기를 두 번 하는 일이 될 수 있다. `INCR` · `LPUSH` 같은 명령이면 두 번 더해진다(**추론**, 재시도는 재지 않았다).

</details>

### 4-1. 커넥션 하나를 같이 쓰면

> **예측.** 한 스레드가 `HGETALL big:hash`(필드 100만 개, 3절)를 하는 동안, 다른 스레드가 작은 `GET`을 계속한다. 작은 `GET`이 (a) **같은 커넥션**(같은 앱의 템플릿)을 쓸 때와 (b) **다른 커넥션**(다른 앱 컨텍스트)을 쓸 때, 최대 지연은 어느 쪽이 길까? 큰 명령 대신 Redis가 0.3초 멈추면(`DEBUG SLEEP 0.3`, 또 다른 연결에서) 차이가 있을까?

<details>
<summary>답 펼치기</summary>

```text
## (4) timeout=10s · 작은 GET 은 하나씩(앞 GET 이 끝나고 2ms 쉰 뒤 다음)
같은 커넥션: 큰 쪽 3099ms (필드 1,000,000개) · 작은 GET 273번 max 1648ms · 실패 0
다른 커넥션: 큰 쪽 2214ms (필드 1,000,000개) · 작은 GET 402번 max 706ms · 실패 0
   (비교: DEBUG SLEEP 0.3)
같은 커넥션: 큰 쪽 347ms (끝) · 작은 GET 93번 max 301ms · 실패 0
다른 커넥션: 큰 쪽 303ms (끝) · 작은 GET 86번 max 303ms · 실패 0
## (5) timeout=500ms 에서 같은 HGETALL — 같은 커넥션
같은 커넥션: 큰 쪽 510ms (QueryTimeoutException) · 작은 GET 2091번 max 508ms · 실패 2 QueryTimeoutException
   실패는 +510ms ~ +1020ms 에 끝났다 (큰 쪽을 보낸 때부터)
```

(2번째: 같은 커넥션 max 1,485ms, 다른 커넥션 max 608ms. (5)는 작은 `GET` 실패 6번, +514ms ~ +3,309ms.)

- **큰 응답에서는 같은 커넥션이 2 ~ 2.5배 더 오래 붙잡혔다**(1,485 · 1,648ms 대 608 · 706ms). 다른 커넥션의 작은 `GET`은 Redis가 응답을 만드는 동안만 기다리면 된다. 같은 커넥션의 작은 `GET`은 **30MB 응답이 그 연결로 다 넘어온 뒤에야** 자기 답을 받는다. 답이 보낸 순서대로 오기 때문이다.
- **Redis가 멈춘 것이라면 둘 다 같다**(약 300ms). 서버의 한 스레드가 멈추면 커넥션을 몇 개 쓰든 소용없다.
- **타임아웃이 난 큰 명령은 그 뒤에도 같은 커넥션을 막는다.** (5)에서 `HGETALL`은 510ms에 예외로 끝났다. 그런데 30MB 응답은 여전히 그 연결로 오고 있었다. 그 뒤에 선 작은 `GET`이 차례로 타임아웃이 나서, 실패가 1 ~ 3.3초까지 이어졌다. 앱은 큰 명령을 포기했지만 연결은 포기하지 않는다.

</details>

**읽을 것.** 기본 공유 커넥션에서는 **한 API의 큰 명령이 같은 앱의 모든 Redis 호출을 늦춘다.** 짧은 타임아웃은 Redis가 멈출 때 서비스를 지키지만([캐시 노트 9절](../cache/concept.md#9-redis가-죽으면-서비스도-죽나)), 큰 응답 뒤의 작은 명령까지 실패로 만든다. 순서는 이렇다. 큰 응답을 만드는 명령을 없앤다(3절) → 타임아웃을 정한다 → 그래도 큰 명령이 필요하면 그 명령만 다른 커넥션(풀)으로 보낸다(커넥션 풀 설정은 재지 않았다, 건너뛰어도 되는 것).

---

## 5. 레플리카는 나중에 받는다

**레플리카(replica)**는 마스터(쓰기를 받는 Redis)의 쓰기를 받아 똑같이 따라 하는 Redis다. 읽기를 나누거나, 마스터가 죽었을 때 대신 서려고 둔다. Redis의 복제는 기본이 **비동기**다. 마스터는 쓰기를 실행하고 클라이언트에 OK를 돌려준 뒤, 그 명령을 레플리카에게 흘려보낸다. OK는 레플리카를 기다리지 않는다(문서: Redis 문서 Replication).

마스터와 레플리카가 얼마나 맞춰졌는지는 **복제 오프셋(offset)**으로 본다. 마스터가 레플리카에게 보낸 복제 스트림의 바이트 수다. 레플리카는 자기가 받은 위치를 1초마다 마스터에 알린다(`REPLCONF ACK`, 문서).

```text
master    role:master
          connected_slaves:2
          slave0:ip=192.168.158.3,port=6379,state=online,offset=796,lag=1
          slave1:ip=192.168.158.2,port=6379,state=online,offset=796,lag=0
          master_repl_offset:796
replica1  role:slave
          master_link_status:up
          slave_repl_offset:796
          slave_read_only:1
```

- 마스터의 `slaveN` 줄: 레플리카 주소, `offset`(그 레플리카가 마지막으로 알린 받은 위치), `lag`(마지막 알림 뒤 지난 **초**)
- `master_repl_offset`: 마스터가 지금까지 보낸 위치. 레플리카 `offset`과의 차이가 "아직 못 받은 바이트"다
- 레플리카의 `master_link_status:up`: 마스터와 연결돼 있다고 **레플리카가 믿는다**. 6절에서 이 말을 다시 본다
- `slave_read_only:1`: 레플리카에는 쓸 수 없다(기본)

> **예측.** (a) 마스터에 `SET`하고 **OK를 받은 뒤** 바로 replica1에서 `GET`한다. 1,000번 중 몇 번 옛 값(없음)일까? (b) OK를 기다리지 않고 바로 `GET`하면(다른 서버가 거의 같은 순간에 읽는 셈)? (c) replica1을 3초 멈춘(`DEBUG SLEEP 3`) 동안 마스터에 100번 쓰고, 멈춘 replica1에 `GET`을 보내 둔다. replica1이 깨어나서 돌려주는 값은 새 값일까?

```bash
./gradlew -q redisLab -Pscenario=lag
```

<details>
<summary>답 펼치기</summary>

```text
## (2) 마스터에 SET → OK 를 받자마자 replica1 에서 GET (1,000번)
옛 값(없음)을 읽은 횟수 0 / 1000
OK 를 기다리지 않고 바로 replica1 에서 GET: 옛 값 911 / 1000
## (3) replica1 을 3초 멈추고(DEBUG SLEEP 3) 그동안 마스터에 SET 100번
+0.16s 마스터 SET 100번 — 모두 OK
+1.67s master  slave0:ip=192.168.158.3,port=6379,state=online,offset=76836,lag=0
               slave1:ip=192.168.158.2,port=6379,state=online,offset=41314,lag=2
               master_repl_offset:76836
+1.67s replica2> GET slow:99 → v99
+1.68s replica1> GET slow:99 를 보냄
+3.01s replica1 의 답 → null
+3.12s master  slave0: … offset=76836,lag=0
               slave1: … offset=41314,lag=3
```

(2번째: (a) 0 / 1000, (b) 932 / 1000, (c) 같은 모양으로 replica1의 답 `null`.)

- **(a) OK를 받은 뒤 읽으면 1,000번 모두 보였다.** 같은 맥의 VM 안이라 복제가 앱의 왕복보다 빨랐다. 실제 서버 사이에서는 왕복이 길어져 결과가 다를 수 있다(재지 않음).
- **(b) OK를 기다리지 않으면 911 · 932번이 옛 값이었다.** 이 숫자에는 `SET`이 아직 마스터에 닿지도 않은 경우가 섞여 있다. 그래도 "다른 서버가 방금 쓴 값을 레플리카에서 읽는" 모양은 이쪽이다.
- **(c) 멈춘 레플리카는 깨어나서도 옛 값을 돌려줬다.** replica1(이 회차에서는 `slave1`, 주소로 가린다)의 `offset`이 41,314에 멈춰 있고 `lag`가 2 → 3으로 늘었다. 그동안 replica2는 새 값을 줬다. replica1은 깨어난 뒤 쌓여 있던 `GET`을 먼저 처리하고 복제 스트림을 나중에 적용했다(**추론** — 순서는 출력으로만 봤다). 깨어난 직후(+3.12s)에도 마스터의 기록은 41,314 그대로다. 1초마다 알리므로, 마스터의 `offset`은 레플리카의 실제 위치보다 최대 1초쯤 늦다.

</details>

**MySQL 복제와 같은 빈칸이다.** "방금 쓴 것을 레플리카에서 읽으면 보인다"(read-your-writes)는 약속이 없다([복제 지연 노트 2-3절](../replication/concept.md#2-3-그래서-생기는-약속의-빈칸--read-your-writes)). Redis는 MySQL보다 대개 빨리 따라오지만, 레플리카가 큰 명령(3절)이나 메모리 부족으로 멈추면 그만큼 늦는다. 쓰고 바로 읽어야 하는 값(세션, 락, 방금 바꾼 설정)은 마스터에서 읽는다. Lettuce에서 레플리카 읽기는 `ReadFrom` 설정으로 켠다(재지 않음, 건너뛰어도 되는 것).

---

## 6. 장애 조치에서 사라지는 쓰기

**장애 조치(failover)**: 마스터가 죽었을 때 레플리카 하나를 새 마스터로 올리고(승격), 나머지를 그쪽에 붙이고, 앱이 새 마스터로 가게 하는 일이다. 승격 명령은 `REPLICAOF NO ONE`이다. 운영에서는 보통 **Sentinel**(Redis를 지켜보다 이 일을 자동으로 하는 프로세스)이나 관리형 서비스가 한다. 이 절은 Sentinel 없이 손으로 승격해서, 승격이 **무엇을 잃을 수 있는지**만 본다.

5절에서 OK는 레플리카를 기다리지 않는다고 했다. 그러면 마스터가 OK를 돌려주고 레플리카에 보내기 전에 죽으면, 그 쓰기는 어디에도 없다.

> **예측.** 셋 중 승격한 replica1에 쓰기가 **남아 있는** 것을 고른다.
> (1) 마스터에 `SET` 10,000번(OK를 다 받음) → 곧바로 `docker kill` → replica1 승격. 1b는 같은 연결로 `DEBUG SEGFAULT`(마스터가 스스로 죽는 명령)를 이어 보냈다.
> (2) 레플리카 둘의 **네트워크를 뗀 뒤**(`docker network disconnect`) `SET order:1 paid` → OK → 마스터를 죽이고 네트워크를 다시 붙여 replica1 승격
> (3) 레플리카 둘을 **3초 멈춘 동안**(`DEBUG SLEEP 3`) `SET order:2 paid` → OK → 마스터를 죽이고, 깨어난 replica1 승격

```bash
./gradlew -q redisLab -Pscenario=failover
```

<details>
<summary>답 펼치기</summary>

```text
## (1) 쓰기 10,000번(OK 를 다 받음) 직후 마스터를 죽이고(docker kill) replica1 을 승격
OK 10,000개 받음 → docker kill (248ms)
replica1> DBSIZE → (integer) 10000
replica2> DBSIZE → (integer) 10000
## (1b) 쓰기 10,000번을 보내고 같은 연결로 곧바로 DEBUG SEGFAULT
OK 를 받은 쓰기 10,000개 (마지막 OK: fo:9999)
OK 를 받았는데 replica1 에 없는 쓰기 0개
## (2) 레플리카 둘의 네트워크를 뗀 뒤 쓰기 → 마스터를 죽이고 replica1 을 승격
master> SET order:1 paid → OK
master> GET order:1 → paid
master    connected_slaves:2
          master_repl_offset:59
replica1  master_link_status:up
          slave_repl_offset:0
replica1> REPLICAOF NO ONE → OK
replica1> GET order:1 → (nil)
## (3) 레플리카 둘을 멈춘(DEBUG SLEEP 3) 동안 쓰기 → 마스터를 죽이고, 깨어난 replica1 을 승격
master> SET order:2 paid → OK
replica1> REPLICAOF NO ONE → OK
replica1> GET order:2 → "paid"
```

(2번째도 같았다. `docker kill`에 318ms가 걸린 것만 달랐다.)

- **(1) 그냥 죽여서는 잃지 않았다.** 10,000개 모두 두 레플리카에 있었다. `DEBUG SEGFAULT`로 마지막 쓰기 바로 뒤에 죽여도 0개였다. 같은 VM 안에서는 복제가 OK보다 먼저 또는 거의 같이 갔다. "비동기라서 잃는다"는 말은 맞지만, 잃으려면 **레플리카가 받지 못하는 시간**이 있어야 한다.
- **(2) 네트워크가 끊긴 동안의 쓰기는 사라졌다.** 마스터는 OK를 주고 자기에게는 `paid`가 있었다. `connected_slaves:2` — 마스터는 레플리카가 떨어진 줄 몰랐다(연결이 끊긴 것을 알아채는 기준인 `repl-timeout`이 60초다, 실측 `CONFIG GET`). replica1도 `master_link_status:up`이라고 믿고 있었다. 그런데 `slave_repl_offset:0`, 마스터는 59다. 승격한 replica1에는 `order:1`이 없었다. **클라이언트는 성공을 받았는데 값이 사라졌다.**
- **(3) 멈춘 레플리카는 쓰기를 살렸다.** 마스터가 보낸 바이트는 replica1이 멈춘 동안에도 운영체제의 수신 버퍼에 쌓였고, 깨어나서 적용했다(**추론** — 버퍼는 직접 보지 않았다). 레플리카가 느린 것과 레플리카에 닿지 못하는 것은 다르다.

</details>

### 6-1. 옛 마스터가 다시 뜨면 — 레플리카까지 지워진다

(1)에서 replica1을 승격한 뒤, replica2는 그대로 옛 마스터를 따르게 두었다. 그리고 옛 마스터를 다시 띄웠다. 영속화를 껐으니 옛 마스터는 빈 채로 뜬다.

```text
master  > DBSIZE → (integer) 0
   + 0.2s replica2> DBSIZE → 10000
   + 5.5s replica2> DBSIZE → 0
replica2  master_host:redis-lab-master
          master_link_status:up
```

(2번째는 +6.5s에 0이 됐다.)

**replica2가 빈 마스터를 따라 5 ~ 7초 만에 10,000개를 모두 지웠다.** 레플리카는 마스터와 똑같아지는 것이 일이다. 마스터가 비어 있으면 비어 있는 것을 베낀다. Redis 문서(Replication의 "Safety of replication when master has persistence turned off")가 바로 이 장면을 경고한다. 영속화를 끈 마스터를 자동 재시작하게 두면 레플리카의 데이터까지 지운다. 장애 조치는 **나머지 레플리카를 새 마스터에 붙이는 것까지**가 한 일이다. Sentinel이 하는 일이 그것이다.

### 6-2. Sentinel이 하는 일 (문서)

재지 않았다. Redis 문서 [High availability with Redis Sentinel](https://redis.io/docs/latest/operate/oss_and_stack/management/sentinel/)의 내용이다.

| 일 | 내용 |
| --- | --- |
| 지켜보기 | 마스터 · 레플리카가 답하는지 계속 본다 |
| 알리기 | 문제가 생기면 관리자나 다른 프로그램에 알린다 |
| 자동 장애 조치 | 마스터가 죽었다고 Sentinel 과반이 동의하면 레플리카 하나를 승격하고, 나머지 레플리카를 새 마스터에 붙이고, 옛 마스터가 돌아오면 레플리카로 만든다 |
| 주소 알려 주기 | 클라이언트는 Sentinel에게 "지금 마스터가 어디냐"를 묻는다. Lettuce · Spring Boot는 `spring.data.redis.sentinel.*`로 이 방식을 쓴다 |

승격할 레플리카는 마스터와 너무 오래 끊긴 것을 빼고, `replica-priority`가 낮은 것 → **복제 오프셋이 큰 것(가장 많이 받은 것)** → run ID 순으로 고른다. 그래도 **비동기 복제와 Sentinel은 OK를 받은 쓰기가 살아남는다고 보장하지 않는다**고 문서가 적는다. 6절 (2)가 그 경우다. 끊긴 쪽에 남은 옛 마스터가 받은 쓰기는, 네트워크가 돌아와 레플리카로 내려갈 때 버려진다(문서 "last failover wins").

---

## 7. WAIT — 몇 대가 받았는지만 알려 준다

`WAIT numreplicas timeout`은 **이 연결이 앞서 한 쓰기를** 레플리카 몇 대가 받았다고 알릴 때까지 기다린다. `numreplicas`대가 알리거나 `timeout`(ms)이 지나면, 그때까지 알린 **수**를 돌려준다. MySQL의 세미 동기 복제([복제 지연 노트 9절](../replication/concept.md#9-세미-동기-복제는-해결책인가))와 닮았다. 다른 점은, 세미 동기는 커밋 응답 자체를 늦추고 WAIT는 쓰기의 OK가 이미 나간 뒤에 따로 묻는다는 것이다.

> **예측.** (1) 평소에 `SET` 뒤 `WAIT 2 1000`은 몇 ms 걸리고 무엇을 돌려줄까? (2) replica1만 멈춘 동안 `WAIT 2 1000`과 `WAIT 1 1000`은? (3) 둘 다 멈춘 동안 `SET w:b paid` 뒤 `WAIT 1 1000`이 0을 돌려줬다. 그 사이 **다른 클라이언트**가 마스터에서 `GET w:b`를 하면 보일까? WAIT가 끝난 뒤 `w:b`는 마스터에 남아 있을까? (4) `WAIT 1`이 1을 돌려준 쓰기는 장애 조치에서 안전할까?

```bash
./gradlew -q redisLab -Pscenario=wait
```

<details>
<summary>답 펼치기</summary>

```text
## (1) 평소 — SET 뒤 WAIT 2 1000 을 100번
WAIT 이 돌려준 수 {2=100} · 걸린 시간 p50 0.87ms · max 5.28ms
## (2) replica1 만 멈춤(DEBUG SLEEP 3)
master> WAIT 2 1000 → 1  (1060ms)
master> WAIT 1 1000 → 1  (2ms)
## (3) 둘 다 멈춤 — WAIT 1 1000 을 기다리는 동안 다른 클라이언트가 마스터에서 GET
master> SET w:b paid → OK
   (WAIT 중, +200ms) 다른 클라이언트 master> GET w:b → paid
master> WAIT 1 1000 → 0  (1100ms)
master> GET w:b → paid   (WAIT 이 0 이어도 지워지지 않았다)
레플리카가 깨어난 뒤 replica1> GET w:b → paid
## (4) WAIT 1 이 1 을 돌려준 쓰기 — 받은 쪽이 아닌 레플리카를 승격하면
master> SET w:c paid → OK
master> WAIT 1 1000 → 1  (2ms)
replica2> REPLICAOF NO ONE → OK
replica2> GET w:c → (nil)
replica1> GET w:c → "paid"
```

(2번째: (1) p50 0.84ms · max 5.48ms, 100번 모두 2. (2) 1098ms · 1ms. (3) 1030ms, 나머지 같음. (4) 같음.)

- **(1) 평소에는 1ms 안팎으로 2를 돌려줬다.** 같은 VM 안이라 싸다. 서버 사이 왕복이 있으면 그만큼 모든 쓰기에 더해진다(재지 않음).
- **(2) 못 채우면 timeout을 다 기다리고 채운 만큼만 돌려줬다**(1,060 · 1,098ms 뒤 1). 예외가 아니다. **돌려받은 수를 코드가 직접 확인해야 한다.**
- **(3) WAIT가 0을 돌려줘도 쓰기는 마스터에 그대로 있었다.** WAIT를 기다리는 동안 다른 클라이언트도 이미 `paid`를 읽었다. WAIT는 쓰기를 미루지도 되돌리지도 않는다. 0을 받은 코드가 "실패"로 처리하고 사용자에게 오류를 보여 주면, 값은 남아 있는데 사용자는 실패를 본다. 레플리카가 깨어난 뒤에는 replica1에도 `paid`가 들어갔다.
- **(4) WAIT 1 → 1이어도, 받지 않은 레플리카를 승격하면 사라졌다.** replica2를 네트워크에서 떼고 replica1만 받은 상태다. Sentinel은 오프셋이 큰 replica1을 고를 것이다(6-2절, 문서). 하지만 그 판단도 Sentinel이 보는 오프셋에 달렸다.

</details>

**WAIT는 강한 일관성이 아니다.** Redis 문서([WAIT](https://redis.io/docs/latest/commands/wait/))도 WAIT가 Redis를 강한 일관성 저장소로 만들지 않으며, 여러 레플리카가 받은 쓰기도 장애 조치에서 잃을 수 있다고 적는다. WAIT가 주는 것은 "이 쓰기를 레플리카 N대가 받았다"는 **보고**다. 레플리카가 받은 것은 메모리까지이고, 디스크에 썼다는 뜻도 아니다(Redis 7.2부터 `WAITAOF`가 따로 있다, 재지 않음). `WAIT 0 0`처럼 timeout을 0으로 주면 영원히 기다린다(문서).

### 7-1. 끊긴 마스터가 쓰기를 거절하게 — `min-replicas-to-write`

6절 (2)에서 마스터는 레플리카가 끊긴 줄 모르고 계속 OK를 줬다. `min-replicas-to-write N` · `min-replicas-max-lag M`을 걸면, 마지막 알림이 M초 안인 레플리카가 N대보다 적을 때 마스터가 쓰기를 거절한다.

> **예측.** `min-replicas-to-write 1` · `min-replicas-max-lag 10`. 레플리카 둘의 네트워크를 떼고 1초마다 `SET`한다. 몇 번째 쓰기부터 거절될까? 바로 거절될까?

<details>
<summary>답 펼치기</summary>

```text
+  0.0s SET mr:0 → OK
+  5.0s SET mr:5 → OK
+ 10.1s SET mr:10 → OK
+ 12.1s SET mr:12 → NOREPLICAS Not enough good replicas to write.
거절되기 전까지 OK 를 받은 쓰기 12개 (레플리카에는 없다)
master    connected_slaves:2
          slave0:ip=192.168.158.3,port=6379,state=online,offset=0,lag=12
          slave1:ip=192.168.158.2,port=6379,state=online,offset=0,lag=12
```

(2번째는 +11.2초에 거절, OK 11개.)

**끊기고 11 ~ 12초 동안은 OK를 줬다.** `lag`이 10초를 넘은 뒤에야 거절했다. 이 설정은 잃을 수 있는 창을 **"끝없이"에서 "약 10초"로 줄인다.** 없애지는 않는다. 그리고 레플리카가 정말 다 죽으면 마스터가 쓰기를 못 받는다. 캐시라면 쓰기 실패가 요청 실패가 될 수 있다(캐시 노트 9절의 오류 처리기). 값을 잃어도 되는지와 쓰기가 멈춰도 되는지 중 무엇을 고를지 정하는 설정이다. (`state=online`, `connected_slaves:2`는 그대로였다. 마스터는 여전히 연결이 살아 있다고 본다.)

</details>

---

## 8. 메모리가 차면

`maxmemory`에 닿았을 때의 동작은 [캐시 노트 10-2절](../cache/concept.md#10-2-진짜-redis--maxmemory와-정책)이 쟀다. 기본 정책 `noeviction`에서는 쓰기가 `OOM command not allowed when used memory > 'maxmemory'.`로 실패하고, `@Cacheable`이면 그 요청이 실패한다. 캐시 전용이면 `allkeys-lru` · `allkeys-lfu`를 쓴다. 이 노트는 다시 재지 않았다.

캐시가 아닌 것(세션, 락)을 같은 Redis에 두면 이 선택이 어려워진다. `allkeys-` 정책은 세션도 지운다. 그래서 캐시와 잃으면 안 되는 것은 Redis를 나누는 편이 낫다(**추론**).

---

## 9. 운영에서 확인할 것

| 증상 | 먼저 볼 명령 | 설정 · 고칠 곳 |
| --- | --- | --- |
| Redis 지연이 튄다. 여러 서버가 동시에 느리다 | `SLOWLOG GET 10` (2-1절) · `LATENCY LATEST` | `KEYS` → `SCAN`. `latency-monitor-threshold`를 켜 둔다 |
| 특정 API 뒤에 Redis가 1초씩 멈춘다 | `redis-cli --bigkeys` · `MEMORY USAGE 키`(기본 표본으로) | 키 쪼개기 · `HMGET` · `HSCAN` · `LTRIM` · TTL (3절) |
| 큰 키를 지워야 한다 | `MEMORY USAGE 키` | `UNLINK`, 또는 `lazyfree-lazy-user-del yes` (3-2절) |
| 앱 로그에 `QueryTimeoutException` / `RedisCommandTimeoutException` | `SLOWLOG GET` · 같은 시각의 큰 명령 | `spring.data.redis.timeout`. 재시도는 같은 쓰기를 두 번 할 수 있다 (4절) |
| 한 API가 느리면 다른 Redis 호출도 같이 느리다 | 그 API의 Redis 명령 · 응답 크기 | 공유 커넥션. 큰 명령을 없애거나 따로 (4-1절) |
| 레플리카에서 읽은 값이 옛 값이다 | `INFO replication`의 `master_repl_offset`과 `slaveN offset` · `lag` | 쓰고 바로 읽는 값은 마스터에서 (5절) |
| 장애 조치 뒤 성공했던 쓰기가 없다 | 장애 직전 `INFO replication` (끊김 · offset 차이) | `min-replicas-to-write` · `min-replicas-max-lag`, 중요한 쓰기 뒤 `WAIT` 확인 (6 · 7절) |
| 마스터 재시작 뒤 레플리카까지 비었다 | 마스터의 `DBSIZE` · 레플리카의 `master_host` | 영속화 끈 마스터의 자동 재시작 금지, 장애 조치는 Sentinel에 (6-1절) |
| 쓰기가 `OOM command not allowed` | `INFO memory` · `CONFIG GET maxmemory-policy` | 캐시 노트 10-2절 |

---

## 10. 할 수 있다 · PR에서 물어볼 것

이 노트를 끝내면 손으로 할 수 있는 것. 명령과 출력은 [runbook.md](runbook.md)에 있다. 컨테이너는 `sh docs/notes/redis/lab.sh up`으로 띄운다.

- [ ] **노트를 닫고** 개발 Redis에서 `SLOWLOG GET`을 읽고, 세 번째 칸이 무엇의 시간인지(실행 시간, 전송 · 대기 제외) 말한다. 2절에서 앱이 잰 854ms와 `SLOWLOG`의 232ms가 왜 다른지 설명한다.
- [ ] `-Pscenario=bigkey` 출력에서 `HGETALL` · `DEL big:hash` · `UNLINK` · `DEL big:list`의 옆 `GET` max를 짚고, 해시와 리스트의 `DEL`이 왜 수백 배 차이 나는지 말한다.
- [ ] Spring Boot 앱의 `spring.data.redis.timeout`이 비어 있을 때 실제 타임아웃이 60초인 것을 소스 두 곳(Boot의 `applyProperties`, Spring Data Redis의 `LettuceClientConfiguration`)으로 짚는다. 타임아웃 난 `SET`이 들어갔는지 묻는 질문에 4절 (3)으로 답한다.
- [ ] **노트를 닫고** `INFO replication` 출력 하나를 받아, 어느 레플리카가 얼마나(바이트 · 초) 뒤처졌는지 읽는다.
- [ ] "OK를 받은 쓰기가 장애 조치 뒤 사라질 수 있나?"에 6절 (1) · (2) · (3)으로 답한다. 잃는 조건(레플리카가 받지 못하는 시간)을 한 줄로 말한다.
- [ ] `WAIT`가 0을 돌려줬을 때 값이 어디에 남아 있는지, 코드가 무엇을 해야 하는지 7절로 말한다.

PR에서 이런 코드를 보면 물어볼 것.

| 코드 | 물어볼 것 |
| --- | --- |
| `redisTemplate.keys("pattern*")` · 운영 스크립트의 `KEYS` | 키가 몇 개인가? `SCAN`으로 바꿀 수 있나? `SLOWLOG`에서 몇 ms였나 (2절) |
| `opsForHash().entries(key)` · `HGETALL` · `SMEMBERS` · `LRANGE 0 -1` | 그 키에 원소가 몇 개까지 쌓이나? 필요한 것만(`HMGET`) 읽거나 `HSCAN`으로 나누나 (3절) |
| 한 키에 끝없이 `RPUSH` · `HSET`만 하고 지우지 않음 | 언제 줄어드나? `LTRIM` · TTL · 키 쪼개기는 (3절) |
| 큰 키를 `delete(key)`로 지움 | 원소가 몇 개인가? `unlink`나 `lazyfree-lazy-user-del`은 (3-2절) |
| `spring.data.redis.timeout`이 없음 | 실제로 60초다. Redis가 멈추면 요청 스레드가 60초 묶인다 (4절, 캐시 노트 9절) |
| `QueryTimeoutException`을 잡아 재시도 | 앞 명령이 이미 실행됐을 수 있다. `INCR` · `LPUSH` · 돈 · 재고면 두 번 반영되지 않나 (4절) |
| 레플리카 읽기(`ReadFrom.REPLICA_PREFERRED` 등)를 켬 | 쓰고 바로 읽는 흐름이 있나? 옛 값이어도 되나 (5절) |
| 결제 · 재고 · 중복 방지 키를 Redis에만 저장 | 장애 조치에서 OK를 받은 쓰기가 사라져도 되나? 원본은 DB에 있나 (6절) |
| `WAIT`을 쓰고 돌려받은 값을 안 봄 | 0이 오면 어떻게 하나? 0이어도 마스터에는 값이 있다 (7절) |
| 캐시와 세션 · 락을 같은 Redis에 | `maxmemory-policy`가 세션을 지우지 않나? 나눌 수 있나 (8절) |

---

## 11. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 1절 답 맞춰 보기)</summary>

1. 키 50만 개 `KEYS *` 동안 옆 `GET`이 최대 230 ~ 236ms를 기다렸다. `SLOWLOG`의 실행 시간(229 · 232ms)과 같다. `SCAN`은 같은 일을 500번에 나눠 옆 max 31 ~ 40ms(바쁜 맥)였다.
2. 필드 100만 개 해시 `DEL`은 0.35 ~ 1.23초, 원소 100만 개 리스트 `DEL`은 3 ~ 4ms였다. `UNLINK`나 `lazyfree-lazy-user-del yes`면 해시도 몇 ms. `HGETALL` 한 번(응답 30MB)은 Redis를 1.07초 세웠다. `MEMORY USAGE … SAMPLES 0`도 315 · 415ms를 세웠다.
3. Boot는 기본값이 없고(`null`) Lettuce 기본 60초가 쓰인다. 타임아웃 예외는 `QueryTimeoutException` ← `RedisCommandTimeoutException`. 타임아웃 난 `SET`도 들어갔다. 공유 커넥션에서는 큰 응답 뒤의 작은 `GET`이 2 ~ 2.5배 오래 기다렸고, 큰 명령이 타임아웃 난 뒤에도 1 ~ 3초 동안 실패했다.
4. OK를 받은 뒤 읽으면 1,000번 중 0번 옛 값이었다(같은 VM). OK를 기다리지 않으면 911 · 932번. 멈춘 레플리카는 깨어나서도 옛 값을 줬다.
5. 그냥 죽이면(`docker kill` · `DEBUG SEGFAULT`) 잃지 않았다. 레플리카 네트워크가 끊긴 동안 받은 OK는 승격 뒤 사라졌다. 멈춘(느린) 레플리카는 살렸다. 옛 마스터가 빈 채로 다시 뜨자 그쪽을 따르던 레플리카가 5 ~ 7초 만에 비었다.
6. 되돌리지 않는다. WAIT는 받은 수만 돌려준다. 0이어도 값은 마스터에 있고, 그사이 다른 클라이언트도 읽었다. `WAIT 1` → 1이어도 받지 않은 레플리카를 승격하면 사라졌다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것 | 언제 볼까 (계기) |
| --- | --- |
| Sentinel을 직접 띄워 자동 장애 조치 재기(quorum · `down-after-milliseconds` · 클라이언트 재연결 시간) | Redis를 직접 운영하거나, 장애 조치 동안 앱이 몇 초 실패하는지 알아야 할 때. 6-2절은 문서로만 적었다 |
| Redis Cluster(키를 여러 마스터에 나눔) · 해시 슬롯 · `MOVED` | 데이터가 한 대의 메모리를 넘거나, 관리형 Redis가 클러스터 모드일 때 |
| 영속화(RDB · AOF), `appendfsync`, `WAITAOF` | Redis에 잃으면 안 되는 것을 두기로 했을 때. 이 노트는 영속화를 끄고 쟀다 |
| Lettuce `ReadFrom`(레플리카 읽기) · `LettucePoolingClientConfiguration`(커넥션 풀) | 레플리카로 읽기를 나누거나, 큰 명령 하나를 다른 커넥션으로 빼야 할 때(4-1절) |
| `CLIENT SETNAME`으로 연결에 이름 붙이기, `CLIENT LIST`로 출력 버퍼 보기 | `SLOWLOG`의 클라이언트 주소로는 어느 서버인지 모를 때 |
| listpack · hashtable · quicklist의 내부 구조와 경계(`hash-max-listpack-entries` · `list-max-listpack-size`) | 같은 원소 수인데 메모리 · 지우는 시간이 왜 다른지 더 알고 싶을 때(3절) |
| `repl-backlog-size`와 부분 재동기화 | 레플리카가 끊겼다 붙을 때마다 전체 복사가 일어날 때 |
| `latency-monitor-threshold`의 다른 사건 종류(`fork` · `expire-cycle` · `aof-fsync-always`) | `LATENCY LATEST`에 `command` 말고 다른 이름이 보일 때 |

**이 노트가 확인하지 못한 것**

- **진짜 네트워크.** 마스터 · 레플리카 · 앱이 한 맥의 VM 안이다. 서버 사이 왕복이 있으면 5절 (a)의 "0번"과 7절의 1ms가 달라진다.
- **조용한 맥.** 다른 실험이 돌던 시간에 쟀다(부하 5.5 ~ 15.9). 2 · 3 · 4절의 ms는 흔들렸고, 이 노트는 차이가 큰 비교만 결론으로 썼다.
- **Sentinel · 관리형 Redis.** 장애 조치는 손으로 승격했다. 6-2절은 문서다.
- **레플리카가 깨어난 뒤의 처리 순서.** 5절 (c)의 "GET 먼저, 복제 나중"은 출력으로만 봤고 Redis 소스로 확인하지 않았다. 6절 (3)의 수신 버퍼도 추론이다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 단서(확인한 것과 소스 · 추론)
- 실험 코드: [`src/redis/java/com/example/demo/notes/redis/`](../../../src/redis/java/com/example/demo/notes/redis/README.md)
- Redis 문서: [Replication](https://redis.io/docs/latest/operate/oss_and_stack/management/replication/) · [Sentinel](https://redis.io/docs/latest/operate/oss_and_stack/management/sentinel/) · [WAIT](https://redis.io/docs/latest/commands/wait/) · [SLOWLOG](https://redis.io/docs/latest/commands/slowlog/) · [LATENCY](https://redis.io/docs/latest/operate/oss_and_stack/management/optimization/latency-monitor/) · [UNLINK](https://redis.io/docs/latest/commands/unlink/)

**이전 / 다음**

- 이전(부모로 돌아가기): [캐시](../cache/concept.md) — `@Cacheable` · Redis 장애 · 교체 정책 · 명령 비용. 이 노트가 갈라져 나온 곳
- 관련: [복제 지연](../replication/concept.md) — MySQL에서 같은 빈칸(read-your-writes · 세미 동기)
