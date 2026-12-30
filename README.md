# Spring Playground

「처음부터 제대로 배우는 스프링부트」를 따라가며 만든 프로젝트에, 책 밖에서 파고든 주제와
실무에서 생길 법한 고민까지 **직접 실행해서 확인**하며 정리해 나가는 학습 레포다.

- **Spring Boot** 3.5.15
- **Java** 21 (Gradle toolchain — Gradle 자체는 17로 띄워도 된다)
- **Gradle** (wrapper 포함)
- **H2** 인메모리 DB + Spring Data JPA

---

## 학습 자료

전체 목차는 **[docs/README.md](docs/README.md)**. 노트는 줄기별로 묶었고, `└ 심화`는 바로 위 노트에서 갈라진 한 단계 깊은 노트다. 1년 차 추천 경로도 거기에 있다.

```text
docs/
├── book/     책 진도 (장 순서)
└── notes/    주제별 노트 — 주제마다 concept.md · runbook.md · visual.html
book-practice/  책을 따라 직접 쓰는 별도 Gradle 프로젝트
```

| 주제                                                                                                                                                                       | 문서                                                                            |
| -------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------- |
| **기초 개념** — 컴퓨터 구조 · OS · JVM · 네트워크 · DB · 동시성 · 웹(서블릿) · 예외 · 파일과 디스크 · 컨테이너 · 보안 · 어노테이션 · 확장 · 용어집 (다른 노트의 선수 지식) | [README](docs/notes/basics/README.md) · [용어집](docs/notes/basics/glossary.md) |

**요청 처리** — 요청 하나가 서버를 지나가는 길: 스레드 · 외부 호출 · 측정 · 관측

