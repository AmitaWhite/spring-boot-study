# 학습 문서 목차

이 레포의 문서는 두 갈래로 나뉜다.

| 폴더               | 기준       | 내용                                             |
| ------------------ | ---------- | ------------------------------------------------ |
| [`book/`](book/)   | 책 장 순서 | 「처음부터 제대로 배우는 스프링부트」 진도 기록  |
| [`notes/`](notes/) | 주제 단위  | 책과 별개로 파고든 개념, 실무에서 생길 법한 고민 |

---

## book — 책 진도

| 장               | 문서                             | 코드                                                                                            |
| ---------------- | -------------------------------- | ----------------------------------------------------------------------------------------------- |
| (진도 기록 예정) | [book/README.md](book/README.md) | [`book-practice/`](../book-practice/README.md) (처음 만든 `coffee/` · `product/`는 그대로 둔다) |

## notes — 주제별 노트

> **공부 순서**: 노트마다 `study.md`(1년 차 학습판)가 있으면 그것부터. 자료를 만드는 쪽의 원칙은 [LEARNING-DESIGN.md](LEARNING-DESIGN.md).

> **공부 상태**: 어디까지 공부했는지는 아래 표 한 곳에 적는다. 학습자가 직접 고쳐 커밋하거나, 점검 세션이 확인받고 "공부 상태: <노트> <상태> (학습자 확인)"으로 커밋한다. 표에 없는 노트는 아직 시작 전이다.
>
> | 노트                                 | 상태    | 날짜         | 기록                                      |
> | ------------------------------------ | ------- | ------------ | ----------------------------------------- |
> | [기초 07 웹](notes/basics/07-web.md) | 공부 중 | 2026-12-21 ~ | [점검 기록](notes/basics/check-log-07.md) |
>
> 상태: **공부 중** → **끝**(할 수 있다를 다 해 봤다) → **점검함**(Claude와 대화 점검까지 했다)

> **질문으로 따라가기**: 공부하다 생긴 질문을 Claude와 질문으로 풀어 간 기록은 [qna/](qna/README.md).

처음이라면 **기초 개념**부터 — 다른 노트들이 "안다고 치고" 넘어가는 단어를 풀어 둔 곳이다.

노트는 만든 순서가 아니라 **줄기**로 묶었다. 같은 줄기 안에서는 위에서 아래로 읽으면 앞 노트가 뒤 노트의 "먼저 읽으면 좋은 것"이 된다. `└ 심화`는 바로 위 기본 노트의 한 절에서 갈라져 한 번 더 파고든 노트다. 1년 차 범위 밖이니 부모 노트를 끝낸 뒤 궁금할 때만 연다. `└ 실무`는 기본 노트의 개념이 실제 코드에서 사고로 터지는 장면이다. 1년 차 범위 안이니 부모 노트를 끝낸 뒤 이어서 본다(심화 · 실무 모두 폴더는 `notes/` 아래에 나란히 둔다).

> **1년 차 추천 경로**: Spring 기초 → 트랜잭션 → JPA → 스레드 모델 → 외부 호출 → 지연 측정 → 두 번 쓰기 → 캐시 → 배포 생명주기. 실무에서 가장 먼저 만나는 장면 순서다. 나머지는 이 경로를 걷다가 막히는 곳이 생길 때 그 줄기로 들어간다.

| 주제                                                                                                                                                | 개념                             | 실습                    | 시각화 | 코드            |
| --------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------- | ----------------------- | ------ | --------------- |
| **기초 개념** — 컴퓨터 구조 · OS · JVM · 네트워크 · DB · 동시성 · 웹(서블릿) · 예외 · 파일과 디스크 · 컨테이너 · 보안 · 어노테이션 · 확장 · [용어집](notes/basics/glossary.md) | [README](notes/basics/README.md) | 문서마다 "직접 해 보기" | —      | `notes/basics/` |

**요청 처리** — 요청 하나가 서버를 지나가는 길: 스레드 · 외부 호출 · 측정 · 관측

