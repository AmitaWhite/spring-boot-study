# 기초 개념 — 다른 노트를 읽기 전에

이 레포의 다른 노트(Spring 기초, 스레드 모델, MySQL 튜닝, 1BRC, 트랜잭션, JPA, 내구성, 외부 호출, 지연 측정, 두 번 쓰기, 복제 지연, 백업과 시점 복구, 쓰기 경로, 배포 생명주기, 관측 비용, 컨테이너 JVM, 캐시, DDL, 실패 신호, 커밋, 배치가 느릴 때, 테스트 없는 코드 바꾸기, Spring Security 필터 체인, SIEVE, MyBatis, 시각이 9시간 어긋날 때, Java 메모리 모델, 거짓 공유, TCP)는 "이 정도는 알겠지" 하고 넘어가는 단어가 많다.
캐시 라인, 시스템 콜, 페이지 캐시, 컨텍스트 스위치, B+Tree, 커넥션 풀 같은 단어들이다. 운영에서 만나는 파일 · 디스크 장애(09)와 앱을 컨테이너에 넣으면 달라지는 것(10)도 여기서 직접 일으켜 본다.
이 폴더는 그 단어들을 **처음 듣는 사람 기준으로** 하나씩 풀어 둔 곳이다.

- 순서대로 읽을 필요는 없다. 다른 노트를 읽다 막히면 해당 절로 건너오면 된다.
- 각 문서 안의 "직접 해 보기"는 이 프로젝트에서 실제로 돌려 받은 출력이다. 숫자는 기계마다 다르니 **모양**(어디서 갑자기 느려지나)을 보면 된다.