| 주제                                                                                                                                                                                                             | 문서                                                                                                                                                               |
| ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Spring 기초 — IoC/DI, 빈 생명주기, DispatcherServlet, 어노테이션                                                                                                                                                 | [concept](docs/notes/spring-fundamentals/concept.md) · [runbook](docs/notes/spring-fundamentals/runbook.md) · [visual](docs/notes/spring-fundamentals/visual.html) |
| └ 실무: Spring Security 필터 체인 — 401 · 403 · CSRF가 401로 덮일 때 · 내 필터 두 번 · 스레드와 사용자 · bcrypt                                                                                                  | [concept](docs/notes/security-chain/concept.md) · [runbook](docs/notes/security-chain/runbook.md) · [visual](docs/notes/security-chain/visual.html)                |
| └ 실무: JWT로 로그인할 때 — 다 보이는 토큰 · 서명 · 만료와 1분 · 로그아웃해도 사는 토큰 · 쿠키로 바꾸면 CSRF가 빠진다                                                                                            | [concept](docs/notes/jwt/concept.md) · [runbook](docs/notes/jwt/runbook.md) · [visual](docs/notes/jwt/visual.html)                                                 |
| └ 실무: 예외가 HTTP 응답이 될 때 — 기본 /error · `@Valid` · advice · ProblemDetail                                                                                                                               | [concept](docs/notes/error-response/concept.md) · [runbook](docs/notes/error-response/runbook.md) · [visual](docs/notes/error-response/visual.html)                |
| └ 실무: 검증 규칙을 직접 만들 때 — `@Constraint`와 검사기 · 컴파일은 되는데 500 · null은 통과 · 클래스 레벨 제약과 빈 `errors` · 그룹이 `Default`를 빠뜨리면 · 메시지 키와 EL · 검사기의 빈 주입 · 공유 인스턴스 | [concept](docs/notes/validation-custom/concept.md) · [runbook](docs/notes/validation-custom/runbook.md) · [visual](docs/notes/validation-custom/visual.html)       |
| └ 실무: 내 어노테이션이 안 먹을 때 — 애스펙트가 빈인가 · 조용한 포인트컷 오타 · 자기 호출과 `final` · `@Retention` · 인터페이스 · 합성 · 인터셉터                                                                | [concept](docs/notes/annotation-aop/concept.md) · [runbook](docs/notes/annotation-aop/runbook.md) · [visual](docs/notes/annotation-aop/visual.html)                |
| 스레드 모델 — Tomcat 풀 · acceptCount · nginx · WebFlux · 가상 스레드 · C10K                                                                                                                                     | [concept](docs/notes/thread-model/concept.md) · [runbook](docs/notes/thread-model/runbook.md) · [visual](docs/notes/thread-model/visual.html)                      |
| └ 심화: Java 메모리 모델 — 쓰고 나서 읽기 · JIT가 바꾸는 순서 · volatile과 happens-before · 안전한 공개 (JCStress)                                                                                               | [concept](docs/notes/jmm/concept.md) · [runbook](docs/notes/jmm/runbook.md) · [visual](docs/notes/jmm/visual.html)                                                 |
| └ 실무: 리버스 프록시 앞에서 — 502 · 504 · 499 · 진짜 클라이언트 IP · POST 재시도 · keepalive · 413 · reload · Caddy 기본값                                                                                      | [concept](docs/notes/reverse-proxy/concept.md) · [runbook](docs/notes/reverse-proxy/runbook.md) · [visual](docs/notes/reverse-proxy/visual.html)                   |
| └ 심화: HTTP/2 · HTTP/3 — ALPN · h2c · HTTP 단 HOL과 TCP 단 HOL · QUIC · 프록시 뒤의 버전 · 자바 `HttpClient`에서 주의할 점                                                                                      | [concept](docs/notes/http2/concept.md) · [runbook](docs/notes/http2/runbook.md) · [visual](docs/notes/http2/visual.html)                                           |
| 외부 호출과 장애 전파 — 타임아웃 · 커넥션 풀 · 재시도 · 서킷 브레이커                                                                                                                                            | [concept](docs/notes/resilience/concept.md) · [runbook](docs/notes/resilience/runbook.md) · [visual](docs/notes/resilience/visual.html)                            |
| └ 실무: TLS/HTTPS — 인증서가 거절될 때 — 사슬 읽기 · PKIX · 이름 · 만료 · 신뢰 저장소 · 세션 재개 · mTLS                                                                                                         | [concept](docs/notes/tls/concept.md) · [runbook](docs/notes/tls/runbook.md) · [visual](docs/notes/tls/visual.html)                                                 |
| └ 실무: DNS — 이름이 주소가 되기까지 — JVM은 30초 · `-Dnetworkaddress.cache.ttl`은 무시 · 리졸버 TTL · 연결은 옛 IP에 남는다 · 없는 이름의 캐시 · ndots:5                                                        | [concept](docs/notes/dns/concept.md) · [runbook](docs/notes/dns/runbook.md) · [visual](docs/notes/dns/visual.html)                                                 |
| └ 심화: TCP 연결이 느릴 때 — 작은 쓰기 두 번 = 40ms · TIME_WAIT과 포트 고갈 · accept 대기열과 SYN 재전송 (Linux)                                                                                                 | [concept](docs/notes/tcp/concept.md) · [runbook](docs/notes/tcp/runbook.md) · [visual](docs/notes/tcp/visual.html)                                                 |
| └ 실무: 패킷 직접 보기 — tcpdump 한 줄 · 같은 RST가 JDK 서버면 -1, 아니면 reset · SYN 11개와 133초 · ss의 rto · 손실은 TLP 200ms 계단, 새 연결은 1초 (tcpdump · ss · tc netem)                                   | [concept](docs/notes/packets/concept.md) · [runbook](docs/notes/packets/runbook.md) · [visual](docs/notes/packets/visual.html)                                     |
| 측정을 믿을 수 있나 — 백분위수 · 조정된 누락 · 이용률의 벽 · 헤지 요청                                                                                                                                           | [concept](docs/notes/latency/concept.md) · [runbook](docs/notes/latency/runbook.md) · [visual](docs/notes/latency/visual.html)                                     |
| 관측 비용 — 로그 한 줄 · 비동기 큐 · 메트릭 · 카디널리티 · 트레이싱                                                                                                                                              | [concept](docs/notes/observability/concept.md) · [runbook](docs/notes/observability/runbook.md) · [visual](docs/notes/observability/visual.html)                   |

**데이터 정합성** — 같은 데이터를 여러 곳에서 만질 때: 트랜잭션 · JPA · 두 번 쓰기 · 복제 · 샤딩 · 캐시

