# Redis를 하나 더 알 때 — 한 스레드 · 큰 키 · 타임아웃 · 비동기 복제 · 장애 조치에서 잃는 쓰기

> **실무 노트** — 캐시로 쓰던 Redis가 **서비스 전체를 붙잡거나, 성공한 쓰기를 잃는 장면**을 잰다. 부모는 [캐시 노트](../cache/concept.md)다. 그 노트가 캐시 쪽에서 본 Redis를, 이 노트는 Redis 자체에서 본다. 느린 명령 찾기, Lettuce 커넥션 하나가 묶는 것, 레플리카(마스터를 베끼는 Redis)가 있을 때 OK를 받은 쓰기가 어디까지 안전한지. 캐시 노트를 끝낸 뒤 본다.

Redis는 빠르다는데, 명령 하나 때문에 다른 서버의 요청까지 멈출 수 있을까?
`HGETALL` 한 번이 왜 장애 보고서에 나올까? 느린 명령은 어디서 찾나?
`spring.data.redis.timeout`을 안 적으면 몇 초를 기다릴까? 타임아웃 예외가 난 `SET`은 Redis에 들어갔을까?
마스터에 쓰고 레플리카에서 바로 읽으면 보일까?
`SET`이 OK를 돌려줬는데, 장애 조치(마스터가 죽어 레플리카가 마스터 자리를 넘겨받는 일) 뒤에 그 값이 없을 수 있을까? `WAIT`을 쓰면 막을 수 있을까?

모두 **"Redis는 명령을 한 줄로 하나씩 처리하고, 레플리카에는 나중에 보낸다"** 는 두 성질에서 나온다. 이 노트는 Docker로 Redis 넷(혼자 도는 것 하나, 마스터 하나, 레플리카 둘)을 띄워 일부러 붙잡고, 죽이고, 끊어 본다. 2 ~ 4절은 혼자 도는 Redis(`redis-lab-solo`)에 키를 채워 쓰고, 5 ~ 7절은 마스터(`redis-lab-master`)와 그것을 베끼는 레플리카 둘(`redis-lab-replica1` · `redis-lab-replica2`)로 바꾼다. 4절만 Spring Boot 앱(웹 서버 없이 띄운 컨텍스트)에서 잰다.

실무와의 거리: 2 · 3절(느린 명령 · 큰 키)은 Redis 지연 알람을 받았을 때, 4절(타임아웃과 커넥션)은 Spring Boot 기본값을 쓰는 모든 코드에, 5 ~ 7절(복제 · 장애 조치 · WAIT)은 Redis에 캐시가 아닌 것(세션, 락, 재고)을 넣을 때 쓴다.

절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/redis`](../../../src/redis/java/com/example/demo/notes/redis/README.md).

> **먼저 읽으면 좋은 것**
>
> - [캐시 노트 11절](../cache/concept.md#11-redis-명령의-값--redis는-빠르다의-범위) **(가장 중요)** — `KEYS` · `SCAN` · 큰 키 `DEL` · `UNLINK`를 옆 `PING`으로 잰 표. 이 노트의 2 · 3절(느린 명령 · 큰 키)은 그 표를 다시 재지 않고, 찾는 법과 앱 쪽에서 보이는 모습만 더한다
> - [캐시 노트 9절](../cache/concept.md#9-redis가-죽으면-서비스도-죽나) — Lettuce 기본 타임아웃 60초 때문에 Redis가 멈추면 서비스가 멈추던 장면. 이 노트 4절(타임아웃과 커넥션)이 그 타임아웃의 출처와 그 뒤를 본다
> - [기초 13. 늘리기 5절](../basics/13-scale.md#5-복제--같은-데이터를-여러-곳에) — 복제 · 장애 조치와 잃는 쓰기의 기본 그림. 이 노트 5 ~ 7절(복제 · 장애 조치 · WAIT)이 그것을 Redis에서 잰다
> - [복제 지연 노트 2-3절](../replication/concept.md#2-3-그래서-생기는-약속의-빈칸--read-your-writes) — MySQL 복제의 read-your-writes. 이 노트 5절(레플리카는 나중에 받는다)이 Redis에서 같은 모양을 만난다
> - 용어가 막히면 [용어집](../basics/glossary.md)

환경: MacBook Pro 2018 · macOS 15.8.3 · Redis 7.4.9(`redis:7-alpine`) · Spring Boot 3.5.15 · Lettuce 6.6.0, 2026-12-26에 쟀다. 시나리오마다 **2번** 돌렸고 다르면 범위로 적었다. **같은 맥에서 다른 실험이 돌고 있어(맥 부하 5.2 ~ 15.9) ms 값은 흔들린다.** 이 노트는 차이가 크게 나는 비교와 있다 · 없다로 갈리는 결과에만 기댄다. 버전 · 부하 · 원본 출력은 [runbook](runbook.md)에 있다.

## 목차

1. [먼저 적어 보기](#1-먼저-적어-보기)
2. [명령은 한 번에 하나 — 느린 명령 찾기](#2-명령은-한-번에-하나--느린-명령-찾기)
3. [큰 키 — 재기 · 읽기 · 지우기](#3-큰-키--재기--읽기--지우기)
4. [앱 쪽 — 타임아웃과 커넥션 하나](#4-앱-쪽--타임아웃과-커넥션-하나)
5. [레플리카는 나중에 받는다](#5-레플리카는-나중에-받는다)
6. [장애 조치에서 사라지는 쓰기](#6-장애-조치에서-사라지는-쓰기)
7. [WAIT — 레플리카 몇 대를 기다리나](#7-wait--레플리카-몇-대를-기다리나)
8. [메모리가 차면](#8-메모리가-차면)
9. [운영에서 확인할 것](#9-운영에서-확인할-것)
10. [할 수 있다 · PR에서 물어볼 것](#10-할-수-있다--pr에서-물어볼-것)
11. [핵심 정리 · 지금은 건너뛰어도 되는 것](#11-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 먼저 적어 보기

읽기 전에 아래 질문에 답을 적는다. 단어 하나여도 된다. 답은 각 절의 결과에 있고, [11절 핵심 정리](#11-핵심-정리--지금은-건너뛰어도-되는-것)에서 한 번에 맞춰 본다.

1. 키 50만 개인 Redis에 `KEYS *`를 보내는 동안, **다른 연결**이 1ms마다 보내는 `GET`은 최대 몇 ms를 기다릴까? `SCAN`으로 바꾸면? (2절)
2. 필드 100만 개 해시를 `DEL`하면 몇 ms가 걸릴까? 원소 100만 개 **리스트**는? (3절)
3. `spring.data.redis.timeout`을 적지 않은 Spring Boot 앱에서 Redis 명령은 몇 초까지 기다릴까? 타임아웃 예외가 난 `SET`의 값은 Redis에 있을까? (4절)
4. 마스터에 `SET`하고 OK를 받자마자 레플리카에서 `GET`하면, 1,000번 중 몇 번 옛 값을 읽을까? (5절)
5. 마스터가 OK를 돌려준 쓰기가, 레플리카를 승격한 뒤 사라지는 일이 있을까? 있다면 어떤 조건에서? (6절)
6. `WAIT 1 1000`이 0을 돌려주면 그 쓰기는 마스터에서 되돌려질까? (7절)

**실험 준비.** 레포 루트에서 컨테이너 넷을 띄우고, Gradle은 JDK 17로 돌린다. 다 끝나면 내린다(자세히는 [runbook 준비](runbook.md#준비)). `lab.sh up`은 컨테이너 넷을 `127.0.0.1`에만 연다. `redis-lab-solo`(18390)는 2 ~ 4절, `redis-lab-master`(18391) · `redis-lab-replica1`(18392) · `redis-lab-replica2`(18393)는 5 ~ 7절이 쓴다. 넷 모두 영속화를 끄고, 실험용 `DEBUG` 명령(`SLEEP` · `POPULATE` · `SEGFAULT`)을 켰다(운영 Redis에서는 켜지 않는다). 시나리오(`-Pscenario=`) 하나가 절 하나를 맡는다.

```bash
# lab.sh · up/down, 가운데 줄은 notes/redis/RedisLab.java · main()
sh docs/notes/redis/lab.sh up        # 127.0.0.1:18390 ~ 18393
env JAVA_HOME=<JDK 17 경로> ./gradlew -q redisLab -Pscenario=slow
sh docs/notes/redis/lab.sh down
```

---

## 2. 명령은 한 번에 하나 — 느린 명령 찾기

Redis는 명령을 실행하는 스레드가 하나다(메모리 해제처럼 뒤에서 돕는 스레드는 따로 있다). 명령 하나가 300ms 걸리면 그동안 들어온 **모든 연결의** 명령이 줄을 선다. 다른 서버, 다른 API, 다른 서비스의 요청도 마찬가지다.

[캐시 노트 11절 Redis 명령의 값](../cache/concept.md#11-redis-명령의-값--redis는-빠르다의-범위)이 이것을 옆 `PING`으로 쟀다(키 100만 개 `KEYS`에서 367ms, `SCAN`은 2.81ms). 이 절은 **앱이 보는 지연**과 **Redis가 남기는 기록**을 본다.

**실험 준비.** `-Pscenario=slow`는 `redis-lab-solo`를 비우고(`FLUSHALL`) 키 50만 개(`DEBUG POPULATE 500000`, 시험용 키를 한 번에 채우는 명령)를 넣는다. 연결을 둘 연다. 한 연결로 일을 시키고(아무것도 안 함 1초 → `KEYS *` → `DEBUG SLEEP 0.3` → `SCAN … COUNT 1000` 끝까지, 이 순서), 다른 연결로는 1ms마다 `GET probe`를 보낸다. 앞 `GET`이 늦어져도 다음 `GET`을 미루지 않고(열린 루프), 지연은 "보냈어야 할 시각"부터 잰다([지연 측정 노트](../latency/concept.md#5-조정된-누락--측정기가-서버를-봐주면)의 방법). 재기 전에 `SLOWLOG`를 비우고 `latency-monitor-threshold`를 50ms로 켠다(2-1에서 읽는다).

> **예측.** 일하는 동안 보낸 옆 `GET`의 **최대** 지연을 적는다. `KEYS *` · `DEBUG SLEEP 0.3`(Redis를 0.3초 재우는 시험용 명령) · `SCAN … COUNT 1000`을 끝까지. 셋 중 가장 오래 걸리는 것은 무엇이고, 옆을 가장 오래 붙잡는 것은 무엇일까?

```bash
# notes/redis/RedisLab.java · slow()
./gradlew -q redisLab -Pscenario=slow
```

**출력 읽는 법.** 아래 표는 원본 출력의 `## (2)`를 열 이름을 붙여 정리한 것이다(원본은 [runbook ① 한 스레드 — slow](runbook.md#-한-스레드--slow)). 원본은 `## (1)`처럼 프로그램이 매긴 장면 번호로 나뉘고, 이 노트도 그 번호를 그대로 쓴다. 한 줄이 일 하나다. `걸린 시간`은 일을 시작한 때부터 끝난 때까지(명령이면 답을 다 받을 때까지), `옆 GET`은 그동안 보내기로 한 `GET` 수(1ms마다라 걸린 ms와 거의 같다), `p50` · `max`는 그 `GET`들이 보냈어야 할 시각부터 답을 받기까지의 중앙값과 최댓값이다. 들여 쓴 줄은 `SCAN`이 일하며 찍은 호출 수 · 한 번의 최대다.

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