| 주제                                                                                                                                                                                                                              | 개념                                                                                                | 실습                                            | 시각화                                          | 코드                                                                                       |
| --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------- | ----------------------------------------------- | ----------------------------------------------- | ------------------------------------------------------------------------------------------ |
| Spring 기초 — IoC/DI, 빈 생명주기, DispatcherServlet, 어노테이션                                                                                                                                                                  | [concept](notes/spring-fundamentals/concept.md)                                                     | [runbook](notes/spring-fundamentals/runbook.md) | [visual](notes/spring-fundamentals/visual.html) | `notes/lifecycle/`                                                                         |
| └ 실무: Spring Security 필터 체인 — 필터 16개의 순서 · 401과 403 · CSRF 403이 /error에서 401로 덮이는 길 · 내 필터가 두 번 도는 이유 · ThreadLocal과 물려받기 모드 · bcrypt와 HTTP Basic의 처리량                                 | [concept](notes/security-chain/concept.md)                                                          | [runbook](notes/security-chain/runbook.md)      | [visual](notes/security-chain/visual.html)      | `src/sec` (`./gradlew secLab`)                                                             |
| └ 실무: JWT로 로그인할 때 — 토큰은 암호화가 아니다(Base64URL) · 서명이 막는 것(role 고침 · `alg: none` · 짧은 키) · 만료 뒤 60초 허용 · 로그아웃 · 권한 변경 뒤에도 사는 토큰과 막을 목록 · 쿠키로 읽게 바꾸면 CSRF 검사가 빠진다 | [concept](notes/jwt/concept.md) · [runbook](notes/jwt/runbook.md) · [visual](notes/jwt/visual.html) |                                                 |                                                 |                                                                                            |
| └ 실무: 예외가 HTTP 응답이 될 때 — 기본 /error 응답 · `@Valid` 실패 · `@RestControllerAdvice` 한 형식 · ProblemDetail · advice가 못 잡는 곳 · 409 뒤 커밋 · 로그 두 번                                                            | [concept](notes/error-response/concept.md)                                                          | [runbook](notes/error-response/runbook.md)      | [visual](notes/error-response/visual.html)      | `src/err` (`./gradlew errLab`, 실제 서버 · H2 · spring-boot-starter-validation(새로 받음)) |
| └ 실무: 검증 규칙을 직접 만들 때 — `@Constraint`와 `ConstraintValidator` · 필수 요소를 빠뜨리면 첫 검사에서 500 · `@Retention`이 없으면 조용히 0건 · null은 통과 · 클래스 레벨 제약과 빈 `errors` · 그룹이 `Default`를 빠뜨리면 200 · `javax` 메시지 키 · 입력을 메시지에 넣을 때 · 검사기의 `@Autowired`와 JPA · 공유 인스턴스 · 안쪽 객체의 `@Valid` | [concept](notes/validation-custom/concept.md) | [runbook](notes/validation-custom/runbook.md) | [visual](notes/validation-custom/visual.html) | `src/valid` (`./gradlew validLab`, 서버는 HTTP 장면만 · javax validation-api(새로 받음)) |
| └ 실무: 내 어노테이션이 안 먹을 때 — 애스펙트가 빈인가 · 포인트컷 오타는 조용히 0줄 · 자기 호출 · `final`은 NPE · `@Retention`을 빠뜨리면 · 인터페이스 메서드와 JDK 프록시 · `@AliasFor` 합성 · 인터셉터의 `HandlerMethod` | [concept](notes/annotation-aop/concept.md) | [runbook](notes/annotation-aop/runbook.md) | [visual](notes/annotation-aop/visual.html) | `src/aop` (`./gradlew aopLab`, 서버는 `web`만 · spring-boot-starter-aop(새로 받음)) |
| 스레드 모델 — Tomcat 풀 · acceptCount · nginx · WebFlux · 가상 스레드 · C10K                                                                                                                                                      | [concept](notes/thread-model/concept.md)                                                            | [runbook](notes/thread-model/runbook.md)        | [visual](notes/thread-model/visual.html)        | `notes/threads/`                                                                           |
| └ 심화: Java 메모리 모델 — 쓰고 나서 읽기 · JIT가 바꾸는 순서 · volatile과 happens-before · 안전한 공개                                                                                                                           | [concept](notes/jmm/concept.md)                                                                     | [runbook](notes/jmm/runbook.md)                 | [visual](notes/jmm/visual.html)                 | `src/jmm` (`./gradlew jmmLab`, JCStress)                                                   |
| └ 실무: 리버스 프록시 앞에서 — 502와 504(끝 구절로 단계 읽기) · 504 뒤에도 앱은 일한다 · 499 · 위조한 X-Forwarded-For가 남는 길(사설 대역을 믿는 기본값 · 쿠버네티스면 적지 않아도 native) · Host 위조 · POST는 다시 안 보낸다 · 느린 GET은 서버 수만큼 · nginx 1.29.7부터 keepalive가 기본 · 413은 앱이 모른다 · reload와 graceful shutdown · Caddy 기본값 | [concept](notes/reverse-proxy/concept.md) | [runbook](notes/reverse-proxy/runbook.md) | [visual](notes/reverse-proxy/visual.html) | `src/proxy` (`./gradlew proxyLab`, nginx · Caddy 컨테이너) |
| └ 심화: HTTP/2 · HTTP/3 — 연결 하나에 요청 여럿 · ALPN과 h2c(평문의 자바 `HttpClient`는 조용히 1.1) · 느린 응답 하나가 막는 것 · 손실 5%에서 연결 하나에 몰면 느림(버전이 아니라 연결 수) · QUIC과 Alt-Svc · 프록시 뒤의 앱은 1.1 · RST_STREAM · GOAWAY · 자바 `HttpClient`의 연결 100개와 `too many concurrent streams` | [concept](notes/http2/concept.md) | [runbook](notes/http2/runbook.md) | — | `docs/notes/http2/lab` (`run.sh`, nginx · Caddy 컨테이너 · netem) · `src/http2` (`./gradlew http2Lab`) |
| 외부 호출과 장애 전파 — 타임아웃 · 커넥션 풀 · 재시도 · 서킷 브레이커 · 리틀의 법칙                                                                                                                                               | [concept](notes/resilience/concept.md)                                                              | [runbook](notes/resilience/runbook.md)          | [visual](notes/resilience/visual.html)          | `notes/resilience/` · 자바만 (가짜 외부 서버, Docker 없음)                                 |
| └ 실무: TLS/HTTPS — 인증서가 거절될 때 — 사슬 읽기(`openssl s_client`) · PKIX · 이름 · 만료 오류 글자 표 · 신뢰 저장소와 "모두 믿기" · 왕복과 세션 재개 · mTLS | [concept](notes/tls/concept.md) | [runbook](notes/tls/runbook.md) | — | `notes/tls/lab/` (Docker: nginx · Temurin · Python 컨테이너, 자바 단일 파일) |
| └ 심화: TCP 연결이 느릴 때 — 작은 쓰기 두 번 = 40ms · TIME_WAIT과 포트 고갈 · accept 대기열과 SYN 재전송 (Linux)                                                                                                                  | [concept](notes/tcp/concept.md)                                                                     | [runbook](notes/tcp/runbook.md)                 | [visual](notes/tcp/visual.html)                 | `src/tcp` (`./gradlew tcpLab`, Docker · Linux 컨테이너)                                    |
| 측정을 믿을 수 있나 — 백분위수 · 팬아웃 · 조정된 누락 · 이용률의 벽 · 헤지 · Micrometer                                                                                                                                           | [concept](notes/latency/concept.md)                                                                 | [runbook](notes/latency/runbook.md)             | [visual](notes/latency/visual.html)             | `notes/latency/` · 자바만 (Docker 없음)                                                    |
| 관측 비용 — 로그 한 줄 · 비동기 큐의 버림 · 예외 로그 · 메트릭 찾기 · 카디널리티 · 스팬 · 샘플링 · 실제 앱                                                                                                                        | [concept](notes/observability/concept.md)                                                           | [runbook](notes/observability/runbook.md)       | [visual](notes/observability/visual.html)       | `src/obs/` · 실험 전용 소스 세트 (brave · prometheus 내려받음)                             |