| 주제                                                                                                                                                                  | 문서                                                                                                                                                   |
| --------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------ |
| 트랜잭션 · 동시성 — 격리 수준 · MVCC · 락 · `@Transactional` · 재고 · 커넥션 풀 · Redis 락                                                                            | [concept](docs/notes/transactions/concept.md) · [runbook](docs/notes/transactions/runbook.md) · [visual](docs/notes/transactions/visual.html)          |
| └ 실무: 실패 신호 — 통합 저장의 반쪽 커밋 · false · 0행 · 체크 예외 · catch · PostgreSQL · MyBatis                                                                    | [concept](docs/notes/failure-signals/concept.md) · [runbook](docs/notes/failure-signals/runbook.md) · [visual](docs/notes/failure-signals/visual.html) |
| └ 실무: 커밋은 무엇을 기다리나 — 반복문 커밋 · 큰 트랜잭션 · 그룹 커밋 · 커밋 뒤 메일                                                                                 | [concept](docs/notes/commit/concept.md) · [runbook](docs/notes/commit/runbook.md) · [visual](docs/notes/commit/visual.html)                            |
| └ 심화: 내구성 · fsync — 커밋이 디스크에 닿기까지 · macOS F_FULLFSYNC · 그룹 커밋 · 컨테이너                                                                          | [concept](docs/notes/durability/concept.md) · [runbook](docs/notes/durability/runbook.md) · [visual](docs/notes/durability/visual.html)                |
| JPA 성능 — 영속성 컨텍스트 · N+1 · fetch join · 페이징 · 배치 INSERT · 벌크 · OSIV                                                                                    | [concept](docs/notes/jpa/concept.md) · [runbook](docs/notes/jpa/runbook.md) · [visual](docs/notes/jpa/visual.html)                                     |
| └ 실무: MyBatis는 DB에 무엇을 보내나 — `#{}` · `${}` · 1만 행 넣기 4가지 · N+1 · 1차 캐시                                                                             | [concept](docs/notes/mybatis/concept.md) · [runbook](docs/notes/mybatis/runbook.md) · [visual](docs/notes/mybatis/visual.html)                         |
| └ 실무: 시각이 9시간 어긋날 때 — JVM 시간대 · `DATETIME` · `TIMESTAMP` · 드라이버 · JSON                                                                              | [concept](docs/notes/datetime/concept.md) · [runbook](docs/notes/datetime/runbook.md) · [visual](docs/notes/datetime/visual.html)                      |
| └ 실무: 같은 객체란 — `equals` · `hashCode` 약속 · Lombok이 심는 코드 · `callSuper` · 엔티티의 순환 · 프록시 · 저장 뒤 해시 · `@Data`                                 | [concept](docs/notes/same-object/concept.md) · [runbook](docs/notes/same-object/runbook.md) · [visual](docs/notes/same-object/visual.html)             |
| 두 번 쓰기와 중복 — 아웃박스 · 멱등 키 · 낙관적 락                                                                                                                    | [concept](docs/notes/dual-write/concept.md) · [runbook](docs/notes/dual-write/runbook.md) · [visual](docs/notes/dual-write/visual.html)                |
| └ 실무: Kafka — 메시지가 사라지거나 두 번 올 때 — acks · send() 반환값 · 멱등 프로듀서 · 오프셋 커밋 · 오류 처리기 · DLT · 키와 순서 · 리밸런스 · 랙                  | [concept](docs/notes/kafka/concept.md) · [runbook](docs/notes/kafka/runbook.md) · [visual](docs/notes/kafka/visual.html)                               |
| 복제 지연 — readOnly 라우팅 · 옛 값 곡선 · GTID 대기 · 세미 동기                                                                                                      | [concept](docs/notes/replication/concept.md) · [runbook](docs/notes/replication/runbook.md) · [visual](docs/notes/replication/visual.html)             |
| 샤딩 — 파티셔닝 먼저 · 샤드 키 · 다시 나누기 · 샤드를 넘는 조회 · 전역 ID                                                                                             | [concept](docs/notes/sharding/concept.md) · [runbook](docs/notes/sharding/runbook.md) · [visual](docs/notes/sharding/visual.html)                      |
| 백업과 시점 복구 — 쓰는 중에 뜨는 덤프 · 사고 이벤트 찾기 · binlog 이어 붙이기 · 새 서버에서 옮기기 · 잘린 백업                                                       | [concept](docs/notes/backup/concept.md) · [runbook](docs/notes/backup/runbook.md)                                                                      |
| 캐시 — `@Cacheable`이 안 걸리는 호출 · 키 · 직렬화 · 지우는 순서 · 스탬피드 · Redis 장애 · 교체 정책                                                                  | [concept](docs/notes/cache/concept.md) · [runbook](docs/notes/cache/runbook.md) · [visual](docs/notes/cache/visual.html)                               |
| └ 심화: SIEVE — LRU보다 단순한 교체 알고리즘 · 약한 곳 · 여러 스레드                                                                                                  | [concept](docs/notes/sieve/concept.md) · [runbook](docs/notes/sieve/runbook.md) · [visual](docs/notes/sieve/visual.html)                               |
| └ 실무: Redis를 하나 더 알 때 — 한 스레드와 SLOWLOG · 큰 키(HGETALL · DEL · UNLINK) · 기본 타임아웃 60초와 공유 커넥션 · 비동기 복제 · 장애 조치에서 잃는 쓰기 · WAIT | [concept](docs/notes/redis/concept.md) · [runbook](docs/notes/redis/runbook.md) · [visual](docs/notes/redis/visual.html)                               |