> 측정 환경: MacBook Pro 2018 (Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15 · JDK 21 (Corretto).

## 문서

| 문서                                  | 다루는 것                                                                                                                                                                             | 읽는 데           |
| ------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ----------------- |
| [01. 컴퓨터 구조](01-computer.md)     | 비트 · 바이트 · 16진수, CPU와 코어, 메모리 계층과 캐시, 순차 vs 무작위 읽기                                                                                                           | 30분              |
| [02. 운영체제](02-os.md)              | 커널, 시스템 콜, 프로세스 · 스레드, 컨텍스트 스위치, 가상 메모리, 페이지 캐시                                                                                                         | 40분              |
| [03. JVM](03-jvm.md)                  | 자바가 실행되는 과정, 바이트코드, JIT, 힙 · 스택, GC                                                                                                                                  | 35분              |
| [04. 네트워크](04-network.md)         | IP · 포트 · 소켓, TCP 연결, 백로그, HTTP, 프록시, 타임아웃                                                                                                                            | 30분              |
| [05. 데이터베이스](05-database.md)    | 테이블 · SQL, 페이지 · 버퍼 풀, 인덱스와 B+Tree, 실행 계획, JDBC · JPA, 커넥션 풀                                                                                                     | 40분              |
| [06. 동시성](06-concurrency.md)       | 경쟁 조건, 원자성, 락, 데드락, 가시성, CAS, 낙관 · 비관                                                                                                                               | 35분              |
| [07. 웹](07-web.md)                   | 서블릿 표준과 Tomcat, 요청 · 스레드, 세션과 쿠키, 서버 두 대, `RequestContextHolder` + 연습                                                                                           | 40분 (+연습 50분) |
| [08. 예외](08-exceptions.md)          | 스택 트레이스 읽기, 체크 · 언체크, `throws`, `finally` · try-with-resources, cause로 감싸기, 삼키기, 예외 번역                                                                        | 30분              |
| [09. 파일과 디스크](09-files-disk.md) | `ls` · `du` · `df`, 지웠는데 안 돌아오는 공간, 디스크가 꽉 차면, `Too many open files`, 반쯤 쓴 파일과 이름 바꾸기                                                                    | 30분              |
| [10. 컨테이너](10-container.md)       | 지우면 사라지는 파일 · 볼륨 · 로그는 stdout, 컨테이너 안의 `localhost`, PID 1과 종료 신호(`sh -c` · `exec` · `--init`)                                                                | 30분              |
| [11. 보안](11-security.md)            | 무엇을 지키나(기밀성 · 무결성 · 가용성), "지켰다"고 말할 수 있는 조건, 요청이 지나는 관문, SQL · 로그 주입, 해시 · 솔트 · 느린 해시, 비밀값이 새는 길                                 |                   |
| [12. 어노테이션](12-annotations.md)   | 붙이기만 하면 무슨 일이 일어나나, 읽는 쪽 셋, "먹었다"고 말할 수 있는 조건, `@interface` 요소 규칙, 보존 정책, `@Target`, `getAnnotation`과 동적 프록시, `@Inherited` · `@Repeatable` | 50분 (+연습 15분) |
| [13. 서버가 한 대가 아닐 때](13-scale.md) | 막히는 네 곳과 도구 지도, 위로 · 옆으로 늘리기와 상태 없는 서버, 리버스 프록시 · 로드밸런서(L4 · L7), 캐시 · 큐 · 로그(오프셋), 복제와 백업, 샤딩 · 일관 해싱, RAID와 패리티 | 45분 (+실험 25분) |
| [용어집](glossary.md)                 | 이 레포에 나오는 용어를 한 줄씩, 어디서 자세히 보는지                                                                                                                                 | 찾아보기          |

## 어떤 노트를 읽을 때 무엇이 필요한가

| 읽으려는 노트                                                     | 먼저 보면 좋은 것                                                                                                                                                                                  |
| ----------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| [Spring 기초](../spring-fundamentals/concept.md)                  | 07 (서블릿 · 필터 · 세션) → 03 (힙 · 스택) → 06 (싱글톤 빈과 공유 · 9절) · 12 (어노테이션 · 동적 프록시 · 5-3절)                                                                                   |
| [└ 실무: Spring Security 필터 체인](../security-chain/concept.md) | 07 1절 (Filter) · 3절 (요청이 서블릿에 닿기까지) · 4절 (세션 쿠키) · 7절 (ThreadLocal) → 스프링 기초 노트(빈 · 프로필) → 배치가 느릴 때 노트(CPU를 쓰나) · 11 1-3 (요청이 지나는 관문)             |
| [└ 실무: JWT로 로그인할 때](../jwt/concept.md)                    | Security 필터 체인 노트 3절 (401 · 403) · 4-3절 (CSRF) · 6절 (지금 사용자)                                                                                                                         |
| [└ 실무: 예외가 HTTP 응답이 될 때](../error-response/concept.md)  | 08 3절 (체크 · 언체크) · 7절 (예외 번역) → Spring 기초 5절 (DispatcherServlet)                                                                                                                     |
| [└ 실무: 검증 규칙을 직접 만들 때](../validation-custom/concept.md) | 예외가 HTTP 응답이 될 때 노트 3절 (`@Valid` → 400) · 4-1절 (advice의 `errors`) → 12 3절 (보존 정책) · 4절 (`@Target`의 `TYPE_USE`) → Spring 기초 7절 (싱글톤에 상태) |
| [└ 실무: 내 어노테이션이 안 먹을 때](../annotation-aop/concept.md) | 12 1-3절 ("먹었다" 세 조건) · 3절 (보존 정책) · 5-2절 (프록시) → Spring 기초 3절 ⑧ (프록시) → 트랜잭션 노트 8-2절 · 캐시 노트 3절 (자기 호출) |
| [스레드 모델](../thread-model/concept.md)                         | 02 (프로세스 · 스레드 · 블로킹) → 04 (TCP · 백로그 · HTTP) → 06 (락) · 13 2 · 3절 (nginx 뒤의 여러 대)                                                                                                                               |
| [└ 심화: Java 메모리 모델](../jmm/concept.md)                     | 06 2절 (경쟁 조건) · 3절 (원자성) · 8절 (가시성 · happens-before) → 거짓 공유 노트 2-2절 (쓰기 대기열)                                                                                             |
| [└ 실무: 리버스 프록시 앞에서](../reverse-proxy/concept.md) | 04 6-2절 (멱등성) · 7절 (프록시) · 8절 (타임아웃) · 13 3절 (앞에 서는 것 · 다시 보내기) → 스레드 모델 노트 6절 (nginx) |
| [└ 심화: HTTP/2 · HTTP/3](../http2/concept.md) | 04 4절 (TCP) · 6절 (HTTP) · 7절 (프록시) → 외부 호출 노트 5 · 6절 (연결 비용 · 풀) → 리버스 프록시 노트 7절 |
| [외부 호출 · 장애 전파](../resilience/concept.md)                 | 04 (소켓 · TCP · TIME_WAIT · 타임아웃) → 06 (동시성) → 스레드 모델 3~5절 → 트랜잭션 노트 14절                                                                                                      |
| [└ 실무: TLS/HTTPS — 인증서가 거절될 때](../tls/concept.md) | 04 4-2절 (3-way handshake) · 11 4-2절 (HTTPS가 지켜 주는 것) → 외부 호출 노트 5절 → 스레드 모델 노트 6절 ③ (SSL 종료) |
| [└ 실무: DNS — 이름이 주소가 되기까지](../dns/concept.md) | 04 1절 (① DNS 조회) · 3절 (소켓) → 10 2절 (컨테이너 안의 localhost · 이름) → 13 5-2절 (장애 조치) → 외부 호출 노트 5 · 6절 (keep-alive · 커넥션 풀) |
| [└ 심화: TCP 연결이 느릴 때](../tcp/concept.md)                   | 04 (소켓 · TCP · TIME_WAIT · 백로그) → 외부 호출 노트 5절                                                                                                                                          |
| [└ 실무: 패킷 직접 보기](../packets/concept.md) | 04 4-2절 (3-way handshake) · 4-3절 (끊기 · TIME_WAIT) · 6-1절 (HTTP는 글자) · 8절 (타임아웃) → 외부 호출 노트 2 · 4 · 5절 → TCP 심화 4-3절 (SYN 재전송) |
| [측정을 믿을 수 있나](../latency/concept.md)                      | 06 (스레드 풀 · 대기열) → 외부 호출 노트 7-1절(리틀의 법칙) · 8-2절(열린 루프) → 03 (GC 멈춤)                                                                                                      |
| [관측 비용](../observability/concept.md)                          | 01 (시간 감각) → 02 (시스템 콜 · 버퍼링) → 03 (JIT · GC) → 측정 노트 8절 → 스레드 모델 4절 → 배포 생명주기 노트 6절 · 09 (파일 · 디스크) · 10 (로그는 stdout · 1절)                                |
| [트랜잭션 · 동시성](../transactions/concept.md)                   | 06 (경쟁 조건 · 락 · 데드락) → 05 (트랜잭션 맛보기 · 커넥션 풀)                                                                                                                                    |
| [└ 실무: 실패 신호](../failure-signals/concept.md)                | 08 (체크 · 언체크 · cause · 삼키기 · 예외 번역) → 05 (트랜잭션 맛보기) → [트랜잭션 학습판](../transactions/study.md) 장면 3 ~ 5 → 07 7절(ThreadLocal)                                              |
| [└ 실무: 커밋은 무엇을 기다리나](../commit/concept.md)            | 02 7-2절 (fsync) → 05 (트랜잭션 맛보기 · 커넥션 풀) → [트랜잭션 학습판](../transactions/study.md) 장면 3 ~ 5 → 트랜잭션 노트 8 · 12절                                                              |
| [└ 심화: 내구성 · fsync](../durability/concept.md)                | 02 (페이지 캐시 · fsync) → 05 (페이지 · 버퍼 풀) → 01 (메모리 계층) → 트랜잭션 노트 2-2절                                                                                                          |
| [JPA 성능](../jpa/concept.md)                                     | 05 (조인 · JDBC · JPA · 커넥션) → 04 (왕복 비용) → 트랜잭션 노트 8~11절                                                                                                                            |
| [└ 실무: MyBatis는 DB에 무엇을 보내나](../mybatis/concept.md)     | 05 8-1 (JDBC와 `?` 자리표시자) → 04 (왕복 비용) → 트랜잭션 노트 격리 수준                                                                                                                          |
| [└ 실무: 시각이 9시간 어긋날 때](../datetime/concept.md)          | 05 8-1 (JDBC와 `?` 자리표시자) → MyBatis 노트 2절 (서버가 받는 SQL) → 테스트 없는 코드 노트 3-2절 (`Clock`의 시간대)                                                                               |
| [└ 실무: 같은 객체란](../same-object/concept.md) | 03 5절 (`==`와 `equals`) · 5-1절 (HashMap 칸 · 해시) → JPA 노트 4-2 (1차 캐시) · 5-1 (프록시) · 10-1 (LazyInitializationException) → 12 3절 (보존 정책) |
| [두 번 쓰기와 중복](../dual-write/concept.md)                     | 05 (키 · 인덱스 · 트랜잭션) · 06 (경쟁 조건) · 13 3-3절 (다시 보내기) · 4-3절 (큐와 로그) → 트랜잭션 노트 7-6 · 12 · 13절 → 외부 호출 노트 8-4절(멱등성 키)                                                                                     |
| [└ 실무: Kafka — 메시지가 사라지거나 두 번 올 때](../kafka/concept.md) | 02 3절 (프로세스와 스레드) · 13 4-3절 (큐와 로그) · 13 5절 (복제) → 두 번 쓰기 노트 2-4절(전달 보장) · 5절(멱등 처리) → 배포 노트 2-2절(SIGTERM · SIGKILL) |
| [복제 지연](../replication/concept.md)                            | 05 (트랜잭션) → 13 5절 (복제 · 백업) → 트랜잭션 노트 5절(MVCC) · 11절(readOnly) · 14-1절 → 내구성 노트 9-3절(binlog) → 측정 노트 6절(이용률의 벽)                                                                         |
| [샤딩](../sharding/concept.md)                                    | 13 6절 (파티셔닝 · 샤딩 · 일관 해싱) → 페이징 노트 3 · 5절 → 두 번 쓰기 노트 2절 → 쓰기 경로 노트 2-5절                                                                                        |
| [백업과 시점 복구](../backup/concept.md) | 05 (트랜잭션 · 9절 binlog) → 13 5-3절 (복제는 백업이 아니다) → 복제 지연 노트 2-2절 (binlog · GTID) → 09 3절 (디스크가 꽉 차면) |
| [캐시](../cache/concept.md)                                       | 05 (커넥션 풀) · 13 4-1절 (캐시의 자리) → 트랜잭션 노트(프록시 · `@Transactional`) → 외부 호출 노트(타임아웃 · 스레드 고갈) → 지연 측정 노트(열린 루프 · p99) → 두 번 쓰기 노트(쓰기 순서)                                  |
| [└ 심화: SIEVE](../sieve/concept.md)                              | 캐시 노트 10절(적중률 · Zipf · LRU · Redis 교체 정책) → 스레드 모델 노트(락 경쟁, 7절)                                                                                                             |
| [└ 실무: Redis를 하나 더 알 때](../redis/concept.md) | 13 5절 (복제 · 장애 조치) → 캐시 노트 9절 (Redis가 멈추면) · 11절 (`KEYS`) → 복제 지연 노트 |
| [MySQL 쿼리 튜닝](../mysql-query-tuning/concept.md)               | 01 (순차 vs 무작위) → 05 (페이지 · 인덱스 · 실행 계획)                                                                                                                                             |
| [└ 심화: 쓰기 경로](../write-path/concept.md)                     | 05 (페이지 · 버퍼 풀 · B+Tree · 클러스터드 인덱스) → 02 (페이지 캐시) → MySQL 튜닝 노트 5 · 6절 → JPA 노트 8절 → 내구성 노트 8-2 · 11절                                                            |
| [└ 실무: 페이지를 넘길수록 느려질 때](../paging/concept.md)       | 05 (B+Tree · 인덱스) → MySQL 튜닝 노트 3 · 4절 (실행 계획 · 인덱스)                                                                                                                                |
| [DDL](../ddl/concept.md)                                          | 05 (커넥션 풀) → 트랜잭션 노트(트랜잭션 · 행 락 · MVCC) → 외부 호출 노트(스레드 고갈) → 배포 생명주기 노트(롤링 배포)                                                                              |
| [배포 생명주기](../deploy/concept.md)                             | 04 (소켓 · TCP 끊기 · 백로그) → 02 (프로세스) → 03 (JIT) → 스프링 기초 노트 2 · 4절 → 스레드 모델 3 · 4절 · 09 (파일 · 디스크) · 10 (PID 1 · 3절)                                                  |
| [└ 실무: 스케줄 작업이 겹칠 때](../scheduling/concept.md)         | 06 (스레드 풀) → 배포 생명주기 노트 3 · 6절 (종료 순서 · `@Async`)                                                                                                                                 |
| [컨테이너 JVM](../container-jvm/concept.md)                       | 02 (프로세스 · 가상 메모리 · RSS · 페이지 캐시) → 03 (힙 · GC) → 1BRC 노트(GC 고르기) → 스레드 모델 3절(풀 크기) → 배포 생명주기 노트 7 · 8절(시작 시간) · 09 (파일 · 디스크) · 10 (컨테이너 기본) |
| [배치가 느릴 때](../profiling/concept.md)                         | 02 4절 (스레드 상태 · 네트워크 대기도 RUNNABLE) → 03 (JIT · GC · 7절 도구) → 06 (락 · 4-2절 락의 비용) → 05 (쿼리 한 번은 왕복)                                                                    |
| [└ 심화: 1BRC (JVM 최적화)](../one-billion-rows/concept.md)       | 01 (캐시 · 바이트) → 02 (가상 메모리 · 페이지 캐시) → 03 (JIT · GC) → 배치가 느릴 때 노트 3절                                                                                                      |
| [└ 심화: 거짓 공유 · 카운터 · JMH](../false-sharing/concept.md)   | 01 4-2절 (캐시 라인) · 6절 (코어가 여러 개일 때) → 06 1-1절 · 5절 (CAS) · 8절 (`volatile`) → 배치가 느릴 때 노트                                                                                   |
| [테스트 없는 코드 바꾸기](../legacy-seams/concept.md)             | 07 8절 (세션 값 덮어쓰기 연습 · 이음매 맛보기) → 06 9절 (static · ThreadLocal)                                                                                                                     |
| [└ 실무: 테스트가 느릴 때](../test-speed/concept.md)              | Spring 기초 4절 (빈 · 컨테이너) → JPA 노트 (영속성 컨텍스트 · flush · 지연 로딩)                                                                                                                   |

## 직접 해 보기 — 코드 위치

`src/main/java/com/example/demo/notes/basics/` — 아래 "실행" 칸의 `-Pmain=…`은 모두 `./gradlew -q runMain` 뒤에 붙인다.

| 파일                     | 무엇을 보나                                                                                 | 실행                                                                                                   |
| ------------------------ | ------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------ |
| `MemoryLatencyDemo.java` | 배열 크기를 키우면 L1 → L2 → L3 → RAM 순으로 계단처럼 느려진다                              | `./gradlew -q runMain -Pmain=com.example.demo.notes.basics.MemoryLatencyDemo`                          |
| `Counter.java`           | `count++` 한 줄이 바이트코드로 세 단계(읽기 · 더하기 · 쓰기)                                | `./gradlew -q compileJava` 후 `javap -c -p` (03 문서 참고)                                             |
| `StackDepthDemo.java`    | 스레드 스택 크기에 따라 재귀가 몇 번에서 터지나                                             | `./gradlew -q runMain -Pmain=com.example.demo.notes.basics.StackDepthDemo`                             |
| `ThreadCountDemo.java`   | 자바 스레드가 OS 스레드로 보이는지, VSZ와 RSS                                               | `-Pmain=com.example.demo.notes.basics.ThreadCountDemo -Pargs=100` (02 문서 3-3절)                      |
| `GarbageDemo.java`       | 금방 버리는 객체 vs 붙잡는 객체 — GC 로그와 OOM                                             | `-Pmain=com.example.demo.notes.basics.GarbageDemo -Pjvm='-Xmx64m -Xlog:gc::uptime'` (03 문서 6-4절)    |
| `RaceConditionDemo.java` | 400만 번 더했는데 값이 모자라는 경쟁 조건 (`notes/threads/basics/`에 있다)                  | `-Pmain=com.example.demo.notes.threads.basics.RaceConditionDemo` (06 문서 2절)                         |
| `DeadlockDemo.java`      | 락 순서가 엇갈리면 데드락, 고정하면 해결                                                    | `-Pmain=com.example.demo.notes.basics.DeadlockDemo [-Pargs=ordered]` (06 문서 7절)                     |
| `VisibilityDemo.java`    | `volatile` 없는 플래그는 영원히 안 보인다                                                   | `-Pmain=com.example.demo.notes.basics.VisibilityDemo` (06 문서 8절)                                    |
| `ServletDemo.java`       | Spring 없이 서블릿 하나 — 스레드 · 세션 · 서버 두 대 (포트 8093 · 8094)                     | `-Pmain=com.example.demo.notes.basics.ServletDemo -Pargs=2` (2 ~ 7 그 절만 · 빼면 전부 · `serve`)      |
| `ExceptionDemo.java`     | 스택 트레이스 · 컴파일러가 막는 체크 예외 · `finally` · cause · 삼키기 · H2 예외 번역       | `-Pmain=com.example.demo.notes.basics.ExceptionDemo -Pargs=3` (1 · 3 ~ 7 그 절만 · 빼면 전부, 08 문서) |
| `FileDemo.java`          | 희소 파일 · 열린 채 지운 파일 · 꽉 찬 디스크 · fd 한도 · 덮어쓰기 대 이름 바꾸기            | `-Pmain=com.example.demo.notes.basics.FileDemo -Pargs=1` (1 ~ 5 그 절만, 2 ~ 4는 docker, 09 문서)      |
| `ContainerDemo.java`     | 컨테이너 안에서 로그 쓰기 · HTTP 서버와 호출 · 종료 신호 기다리기                           | docker 명령으로 돌린다 (10 문서)                                                                       |
| `SecurityDemo.java`      | SQL 주입 · 솔트와 느린 해시 · `toString`으로 새는 비밀값                            | `-Pmain=com.example.demo.notes.basics.SecurityDemo -Pargs=2` (2 ~ 4 그 절, 11 문서)               |
| `AnnotationDemo.java`    | 붙이기만 한 어노테이션 · 보존 정책 · `@Target` · 동적 프록시 · `@Inherited` · `@Repeatable` | `-Pmain=com.example.demo.notes.basics.AnnotationDemo -Pargs=3` (1 ~ 6 그 절만, 12 문서)                |
| `ScaleDemo.java` | 앱 두 대 앞의 nginx · 큐 대 동기 · 큐와 로그 · `hash % N` 대 일관 해싱 · RAID 패리티 | `-Pmain=com.example.demo.notes.basics.ScaleDemo -Pargs=4` (3 · 4 · 6 · 7 그 절만, 3은 docker(nginx), 5절은 docker 명령만, 13 문서) |

`Unable to locate a Java Runtime`이 나오면 Gradle을 띄울 JDK를 지정한다(fish · zsh 공통).

```bash
env JAVA_HOME=(/usr/libexec/java_home -v 17) ./gradlew -q compileJava
```

위 줄은 fish 문법이다. zsh라면 괄호 앞에 `$`를 붙인다.

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 17) ./gradlew -q compileJava
```