**데이터 정합성** — 같은 데이터를 여러 곳에서 만질 때: 트랜잭션 · JPA · 두 번 쓰기 · 복제 · 샤딩 · 캐시

| 주제                                                                                                                                      | 개념                                                                                | 실습                                        | 시각화                                      | 코드                                                                                             |
| ----------------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------- | ------------------------------------------- | ------------------------------------------- | ------------------------------------------------------------------------------------------------ |
| 트랜잭션 · 동시성 — 격리 수준 · MVCC · 락 · `@Transactional` · 재고 · 커넥션 풀 · Redis 락                                                | [**study**](notes/transactions/study.md) · [concept](notes/transactions/concept.md) | [runbook](notes/transactions/runbook.md)    | [visual](notes/transactions/visual.html)    | `notes/tx/` · `notes/transactions/sql/` (Docker) · 연습 `src/practice/`                          |
| └ 실무: 실패 신호 — 서비스 다섯의 실패 처리 · rollback-only · 반복문 중간 실패 · PostgreSQL에서 삼킨 실패 · mapper 반환값 · 로그 · 고치기 | [concept](notes/failure-signals/concept.md)                                         | [runbook](notes/failure-signals/runbook.md) | [visual](notes/failure-signals/visual.html) | `src/fail/` · H2 / Docker (mysql:8.0 · postgres:16-alpine) · PostgreSQL JDBC 드라이버(새로 받음) |
| └ 실무: 커밋은 무엇을 기다리나 — 같은 1,000행 커밋 횟수 · 큰 트랜잭션이 옆 커밋을 세움 · 그룹 커밋 · 커밋 뒤 메일 · 청크                  | [concept](notes/commit/concept.md)                                                  | [runbook](notes/commit/runbook.md)          | [visual](notes/commit/visual.html)          | `src/commit/` · Docker (mysql:8.0)                                                               |
| └ 심화: 내구성 · fsync — 커밋이 디스크에 닿기까지 · macOS F_FULLFSYNC · 그룹 커밋 · 컨테이너                                              | [concept](notes/durability/concept.md)                                              | [runbook](notes/durability/runbook.md)      | [visual](notes/durability/visual.html)      | `notes/durability/` · C · 셸 · Docker (MySQL / PostgreSQL / Redis)                               |
| JPA 성능 — 영속성 컨텍스트 · N+1 · fetch join · 페이징 · 배치 INSERT · 벌크 · OSIV                                                        | [concept](notes/jpa/concept.md)                                                     | [runbook](notes/jpa/runbook.md)             | [visual](notes/jpa/visual.html)             | `notes/jpa/` · H2 / MySQL (Docker)                                                               |
| └ 실무: MyBatis는 DB에 무엇을 보내나 — `#{}` · `${}` · 1만 행 넣기 4가지 · N+1 · 1차 캐시                                                 | [concept](notes/mybatis/concept.md)                                                 | [runbook](notes/mybatis/runbook.md)         | [visual](notes/mybatis/visual.html)         | `src/mb` (`./gradlew mbLab`, Docker · MySQL 8.0)                                                 |
| └ 실무: 시각이 9시간 어긋날 때 — JVM 시간대 · DATETIME과 TIMESTAMP · 드라이버 설정 조합 · JPA · "오늘"의 경계 · 소수 초 · JSON            | [concept](notes/datetime/concept.md)                                                | [runbook](notes/datetime/runbook.md)        | [visual](notes/datetime/visual.html)        | `src/dt` (`./gradlew dtLab`, Docker · MySQL 8.0)                                                 |
| └ 실무: 같은 객체란 — `equals`만 쓰면 `HashSet`이 못 찾는다 · 넣은 뒤 바꾼 필드 · delombok으로 본 생성 코드 · `callSuper` 경고와 사라진 주문 · `canEqual`과 대칭 · `@Include`가 없으면 전부 같다 · 양방향 연관의 `StackOverflowError`(`List`와 `Set`이 다르다) · 프록시는 `canEqual`에서 SELECT · id `null`과 저장 뒤 해시 · 세 가지 쓰는 법 · `@Data` 엔티티는 조회에서 터진다 · `lombok.config` | [concept](notes/same-object/concept.md) | [runbook](notes/same-object/runbook.md) | [visual](notes/same-object/visual.html) | `src/same` (`./gradlew sameLab`, H2 · 서버 없음 · Lombok 1.18.46(새로 받음)) |
| 두 번 쓰기와 중복 — kill -9 · 아웃박스 · SKIP LOCKED · 멱등 처리 · 멱등 키 · `@Version` · If-Match                                        | [concept](notes/dual-write/concept.md)                                              | [runbook](notes/dual-write/runbook.md)      | [visual](notes/dual-write/visual.html)      | `notes/dualwrite/` · H2 (MySQL은 선택, Docker)                                                   |
| └ 실무: Kafka — 메시지가 사라지거나 두 번 올 때 — 큐가 아니라 로그 · `auto.offset.reset=latest` · `acks`별로 리더 죽이기 · 뒤처진 팔로워와 `acks=1` · `min.insync.replicas` · `send()` 반환값 · 갑자기 죽은 앱의 버퍼 · 멱등 프로듀서가 못 거르는 재전송 · 커밋 시점 다섯 가지 · 다시 띄우면 45초 · 기본 오류 처리기의 열 번과 버림 · DLT · 독 메시지 · 키와 순서 · 리밸런스 · `max.poll.interval.ms` · 랙 | [concept](notes/kafka/concept.md) | [runbook](notes/kafka/runbook.md) · [visual](notes/kafka/visual.html) |  | `src/kafka` (`./gradlew kafkaLab`, Docker 브로커 셋 · spring-kafka(새로 받음)) |
| 복제 지연 — readOnly 라우팅 · 옛 값 곡선 · 지연 계기 · 레플리카로 결정하기 · GTID 대기 · 세미 동기                                        | [concept](notes/replication/concept.md)                                             | [runbook](notes/replication/runbook.md)     | [visual](notes/replication/visual.html)     | `notes/replication/` · MySQL 두 대 (Docker)                                                      |
| 샤딩 — 파티셔닝 먼저 · 샤드 키 · 뜨거운 샤드 · 다시 나누기 · 샤드를 넘는 페이징 · 유니크 · 집계 · 이체 · 전역 ID · Redis Cluster          | [concept](notes/sharding/concept.md)                                                | [runbook](notes/sharding/runbook.md) · [visual](notes/sharding/visual.html)        |                                             | `src/shard` · MySQL 두 대 · Redis 세 대 (Docker)                                                 |
| 백업과 시점 복구 — 논리 · 물리 · 증분 · 쓰는 중에 뜨는 덤프(락 · 어긋남 · 스냅숏) · 사고 이벤트 찾기 · 위치 · GTID · 시각으로 이어 붙이기 · 새 서버에서 옮기기 · binlog 보관 · 잘린 백업 · RPO · RTO | [concept](notes/backup/concept.md) | [runbook](notes/backup/runbook.md) | — | `notes/backup/lab/` 셸 · Docker (mysql:8.0 + mysqlbinlog, 새로 받음 3.7MB) |
| 캐시 — `@Cacheable` 함정 · 키 · null · 직렬화 · 지우는 순서 · 스탬피드 · Redis 장애 · 교체 정책 · 명령 비용                               | [concept](notes/cache/concept.md)                                                   | [runbook](notes/cache/runbook.md)           | [visual](notes/cache/visual.html)           | `src/cache/` · Docker (redis:7-alpine · mysql:8.0)                                               |
| └ 심화: SIEVE — 큐 하나 · hand · 1비트, CLOCK과 한 군데 차이 · Zipf · 새 키 · 고리 · 인기 이동 · 여러 스레드 · Caffeine                   | [concept](notes/sieve/concept.md)                                                   | [runbook](notes/sieve/runbook.md)           | [visual](notes/sieve/visual.html)           | `src/sieve/` · 시뮬레이션 (Caffeine은 로컬 Maven 저장소)                                         |
| └ 실무: Redis를 하나 더 알 때 — `KEYS`가 옆을 230ms 붙잡고 `SLOWLOG`가 그 시간을 남긴다 · 해시 100만 `DEL` 0.35 ~ 1.2초, 리스트는 3ms · `timeout` 미설정이면 60초 · 타임아웃 난 `SET`도 들어간다 · 큰 응답 뒤 공유 커넥션은 더 오래 기다린다 · OK 받은 쓰기가 네트워크 끊김 뒤 승격에서 사라진다 · 빈 옛 마스터를 레플리카가 베낀다 · `WAIT`은 받은 수만 돌려준다 | [concept](notes/redis/concept.md) | [runbook](notes/redis/runbook.md) | [visual](notes/redis/visual.html) | `src/redis` (`./gradlew redisLab`, redis:7-alpine 넷) |