**DB 운영** — 쿼리 · 저장 구조 · 스키마 변경

| 주제                                                                                            | 문서                                                                                                                                                                                                        |
| ----------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| MySQL 8 쿼리 튜닝 — 실행 계획 · 인덱스 · LATERAL · CTE · 통계 (Docker)                          | [README](docs/notes/mysql-query-tuning/README.md) · [concept](docs/notes/mysql-query-tuning/concept.md) · [labs](docs/notes/mysql-query-tuning/labs/) · [visual](docs/notes/mysql-query-tuning/visual.html) |
| └ 심화: 쓰기 경로 — PK 설계 · 페이지 분할 · 버퍼 풀의 벽 · doublewrite · 저장소                 | [concept](docs/notes/write-path/concept.md) · [runbook](docs/notes/write-path/runbook.md) · [visual](docs/notes/write-path/visual.html)                                                                     |
| └ 실무: 페이지를 넘길수록 느려질 때 — OFFSET · 지연 조인 · keyset · 중복과 누락 · COUNT         | [concept](docs/notes/paging/concept.md) · [runbook](docs/notes/paging/runbook.md) · [visual](docs/notes/paging/visual.html)                                                                                 |
| └ 연습: SQL 튜닝 연습 — TPC-H · 스키마 읽기 · 15가지 고쳐 쓰기 · 체크리스트                     | [README](docs/notes/sql-tuning-practice/README.md) · [tutorial](docs/notes/sql-tuning-practice/tutorial/) · [patterns](docs/notes/sql-tuning-practice/patterns/)                                            |
| DDL — 메타데이터 락 대기열 · INSTANT · INPLACE · COPY · 배포 중 매퍼 · expand/contract · 채우기 | [concept](docs/notes/ddl/concept.md) · [runbook](docs/notes/ddl/runbook.md) · [visual](docs/notes/ddl/visual.html)                                                                                          |

**배포 · 운영** — 프로세스가 뜨고 지고, 컨테이너 안에서 돌고, 느려졌을 때

| 주제                                                                                                                                     | 문서                                                                                                                                                      |
| ---------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 배포 생명주기 — graceful · 드레인 지연 · 종료 예산 · @Async 유실 · AppCDS                                                                | [concept](docs/notes/deploy/concept.md) · [runbook](docs/notes/deploy/runbook.md) · [visual](docs/notes/deploy/visual.html)                               |
| └ 실무: 스케줄 작업이 겹칠 때 — 스케줄러 스레드 · fixedRate와 fixedDelay · cron 시간대 · 서버 둘 · 배포 중                               | [concept](docs/notes/scheduling/concept.md) · [runbook](docs/notes/scheduling/runbook.md) · [visual](docs/notes/scheduling/visual.html)                   |
| 컨테이너 안의 JVM — 힙 비율 · GC 선택 · 자바 OOM과 137 · 힙 밖 메모리 · CPU 쿼터                                                         | [concept](docs/notes/container-jvm/concept.md) · [runbook](docs/notes/container-jvm/runbook.md) · [visual](docs/notes/container-jvm/visual.html)          |
| 배치가 느릴 때 — CPU냐 기다림이냐 · self와 포함 · 불꽃 그래프 · wall 모드 · 락 · 떠 있는 JVM에 붙기                                      | [concept](docs/notes/profiling/concept.md) · [runbook](docs/notes/profiling/runbook.md) · [visual](docs/notes/profiling/visual.html)                      |
| └ 심화: 10억 행 집계(1BRC) — JVM 최적화 · JIT · GC · mmap · SWAR · GraalVM                                                               | [concept](docs/notes/one-billion-rows/concept.md) · [runbook](docs/notes/one-billion-rows/runbook.md) · [visual](docs/notes/one-billion-rows/visual.html) |
| └ 심화: 거짓 공유 · 카운터 · JMH — 자기 칸만 썼는데 느려진다 · AtomicLong vs LongAdder · @Contended가 경고 없이 무시될 때 · nanoTime 0ns | [concept](docs/notes/false-sharing/concept.md) · [runbook](docs/notes/false-sharing/runbook.md) · [visual](docs/notes/false-sharing/visual.html)          |

