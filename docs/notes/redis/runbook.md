# Redis를 하나 더 알 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-26 오후(16:36 ~ 16:44, 검토 뒤 다시 잰 ③은 17:05)에 이 맥에서 얻은 출력이다. 시나리오마다 명령을 2번 돌렸다. 아래는 1번째 출력이고, 2번째에서 달라진 줄은 각 절 끝에 적었다. 원본 두 벌은 그대로 옮겼다(줄인 곳 없음).

**잴 때 같은 맥에서 다른 실험(MySQL · Kafka 컨테이너)이 돌고 있었다.** 출력 첫 줄의 "맥 부하(1분 평균)"가 5.2 ~ 15.9다. ms 값은 이 부하에 흔들린다.

## 목차

- [준비](#준비)
- [명령과 옵션](#명령과-옵션)
- [① 한 스레드 — slow](#-한-스레드--slow)
- [② 큰 키 — bigkey](#-큰-키--bigkey)
- [③ 타임아웃과 커넥션 — timeout](#-타임아웃과-커넥션--timeout)
- [④ 비동기 복제 — lag](#-비동기-복제--lag)
- [⑤ 장애 조치 — failover](#-장애-조치--failover)
- [⑥ WAIT — wait](#-wait--wait)
- [단서 — 확인한 것과 소스 · 문서 · 추론](#단서--확인한-것과-소스--문서--추론)

## 준비

- 새로 받은 것은 없다. `spring-boot-starter-data-redis`(Spring Data Redis 3.5.12 · Lettuce 6.6.0)는 캐시 노트의 소스 세트(`src/cache`)가 받아 둔 것이고, Gradle `--offline`으로 빌드 · 실행했다. 이 노트의 소스 세트 `redis`(`src/redis`)에만 넣었다. 레포 앱(`DemoApplication`)과 기본 `./gradlew test`에는 들어가지 않는다.
- Docker 이미지는 이미 있던 `redis:7-alpine`(Redis 7.4.9)이다.
- 컨테이너 넷을 `docs/notes/redis/lab.sh`로 띄운다. 모두 `127.0.0.1`에만 열린다(8080은 쓰지 않는다).

| 컨테이너 | 주소 | 쓰는 시나리오 |
| --- | --- | --- |
| `redis-lab-solo` | 18390 | slow · bigkey · timeout |
| `redis-lab-master` | 18391 | lag · failover · wait |
| `redis-lab-replica1` · `redis-lab-replica2` | 18392 · 18393 (네트워크 `redis-lab-net`으로 마스터를 따른다) | 같음 |

- 영속화는 끄고(`--save '' --appendonly no`), 실험용으로 `--enable-debug-command yes`를 켰다(`DEBUG SLEEP` · `DEBUG POPULATE` · `DEBUG SEGFAULT`). **운영 Redis에서는 켜지 않는다.**
- `failover` · `wait`는 실험 중에 `docker kill` · `docker start` · `docker network disconnect/connect`를 부르고, 장면마다 처음 모양(마스터 하나 + 레플리카 둘, 빈 데이터)으로 되돌린다(`ReplicaLab.reset`).
- **`reset`이 멈출 수 있다.** 사실 검토자가 돌렸을 때 2번 중 1번, 레플리카가 `state=wait_bgsave`에서 60초 넘게 붙지 않아 예외로 끝났다. 원인은 확인하지 않았다. 그 뒤 `reset`이 15초마다 `REPLICAOF`를 다시 보내게 고쳤고(출력에 `(reset: … 다시 보냄)` 줄이 찍힌다), 90초가 지나도 안 붙으면 예외로 끝난다. 그때는 `lab.sh down` · `up` 뒤 다시 돌린다. 고친 뒤 `failover` · `wait`를 한 번씩 다시 돌렸다(17:15 무렵, 원본은 노트 밖 scratchpad). `failover` (2) → (3) 사이의 `reset`에서 다시 보냄 줄이 4번 찍힌 뒤(약 60초) 붙었고, 두 시나리오 모두 결론(`order:1` nil · `order:2` paid · replica2가 +6.7s에 0 · `{2=100}` · `w:c` nil · +12.1s `NOREPLICAS`)이 위와 같았다. 위 출력은 고치기 전 코드다.
- 웹 서버는 띄우지 않는다. `timeout`은 웹 없는 Spring Boot 컨텍스트를 띄운다.
- 명령은 레포 루트에서 친다. Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙).

```bash
sh docs/notes/redis/lab.sh up
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q redisLab -Pscenario=slow
sh docs/notes/redis/lab.sh down     # 다 끝나면
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 아래에서는 짧게 `./gradlew -q redisLab ...`으로 적는다.

## 명령과 옵션

```bash
./gradlew -q redisLab -Pscenario=slow      # 2절 KEYS · DEBUG SLEEP · SCAN, SLOWLOG · LATENCY
./gradlew -q redisLab -Pscenario=bigkey    # 3절 MEMORY USAGE · --bigkeys · HGETALL · DEL · UNLINK
./gradlew -q redisLab -Pscenario=timeout   # 4절 기본 타임아웃 · 예외 · 타임아웃 뒤의 SET · 공유 커넥션
./gradlew -q redisLab -Pscenario=lag       # 5절 INFO replication · 쓰고 바로 읽기 · 멈춘 레플리카
./gradlew -q redisLab -Pscenario=failover  # 6절 죽이기 · 네트워크 끊김 · 멈춤 · 옛 마스터 재시작
./gradlew -q redisLab -Pscenario=wait      # 7절 WAIT · min-replicas-to-write
./gradlew -q redisLab -Pscenario=slow -Pargs='--redis.keys=1000000'     # 키 수 (기본 500000)
./gradlew -q redisLab -Pscenario=bigkey -Pargs='--redis.fields=200000'  # 큰 키 원소 수 (기본 1000000, timeout 도)
```

옆 연결의 탐침(`Probe`)은 1ms마다 `GET probe`를 보낸다. 앞 `GET`의 답을 기다리지 않고(열린 루프), 지연은 보냈어야 할 시각부터 잰다. "옆 GET n개"는 일을 시작한 때부터 끝난 때까지 보내기로 한 `GET`이다.

## ① 한 스레드 — slow

```text
# 실행 2026-12-26 16:36:42 · scenario=slow · 맥 부하(1분 평균) 5.5
## (0) 설정 기본값 (CONFIG GET)
slowlog-log-slower-than = 10000
slowlog-max-len = 128
latency-monitor-threshold = 0
## (1) 키 500,000개를 넣었다 (DEBUG POPULATE 902ms) · DBSIZE 500,000
## (2) 옆 연결에서 1ms마다 GET (열린 루프) — 일하는 동안 보낸 GET 의 지연
   (latency-monitor-threshold 를 50ms 로 켜고, SLOWLOG 를 비운 뒤)
아무것도 안 함 (1초)            걸린   1007.26ms · 옆 GET 1,008개  p50     0.79ms  max     2.46ms
   KEYS 가 돌려준 키 500,001개
KEYS *                   걸린    854.14ms · 옆 GET   854개  p50     1.77ms  max   235.54ms
DEBUG SLEEP 0.3          걸린    302.33ms · 옆 GET   302개  p50   151.00ms  max   301.60ms
   SCAN 500번 호출 · 키 500,001개 · 한 번의 최대 40.38ms
SCAN COUNT 1000 끝까지      걸린    866.08ms · 옆 GET   866개  p50     0.90ms  max    39.97ms
## (3) redis-cli SLOWLOG GET 3  (id · 시각 · 걸린 µs · 명령 · 클라이언트 · 이름)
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
   5) "192.168.215.1:48962"
   6) ""
## (4) redis-cli SLOWLOG LEN
(integer) 2
## (5) redis-cli LATENCY LATEST  (이벤트 · 마지막 시각 · 마지막 ms · 최대 ms)
1) 1) "command"
   2) (integer) 1798270608
   3) (integer) 300
   4) (integer) 300
```

2번째에서 달라진 것: 실행 시각 · 부하(5.5), `DEBUG POPULATE` 758ms, 각 줄의 ms(`KEYS` 952.96ms · 옆 max 230.55ms, `DEBUG SLEEP` 옆 max 302.96ms, `SCAN` 1292.11ms · 한 번 최대 81.32ms · 옆 max 31.40ms), `SLOWLOG`의 번호 · 시각 · µs · 주소, 그리고 `SCAN 0 COUNT 1000`(16,871µs)이 하나 더 남아 `SLOWLOG LEN`이 3이었다. `LATENCY LATEST`는 시각만 달랐다(최대 300).

## ② 큰 키 — bigkey

```text
# 실행 2026-12-26 16:37:05 · scenario=bigkey · 맥 부하(1분 평균) 6.7
## (0) 작은 키 10,000개 + 해시 big:hash 필드 1,000,000개 (HSET 1,000개씩, 4314ms)
       리스트 big:list 원소 1,000,000개 (RPUSH 1,000개씩, 1353ms)
## (1) 크기 재기
HLEN big:hash = 1,000,000 · LLEN big:list = 1,000,000
MEMORY USAGE big:hash 기본(SAMPLES 5)    64,388,720 B   2.58ms · SAMPLES 0    64,388,720 B  314.82ms
MEMORY USAGE big:list 기본(SAMPLES 5)    11,080,368 B   1.06ms · SAMPLES 0    11,080,368 B    0.90ms
MEMORY USAGE small:1  기본(SAMPLES 5)            72 B   0.80ms · SAMPLES 0            72 B    0.98ms
## (2) redis-cli --bigkeys (요약 부분만)
-------- summary -------
Sampled 10003 keys in the keyspace!
Total key length in bytes is 98911 (avg len 9.89)
Biggest   list found "big:list" has 1000000 items
Biggest   hash found "big:hash" has 1000000 fields
Biggest string found "small:9691" has 10 bytes
1 lists with 1000000 items (00.01% of keys, avg size 1000000.00)
1 hashs with 1000000 fields (00.01% of keys, avg size 1000000.00)
0 streams with 0 entries (00.00% of keys, avg size 0.00)
10001 strings with 98891 bytes (99.98% of keys, avg size 9.89)
0 sets with 0 members (00.00% of keys, avg size 0.00)
0 zsets with 0 members (00.00% of keys, avg size 0.00)
## (3) 통째로 읽기 — 옆 연결은 1ms마다 GET
   필드 1,000,000개 · 응답 30,019,974 바이트 (INFO total_net_output_bytes 차이) · 받는 쪽 2585ms
HGETALL big:hash         걸린   2604.67ms · 옆 GET 2,604개  p50    39.20ms  max  1076.72ms
   HSCAN 1,000번 호출 · 필드 1,000,000개
HSCAN COUNT 1000 끝까지     걸린   2586.67ms · 옆 GET 2,587개  p50     1.19ms  max    35.00ms
LRANGE big:list 0 99     걸린      9.25ms · 옆 GET     9개  p50     1.22ms  max     1.71ms
## (4) 지우기 — 지운 연결이 받은 시간 · 옆 GET
lazyfree-lazy-user-del = no
DEL big:hash             걸린   1233.71ms · 옆 GET 1,234개  p50   615.49ms  max  1231.53ms
   lazyfreed_objects +0 (뒤 스레드가 풀어 준 객체 수)
UNLINK big:hash          걸린     28.80ms · 옆 GET    29개  p50     1.83ms  max    13.68ms
   lazyfreed_objects +0 (뒤 스레드가 풀어 준 객체 수)
DEL(lazyfree) big:hash   걸린      3.83ms · 옆 GET     4개  p50     0.73ms  max     2.32ms
   lazyfreed_objects +0 (뒤 스레드가 풀어 준 객체 수)
DEL big:list             걸린      3.18ms · 옆 GET     3개  p50     1.69ms  max     2.69ms
   lazyfreed_objects +1 (뒤 스레드가 풀어 준 객체 수)
UNLINK big:list          걸린      4.06ms · 옆 GET     4개  p50     0.61ms  max     0.90ms
   lazyfreed_objects +1 (뒤 스레드가 풀어 준 객체 수)
DEL(lazyfree) big:list   걸린      0.81ms · 옆 GET     0개  p50      NaNms  max      NaNms
   lazyfreed_objects +1 (뒤 스레드가 풀어 준 객체 수)
## (5) (3) 부터 SLOWLOG 에 남은 것 — Redis 안에서 걸린 시간 (10ms 넘은 명령만)
   1,067,567 µs  HGETALL big:hash
   1,227,328 µs  DEL big:hash
      18,051 µs  HSET big:hash f:0188000
      12,385 µs  HSET big:hash f:0262000
      22,134 µs  HSET big:hash f:0271000
      14,577 µs  HSET big:hash f:0524000
      12,596 µs  HSET big:hash f:0525000
      15,623 µs  HSET big:hash f:0795000
     126,636 µs  HSET big:hash f:0851000
      35,638 µs  HSET big:hash f:0852000
      14,462 µs  HSET big:hash f:0853000
      16,844 µs  HSET big:hash f:0854000
      27,882 µs  HSET big:hash f:0856000
      18,716 µs  HSET big:hash f:0857000
      12,838 µs  HSET big:hash f:0866000
      11,758 µs  UNLINK big:hash
      25,212 µs  HSET big:hash f:0185000
      19,087 µs  HSET big:hash f:0524000
      23,012 µs  HSET big:hash f:0525000
     143,547 µs  HSET big:hash f:0526000
      46,284 µs  HSET big:hash f:0527000
      14,782 µs  HSET big:hash f:0535000
      21,673 µs  HSET big:hash f:0836000
      11,136 µs  RPUSH big:list v:0645000
```

2번째에서 달라진 것: 부하 9.7, 만드는 시간, `SAMPLES 0` 414.53ms, `HGETALL` 응답 30,041,408바이트(INFO 호출 자체의 바이트가 섞여 회차마다 조금 다르다) · 받는 쪽 5,617ms · 옆 max 1,114.61ms, `HSCAN` 11,238ms · 옆 max 443.59ms, `DEL big:hash` 354.58ms · 옆 max 353.95ms, `UNLINK big:hash` 12.09ms · 옆 max 2.31ms, `DEL(lazyfree) big:hash` 1.50ms, 리스트 셋은 1.52 ~ 6.74ms. (5)는 `HSCAN` 32번(10 ~ 95ms)과 `DEL big:hash` 353,250µs, 다시 만들 때의 `HSET` · `RPUSH` 17줄로 50줄이 찼다. 코드가 `SLOWLOG GET 50`만 꺼내서 가장 오래된 `HGETALL` 줄은 잘렸다. `--bigkeys` 요약은 글자까지 같았다.

`lazyfreed_objects`(뒤 스레드가 풀어 준 객체 수) 줄은 지우고 200ms 뒤에 읽었다. 해시에서 +0이 나온 것은 그때 아직 뒤 스레드가 풀고 있었기 때문으로 본다(**추론**, `lazyfree_pending_objects`를 따라가며 재지 않았다). 노트 본문은 이 줄에 기대지 않는다. `DEL(lazyfree) big:list`의 `옆 GET 0개`는 일이 1ms보다 짧아 그사이 보내기로 한 `GET`이 없었다는 뜻이다.

## ③ 타임아웃과 커넥션 — timeout

검토 뒤(17:05 · 17:05) (5)에 **다른 커넥션 대조**를 넣어 다시 2번 돌렸다. 노트 4절은 이 두 번을 쓴다. 아래가 그 1번째다.

```text
# 실행 2026-12-26 17:05:06 · scenario=timeout · 맥 부하(1분 평균) 5.2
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
## (4) 큰 응답 뒤의 작은 GET — 해시 필드 1,000,000개를 HGETALL 하는 동안
   (timeout=10s. 옆 스레드는 GET probe 를 하나씩 — 앞 GET 이 끝나고 2ms 쉰 뒤 다음)
같은 커넥션: 큰 쪽 1579ms (필드 1,000,000개) · 작은 GET 176번 max 1129ms · 실패 0
다른 커넥션: 큰 쪽 1371ms (필드 1,000,000개) · 작은 GET 304번 max 544ms · 실패 0
   (비교: 큰 응답 대신 Redis 가 0.3초 멈추면 — DEBUG SLEEP 0.3 은 또 다른 연결에서)
같은 커넥션: 큰 쪽 305ms (끝) · 작은 GET 88번 max 302ms · 실패 0
다른 커넥션: 큰 쪽 303ms (끝) · 작은 GET 84번 max 301ms · 실패 0
## (5) timeout=500ms 에서 같은 HGETALL — 큰 쪽이 타임아웃 난 뒤 작은 GET 은 (같은 · 다른 커넥션)
같은 커넥션: 큰 쪽 507ms (QueryTimeoutException) · 작은 GET 1844번 max 509ms · 실패 2 QueryTimeoutException
   실패는 +511ms ~ +1022ms 에 끝났다 (큰 쪽을 보낸 때부터)
다른 커넥션: 큰 쪽 510ms (QueryTimeoutException) · 작은 GET 2142번 max 509ms · 실패 1 QueryTimeoutException
   실패는 +511ms ~ +511ms 에 끝났다 (큰 쪽을 보낸 때부터)
```

2번째(부하 5.3)에서 달라진 것: (2) · (3)의 ms, (4) 같은 커넥션 큰 쪽 1,417ms · 작은 `GET` 194번 max 1,069ms, 다른 커넥션 큰 쪽 1,923ms · 321번 max 576ms, `DEBUG SLEEP` 비교 max 302 · 300ms, (5) 같은 커넥션 실패 1번(+506ms) · 다른 커넥션 실패 1번(+510ms). (1)과 예외 이름 · `new`는 같았다.

**(5)의 결론이 바뀌었다.** 처음 두 번(대조 없음)에는 같은 커넥션의 작은 `GET`이 2 · 6번 실패하고 실패가 +1,020 · +3,309ms까지 이어져서 "타임아웃 난 큰 명령이 같은 커넥션을 계속 막는다"고 읽었다. 대조를 넣은 두 번에서는 다른 커넥션도 1번씩 실패했고, 같은 커넥션과 구별되지 않았다. `HGETALL`이 Redis를 약 1초 세우는 동안 보낸 `GET`이면 어느 커넥션이든 500ms를 넘는다. 처음 두 번의 긴 꼬리가 무엇이었는지는 확인하지 않았다.

처음 측정(16:38 · 16:39, 부하 14.9 · 15.9)의 1번째 원본은 이렇다.

```text
# 실행 2026-12-26 16:38:37 · scenario=timeout · 맥 부하(1분 평균) 14.9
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
## (4) 큰 응답 뒤의 작은 GET — 해시 필드 1,000,000개를 HGETALL 하는 동안
   (timeout=10s. 옆 스레드는 GET probe 를 하나씩 — 앞 GET 이 끝나고 2ms 쉰 뒤 다음)
같은 커넥션: 큰 쪽 3099ms (필드 1,000,000개) · 작은 GET 273번 max 1648ms · 실패 0
다른 커넥션: 큰 쪽 2214ms (필드 1,000,000개) · 작은 GET 402번 max 706ms · 실패 0
   (비교: 큰 응답 대신 Redis 가 0.3초 멈추면 — DEBUG SLEEP 0.3 은 또 다른 연결에서)
같은 커넥션: 큰 쪽 347ms (끝) · 작은 GET 93번 max 301ms · 실패 0
다른 커넥션: 큰 쪽 303ms (끝) · 작은 GET 86번 max 303ms · 실패 0
## (5) timeout=500ms 에서 같은 HGETALL — 큰 쪽이 타임아웃 난 뒤 같은 커넥션은
같은 커넥션: 큰 쪽 510ms (QueryTimeoutException) · 작은 GET 2091번 max 508ms · 실패 2 QueryTimeoutException
   실패는 +510ms ~ +1020ms 에 끝났다 (큰 쪽을 보낸 때부터)
```

처음 측정 2번째에서 달라진 것: 부하 15.9, (2) 530ms, (3) 527ms, (4) 같은 커넥션 큰 쪽 1,908ms · 작은 `GET` 210번 max 1,485ms, 다른 커넥션 큰 쪽 5,037ms · 592번 max 608ms, `DEBUG SLEEP` 비교 max 306 · 311ms, (5) 작은 `GET` 1,408번 max 695ms · 실패 6번 · +514ms ~ +3,309ms.

(4)(5)의 "다른 커넥션"은 따로 띄운 두 번째 Spring 컨텍스트의 `StringRedisTemplate`이다. 큰 쪽(`HGETALL`)은 두 경우 모두 첫 컨텍스트의 공유 커넥션으로 보낸다.

## ④ 비동기 복제 — lag

```text
# 실행 2026-12-26 16:40:59 · scenario=lag · 맥 부하(1분 평균) 13.7
## (1) INFO replication
master    role:master
          connected_slaves:2
          slave0:ip=192.168.158.3,port=6379,state=online,offset=796,lag=1
          slave1:ip=192.168.158.2,port=6379,state=online,offset=796,lag=0
          master_repl_offset:796
replica1  role:slave
          master_link_status:up
          slave_repl_offset:796
          slave_read_only:1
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
+3.12s master  slave0:ip=192.168.158.3,port=6379,state=online,offset=76836,lag=0
               slave1:ip=192.168.158.2,port=6379,state=online,offset=41314,lag=3
               master_repl_offset:76836
```

2번째에서 달라진 것: 부하 12.1, 오프셋 값, (2)의 "OK 를 기다리지 않고" 932 / 1000, (3)의 각 시각(±0.02s)과 replica1의 오프셋(133,629). 모양은 같았다(멈춘 레플리카의 `lag` 2 → 3, 답 `null`).

`slaveN`의 번호는 연결 순서이고 주소는 컨테이너 IP라서, 네트워크를 뗐다 붙인 뒤에는 바뀐다. 어느 줄이 replica1인지는 오프셋이 멈춘 줄로 가렸다. `INFO`는 Lettuce로 물었다(`docker exec`는 한 번에 0.2 ~ 0.3초가 걸려 시각이 밀린다).

## ⑤ 장애 조치 — failover

```text
# 실행 2026-12-26 16:41:26 · scenario=failover · 맥 부하(1분 평균) 10.9
## (1) 쓰기 10,000번(OK 를 다 받음) 직후 마스터를 죽이고(docker kill) replica1 을 승격
OK 10,000개 받음 → docker kill (248ms)
replica1> DBSIZE → (integer) 10000
replica2> DBSIZE → (integer) 10000
replica1> REPLICAOF NO ONE → OK
   아무도 replica2 를 새 마스터에 붙이지 않은 채 옛 마스터가 다시 뜨면 (영속화 꺼짐):
master  > DBSIZE → (integer) 0
   + 0.2s replica2> DBSIZE → 10000
   + 5.5s replica2> DBSIZE → 0
replica2  master_host:redis-lab-master
          master_link_status:up
## (1b) 쓰기 10,000번을 보내고 같은 연결로 곧바로 DEBUG SEGFAULT (마스터가 스스로 죽는다)
OK 를 받은 쓰기 10,000개 (마지막 OK: fo:9999)
replica1> DBSIZE → 10000
OK 를 받았는데 replica1 에 없는 쓰기 0개
master 컨테이너: exited exit=139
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

2번째에서 달라진 것: 부하 7.0, `docker kill`에 318ms, replica2가 비기까지 +6.5s. 나머지는 글자까지 같았다.

`docker kill`은 명령 자체가 248 · 318ms 걸렸다(사실 검토자의 재현에서는 407ms). 그러니 (1)은 OK를 다 받고 **수백 ms 뒤에** 죽인 것이다. 마지막 쓰기 바로 뒤에 죽인 것은 (1b)다.

replica 쪽은 `docker exec … redis-cli`로 물었다(네트워크를 뗐다 붙이는 장면에서도 같은 길로 묻기 위해). (1b)의 "없는 쓰기"는 OK를 받은 키 10,000개를 replica1에 `EXISTS`로 하나씩 물어 셌다.

## ⑥ WAIT — wait

```text
# 실행 2026-12-26 16:43:10 · scenario=wait · 맥 부하(1분 평균) 6.8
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
## (5) min-replicas-to-write 1 · min-replicas-max-lag 10 — 레플리카 둘의 네트워크를 떼고 1초마다 SET
+  0.0s SET mr:0 → OK
+  5.0s SET mr:5 → OK
+ 10.1s SET mr:10 → OK
+ 12.1s SET mr:12 → NOREPLICAS Not enough good replicas to write.
거절되기 전까지 OK 를 받은 쓰기 12개 (레플리카에는 없다)
master    connected_slaves:2
          slave0:ip=192.168.158.3,port=6379,state=online,offset=0,lag=12
          slave1:ip=192.168.158.2,port=6379,state=online,offset=0,lag=12
```

2번째에서 달라진 것: 부하 5.4, (1) p50 0.84ms · max 5.48ms, (2) 1,098ms · 1ms, (3) 1,030ms, (5) `SET mr:5`가 +5.1s, `SET mr:11`이 +11.2s에 거절 · OK 11개, `slaveN`의 주소 순서. 나머지는 같았다.

(5)의 `offset=0`은 장면 (4)에서 마스터를 죽였다가 `reset`이 다시 띄운 직후라서다. 다시 뜬 마스터는 복제 오프셋 0에서 시작하고, 레플리카가 붙자마자 네트워크를 뗐으니 레플리카가 알린 위치도 0이다(사실 검토자가 같은 순서로 재현해 확인). ⑤ (2)의 `slave_repl_offset:0`도 같은 이유다.

## 단서 — 확인한 것과 소스 · 문서 · 추론

소스는 Gradle 캐시의 소스 jar(`spring-boot-autoconfigure-3.5.15-sources` · `spring-data-redis-3.5.12-sources` · `lettuce-core-6.6.0.RELEASE-sources`)에서 읽었다. 줄 번호는 그 jar 안의 원본 기준이다(레포의 포매터와 상관없다).

| 무엇 | 어떻게 알았나 |
| --- | --- |
| `spring.data.redis.timeout` 기본값 없음 | **소스.** `RedisProperties`의 `private Duration timeout;`(75행, 초기값 없음). 설정 메타데이터(`spring-configuration-metadata.json`)의 `spring.data.redis.timeout`에 `defaultValue`가 없다. 실측 ③ (1): `getTimeout()` = `null` |
| 그때 명령 타임아웃 60초 | **소스.** Boot `LettuceConnectionConfiguration.applyProperties`(155 ~ 157행): `getTimeout() != null`일 때만 `builder.commandTimeout(...)`. Spring Data Redis `LettuceClientConfiguration` 빌더(186행): `Duration.ofSeconds(RedisURI.DEFAULT_TIMEOUT)`. Lettuce `RedisURI.DEFAULT_TIMEOUT = 60`(223행). 실측 ③ (1): `PT1M` |
| 커넥션 공유가 기본 | **소스.** `LettuceConnectionFactory`의 `shareNativeConnection = true`(132행). 실측 ③ (1) |
| `QueryTimeoutException` ← `RedisCommandTimeoutException` | **소스.** `LettuceExceptionConverter`(67 ~ 68행). 실측 ③ (2) |
| `slowlog-log-slower-than` 10000 · `slowlog-max-len` 128 · `latency-monitor-threshold` 0 · `lazyfree-lazy-user-del` no · `repl-timeout` 60 | 실측 `CONFIG GET`(① (0), ② (4), 마스터 컨테이너에서 `CONFIG GET repl-timeout`) |
| 큰 해시는 `hashtable`, 큰 리스트는 `quicklist`(덩어리 1,346개) | 실측. 2026-12-26 16:48에 `redis-lab-solo`에서 Lua(`EVAL`)로 같은 모양의 `big:hash` · `big:list`(각 100만 개)를 만들어 `OBJECT ENCODING` → `hashtable` · `quicklist`, `DEBUG OBJECT big:list` → `ql_nodes:1346`. `CONFIG GET hash-max-listpack-entries` → 512. 1번 봤다 |
| 지우는 시간이 조각 수에 비례 | **추론.** 해시(조각 100만 개 넘음) 0.35 ~ 1.23초, 리스트(덩어리 1,346개) 3 ~ 4ms의 대비만 봤다 |
| `SLOWLOG`의 시간은 실행 시간만 | 실측 ①: `KEYS` 앱 쪽 854ms, `SLOWLOG` 231,771µs, 옆 `GET` max 235.54ms. 정의는 **문서**(Redis 문서 SLOWLOG) |
| 복제는 기본 비동기, 레플리카는 1초마다 ACK | **문서**(Redis 문서 Replication). 실측 ④ (3): 멈춘 레플리카의 `lag`가 초 단위로 늘고, 깨어난 직후에도 오프셋이 옛값 |
| 깨어난 레플리카가 쌓인 `GET`을 복제보다 먼저 처리 | **추론.** 실측 ④ (3)의 답 `null`(2번 모두)만 봤다. Redis 소스로 확인하지 않았다 |
| 멈춘 레플리카가 쓰기를 살린 까닭(수신 버퍼) | **추론.** 실측 ⑤ (3)의 `"paid"`(2번 모두) |
| 옛 마스터가 빈 채로 뜨면 레플리카도 빈다 | 실측 ⑤ (1)(+5.5s · +6.5s). **문서**(Replication, "Safety of replication when master has persistence turned off") |
| Sentinel의 일 · 승격 순서 · 쓰기를 잃을 수 있음 | **문서**(Redis 문서 High availability with Redis Sentinel). Sentinel은 띄우지 않았다 |
| WAIT는 강한 일관성이 아니다 · 수를 돌려줄 뿐 · timeout 0은 무한 | **문서**(Redis 문서 WAIT). 실측 ⑥ (2) · (3) · (4) |
| `min-replicas-to-write` · `min-replicas-max-lag` | **문서**(Replication). 실측 ⑥ (5): 끊긴 뒤 11 ~ 12초 OK, 그다음 `NOREPLICAS` |
| 재시도하면 `INCR` 등이 두 번 반영 | **추론.** ③ (3)에서 타임아웃 난 `SET`이 들어간 것만 쟀다 |
| `connect-timeout` 기본 10초 | **소스.** Boot `LettuceConnectionConfiguration`(194행 근처): `getConnectTimeout()`이 있을 때만 소켓 옵션에 넣는다. 없으면 Lettuce `SocketOptions.DEFAULT_CONNECT_TIMEOUT = 10`(36행). 재지 않았다 |
| 클러스터 토폴로지 자동 갱신 기본 꺼짐 | **소스.** Lettuce `ClusterTopologyRefreshOptions.DEFAULT_PERIODIC_REFRESH_ENABLED = false`(53행) · 적응형 트리거 기본 빈 집합(40행). Boot `RedisProperties.Lettuce.Cluster.Refresh.adaptive` 기본 `false`(534행). 재지 않았다 |
| 풀을 켜도 일반 명령은 공유 커넥션 | **소스 설명.** `LettuceConnectionFactory` 클래스 설명: `shareNativeConnection`이 `true`면 일반 명령은 공유 커넥션, 블로킹 · 트랜잭션 명령만 provider(풀)에서 고른다. 재지 않았다 |
| `lazyfree-lazy-expire` · `lazyfree-lazy-eviction` 기본 `no`, `client-output-buffer-limit normal 0 0 0` | 팀장이 `redis:7-alpine`에서 `CONFIG GET`으로 확인 |
| `SCAN`의 중복 · `MATCH`의 빈 응답 · `Cursor` 닫기 | **문서**(Redis 문서 SCAN, Spring Data Redis `Cursor`). 재지 않았다 |
| `--memkeys` · `-i` | `redis-cli --help` 출력(`-i`가 `--bigkeys` · `--memkeys`에서는 100번마다 쉰다). 재지 않았다 |
| 영속화 끈 마스터의 자동 재시작은 Sentinel이 있어도 위험 | **문서**(Replication, "Safety of replication when master has persistence turned off") |