**DB 운영** — 쿼리 · 저장 구조 · 스키마 변경

| 주제                                                                                                                                                    | 개념                                           | 실습                                                                                  | 시각화                                         | 코드                                                              |
| ------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------- | ------------------------------------------------------------------------------------- | ---------------------------------------------- | ----------------------------------------------------------------- |
| MySQL 8 쿼리 튜닝 — 실행 계획 · 인덱스 · LATERAL · CTE · 통계                                                                                           | [concept](notes/mysql-query-tuning/concept.md) | [README](notes/mysql-query-tuning/README.md) · [labs](notes/mysql-query-tuning/labs/) | [visual](notes/mysql-query-tuning/visual.html) | `notes/mysql-query-tuning/sql/` (Docker)                          |
| └ 심화: 쓰기 경로 — PK 설계 · 페이지 분할 · 버퍼 풀의 벽 · 쓰기 증폭 · flush_method · doublewrite · 저장소                                              | [concept](notes/write-path/concept.md)         | [runbook](notes/write-path/runbook.md)                                                | [visual](notes/write-path/visual.html)         | `notes/writepath/` · MySQL / PostgreSQL (Docker)                  |
| └ 실무: 페이지를 넘길수록 느려질 때 — 뒤 페이지의 OFFSET · 지연 조인 · keyset 커서 · 정렬 키 동률의 중복 · 넘기는 사이 새 글 · COUNT와 `Page` · `Slice` | [concept](notes/paging/concept.md)             | [runbook](notes/paging/runbook.md)                                                    | [visual](notes/paging/visual.html)             | `src/page` (`./gradlew pageLab`, MySQL 컨테이너 18310 · 100만 행) |
| DDL — 메타데이터 락 대기열 · `lock_wait_timeout` · INSTANT · INPLACE · COPY · 배포 중 매퍼 · expand/contract · 채우기 · 한도                            | [concept](notes/ddl/concept.md)                | [runbook](notes/ddl/runbook.md)                                                       | [visual](notes/ddl/visual.html)                | `src/ddl/` · Docker (mysql:8.0)                                   |