**코드 · 테스트** — 테스트 없는 코드를 안전하게 고칠 때

| 주제                                                                                                                 | 문서                                                                                                                                          |
| -------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------- |
| 테스트 없는 코드 바꾸기 — 이음매 · 동작 고정 테스트 · 골든 마스터 · 리팩터링 판 일곱으로 시험하기                    | [concept](docs/notes/legacy-seams/concept.md) · [runbook](docs/notes/legacy-seams/runbook.md) · [visual](docs/notes/legacy-seams/visual.html) |
| └ 실무: 테스트가 느릴 때 — 컨텍스트 캐시 · `@MockitoBean` · `@DirtiesContext` · 슬라이스 · 테스트의 `@Transactional` | [concept](docs/notes/test-speed/concept.md) · [runbook](docs/notes/test-speed/runbook.md) · [visual](docs/notes/test-speed/visual.html)       |

시각화 페이지는 의존성이 없는 단일 HTML이라 클론 후 바로 열면 된다.

```bash
open docs/notes/spring-fundamentals/visual.html
```

```bash
open docs/notes/thread-model/visual.html
```

```bash
open docs/notes/mysql-query-tuning/visual.html
```

```bash
open docs/notes/one-billion-rows/visual.html
```

```bash
open docs/notes/transactions/visual.html
```

```bash
open docs/notes/jpa/visual.html
```

```bash
open docs/notes/commit/visual.html
```

```bash
open docs/notes/durability/visual.html
```

```bash
open docs/notes/resilience/visual.html
```

```bash
open docs/notes/latency/visual.html
open docs/notes/dual-write/visual.html
open docs/notes/replication/visual.html
open docs/notes/write-path/visual.html
open docs/notes/deploy/visual.html
open docs/notes/observability/visual.html
open docs/notes/container-jvm/visual.html
open docs/notes/profiling/visual.html
open docs/notes/cache/visual.html
open docs/notes/sieve/visual.html
open docs/notes/ddl/visual.html
open docs/notes/failure-signals/visual.html
```

---

## 실행

```bash
git clone <이 레포 주소>      # 폴더 이름은 레포 이름으로 생긴다
cd spring-boot-study
./gradlew bootRun
```

클론한 폴더가 레포 루트다(`build.gradle`이 있는 곳). 노트의 명령은 모두 여기서 실행한다. Gradle 프로젝트 이름이 `demo`라서 jar는 `build/libs/demo-0.0.1-SNAPSHOT.jar`로 나오지만, 폴더 이름은 무엇이든 상관없다.

> **Windows에서 돌린다면** — 노트의 명령은 맥 · 리눅스 셸(fish · zsh · bash) 기준이다. PowerShell에서는 `./gradlew` 대신 `.\gradlew`를 쓰고, `-P` 인자는 따옴표로 감싼다. 감싸지 않으면 `-Pmain=com`과 `.example…`로 잘려 `Task '.example…' not found` 에러가 난다.
>
> ```powershell
> .\gradlew -q runMain "-Pmain=com.example.demo.notes.basics.ServletDemo" "-Pargs=2"
> ```
>
> `env JAVA_HOME=… ./gradlew` 같은 형태도 맥 · 리눅스용이다. Windows에서는 JDK 17을 `JAVA_HOME`에 잡아 두고 `.\gradlew`만 쓴다.