(1번째 출력. 2번째는 `KEYS` 옆 max 230.55ms, `SCAN` 옆 max 31.40ms · 한 번의 최대 81.32ms였다.)

- **`KEYS`가 옆을 230 ~ 236ms 붙잡았다.** 그런데 `KEYS`가 끝나기까지는 854 ~ 953ms가 걸렸다. 나머지 시간이 무엇인지는 [2-1 SLOWLOG와 LATENCY](#2-1-어디서-찾나--slowlog와-latency)에서 Redis의 기록과 맞춰 본다.
- **`SCAN`은 `KEYS`와 비슷하게(또는 더) 오래 걸리지만 옆을 붙잡는 시간은 31 ~ 40ms였다.** 500번에 나눠 묻기 때문이다. 캐시 노트(2.81ms)보다 큰 것은 이번 측정 때 맥이 바빠서 한 번의 호출이 40 · 81ms까지 늘어났기 때문이다.
- **`DEBUG SLEEP 0.3`은 옆 `GET`의 p50이 150ms였다.** 멈춘 0.3초 동안 보낸 `GET`이 모두 남은 시간만큼 기다려서, p50이 멈춘 시간의 절반이 된다.

</details>

### 2-1. 어디서 찾나 — `SLOWLOG`와 `LATENCY`

앱의 지연 그래프만 보면 "Redis가 느리다"까지만 안다. **어떤 명령이** 느렸는지는 Redis가 기록한다.

- **`SLOWLOG`**: 실행에 `slowlog-log-slower-than`(기본 10,000µs = 10ms)보다 오래 걸린 명령을 최근 `slowlog-max-len`(기본 128)개 남긴다.
- **`LATENCY`**: 지연 모니터. `latency-monitor-threshold`가 기본 0(꺼짐)이다. 켜면 그보다 긴 사건을 종류별로 기록한다.

**실험 준비.** 2절의 `-Pscenario=slow`가 끝에 아래 명령을 컨테이너 안 `redis-cli`로 불러 `## (3)` ~ `## (5)`로 찍는다. 재기 전에 `SLOWLOG`를 비우고 `latency-monitor-threshold`를 50ms로 켰으니, 남은 것은 2절의 일들이 남긴 기록이다. 컨테이너가 떠 있으면 아래처럼 손으로 쳐도 된다.

> **예측.** 같은 실험 뒤 `SLOWLOG GET`에 몇 개가 남았을까? `SCAN` 500번은 남을까? 기록된 `KEYS`의 시간은 앱이 잰 854ms일까, 옆 `GET`의 최대 236ms일까?

```bash
# notes/redis/RedisLab.java · slow()의 (3) · (5)와 같은 명령
docker exec redis-lab-solo redis-cli SLOWLOG GET 3
docker exec redis-lab-solo redis-cli LATENCY LATEST
```

<details>
<summary>답 펼치기</summary>

```text
## (3) redis-cli SLOWLOG GET 3   (DEBUG SLEEP 300,295µs 항목은 줄임)
2) 1) (integer) 540
   2) (integer) 1798270607
   3) (integer) 231771
   4) 1) "KEYS"
      2) "*"
   5) "192.168.215.1:48962"
   6) ""
## (4) SLOWLOG LEN → (integer) 2
## (5) LATENCY LATEST → "command" · 마지막 300 · 최대 300
```

항목 하나는 번호 · 시각(유닉스 초) · **걸린 µs** · 명령과 인자 · 클라이언트 주소 · 이름이다.

- `KEYS *`는 **231,771µs = 232ms**로 남았다. 옆 `GET`의 최대(236ms)와 맞는다. `SLOWLOG`의 시간은 **Redis 안에서 실행한 시간**만이다. 앱이 잰 854ms의 나머지는 키 50만 개를 보내고 받는 시간이고, 그동안 Redis는 다른 명령을 받았다. 옆 `GET`의 p50이 1 ~ 2ms인 것도 그래서다.
- 1번째에는 둘(`DEBUG SLEEP` · `KEYS`)만 남았다. 2번째에는 바쁜 맥에서 10ms를 넘은 `SCAN` 한 번(16,871µs)이 더 남았다. 나머지 499번은 남지 않았다.
- `LATENCY LATEST`는 사건 종류(`command` = 명령 실행)마다 마지막과 최대만 남긴다. 어느 명령인지는 `SLOWLOG`가 알려 준다.
- 주소 `192.168.215.1`은 Docker가 컨테이너와 맥 사이에 둔 게이트웨이다. 운영에서는 이 칸이 보낸 서버를 알려 준다.

</details>

**읽을 것.** Redis 지연 알람을 받으면 `SLOWLOG GET 10`을 먼저 본다. 128개만 남으므로 늦게 보면 지워진다. 운영에서 `KEYS`를 쓰는 코드 · 스크립트는 `SCAN`으로 바꾼다. `@CacheEvict(allEntries = true)`도 기본 설정에서는 안에서 `KEYS`를 쓴다([캐시 노트 11절 Redis 명령의 값](../cache/concept.md#11-redis-명령의-값--redis는-빠르다의-범위)). `SCAN`으로 바꿀 때 알아 둘 것 셋(**문서** — Redis 문서 SCAN, Spring Data Redis `Cursor`. 재지 않았다).

- 같은 키가 두 번 나올 수 있다. 중복을 견디게 짠다.
- `MATCH`는 훑은 **뒤에** 거른다. 맞는 키가 드물면 빈 응답이 여러 번 이어지다 끝난다. 빈 응답은 끝이 아니다. 커서가 0이 돼야 끝이다.
- `RedisTemplate.scan()`이 돌려주는 `Cursor`는 다 쓰면 닫는다(try-with-resources). 안 닫으면 커넥션을 붙잡는다.

> **해 볼 것.** `-Pargs='--redis.keys=1000000'`으로 키를 두 배로 늘려 돌리기 전에 `SLOWLOG`의 `KEYS` 시간을 적는다. 두 배가 될까?

---

## 3. 큰 키 — 재기 · 읽기 · 지우기

**큰 키**는 값 하나가 큰 키다. 원소가 수백만 개인 해시 · 리스트 · 셋, 수 MB짜리 문자열. 2절에서 본 한 스레드 성질(명령은 한 번에 하나) 때문에, 그 키를 통째로 다루는 명령 하나가 2절의 `KEYS *`처럼 옆을 붙잡는다.

**실험 준비.** `-Pscenario=bigkey`도 `redis-lab-solo`를 쓴다. 처음에 비우고(`FLUSHALL`) 작은 키 1만 개(`DEBUG POPULATE 10000 small`) 옆에 해시 `big:hash`(필드 100만 개, 필드 `f:0000000` · 값 `v:0000000` 꼴로 모두 9바이트)와 리스트 `big:list`(원소 100만 개)를 1,000개씩 나눠 넣어 만든다. 순서는 (1) 크기 재기 → (2) `--bigkeys` → (3) 통째로 읽기 → (4) 지우기 → (5) (3)부터 남은 `SLOWLOG`다. 3-1은 (1) · (2)를, 3-2는 (3) ~ (5)를 본다. (4)는 지우는 방법마다 키를 다시 만들어 같은 크기에서 잰다. 옆 연결이 1ms마다 보내는 `GET probe`와 출력 줄의 `걸린` · `옆 GET` · `p50` · `max`는 2절 표와 같은 뜻이다.

### 3-1. 크기 재기

큰 키는 찾는 것부터 일이다.

- **`redis-cli --bigkeys`**: `SCAN`으로 키를 돌며 종류별로 원소가 가장 많은 키를 알려 준다. **`--memkeys`**는 같은 일을 바이트 기준으로 한다. 운영에서는 `-i 0.1`(100번마다 0.1초 쉼)을 붙이거나 레플리카에서 돌린다(`redis-cli --help`로 확인, `--memkeys` · `-i`는 재지 않았다).
- **`MEMORY USAGE 키`**: 그 키가 차지하는 바이트. 기본은 원소 5개를 표본으로 보고 어림한다(`SAMPLES 5`). `SAMPLES 0`이면 전부 센다.

```text
MEMORY USAGE big:hash 기본(SAMPLES 5)    64,388,720 B   2.58ms · SAMPLES 0    64,388,720 B  314.82ms
MEMORY USAGE big:list 기본(SAMPLES 5)    11,080,368 B   1.06ms · SAMPLES 0    11,080,368 B    0.90ms
-------- summary -------
Sampled 10003 keys in the keyspace!
Biggest   list found "big:list" has 1000000 items
Biggest   hash found "big:hash" has 1000000 fields
…
```

같은 100만 개인데 해시는 64MB, 리스트는 11MB다. 담는 방식(인코딩)이 다르다. 이 크기의 해시는 필드마다 항목을 따로 두고(`hashtable`), 리스트는 원소 수백 개를 작은 덩어리 하나에 묶는다(`quicklist`, 덩어리 1,346개 — [runbook 단서](runbook.md#단서--확인한-것과-소스--문서--추론)).

**주의할 점: `MEMORY USAGE … SAMPLES 0`도 큰 명령이다.** 해시에서 315 · 415ms가 걸렸다. 그동안 Redis는 다른 일을 못 한다. 크기를 재려다 장애를 낼 수 있다. 운영에서는 기본(표본)을 쓴다. 이 실험은 필드 크기가 모두 같아서 표본 값이 정확히 맞았다. 크기가 들쭉날쭉한 실제 데이터에서는 어림이 빗나갈 수 있다(재지 않음).

### 3-2. 통째로 읽기와 지우기

> **예측.** 옆 연결이 1ms마다 `GET`을 보내는 동안 아래를 한다. 옆 `GET`의 최대 지연이 100ms를 넘는 것에 표시한다.
> `HGETALL big:hash` · `HSCAN … COUNT 1000` 끝까지 · `DEL big:hash` · `UNLINK big:hash` · `DEL big:list`

```bash
# notes/redis/RedisLab.java · bigkey()
./gradlew -q redisLab -Pscenario=bigkey
```

(5)는 큰 키를 만들 때 남은 `HSET` · `RPUSH` 줄을 빼고 옮겼다(전체는 [runbook ② 큰 키 — bigkey](runbook.md#-큰-키--bigkey)).

<details>
<summary>답 펼치기</summary>

```text
## (3) 통째로 읽기 — 옆 연결은 1ms마다 GET
   필드 1,000,000개 · 응답 30,019,974 바이트 · 받는 쪽 2585ms
HGETALL big:hash         걸린   2604.67ms · 옆 GET 2,604개  p50    39.20ms  max  1076.72ms
HSCAN COUNT 1000 끝까지  걸린   2586.67ms · 옆 GET 2,587개  p50     1.19ms  max    35.00ms
## (4) 지우기
lazyfree-lazy-user-del = no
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

(1번째 출력. 표시 기준도 1번째다. 2번째는 맥이 더 바빴고(부하 9.7) 옆 `GET` max가 `HGETALL` 1,114.61ms · `DEL big:hash` 353.95ms(`SLOWLOG` 353,250µs) · `UNLINK big:hash` 2.31ms · `DEL big:list` 3.46ms · `HSCAN` 443.59ms였다. 바쁜 맥에서는 `HSCAN`도 100ms를 넘을 수 있다.)

- **`HGETALL` 한 번(응답 30MB)이 Redis를 1.07초 세웠다.** 그동안 옆 `GET`이 모두 기다렸다(max 1,077 · 1,115ms).
- **`HSCAN`은 같은 양을 1,000번에 나눠 읽는다.** 옆 max가 35ms였다. 2번째의 444ms는 원인을 확인하지 않았다. 그 회차 `SLOWLOG`에는 `HSCAN` 한 번이 95ms까지 걸린 것이 남았지만, 탐침은 "보냈어야 할 시각"부터 재므로 앱 쪽(JVM)이 멈춘 시간도 섞여 들어간다.
- **해시 100만 개 `DEL`은 0.35 ~ 1.23초 걸렸다. 리스트 100만 개 `DEL`은 3 ~ 4ms였다.** 원소 수가 같아도 풀어야 할 메모리 조각 수가 다르다. 해시는 100만 개 넘는 조각을, 리스트는 덩어리 1,346개를 푼다. 시간이 조각 수에 비례한다는 것은 **추론**이다(조각 수를 바꿔 가며 재지는 않았다). "원소가 많다 = 지우기 느리다"가 아니다.
- **`UNLINK`는 키만 떼어 내고 메모리 해제를 뒤 스레드(lazyfree, 게으른 해제)에 넘긴다.** 12 ~ 29ms였다(`SLOWLOG` 11.8ms가 한 번 남았다).
- **`lazyfree-lazy-user-del yes`이면 `DEL`도 `UNLINK`처럼 동작한다.** 1.5 ~ 3.8ms였다. 기본은 `no`다(실측 `CONFIG GET`). 코드의 `DEL`을 모두 바꾸기 어려울 때 설정 한 줄로 바꾸는 길이다.

</details>

**큰 키는 만들지 않는 것이 먼저다.** 한 사용자의 모든 것을 해시 하나에 넣거나 `RPUSH`만 하는 키는 언젠가 커진다. 키를 쪼개고(`user:{id}:…`), 리스트는 `LTRIM`으로 자른다. TTL은 큰 키를 만들지 않으려는 용도다. 이미 커진 키가 만료 · 축출될 때도 기본으로는 메인 스레드가 지운다(`lazyfree-lazy-expire` · `lazyfree-lazy-eviction` 기본 `no`). 그 순간 `DEL`과 같은 멈춤이 난다(**추론**, 만료로는 재지 않았다). 읽을 때는 `HMGET`으로 필요한 것만 읽거나 `HSCAN`으로 나눈다.

> **해 볼 것.** `-Pargs='--redis.fields=200000'`으로 필드를 5분의 1로 줄여 돌리기 전에 `DEL big:hash`의 `SLOWLOG` 시간을 적는다. 5분의 1이 될까?

---

## 4. 앱 쪽 — 타임아웃과 커넥션 하나

[캐시 노트 9절 Redis가 죽으면 서비스도 죽나](../cache/concept.md#9-redis가-죽으면-서비스도-죽나)에서 Redis가 20초 멈추자 상관없는 `/ping`까지 15.8초를 기다렸다. 원인은 Lettuce의 기본 명령 타임아웃 60초였다. 그 60초가 어디서 오는지, 타임아웃을 짧게 하면 무엇이 남는지 본다.

**Lettuce**는 Spring Boot가 기본으로 쓰는 Redis 클라이언트다. Spring Data Redis의 `LettuceConnectionFactory`는 기본으로 **커넥션 하나를 앱 전체가 함께 쓴다**(`shareNativeConnection = true`). 명령을 보내고 답을 기다리지 않은 채 다음 명령을 같은 TCP 연결에 이어 보낸다. 답은 보낸 순서대로 돌아온다.

**실험 준비.** `-Pscenario=timeout`은 `redis-lab-solo`를 비우고 `k`에 `old`를 넣어 둔 뒤, 웹 서버 없는 Spring Boot 컨텍스트를 띄워 Boot가 만든 `StringRedisTemplate`으로 잰다(접속 설정은 호스트 · 포트뿐). (1)은 `timeout`을 적지 않은 컨텍스트에서 값만 읽는다. (2) · (3)은 `timeout=500ms` 컨텍스트에서, 다른 연결이 `DEBUG SLEEP 2`를 보내고 50ms 뒤에 `GET k` · `SET k new`를 한다. 출력의 `513ms 뒤 예외`는 명령을 보낸 때부터 예외까지이고, 예외는 바깥 것부터 한 줄씩, 원인(cause)은 두 칸 더 들여 찍는다. (4) · (5)는 4-1에서 본다.

> **예측.**
> (1) `spring.data.redis.timeout`을 적지 않으면 명령 타임아웃은? `RedisProperties.getTimeout()`은 무엇을 돌려줄까?
> (2) `timeout=500ms`로 두고 Redis가 2초 멈춘 동안 `GET`하면 어떤 예외가 날까? 이름을 적는다.
> (3) 같은 장면에서 `SET k new`가 타임아웃 예외로 끝났다. Redis가 깨어난 뒤 `GET k`는 `old`일까 `new`일까?

```bash
# notes/redis/TimeoutLab.java · run()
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
513ms 뒤 예외
  org.springframework.dao.QueryTimeoutException: Redis command timed out
    io.lettuce.core.RedisCommandTimeoutException: Command timed out after 500 millisecond(s)
## (3) 같은 장면에서 SET k new — 예외가 난 쓰기는 들어갔나
SET: 521ms 뒤 QueryTimeoutException
Redis 가 깨어난 뒤 GET k = new
```

(2번째도 같은 예외 · 같은 `new`였다. 처음 측정 두 번도 같았다 — [runbook ③ 타임아웃과 커넥션 — timeout](runbook.md#-타임아웃과-커넥션--timeout).)

- **기본값은 Boot가 아니라 Lettuce에서 온다.** `PT1M`은 Java `Duration`의 표기로 1분이다. Boot의 `RedisProperties.timeout`은 기본값이 없다(`null`). Boot는 값이 있을 때만 명령 타임아웃을 넣고(`LettuceConnectionConfiguration`), 없으면 Spring Data Redis의 `LettuceClientConfiguration`이 Lettuce의 `RedisURI.DEFAULT_TIMEOUT`(60초)을 쓴다. IDE에서 이 세 클래스를 열어 `timeout`을 찾으면 보인다.
- **예외는 Spring의 `QueryTimeoutException`이고, 원인으로 Lettuce의 `RedisCommandTimeoutException`이 붙는다**(`LettuceExceptionConverter`가 바꾼다). 로그에서 찾을 이름은 둘이다.
- **타임아웃 예외가 난 `SET`도 Redis에는 들어갔다.** 타임아웃은 앱이 **기다리기를 그만둔 것**이지 명령을 취소한 것이 아니다. 그러니 "타임아웃 나면 재시도"는 같은 쓰기를 두 번 할 수 있다. `INCR` · `LPUSH`면 두 번 더해진다(**추론**, 재시도는 재지 않았다).

</details>

**타임아웃은 이렇게 정한다.** 평소 Redis 지연(p99)보다 넉넉히 크게, 그리고 그 Redis를 부르는 요청의 타임아웃보다 훨씬 작게 둔다. 캐시라면 타임아웃만으로는 요청이 실패하므로 오류 처리기(폴백)와 짝으로 둔다([캐시 노트 9절 Redis가 죽으면 서비스도 죽나](../cache/concept.md#9-redis가-죽으면-서비스도-죽나)). 연결을 맺는 시간은 따로 `spring.data.redis.connect-timeout`이다. 이것도 Boot 기본값이 없고, 비어 있으면 Lettuce의 `SocketOptions.DEFAULT_CONNECT_TIMEOUT`(10초)이 쓰인다(소스로 확인, 재지 않았다).

### 4-1. 커넥션 하나를 같이 쓰면

**실험 준비.** 4절에서 돌린 `-Pscenario=timeout` 출력의 (4)(5)다. (3)이 끝나면 `big:hash`(필드 100만 개, 3절의 큰 해시와 같은 모양)와 작은 키 `probe`를 넣고, 같은 설정의 Spring 컨텍스트를 둘 띄운다. 큰 쪽(`HGETALL big:hash`)은 늘 첫 컨텍스트의 템플릿(공유 커넥션)으로 보낸다. 작은 `GET probe`는 옆 스레드가 첫 컨텍스트(같은 커넥션)나 둘째 컨텍스트(다른 커넥션)로 보낸다. 2절의 탐침과 달리 하나씩, 앞 `GET`이 끝나고 2ms 쉰 뒤 다음을 보낸다. (4)는 `timeout=10s`, (5)는 `timeout=500ms`다.

**출력 읽는 법.** `큰 쪽 n ms`는 큰 명령이 끝나거나 예외가 나기까지다. `작은 GET n번`은 큰 쪽을 보낸 뒤부터 큰 쪽이 끝나고 조금 더((4)는 0.3초, (5)는 8초) 보는 동안 끝난 작은 `GET` 수이고, `max`는 그중 가장 오래 걸린 하나, `실패`는 예외로 끝난 수다. `+a ~ +b ms`는 큰 쪽을 보낸 때부터 첫 실패와 마지막 실패가 끝난 시각이다.

> **예측.** 한 스레드가 `HGETALL big:hash`(필드 100만 개, 3절)를 하는 동안, 다른 스레드가 작은 `GET`을 계속한다. 작은 `GET`이 (a) **같은 커넥션**(같은 앱의 템플릿)을 쓸 때와 (b) **다른 커넥션**(다른 앱 컨텍스트)을 쓸 때, 최대 지연은 어느 쪽이 길까? 큰 명령 대신 Redis가 0.3초 멈추면(`DEBUG SLEEP 0.3`, 또 다른 연결에서) 차이가 있을까? 타임아웃을 500ms로 줄여 큰 쪽이 타임아웃 나면, 작은 `GET`은 같은 커넥션에서만 실패할까?

<details>
<summary>답 펼치기</summary>

```text
## (4) timeout=10s · 작은 GET 은 하나씩(앞 GET 이 끝나고 2ms 쉰 뒤 다음)
같은 커넥션: 큰 쪽 1579ms (필드 1,000,000개) · 작은 GET 176번 max 1129ms · 실패 0
다른 커넥션: 큰 쪽 1371ms (필드 1,000,000개) · 작은 GET 304번 max 544ms · 실패 0
   (비교: DEBUG SLEEP 0.3)
같은 커넥션: 큰 쪽 305ms (끝) · 작은 GET 88번 max 302ms · 실패 0
다른 커넥션: 큰 쪽 303ms (끝) · 작은 GET 84번 max 301ms · 실패 0
## (5) timeout=500ms 에서 같은 HGETALL — 큰 쪽이 타임아웃 난 뒤 작은 GET 은
같은 커넥션: 큰 쪽 507ms (QueryTimeoutException) · 작은 GET 1844번 max 509ms · 실패 2 QueryTimeoutException
   실패는 +511ms ~ +1022ms 에 끝났다 (큰 쪽을 보낸 때부터)
다른 커넥션: 큰 쪽 510ms (QueryTimeoutException) · 작은 GET 2142번 max 509ms · 실패 1 QueryTimeoutException
   실패는 +511ms ~ +511ms 에 끝났다 (큰 쪽을 보낸 때부터)
```

(2번째: (4) 1,069ms 대 576ms, (5) 둘 다 실패 1번. 처음 측정 두 번의 (4)는 1,648 · 1,485ms 대 706 · 608ms — [runbook ③ 타임아웃과 커넥션 — timeout](runbook.md#-타임아웃과-커넥션--timeout).)

- **큰 응답에서는 같은 커넥션이 약 2배 더 오래 붙잡혔다**(네 번 모두, 1,069 ~ 1,648ms 대 544 ~ 706ms). 다른 커넥션의 작은 `GET`은 Redis가 응답을 만드는 동안만 기다리면 된다. 같은 커넥션의 작은 `GET`은 **30MB 응답이 그 연결로 다 넘어온 뒤에야** 자기 답을 받는다. 답이 보낸 순서대로 오기 때문이다.
- **Redis가 멈춘 것이라면 둘 다 같다**(약 300ms). 서버가 멈추면 커넥션 수는 소용없다.
- **타임아웃이 난 뒤의 작은 `GET` 실패는 같은 커넥션과 다른 커넥션이 구별되지 않았다**(둘 다 1 ~ 2번). `HGETALL`이 Redis를 약 1초 세우는 동안(3절) 보낸 `GET`이라 어느 커넥션이든 500ms를 넘긴 것으로 본다. 처음 측정에는 같은 커넥션의 실패가 3.3초까지 이어진 회차가 있었지만 다른 커넥션 대조가 없었다.

</details>

**읽을 것.** 기본 공유 커넥션에서는 **한 API의 큰 명령이 같은 앱의 다른 Redis 호출을 늦춘다.** 짧은 타임아웃은 Redis가 멈출 때 서비스를 지키지만, 큰 명령이 Redis를 세우는 동안의 작은 명령까지 실패로 만든다. 순서는 이렇다. 큰 응답을 만드는 명령을 없앤다(3절) → 타임아웃을 정한다 → 그래도 큰 명령이 필요하면 그 명령만 다른 커넥션으로 보낸다. 커넥션 풀을 켜도 `shareNativeConnection`이 `true`면 일반 명령은 여전히 공유 커넥션으로 간다(`LettuceConnectionFactory` 설명, 재지 않았다).

---

## 5. 레플리카는 나중에 받는다

여기서부터 7절까지는 혼자 도는 Redis 대신 **마스터 하나와 레플리카 둘**을 쓴다. 복제는 Redis가 둘 이상이어야 생기는 일이기 때문이다. `redis-lab-master`(18391)가 쓰기를 받고, `redis-lab-replica1` · `redis-lab-replica2`가 같은 Docker 네트워크(`redis-lab-net`)로 그것을 베낀다. 이 노트는 둘을 replica1 · replica2로 부른다.

**레플리카(replica)**는 마스터(쓰기를 받는 Redis)의 쓰기를 받아 똑같이 따라 하는 Redis다. 읽기를 나누거나, 마스터가 죽었을 때 대신 서려고 둔다. Redis의 복제는 기본이 **비동기**다. 마스터는 쓰기를 실행하고 클라이언트에 OK를 돌려준 뒤, 그 명령을 레플리카에게 흘려보낸다. OK는 레플리카를 기다리지 않는다(**문서**: Redis 문서 Replication).

마스터와 레플리카가 얼마나 맞춰졌는지는 **복제 오프셋(offset)**으로 본다. 마스터가 레플리카에게 보낸 복제 스트림의 바이트 수다. 레플리카는 자기가 받은 위치를 1초마다 마스터에 알린다(`REPLCONF ACK`, 문서).

```text
master    connected_slaves:2
          slave0:ip=192.168.158.3,port=6379,state=online,offset=796,lag=1     ← replica1
          slave1:ip=192.168.158.2,port=6379,state=online,offset=796,lag=0     ← replica2
          master_repl_offset:796
replica1  master_link_status:up
          slave_repl_offset:796
```

`slaveN`의 `offset`은 그 레플리카가 마지막으로 알린 위치, `lag`은 그 알림 뒤 지난 **초**다(번호 · 주소는 다시 붙을 때마다 바뀐다). `master_repl_offset`과의 차이가 "아직 못 받았다고 알려진 바이트"다. 레플리카의 `master_link_status:up`은 연결돼 있다고 **레플리카가 믿는다**는 뜻이다. 그렇게 믿는 동안에도 실제로는 쓰기를 못 받고 있을 수 있다는 것을 [6절 장애 조치](#6-장애-조치에서-사라지는-쓰기)의 (2) 네트워크를 뗀 장면에서 본다.

**실험 준비.** `-Pscenario=lag`는 먼저 처음 모양(마스터에 레플리카 둘이 붙어 있고 데이터는 빈 상태)으로 되돌린다. 위의 `INFO replication`이 그 직후의 (1)이고, `←` 뒤는 이 노트가 붙인 표시다. 아래 예측의 (a)는 키 `lag:0` ~ `lag:999`, (b)는 `race:0` ~ `race:999`에 쓰고 replica1에서 읽는다. (c)는 replica1에 `DEBUG SLEEP 3`을 보내고 0.1초 뒤 마스터에 `slow:0` ~ `slow:99`를 쓴다. 1.5초 더 기다려 마스터의 `INFO replication`을 본 뒤 replica2와 replica1에 `slow:99`를 묻는다. replica1에 묻는 `GET`은 `DEBUG SLEEP`을 보낸 그 연결로 보낸다. 출력 (3)의 `+n.nns`는 replica1에 `DEBUG SLEEP`을 보내기 직전부터 지난 초다.

> **예측.** (a) 마스터에 `SET`하고 **OK를 받은 뒤** 바로 replica1에서 `GET`한다. 1,000번 중 몇 번 옛 값(없음)일까? (b) OK를 기다리지 않고 바로 `GET`하면(다른 서버가 거의 같은 순간에 읽는 셈)? (c) replica1을 3초 멈춘(`DEBUG SLEEP 3`) 동안 마스터에 100번 쓰고, 멈춘 replica1에 `GET`을 보내 둔다. replica1이 깨어나서 돌려주는 값은 새 값일까?

```bash
# ReplicaLab.java · lag()
./gradlew -q redisLab -Pscenario=lag
```

<details>
<summary>답 펼치기</summary>

```text
## (2) = (a) · (b)
옛 값(없음)을 읽은 횟수 0 / 1000                                  ← (a)
OK 를 기다리지 않고 바로 replica1 에서 GET: 옛 값 911 / 1000       ← (b)
## (3) = (c) replica1 을 3초 멈추고(DEBUG SLEEP 3) 그동안 마스터에 SET 100번
+0.16s 마스터 SET 100번 — 모두 OK
+1.67s master  slave1: … offset=41314,lag=2      ← replica1 (멈춤), master_repl_offset:76836
+1.67s replica2> GET slow:99 → v99
+1.68s replica1> GET slow:99 를 보냄
+3.01s replica1 의 답 → null
+3.12s master  slave1: … offset=41314,lag=3
```

(2번째: (a) 0 / 1000, (b) 932 / 1000, (c) 같은 모양으로 replica1의 답 `null`.)

- **(a) OK를 받은 뒤 읽으면 1,000번 모두 보였다.** 같은 VM 안이라 복제가 앱의 왕복보다 빨랐다(서버 사이는 재지 않음).
- **(b) OK를 기다리지 않으면 911 · 932번이 옛 값이었다.** 이 숫자에는 `SET`이 아직 마스터에 닿지도 않은 경우가 섞여 있다. 그래도 "다른 서버가 방금 쓴 값을 레플리카에서 읽는" 모양은 이쪽이다.
- **(c) 멈춘 레플리카는 깨어나서도 옛 값을 돌려줬다.** replica1의 `offset`이 41,314에 멈추고 `lag`가 늘었다. replica2는 새 값을 줬다. replica1은 깨어나서 쌓인 `GET`을 복제보다 먼저 처리했다(**추론** — 출력으로만 봤다). 깨어난 직후에도 마스터의 기록이 41,314인 것은 레플리카가 1초마다 알리기 때문이다.

</details>

**MySQL 복제와 같은 빈칸이다.** "방금 쓴 것을 레플리카에서 읽으면 보인다"(read-your-writes)는 약속이 없다([복제 지연 노트 2-3절](../replication/concept.md#2-3-그래서-생기는-약속의-빈칸--read-your-writes)). Redis는 대개 빨리 따라오지만, 레플리카가 큰 명령(3절 큰 키)이나 메모리 부족으로 멈추면 그만큼 늦는다. 쓰고 바로 읽어야 하는 값(세션, 락, 방금 바꾼 설정)은 마스터에서 읽는다.

> **해 볼 것.** 컨테이너를 띄운 채 터미널 둘을 연다. 하나에서 `docker exec redis-lab-replica1 redis-cli DEBUG SLEEP 5`, 다른 하나에서 바로 `docker exec redis-lab-master redis-cli INFO replication`을 1초 간격으로 몇 번 친다. 어느 `slaveN` 줄의 `lag`가 늘어나는지, `offset`이 언제 따라잡는지 먼저 적고 본다.

---

## 6. 장애 조치에서 사라지는 쓰기

**장애 조치(failover)**: 마스터가 죽었을 때 레플리카 하나를 새 마스터로 올리고(승격), 나머지를 그쪽에 붙이고, 앱이 새 마스터로 가게 하는 일이다. 승격 명령은 `REPLICAOF NO ONE`이다. 운영에서는 보통 **Sentinel**(Redis를 지켜보다 이 일을 자동으로 하는 프로세스)이나 관리형 서비스가 한다. 이 절은 Sentinel 없이 손으로 승격해서, 승격이 **무엇을 잃을 수 있는지**만 본다.

이 실험의 Redis는 **영속화(RDB · AOF — 메모리의 데이터를 디스크 파일로 남기는 두 방식)를 껐다.** 꺼진 Redis가 다시 뜨면 빈 채로 뜬다.

**실험 준비.** `-Pscenario=failover`는 장면 (1) · (1b) · (2) · (3)마다 5절과 같은 처음 모양(마스터 + 레플리카 둘, 빈 데이터)으로 되돌리고 시작한다. 마스터에 쓰는 것은 Lettuce 연결이고, 레플리카를 들여다보고 승격하는 것은 컨테이너 안 `redis-cli`(`docker exec`)다. (1) · (1b)는 키 `fo:0` ~ `fo:9999`를 답을 기다리지 않고 이어 보낸 뒤 OK를 모은다. (2)는 레플리카 둘을 떼고 0.2초 뒤에 쓰고, 마스터를 죽인 다음 네트워크를 다시 붙이고 0.5초 뒤 replica1을 본다. (3)은 레플리카 둘에 `DEBUG SLEEP 3`을 보내고 0.1초 뒤에 쓴다. `order:1` · `order:2`는 결제처럼 잃으면 안 되는 쓰기로 보이게 붙인 키 이름일 뿐이다.

**출력 읽는 법.** `master>` · `replica1>`로 시작하는 줄은 그 Redis에 친 명령과 `→` 뒤의 답이다. 들여 쓴 `master` · `replica1` 줄은 그 Redis의 `INFO replication`에서 고른 줄이다.

> **예측.** 셋 중 승격한 replica1에 쓰기가 **남아 있는** 것을 고른다.
> (1) 마스터에 `SET` 10,000번(OK를 다 받음) → `docker kill` → replica1 승격. (1b)는 쓰기 10,000번을 보내고 같은 연결로 곧바로 `DEBUG SEGFAULT`(마스터가 스스로 죽는 명령)를 이어 보냈다.
> (2) 레플리카 둘의 **네트워크를 뗀 뒤**(`docker network disconnect`) `SET order:1 paid` → OK → 마스터를 죽이고 네트워크를 다시 붙여 replica1 승격
> (3) 레플리카 둘을 **3초 멈춘 동안**(`DEBUG SLEEP 3`) `SET order:2 paid` → OK → 마스터를 죽이고, 깨어난 replica1 승격

```bash
# ReplicaLab.java · failover()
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

- **(1) 이 맥에서는 그냥 죽여서 잃지 않았다.** `docker kill`은 명령 자체가 248 · 318ms 걸려서, 마스터는 OK를 다 준 뒤 **수백 ms 뒤에** 죽었다. 마지막 쓰기 바로 뒤에 죽인 것은 (1b)다. `DEBUG SEGFAULT`로 죽여도 OK를 받은 쓰기 중 레플리카에 없는 것이 0개였다. 프로세스만 죽은 경우에는 운영체제가 이미 받아 둔 복제 바이트를 소켓을 닫으며 마저 내보낸다고 본다(**추론**). 머신이 꺼지거나 네트워크가 끊긴 장애는 (2)에 가깝다.
- **(2) 네트워크가 끊긴 동안의 쓰기는 사라졌다.** 마스터는 OK를 주고 자기에게는 `paid`가 있었다. `connected_slaves:2` — 마스터는 레플리카가 떨어진 줄 몰랐다(끊긴 것을 알아채는 기준 `repl-timeout`이 60초다, 실측 `CONFIG GET`). replica1도 `master_link_status:up`이라고 믿고 있었다. replica1의 `slave_repl_offset:0`은 이 장면 직전에 마스터를 새로 띄워 오프셋이 0부터 시작했고, 레플리카가 붙자마자 네트워크를 뗐기 때문이다. 승격한 replica1에는 `order:1`이 없었다. **클라이언트는 성공을 받았는데 값이 사라졌다.**
- **(3) 멈춘 레플리카는 쓰기를 살렸다.** 보낸 바이트가 운영체제의 수신 버퍼에 쌓였다가 깨어나서 적용됐다고 본다(**추론**). 레플리카가 느린 것과 닿지 못하는 것은 다르다.

</details>

### 6-1. 옛 마스터가 다시 뜨면

**실험 준비.** 6절 장면 (1)의 뒷부분이다. replica1을 승격한 뒤 옛 마스터를 `docker start`로 다시 띄우고, replica2의 `DBSIZE`를 0.5초마다(최대 30초) 묻는다. 출력의 `+ 0.2s`는 옛 마스터를 다시 띄운 때부터 지난 초다.

> **예측.** 6절 (1)에서 replica1을 승격한 뒤, replica2는 그대로 옛 마스터를 따르게 두었다. 그리고 영속화를 끈 옛 마스터를 다시 띄웠다. 옛 마스터의 `DBSIZE`는? 몇 초 뒤 replica2의 `DBSIZE`는 10,000일까?

<details>
<summary>답 펼치기</summary>

```text
master  > DBSIZE → (integer) 0
   + 0.2s replica2> DBSIZE → 10000
   + 5.5s replica2> DBSIZE → 0
replica2  master_host:redis-lab-master
          master_link_status:up
```

(2번째는 +6.5s에 0이 됐다.)

**replica2가 빈 마스터를 따라 5 ~ 7초 만에 10,000개를 모두 지웠다.** 레플리카는 마스터와 똑같아지는 것이 일이다. 마스터가 비어 있으면 비어 있는 것을 베낀다.

</details>

Redis 문서(Replication의 "Safety of replication when master has persistence turned off")가 바로 이 장면을 경고한다. **영속화를 끈 마스터는 자동으로 다시 뜨게 두지 않는다.** Docker의 `restart: always`, 쿠버네티스의 파드 재시작이 그런 자동 재시작이다. Sentinel이 있어도 마찬가지다. 마스터가 Sentinel이 알아채기 전에 빈 채로 다시 뜨면, 레플리카는 장애 조치 없이 그 빈 마스터를 베낀다(**문서**, Sentinel로는 재지 않았다).

Sentinel이 하는 일은 [건너뛰어도 되는 것](#11-핵심-정리--지금은-건너뛰어도-되는-것)에 두었다. 기억할 것은 하나다. Redis 문서는 **비동기 복제와 Sentinel이 OK를 받은 쓰기가 살아남는다고 보장하지 않는다**고 적는다. 6절 (2) 네트워크를 뗀 장면이 그 경우다.

---

## 7. WAIT — 레플리카 몇 대를 기다리나

`WAIT numreplicas timeout`은 **이 연결이 앞서 한 쓰기를** 레플리카 몇 대가 받았다고 알릴 때까지 기다린다. `numreplicas`대가 알리거나 `timeout`(ms)이 지나면, 그때까지 알린 **수**를 돌려준다. 쓰기의 OK는 이미 나간 뒤에 따로 묻는 명령이다.

**실험 준비.** `-Pscenario=wait`도 처음 모양에서 시작하고, 마스터에 연결을 둘(쓰고 `WAIT`하는 연결, (3)에서 끼어드는 "다른 클라이언트") 연다. 출력의 장면 (1)은 `w:0` ~ `w:99`를 쓸 때마다 `WAIT 2 1000`을 한다. (2)는 replica1에 `DEBUG SLEEP 3`을 보내고 0.1초 뒤 `w:a`를 쓴 다음 `WAIT 2 1000` · `WAIT 1 1000`을 차례로 한다. (3)은 둘 다 재우고 `w:b`를 쓴 뒤 `WAIT 1 1000`을 하고, 다른 클라이언트가 그 0.2초쯤 뒤 `GET w:b`를 한다. (4)는 처음 모양으로 되돌린 뒤 replica2만 네트워크에서 떼고 `w:c`를 쓴다. 출력의 `(1060ms)`는 그 `WAIT`이 걸린 시간, `{2=100}`은 돌려받은 값별 횟수(2가 100번)다.

> **예측.** (1) 평소에 `SET` 뒤 `WAIT 2 1000`은 몇 ms 걸리고 무엇을 돌려줄까? (2) replica1만 멈춘 동안 `WAIT 2 1000`과 `WAIT 1 1000`은? (3) 둘 다 멈춘 동안 `SET w:b paid` 뒤 `WAIT 1 1000`이 0을 돌려줬다. 그 사이 **다른 클라이언트**가 마스터에서 `GET w:b`를 하면 보일까? WAIT가 끝난 뒤 `w:b`는 마스터에 남아 있을까? (4) **replica2를 네트워크에서 뗀 상태**에서 `SET w:c paid` 뒤 `WAIT 1 1000`이 1을 돌려줬다(replica1이 받았다). 마스터를 죽이고 replica2를 승격하면 `w:c`는?

```bash
# ReplicaLab.java · waitScenario()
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

(2번째: (1) p50 0.84ms · max 5.48ms, 100번 모두 2. (2) 1,098ms · 1ms. (3) 1,030ms, 나머지 같음. (4) 같음.)

- **(1) 평소에는 1ms 안팎으로 2를 돌려줬다.** 같은 VM 안이라 싸다(서버 사이 왕복은 재지 않음).
- **(2) 못 채우면 timeout을 다 기다리고 채운 만큼만 돌려줬다**(1,060 · 1,098ms 뒤 1). 예외가 아니다. **돌려받은 수를 코드가 직접 확인해야 한다.**
- **(3) WAIT가 0을 돌려줘도 쓰기는 마스터에 그대로 있었고, 기다리는 동안 다른 클라이언트도 이미 읽었다.** WAIT는 쓰기를 미루지도 되돌리지도 않는다. 0을 "실패"로 처리하면 값은 남았는데 사용자는 실패를 본다.
- **(4) WAIT 1 → 1이어도, 받지 않은 레플리카를 승격하면 사라졌다.** WAIT는 "몇 대가 받았나"만 말하고, 장애 조치가 그 레플리카를 고른다는 약속은 없다.

</details>

**WAIT는 강한 일관성이 아니다.** Redis 문서([WAIT](https://redis.io/docs/latest/commands/wait/))도 WAIT가 Redis를 강한 일관성 저장소로 만들지 않으며, 여러 레플리카가 받은 쓰기도 장애 조치에서 잃을 수 있다고 적는다. WAIT가 주는 것은 "이 쓰기를 레플리카 N대가 받았다"는 **보고**다.

> **해 볼 것.** `docker exec -it redis-lab-master redis-cli`로 들어가 `SET t 1` 뒤 `WAIT 1 100`을 친다. 다른 터미널에서 `docker exec redis-lab-replica1 redis-cli DEBUG SLEEP 3`과 `… replica2 … DEBUG SLEEP 3`을 보내 놓고 다시 `SET t 2` · `WAIT 1 100`. 무엇이 돌아올지, 몇 ms 걸릴지 먼저 적는다.

### 7-1. 끊긴 마스터가 쓰기를 거절하게 — `min-replicas-to-write`

[6절 장애 조치](#6-장애-조치에서-사라지는-쓰기)의 (2) 네트워크를 뗀 장면에서 마스터는 레플리카가 끊긴 줄 모르고 계속 OK를 줬다. `min-replicas-to-write N` · `min-replicas-max-lag M`을 걸면, 마지막 알림이 M초 안인 레플리카가 N대보다 적을 때 마스터가 쓰기를 거절한다.

**실험 준비.** 7절 `-Pscenario=wait`의 마지막 장면 (5)다. 처음 모양으로 되돌린 마스터에 `CONFIG SET`으로 두 값을 걸고, 레플리카 둘을 네트워크에서 뗀 뒤 `mr:0`부터 1초마다 쓴다. 출력은 첫 쓰기와 5번째마다, 그리고 처음 거절된 쓰기만 찍는다. `+ n.ns`는 네트워크를 뗀 때부터 지난 초다.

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
          slave0: … state=online,offset=0,lag=12
          slave1: … state=online,offset=0,lag=12
```

(2번째는 +11.2초에 거절, OK 11개.)

**끊기고 11 ~ 12초 동안은 OK를 줬다.** `lag`이 10초를 넘은 뒤에야 거절했다. 잃을 수 있는 창을 "끝없이"에서 "약 10초"로 줄일 뿐 없애지는 않는다. 대신 레플리카가 다 죽으면 마스터가 쓰기를 못 받는다. 잃는 쪽과 멈추는 쪽 중 하나를 고르는 설정이다. (`offset=0`은 6절 (2) 네트워크를 뗀 장면의 `slave_repl_offset:0`과 같은 이유다. 마스터를 새로 띄우고 레플리카가 붙자마자 뗐다.)

</details>

> **해 볼 것.** `min-replicas-max-lag`을 5로 바꾸면 몇 초쯤, 몇 번째 쓰기에서 거절될지 적는다. `src/redis`의 `ReplicaLab.java` · `waitScenario()` 장면 (5)에서 `min-replicas-max-lag`의 `"10"`을 `"5"`로 바꿔 돌려 맞춰 보고, 끝나면 `git restore`로 되돌린다.

---

## 8. 메모리가 차면

`maxmemory`에 닿았을 때의 동작은 [캐시 노트 10-2절 실제 Redis — maxmemory와 정책](../cache/concept.md#10-2-실제-redis--maxmemory와-정책)이 쟀다. 기본 정책 `noeviction`에서는 쓰기가 `OOM command not allowed when used memory > 'maxmemory'.`로 실패하고, `@Cacheable`이면 그 요청이 실패한다. 이 노트는 다시 재지 않았다.

- **정책은 먼저 확인한다.** 관리형 Redis는 기본 정책이 `noeviction`이 아닐 수 있다. `CONFIG GET maxmemory-policy`(관리형이면 파라미터 그룹)로 본다.
- **캐시가 아닌 것(세션, 락)을 같은 Redis에 두면 이 선택이 어려워진다.** `allkeys-` 정책은 세션도 지운다. `volatile-` 정책도 TTL이 있는 세션 · 락 키는 지운다. 캐시와 잃으면 안 되는 것은 Redis를 나누는 편이 낫다(**추론**).

---

## 9. 운영에서 확인할 것

대응 순서: **무엇이 느린가**(`SLOWLOG` · `INFO commandstats`) → **무엇이 큰가**(`--bigkeys` · `--memkeys`) → **앱 쪽인가**(타임아웃 로그 · 커넥션) → **복제 · 장애 조치인가**(`INFO replication` · Sentinel 로그).

| 증상 | 먼저 볼 것 | 설정 · 고칠 곳 |
| --- | --- | --- |
| Redis 지연이 튄다. 여러 서버가 동시에 느리다 | `SLOWLOG GET 10` (2-1절) · `INFO commandstats`(명령별 호출 수 · 평균 µs) · `LATENCY LATEST` | `KEYS` → `SCAN`. `latency-monitor-threshold`를 켜 둔다 |
| 특정 API 뒤에 Redis가 1초씩 멈춘다 · 큰 키를 지워야 한다 | `redis-cli --bigkeys` · `--memkeys` · `MEMORY USAGE 키`(기본 표본) | 키 쪼개기 · `HMGET` · `HSCAN` · `LTRIM`. 지울 땐 `UNLINK`나 `lazyfree-lazy-user-del yes`. TTL은 커지지 않게 하는 용도이고, 이미 큰 키의 만료도 메인 스레드가 지운다 (3절) |
| 앱 로그에 `QueryTimeoutException` · `RedisCommandTimeoutException`, 또는 한 API가 느리면 다른 Redis 호출도 느리다 | 같은 시각의 `SLOWLOG GET`. **비어 있으면** 네트워크 · 연결 쪽(장애 조치 직후, 반쯤 열린 연결)을 본다. 그 API의 응답 크기 | `spring.data.redis.timeout`. 재시도는 같은 쓰기를 두 번 할 수 있다. 공유 커넥션의 큰 명령을 없앤다 (4절) |
| 레플리카에서 읽은 값이 옛 값이다 | `INFO replication`의 `master_repl_offset`과 `slaveN offset` · `lag` | 쓰고 바로 읽는 값은 마스터에서 (5절) |
| 장애 조치 뒤 성공했던 쓰기가 없다 | 장애 전후의 복제 지연 지표(모니터링) · Sentinel 로그(`+sdown` · `+odown` · `+switch-master`) · 관리형 서비스의 이벤트 기록 | **잃으면 안 되는 쓰기는 원본을 DB에 둔다**(Redis에만 두지 않는다). `min-replicas-to-write` · `WAIT` 확인은 잃는 창을 줄일 뿐이다 (6 · 7절) |
| 마스터 재시작 뒤 레플리카까지 비었다 | 마스터의 `DBSIZE` · 레플리카의 `master_host` | 영속화를 끈 마스터는 자동 재시작하지 않는다 — Sentinel이 있어도 (6-1절) |
| 쓰기가 `OOM command not allowed` | `INFO memory` · `CONFIG GET maxmemory-policy` | 캐시 노트 10-2절, 8절 |

관리형 Redis는 `CONFIG SET`이 막혀 있는 경우가 많다. 설정은 파라미터 그룹 같은 서비스 쪽 설정에서 바꾼다.

---

## 10. 할 수 있다 · PR에서 물어볼 것

이 노트를 끝내면 손으로 할 수 있는 것. 명령과 출력은 [runbook.md](runbook.md)에 있다.

- [ ] **노트를 닫고** 개발 Redis에서 `SLOWLOG GET`을 읽고, 세 번째 칸이 무엇의 시간인지(실행 시간, 전송 · 대기 제외) 말한다. 2절에서 앱이 잰 854ms와 `SLOWLOG`의 232ms가 왜 다른지 설명한다.
- [ ] `-Pscenario=bigkey` 출력에서 `HGETALL` · `DEL big:hash` · `UNLINK` · `DEL big:list`의 옆 `GET` max를 짚고, 해시와 리스트의 `DEL`이 왜 크게 다른지 말한다.
- [ ] Spring Boot 앱의 `spring.data.redis.timeout`이 비어 있을 때 실제 타임아웃이 60초인 것을 IDE에서 `RedisProperties` · `LettuceClientConfiguration` · `RedisURI`를 열어 짚는다. 타임아웃 난 `SET`이 들어갔는지 묻는 질문에 4절 (3) 타임아웃 난 `SET`의 결과로 답한다.
- [ ] **노트를 닫고** `INFO replication` 출력 하나를 받아, 어느 레플리카가 얼마나(바이트 · 초) 뒤처졌는지 읽는다.
- [ ] "OK를 받은 쓰기가 장애 조치 뒤 사라질 수 있나?"에 6절의 (1) 그냥 죽이기 · (2) 네트워크 떼기 · (3) 멈추기로 답하고 잃는 조건을 한 줄로 말한다. `WAIT`가 0이면 값이 어디 있고 코드가 무엇을 해야 하는지도 말한다.

PR에서 이런 코드를 보면 물어볼 것.

| 코드 | 물어볼 것 |
| --- | --- |
| `redisTemplate.keys("pattern*")` · 운영 스크립트의 `KEYS` | 키가 몇 개인가? `SCAN`으로 바꿀 수 있나? `SCAN`이면 중복 · 빈 응답을 견디나, `Cursor`를 닫나 (2절) |
| `opsForHash().entries(key)` · `HGETALL` · `SMEMBERS` · `LRANGE 0 -1` | 그 키에 원소가 몇 개까지 쌓이나? 필요한 것만(`HMGET`) 읽거나 `HSCAN`으로 나누나 (3절) |
| 한 키에 끝없이 `RPUSH` · `HSET`만 하거나, 큰 키를 `delete(key)`로 지움 | 언제 줄어드나(`LTRIM` · 키 쪼개기)? 지울 땐 `unlink`나 `lazyfree-lazy-user-del`은 (3절) |
| `spring.data.redis.timeout`이 없음 | 실제로 60초다. Redis가 멈추면 요청 스레드가 60초 묶인다 (4절, 캐시 노트 9절) |
| `QueryTimeoutException`을 잡아 재시도 | 앞 명령이 이미 실행됐을 수 있다. `INCR` · `LPUSH` · 돈 · 재고면 두 번 반영되지 않나 (4절) |
| 레플리카 읽기(Lettuce `ReadFrom`)를 켬 | 쓰고 바로 읽는 흐름이 있나? 옛 값이어도 되나 (5절) |
| 결제 · 재고 · 중복 방지 키를 Redis에만 저장 | 장애 조치에서 OK를 받은 쓰기가 사라져도 되나? 원본은 DB에 있나 (6절) |
| `WAIT`을 쓰고 돌려받은 값을 안 봄 · 캐시와 세션 · 락을 같은 Redis에 | 0이 오면 어떻게 하나(값은 마스터에 있다, 7절)? `maxmemory-policy`가 세션 · 락을 지우지 않나(8절) |

---

## 11. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 1절 답 맞춰 보기)</summary>

1. `KEYS *`(키 50만 개) 동안 옆 `GET`이 최대 230 ~ 236ms 기다렸다. `SLOWLOG`의 실행 시간과 같다. `SCAN`은 31 ~ 40ms.
2. 해시 100만 `DEL` 0.35 ~ 1.23초, 리스트 100만 `DEL` 3 ~ 4ms. `UNLINK` · `lazyfree-lazy-user-del`이면 몇 ms. `HGETALL`(30MB) 1.07초, `MEMORY USAGE … SAMPLES 0` 315 · 415ms.
3. Boot 기본값은 `null`, Lettuce 기본 60초. `QueryTimeoutException` ← `RedisCommandTimeoutException`. 타임아웃 난 `SET`도 들어갔다. 큰 응답 뒤의 작은 `GET`은 같은 커넥션에서 약 2배 기다렸다.
4. 이 실험에서는 OK 뒤에 읽으면 0 / 1000(같은 VM), OK를 기다리지 않으면 911 · 932. 멈춘 레플리카는 깨어나서도 옛 값.
5. 이 맥에서 그냥 죽여서는 잃지 않았다. 네트워크가 끊긴 동안의 OK는 승격 뒤 사라졌다. 빈 옛 마스터가 다시 뜨자 레플리카도 5 ~ 7초 만에 비었다.
6. 되돌리지 않는다. 0이어도 값은 마스터에 있다. `WAIT 1` → 1이어도 받지 않은 레플리카를 승격하면 사라졌다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것 | 언제 볼까 (계기) |
| --- | --- |
| Sentinel — 지켜보기 · 알리기 · 과반(Sentinel 절반 넘게)이 동의하면 자동 장애 조치 · 마스터 주소 알려 주기(`spring.data.redis.sentinel.*`). 승격은 `replica-priority` → 복제 오프셋이 큰 것 순(**문서**, [Sentinel](https://redis.io/docs/latest/operate/oss_and_stack/management/sentinel/)) | Redis를 직접 운영하거나, 장애 조치 동안 앱이 몇 초 실패하는지 알아야 할 때 |
| Redis Cluster(키를 여러 마스터에 나눔) · 해시 슬롯 · `MOVED` → [샤딩 노트 7절](../sharding/concept.md#7-redis-cluster로-보는-실제-샤딩). 클러스터 구성이 바뀐 것을 알아채는 자동 갱신(주기 · 적응형)은 Lettuce와 Boot 모두 기본으로 꺼져 있다(소스 확인 — `spring.data.redis.lettuce.cluster.refresh.period` · `.adaptive`, 재지 않음) | 데이터가 한 대의 메모리를 넘거나, 관리형 Redis가 클러스터 모드일 때. 장애 조치 뒤 앱이 옛 노드로 계속 갈 때 |
| 영속화(RDB · AOF), `appendfsync`, `WAITAOF`(Redis 7.2+, 디스크까지 기다리는 WAIT) | Redis에 잃으면 안 되는 것을 두기로 했을 때. 이 노트는 영속화를 끄고 쟀다 |
| Lettuce `ReadFrom`(레플리카 읽기) · 커넥션 풀(`LettucePoolingClientConfiguration`) | 레플리카로 읽기를 나누거나, 큰 명령 하나를 다른 커넥션으로 빼야 할 때(4-1절) |
| TCP keepalive · `TCP_USER_TIMEOUT`(Lettuce `SocketOptions`) | 장애 조치나 네트워크 끊김 뒤 몇 분씩 명령 타임아웃이 이어질 때. 반쯤 열린 연결을 늦게 알아채서다(재지 않음) |
| 파이프라이닝 · `MGET` → [캐시 노트 11절](../cache/concept.md#11-redis-명령의-값--redis는-빠르다의-범위) | 목록 화면에서 키마다 `GET`을 따로 부를 때 |
| `CLIENT SETNAME` · `CLIENT LIST`(출력 버퍼). 일반 클라이언트의 출력 버퍼 한도는 기본으로 없다(`normal 0 0 0`) | 어느 서버의 명령인지 모를 때, 큰 응답으로 Redis 메모리가 튈 때 |
| 인코딩(listpack · hashtable · quicklist)과 경계(`hash-max-listpack-entries`) | 같은 원소 수인데 메모리 · 지우는 시간이 왜 다른지 더 알고 싶을 때(3절) |
| `repl-backlog-size`와 부분 재동기화 · RDB 저장의 `fork` 지연(`LATENCY`의 `fork` 사건) | 레플리카가 붙을 때마다 전체 복사가 일어나거나, 저장할 때마다 Redis가 멈출 때 |

**이 노트가 확인하지 못한 것**

- **실제 네트워크 · 머신 장애.** 마스터 · 레플리카 · 앱이 한 맥의 VM 안이다. 서버 사이 왕복이 있으면 5절 (a) OK 뒤 읽기의 "0번"과 7절 WAIT의 1ms가 달라진다. 전원이 나가거나 가용 영역(AZ)이 통째로 끊기는 장애는 6절 (2)의 네트워크 떼기로만 흉내 냈다.
- **Sentinel · 관리형 Redis.** 장애 조치는 손으로 승격했다.
- **레플리카가 깨어난 뒤의 처리 순서.** 5절 (c)의 "GET 먼저, 복제 나중"은 출력으로만 봤다. 6절 (1)(3)의 운영체제 버퍼 이야기도 추론이다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 단서(확인한 것과 소스 · 문서 · 추론)
- 실험 코드: [`src/redis/java/com/example/demo/notes/redis/`](../../../src/redis/java/com/example/demo/notes/redis/README.md)
- Redis 문서: [Replication](https://redis.io/docs/latest/operate/oss_and_stack/management/replication/) · [Sentinel](https://redis.io/docs/latest/operate/oss_and_stack/management/sentinel/) · [WAIT](https://redis.io/docs/latest/commands/wait/) · [SCAN](https://redis.io/docs/latest/commands/scan/) · [SLOWLOG](https://redis.io/docs/latest/commands/slowlog/) · [LATENCY](https://redis.io/docs/latest/operate/oss_and_stack/management/optimization/latency-monitor/) · [UNLINK](https://redis.io/docs/latest/commands/unlink/)

**이전 / 다음**

- 이전(부모로 돌아가기): [캐시](../cache/concept.md) — `@Cacheable` · Redis 장애 · 교체 정책 · 명령 비용. 이 노트가 갈라져 나온 곳
- 관련: [복제 지연](../replication/concept.md) — MySQL에서 같은 빈칸(read-your-writes · 세미 동기) · [샤딩](../sharding/concept.md) — Redis Cluster