**배포 · 운영** — 프로세스가 뜨고 지고, 컨테이너 안에서 돌고, 느려졌을 때

| 주제                                                                                                                                                                                                     | 개념                                         | 실습                                         | 시각화                                       | 코드                                                                                  |
| -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------- | -------------------------------------------- | -------------------------------------------- | ------------------------------------------------------------------------------------- |
| 배포 생명주기 — graceful · 드레인 지연 · 종료 예산 · @Async 유실 · 시작 내역 · AppCDS · lazy · C1                                                                                                        | [concept](notes/deploy/concept.md)           | [runbook](notes/deploy/runbook.md)           | [visual](notes/deploy/visual.html)           | `notes/deploy/` · H2 · 레포 앱 jar                                                    |
| └ 실무: 스케줄 작업이 겹칠 때 — 스케줄러 스레드 하나의 줄 · fixedRate · fixedDelay · cron과 늦은 회차 · cron 시간대 · 예외 · 서버 둘(GET_LOCK · SKIP LOCKED · ShedLock) · 일하던 서버가 죽으면 · 배포 중 | [concept](notes/scheduling/concept.md)       | [runbook](notes/scheduling/runbook.md)       | [visual](notes/scheduling/visual.html)       | `src/sched` (`./gradlew schedLab`, MySQL 컨테이너 18320 · ShedLock 7.13.0(새로 받음)) |
| 컨테이너 안의 JVM — 힙 비율 · GC 선택 · 자바 OOM과 137 · NMT · 페이지 캐시 · CPU 쿼터 절벽 · 시작 시간                                                                                                   | [concept](notes/container-jvm/concept.md)    | [runbook](notes/container-jvm/runbook.md)    | [visual](notes/container-jvm/visual.html)    | `src/ctr/` · Docker (eclipse-temurin:21-jdk)                                          |
| 배치가 느릴 때 — CPU냐 기다림이냐 · self와 포함 · 불꽃 그래프 · wall 모드 · 스레드 덤프의 RUNNABLE · 락 · 떠 있는 JVM에 붙기                                                                             | [concept](notes/profiling/concept.md)        | [runbook](notes/profiling/runbook.md)        | [visual](notes/profiling/visual.html)        | `src/prof/` · JFR · Docker (mysql:8.0) · async-profiler(새로 받음)                    |
| └ 심화: 10억 행 집계(1BRC) — JVM 최적화 · JIT · GC · mmap · SWAR · GraalVM                                                                                                                               | [concept](notes/one-billion-rows/concept.md) | [runbook](notes/one-billion-rows/runbook.md) | [visual](notes/one-billion-rows/visual.html) | `notes/obrc/`                                                                         |
| └ 심화: 거짓 공유 · 카운터 · JMH — 자기 칸만 썼는데 느려진다 · AtomicLong vs LongAdder · @Contended · nanoTime 0ns                                                                                       | [concept](notes/false-sharing/concept.md)    | [runbook](notes/false-sharing/runbook.md)    | [visual](notes/false-sharing/visual.html)    | `src/fs` (`./gradlew fsLab`)                                                          |