`Unable to locate a Java Runtime`이 나오면 Gradle을 띄울 JDK를 지정한다(컴파일 · 실행용 Corretto 21은 toolchain이 찾고, 그 컴퓨터에 없으면 처음 빌드할 때 Gradle이 받아 온다).

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 17) ./gradlew bootRun
```

8080 포트가 이미 쓰이고 있으면 다른 포트로 띄운다.

```bash
./gradlew bootRun --args='--server.port=8081'
```

### 코드 포맷

Java 코드는 레포 전체가 한 규칙(Palantir Java Format, 4칸 공백 · 120자)을 따른다. 설정은 [gradle/format.gradle](gradle/format.gradle) 한 곳이고, 레포 루트와 `book-practice`가 함께 쓴다.

- **컴파일할 때 자동으로** 포맷된다. `build` · `bootRun` · `test` · 노트의 `*Lab`이 모두 컴파일을 거치므로 따로 할 일이 없다.
- 바로 포맷하고 싶으면 `./gradlew format`(= `spotlessApply`), 검사만 하려면 `./gradlew spotlessCheck`.
- GitHub에 올리면 CI([.github/workflows/format.yml](.github/workflows/format.yml))가 검사만 한다. 실패하면 `./gradlew format` 후 커밋한다.
- IntelliJ에서 저장할 때도 맞추려면 플러그인 *palantir-java-format*을 켠다(없어도 컴파일 때 맞춰진다).

### 노트 검사

노트(`docs/` · 실험 폴더의 README)는 CI([.github/workflows/docs.yml](.github/workflows/docs.yml))가 [docs/tools/notecheck.py](docs/tools/notecheck.py)로 검사한다. 로컬에서 같은 것을 돌리려면:

```bash
python3 docs/tools/notecheck.py --base origin/main
```

- **전체를 보는 것**: 상대 링크 · 제목 앵커, 개인 맥락 낱말과 가리지 않은 `/Users/` 경로, visual의 레이아웃(`layoutlint.py` 0건), 코드 블록 ↔ 소스(아래).
- **추가된 줄만 보는 것**: 본문의 새 `잠금`(이름은 락, 동작은 잠그다), 80칸(한글 2칸)을 넘는 코드 블록 줄. 옛 글에는 이미 있어서 새로 늘지 않게만 막는다. 옛 줄을 고쳐 쓰면 그 줄도 추가된 줄로 본다.
- **줄 번호 인용**: 소스 파일이 바뀌었는데 그 파일을 `Foo.java:123`(스택 트레이스 포함)으로 인용한 노트 줄이 그대로면, 밀린 새 번호나 "그 줄이 고쳐졌다"를 알려 준다. 노트 줄을 새 번호로 고치면 통과한다.
- **코드 블록 ↔ 소스**: java · xml 코드 블록의 첫 줄 주석에 파일 하나를 적으면(`// Foo.java · bar()`) 블록의 코드 줄이 그 파일에 있어야 한다. 공백 · 중괄호 · 주석과 문자열을 나눈 `" + "`는 보지 않는다. 일부러 줄이거나 바꿔 옮겼으면 첫 줄 주석에 `줄임` · `일부` · `생략` · `바꿈` 같은 말을 적는다(전체 목록은 [notecheck.py](docs/tools/notecheck.py) 머리 주석).

---

## 엔드포인트

### coffee — JPA + `CrudRepository`

| 메서드   | 경로                | 설명                        |
| -------- | ------------------- | --------------------------- |
| `GET`    | `/api/coffees`      | 전체 조회                   |
| `GET`    | `/api/coffees/{id}` | 단건 조회                   |
| `POST`   | `/api/coffees`      | 등록                        |
| `PUT`    | `/api/coffees/{id}` | 수정 (없으면 201)           |
| `DELETE` | `/api/coffees/{id}` | 삭제                        |
| `GET`    | `/greeting`         | `@Value` 프로퍼티 주입 확인 |

### product — 인메모리 `Map` 기반 3계층

| 메서드 | 경로                   | 설명                 |
| ------ | ---------------------- | -------------------- |
| `GET`  | `/products/{id}`       | 상품명 조회          |
| `GET`  | `/productsDetail/{id}` | 상품 상세            |
| `POST` | `/products`            | 등록                 |
| `GET`  | `/note`                | Repository 직접 호출 |

### lifecycle — 학습 전용

| 메서드 | 경로                   | 설명                               |
| ------ | ---------------------- | ---------------------------------- |
| `GET`  | `/lifecycle/scope`     | 싱글톤 vs 프로토타입 인스턴스 비교 |
| `GET`  | `/lifecycle/bean-info` | 주입된 객체의 실제 런타임 타입     |
| `GET`  | `/lifecycle/beans`     | 컨테이너에 등록된 빈 목록          |

### threads — 학습 전용 (`threads` 프로필, 포트 8081)

`./gradlew bootRun --args='--spring.profiles.active=threads'` 로 띄웠을 때만 등록된다. Tomcat 워커가 일부러 2개다.

| 메서드 | 경로                      | 설명                                              |
| ------ | ------------------------- | ------------------------------------------------- |
| `GET`  | `/threads/slow?ms=2000`   | ms만큼 블로킹 대기 (DB · 외부 API 흉내)           |
| `GET`  | `/threads/pinned?ms=1000` | `synchronized` 안에서 대기 — 가상 스레드 pinning  |
| `GET`  | `/threads/locked?ms=1000` | `ReentrantLock` 안에서 대기 — pinning 없음        |
| `POST` | `/threads/upload`         | 본문을 끝까지 읽음 — 느린 클라이언트 실험         |
| `GET`  | `/threads/stats`          | JVM의 OS 스레드 수(이름별)                        |
| `GET`  | `/threads/whoami`         | nginx 뒤에서 받은 인스턴스 · 프로토콜 · 전달 헤더 |

### reactive — WebFlux 비교 앱 (포트 8082)

`./gradlew bootRunReactive` 로 따로 띄우는 Netty 앱이다.

| 메서드 | 경로                         | 설명                                             |
| ------ | ---------------------------- | ------------------------------------------------ |
| `GET`  | `/reactive/delay?ms=1000`    | 논블로킹 대기 (`Mono.delay`)                     |
| `GET`  | `/reactive/blocking?ms=1000` | 이벤트 루프에서 `Thread.sleep` — 하면 안 되는 예 |
| `GET`  | `/reactive/offload?ms=1000`  | `boundedElastic`으로 넘긴 블로킹                 |
| `GET`  | `/reactive/stats`            | JVM의 OS 스레드 수(이름별)                       |

### 컨테이너 들여다보기 (Actuator)

| 경로                   | 설명                                                    |
| ---------------------- | ------------------------------------------------------- |
| `/actuator/beans`      | 등록된 모든 빈과 의존 관계                              |
| `/actuator/mappings`   | URL → 핸들러 메서드 매핑 표                             |
| `/actuator/env`        | 프로퍼티와 그 출처·우선순위                             |
| `/actuator/conditions` | 자동 설정이 적용/미적용된 이유                          |
| `/h2-console`          | JDBC URL `jdbc:h2:mem:demodb`, User `sa`, 비밀번호 없음 |

> ⚠️ `application.properties`의 actuator 노출 설정과 `management.endpoint.env.show-values=ALWAYS`는
> **학습용**이다. 내부 구조와 설정값이 그대로 드러나므로 운영 환경에서는 켜면 안 된다.

---

## 패키지 구조

```text
com.example.demo
├── coffee          책 실습 — JPA + Spring Data 리포지토리 (노트가 기대므로 그대로 둔다)
├── product         책 실습 — 인메모리 3계층 (@Repository / @Service / @RestController)
└── notes           주제별 노트의 예제 코드
    ├── lifecycle   생명주기·스코프 실습 (삭제해도 나머지는 동작)
    ├── threads     스레드 모델 실습 — basics · c10k(main 예제), web(threads 프로필), reactive(WebFlux 앱)
    ├── obrc        10억 행 집계 — V0~V6 단계별 최적화 (순수 자바 main)
    ├── tx          트랜잭션 실험 — 별도 main(TxLabApplication), H2, tx 프로필
    ├── jpa         JPA 성능 실험 — 별도 main(JpaLabApplication), H2/MySQL, jpa 프로필
    ├── durability  fsync 비용 측정 — FsyncBench (순수 자바 main)
    ├── resilience  외부 호출 · 장애 전파 실험 — 별도 main(NetLab), 가짜 외부 서버
    ├── latency     지연 측정 실험 — 백분위수 · 조정된 누락 · 이용률의 벽, 가짜 서버
    ├── dualwrite   두 번 쓰기 · 중복 실험 — 아웃박스 · 멱등 처리, 가짜 브로커 · PG, H2/MySQL
    ├── replication 복제 지연 실험 — MySQL 원본 · 레플리카 두 대 (Docker)
    ├── writepath   쓰기 경로 실험 — PK · 페이지 분할 · 쓰기 증폭 · flush_method (Docker)
    ├── deploy      배포 생명주기 실험 — graceful · 드레인 지연 · @Async · 시작 시간
    └── basics      기초 개념 데모 — 캐시 · GC · 데드락 · 서블릿 · 예외 · 파일 · 컨테이너 (순수 자바 main)
```