**코드 · 테스트** — 테스트 없는 코드를 안전하게 고칠 때

| 주제                                                                                                                                                                                                                                               | 개념                                     | 실습                                     | 시각화                                   | 코드                                                                |
| -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------- | ---------------------------------------- | ---------------------------------------- | ------------------------------------------------------------------- |
| 테스트 없는 코드 바꾸기 — 이음매(static 필드 · 인자 · 생성자 · ThreadLocal) · 동작 고정 테스트 · 골든 마스터 · 병렬 테스트와 static · 리팩터링과 동작 변경 커밋 나누기                                                                             | [concept](notes/legacy-seams/concept.md) | [runbook](notes/legacy-seams/runbook.md) | [visual](notes/legacy-seams/visual.html) | `src/legacy/` · `src/legacyTest/` · JUnit만                         |
| └ 실무: 테스트가 느릴 때 — 컨텍스트가 몇 번 뜨나(캐시 키) · `@MockitoBean` · `@DirtiesContext`와 캐시 크기 · `@WebMvcTest` · `@DataJpaTest` · 테스트의 `@Transactional`이 숨기는 제약 위반 · 지연 로딩 · `RANDOM_PORT` · 순서에 따라 깨지는 테스트 | [concept](notes/test-speed/concept.md)   | [runbook](notes/test-speed/runbook.md)   | [visual](notes/test-speed/visual.html)   | `src/tspeed` (`./gradlew tspeedLab`, JUnit · H2, 새로 받은 것 없음) |

부모가 임시인 심화도 있다. **내구성**은 지금 트랜잭션 노트 2-2절(커밋의 D) 아래에 두었지만, 실제 출발점은 JPA 8-5절 "커밋 200번이 왜 비쌌나"다. 그 질문을 앱 쪽에서 잰 [커밋 노트](notes/commit/concept.md)가 생겼으니, 내구성은 커밋 노트 3 · 4절에서 "fsync가 정말 대부분인가"가 궁금할 때 연다. **1BRC**는 2026-12-23에 부모(배치가 느릴 때)가 생겨 그 아래로 옮겼다.

> `visual.html`은 의존성 없는 단일 HTML이다. GitHub 웹에서는 소스로만 보이니 클론 후 브라우저로 연다.

---

## 새 주제 추가하는 법

먼저 [LEARNING-DESIGN.md](LEARNING-DESIGN.md)를 읽는다. 노트 머리 · 끝의 형식은 거기에 있다.

1. `docs/notes/<주제-이름>/` 폴더를 만든다 (kebab-case)
2. 안에 둘 것
   - `concept.md` — 개념 정리
   - `runbook.md` — 직접 실행해서 확인하는 절차. **기대 출력은 실제로 돌려서 받은 값**으로, 반복 횟수와 함께
   - `visual.html` — 노트마다 하나. 형식은 [visual-kit/SPEC.md](visual-kit/SPEC.md)
   - `review.md` — 검토자를 두었다면 받은 것 · 받지 않은 것
3. 실행할 예제 코드는 별도 소스 세트 `src/<주제>/`에 두고, `build.gradle`에 `<주제>Lab` 태스크를 만든다(예: `src/sec` · `secLab`, `src/fs` · `fsLab`). 새 의존성은 그 소스 세트에만 넣어 레포 앱 클래스패스에 섞이지 않게 한다. 오래된 노트는 `src/main/java/com/example/demo/notes/<패키지>/`에 있다.
4. 같이 고칠 곳
   - 이 표와 루트 [README.md](../README.md)의 목차(심화 · 실무면 부모 바로 아래 `└` 줄)
   - [basics/README.md](notes/basics/README.md)의 선행 표 · [용어집](notes/basics/glossary.md)
   - 부모 노트에서 내려오는 링크(심화 · 실무)
   - [visual-kit/shelf.py](visual-kit/shelf.py)의 `GROUPS` · `CHILDREN` · `APPLIED`(개수는 책장이 저절로 센다)
   - 앵커는 `gh api markdown -f mode=markdown -f text="## 제목"`의 `id`로 확인한다

실무에서 나온 주제도 특정 회사의 코드·도메인 용어를 쓰지 않고 일반적인 예시로 새로 짠다.