거짓 공유 실험(`notes.fs`)은 소스 세트 `src/fs`에 있고, JMH · JOL을 `fsImplementation`에만 넣었다(`./gradlew fsLab`).

관측 비용 실험(`notes.obs`)은 별도 소스 세트 `src/obs`에 있다. 트레이싱(brave) · Prometheus 의존성을 `build.gradle`의 `obsImplementation`에만 넣어서 레포 앱 클래스패스에 섞이지 않게 했다. 컨테이너 JVM 실험(`notes.ctr`)도 별도 소스 세트 `src/ctr`에 있다. 컨테이너 안에 넣을 클래스만 따로 모으려고 나눴고, 새 의존성은 없다. 캐시 실험(`notes.cache`)도 별도 소스 세트 `src/cache`에 있다. Redis(`spring-boot-starter-data-redis`) · MyBatis 의존성을 `cacheImplementation`에만 넣었다. DDL 실험(`notes.ddl`)도 별도 소스 세트 `src/ddl`에 있다. MyBatis(`org.mybatis:mybatis`)를 `ddlImplementation`에만 넣었다. SIEVE 실험(`notes.sieve`)도 별도 소스 세트 `src/sieve`에 있다. 비교 대상 Caffeine을 `sieveImplementation`에만 넣었고, 로컬 Maven 저장소에 있으면 그것을 쓴다. 실패 신호 실험(`notes.fail`)도 별도 소스 세트 `src/fail`에 있다. MyBatis(`mybatis-spring-boot-starter`)를 `failImplementation`에만 넣었다. 커밋 실험(`notes.commit`)도 별도 소스 세트 `src/commit`에 있다. 이미 받아 둔 JDBC 스타터 · MySQL 드라이버만 쓰고 새로 받은 것은 없다. 프로파일링 실험(`notes.prof`)도 별도 소스 세트 `src/prof`에 있다. Spring 없이 순수 Java로 짜서 프로파일에 프레임워크가 섞이지 않게 했고, 의존성은 MySQL 드라이버(`profRuntimeOnly`)뿐이다. 불꽃 그래프에 쓰는 async-profiler는 `build/tools/`에 따로 받는다(커밋하지 않는다). 테스트 없는 코드 실험(`notes.legacy`)은 별도 소스 세트 `src/legacy` · `src/legacyTest`에 있다. 순수 Java + JUnit이고 새 의존성은 없다. Spring Security 실험(`notes.sec`)은 별도 소스 세트 `src/sec`에 있다. `spring-boot-starter-security`를 `secImplementation`에만 넣어서 레포 앱에는 보안이 켜지지 않는다.

`notes/` 아래 패키지는 각각 독립적이라 하나씩 지워도 나머지는 동작한다.
패키지별 자세한 내용은 [lifecycle README](src/main/java/com/example/demo/notes/lifecycle/README.md) · [threads README](src/main/java/com/example/demo/notes/threads/README.md) · [obrc README](src/main/java/com/example/demo/notes/obrc/README.md) · [tx README](src/main/java/com/example/demo/notes/tx/README.md) · [jpa README](src/main/java/com/example/demo/notes/jpa/README.md) · [durability README](src/main/java/com/example/demo/notes/durability/README.md) · [resilience README](src/main/java/com/example/demo/notes/resilience/README.md) · [latency README](src/main/java/com/example/demo/notes/latency/README.md) · [dualwrite README](src/main/java/com/example/demo/notes/dualwrite/README.md) · [replication README](src/main/java/com/example/demo/notes/replication/README.md) · [writepath README](src/main/java/com/example/demo/notes/writepath/README.md) · [deploy README](src/main/java/com/example/demo/notes/deploy/README.md) · [obs README](src/obs/java/com/example/demo/notes/obs/README.md) · [ctr README](src/ctr/java/com/example/demo/notes/ctr/README.md) · [cache README](src/cache/java/com/example/demo/notes/cache/README.md) · [ddl README](src/ddl/java/com/example/demo/notes/ddl/README.md) · [sieve README](src/sieve/java/com/example/demo/notes/sieve/README.md) · [fail README](src/fail/java/com/example/demo/notes/fail/README.md) · [commit README](src/commit/java/com/example/demo/notes/commit/README.md) · [prof README](src/prof/java/com/example/demo/notes/prof/README.md) · [legacy README](src/legacy/java/com/example/demo/notes/legacy/README.md) · [basics README](src/main/java/com/example/demo/notes/basics/README.md) 참고.
