# 다음 주제 후보 (초안)

만든 방법: 서브 에이전트 3명이 서로 다른 관점으로 후보를 냈어요.
1명은 기존 노트의 빈칸을 이어 가는 관점, 1명은 실무 관점, 1명은 연구자 관점이에요.
그다음 교차 검토자가 겹치는 후보를 합치고, 이 맥에서 실측할 수 있는지와 참고 문헌이 맞는지 점검했어요.
마지막으로 PM이 순위를 정리했어요.
원본 목록은 스크래치 폴더에 있어요(A · B · C · D 파일).

"다운로드"는 새 의존성이나 Docker 이미지가 필요한지를 뜻해요. 필요하면 시작 전에 허락을 받아요.

## 추천 순위

| #   | 주제                                                                                                              | 한 줄                                                                                                                                       | 잇는 노트                         | 다운로드                                                    |
| --- | ----------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------- | ----------------------------------------------------------- |
| 1   | ✅ [측정을 믿을 수 있나 — 꼬리 지연 · 조정된 누락 · 이용률의 벽](notes/latency/concept.md) (12월 12일)            | 닫힌 루프 부하기는 p99를 속여요. 열린 루프로 다시 재고, 이용률 70~90%에서 지연이 꺾이는 곳을 찾고, hedging · 마감 시간 전파로 꼬리를 깎아요 | resilience · thread-model         | 없음 (HdrHistogram은 선택)                                  |
| 2   | ✅ [두 번 쓰기와 중복 — 아웃박스 · 멱등 키 · 낙관적 락](notes/dual-write/concept.md) (12월 12일)                  | `AFTER_COMMIT` 직후 kill -9를 넣어 유실 · 중복을 재현해요. DB 테이블 큐 + `SKIP LOCKED` + 유니크 멱등 키로 at-least-once를 완성해요         | transactions · resilience · jpa   | 없음 (Kafka는 후속 선택편 → [Kafka 노트](notes/kafka/concept.md)) |
| 3   | ✅ [복제 지연 — `readOnly = true`가 약속하지 않는 것](notes/replication/concept.md) (12월 12일)                   | MySQL 소스 · 레플리카를 Docker로 띄워 "방금 쓴 걸 못 읽는" 비율을 재요. 라우팅 · GTID 대기 같은 완화책의 비용도 재요                        | transactions · durability         | 아마 없음 (기존 MySQL 이미지 재사용)                        |
| 4   | ✅ [쓰기 경로 총정리 — PK 설계 · 페이지 분할 · 쓰기 증폭 · flush_method](notes/write-path/concept.md) (12월 12일) | auto-increment · UUIDv4 · UUIDv7 PK가 B-트리와 fsync에 남기는 비용을 재요. "PK를 뭘로 할까"에 숫자로 답해요                                 | durability · mysql-query-tuning   | 없음                                                        |
| 5   | ✅ [DDL 한 줄이 서비스를 세운다 — 온라인 DDL · 메타데이터 락 대기열](notes/ddl/concept.md) (12월 16일)            | 긴 트랜잭션 하나 뒤에 ALTER가 서면 모든 쿼리가 줄을 서요. 이걸 재현하고, expand/contract와 INSTANT · INPLACE를 비교해요                     | mysql-query-tuning · transactions | 없음 (Flyway는 선택)                                        |
| 6   | ✅ [캐시 — 적중률 · 스탬피드 · 정합성](notes/cache/concept.md) (12월 15일)                                        | 만료 순간에 DB로 몰리는 요청을 재현하고 막아요(single-flight · 조기 갱신). 갱신 경쟁으로 낡은 값이 남는 경우도 재현해요                     | resilience · jpa                  | **필요** (data-redis · mybatis starter, 실험 소스 세트에만) |

6에서 갈라진 심화 노트: [SIEVE — LRU보다 단순한 교체 알고리즘](notes/sieve/concept.md) (12월 16일). 학습자가 요청해서 만들었어요(LEARNING-DESIGN "깊이 두 단계").

### 차점에서 올린 것 (5 · 6보다 먼저)

2026-12-12에 차점 셋을 목록에 올리고, 5 · 6보다 먼저 하기로 했어요.
진행 순서는 **7 → 8 → 9 → 5 → 6**이에요.
7 · 8 · 9 · 6은 2026-12-15에, 5는 2026-12-16에 끝냈어요(1 · 2 · 3 · 4는 2026-12-12). 더 흔히 쓰는 스택(MyBatis · Redis)에 가까운 6을 5보다 먼저 했어요. 목록의 주제는 모두 끝났어요.

| #   | 주제                                                                                        | 한 줄                                                                                                                                               | 잇는 노트                                     | 다운로드                                                  |
| --- | ------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------- | --------------------------------------------------------- |
| 7   | ✅ [배포 생명주기 — 그레이스풀 셧다운 · 시작 시간](notes/deploy/concept.md) (12월 15일)     | SIGTERM이 온 순간 처리 중 · 새로 오는 요청 · 비동기 작업이 어떻게 되는지 재요. 시작 시간은 AppCDS · lazy 초기화 등으로 얼마나 줄고 대가는 뭔지 재요 | spring-fundamentals · resilience · dual-write | 없음                                                      |
| 8   | ✅ [관측 비용 — 로그 · 메트릭 · 트레이싱](notes/observability/concept.md) (12월 15일)       | 로그 한 줄 · 메트릭 · 트레이싱 스팬이 요청 하나에 얹는 시간과 할당을 재요                                                                           | latency · thread-model                        | 없음 (micrometer · brave는 캐시에 있어요. 쓰기 전에 확인) |
| 9   | ✅ [컨테이너 안의 JVM — 메모리 · GC · CPU 제한](notes/container-jvm/concept.md) (12월 15일) | MaxRAMPercentage · OOMKilled · GC 선택 · CPU 제한이 JVM에 어떻게 보이는지 재요                                                                      | one-billion-rows · thread-model               | **필요** (JDK가 든 Docker 이미지)                         |

### 학습 중에 나온 후보

- ✅ **[Kafka — 메시지가 사라지거나 두 번 올 때](notes/kafka/concept.md)** (2026-12-26): [두 번 쓰기](notes/dual-write/concept.md) 8-1절이 "다운로드가 필요해 실험하지 않았다"고 남긴 빈칸이에요. 브로커 셋(KRaft)에 대고 `acks`별로 리더를 죽여 잃는 수, `send()` 반환값을 버릴 때, 멱등 프로듀서가 거르는 재전송과 못 거르는 재전송, 오프셋 커밋 시점 다섯 가지의 중복 · 빠짐, 기본 오류 처리기 · DLT · 독 메시지, 키와 순서, 리밸런스, 랙을 쟀어요. Debezium · Kafka 트랜잭션은 건너뛰기 표에 남겼어요.
- ✅ **[실패 신호 — 통합 저장에서 실패는 어떻게 위로 올라가나](notes/failure-signals/concept.md)** (2026-12-23): 실무 코드에서 나온 질문이에요. 서비스 여러 개를 부르는 `@Transactional` 통합 저장 메서드에서, 서비스마다 실패를 `throws Exception` · `false` · 행 수 0 · try-catch로 다르게 알리면 무엇이 롤백되고 무엇이 반쪽 커밋되나. MyBatis · H2 · MySQL · PostgreSQL로 재요. 기초 쪽 바탕으로 [기초 08. 예외](notes/basics/08-exceptions.md)를 같이 만들었어요.
- ✅ **[커밋은 무엇을 기다리나](notes/commit/concept.md)** (2026-12-23): 실패 신호 노트와 같은 트랜잭션 아래 실무 노트예요. 같은 1,000행을 커밋 횟수만 바꿔 넣고, 큰 트랜잭션이 옆 커밋을 세우는 시간 · 그룹 커밋 · 커밋 뒤에 보내는 메일을 MySQL로 쟀어요.
- ✅ **[MyBatis는 DB에 무엇을 보내나](notes/mybatis/concept.md)** (2026-12-24): 실패 신호 노트와 같은 실무 코드에서 나왔어요. 매퍼 한 줄이 서버에 보내는 문장과 횟수를 general log · 상태 카운터로 셌어요(`#{}` · `${}`, 1만 행 넣기 4가지, N+1, 1차 캐시). JPA 노트 아래 실무 노트예요.
- ✅ **[시각이 9시간 어긋날 때](notes/datetime/concept.md)** (2026-12-24): 같은 순간 하나가 자바 · JDBC 드라이버 · MySQL · JSON을 지나며 어떤 글자로 적히는지 쟀어요(JVM 시간대, `DATETIME`과 `TIMESTAMP`, 드라이버 설정 조합, JPA, "오늘"의 경계, 소수 초 반올림). MyBatis 노트 다음 JPA 아래 실무 노트예요.
- ✅ **[예외가 HTTP 응답이 될 때](notes/error-response/concept.md)** (2026-12-25): 기초 08 · 실패 신호 노트가 "지금은 건너뛰어도 되는 것"으로 미룬 `@ControllerAdvice`의 계기를 받았어요. 아무것도 안 했을 때 Boot의 응답, `@Valid` 실패, advice로 한 형식 만들기, advice가 못 잡는 곳(필터 · 응답 커밋 뒤 · `@Async`), Security와 함께일 때를 실제 서버로 쟀어요. Spring 기초 아래 실무 노트예요.
- ✅ **[페이지를 넘길수록 느려질 때](notes/paging/concept.md)** (2026-12-25): MySQL 튜닝 노트의 실행 계획을 게시판 목록에 대 봤어요. 뒤 페이지의 OFFSET이 읽는 행, 지연 조인 · keyset, 정렬 키가 겹칠 때와 넘기는 사이 새 글이 들어올 때의 중복, COUNT와 Spring Data `Page` · `Slice`를 100만 행 컨테이너로 쟀어요. MySQL 튜닝 아래 실무 노트예요.
- ✅ **[스케줄 작업이 겹칠 때](notes/scheduling/concept.md)** (2026-12-25): 1년 차가 처음 맡는 정산 · 만료 처리 같은 `@Scheduled` 작업에서 틀리기 쉬운 곳을 쟀어요. 스케줄러 스레드 하나의 줄, fixedRate · fixedDelay · cron과 늦은 회차, UTC 컨테이너의 cron 시간대, 서버 둘에서 두 번 도는 것과 GET_LOCK · SKIP LOCKED · ShedLock, 배포 중에 돌던 작업이에요. 배포 생명주기 아래 실무 노트예요.
- ✅ **[테스트가 느릴 때](notes/test-speed/concept.md)** (2026-12-25): 테스트를 쓰기 시작하면 만나는 "테스트가 몇 분씩 걸린다 · 순서 따라 깨진다 · 테스트는 초록인데 운영에서 터진다"를 쟀어요. Spring 테스트 컨텍스트가 몇 번 뜨는지(캐시 키 · `@MockitoBean` · `@DirtiesContext`), 슬라이스 테스트, 테스트의 `@Transactional`이 숨기는 것이에요. 테스트 없는 코드 바꾸기 아래 실무 노트예요.
- ✅ **[JWT로 로그인할 때](notes/jwt/concept.md)** (2026-12-25): Security 필터 체인 노트의 "건너뛰어도 되는 것"에 있던 JWT. 토큰이 다 보인다 · 서명이 막는 것 · 만료 뒤 60초 · 로그아웃해도 사는 토큰 · 쿠키로 바꾸면 CSRF 검사가 빠진다(리소스 서버 설정이 토큰 있는 요청을 CSRF에서 뺀다)를 실측. `spring-boot-starter-oauth2-resource-server`를 `src/jwt`에만 받음.
- ✅ **[검증 규칙을 직접 만들 때](notes/validation-custom/concept.md)** (2026-12-25): [예외가 HTTP 응답이 될 때](notes/error-response/concept.md) 3절의 `@Valid`에 직접 만든 제약을 붙였어요. `@Phone`과 검사기, 필수 요소를 빠뜨리면 첫 검사에서 500 · `@Retention`이 없으면 에러 없이 0건, `@Phone Long`은 null이어도 500, null은 통과, 클래스 레벨 제약의 위반이 advice의 `errors`에서 빠지는 것, 그룹이 `Default`를 상속하지 않으면 빈 제목이 200으로 저장되는 것, `javax` 메시지 키 · 입력을 메시지에 이어 붙일 때, 검사기의 `@Autowired`(직접 만든 Validator · JPA 저장 직전에는 NPE), 검사기 인스턴스 공유, 본문이 목록일 때 · 서비스 계층의 인터페이스와 구현(HV000151) · 구현체가 없을 때를 쟀어요. `javax.validation:validation-api`를 `src/valid`에만 받음. 예외가 HTTP 응답이 될 때 아래 실무 노트예요.
- ✅ **[내 어노테이션이 안 먹을 때](notes/annotation-aop/concept.md)** (2026-12-25): [기초 12 어노테이션](notes/basics/12-annotations.md)이 "지금은 건너뛰어도 되는 것"으로 미룬 노트예요. 직접 만든 `@Timed`를 애스펙트 · 인터셉터로 읽게 하고, "먹었다" 세 조건을 하나씩 깨서 줄 수를 셌어요(`@Component` 없는 애스펙트, 포인트컷 오타는 DEBUG에만 남고 경고 없이 0줄, 자기 호출 · `final`은 NPE, `@Retention`을 빠뜨리면 돌다가 NPE · 묶기는 0줄, 인터페이스 메서드와 JDK 프록시, `@AliasFor` 합성, `HandlerMethod`). `spring-boot-starter-aop`를 `src/aop`에만 받음. Spring 기초 아래 실무 노트예요.
- ✅ **[같은 객체란](notes/same-object/concept.md)** (2026-12-25): [JPA 성능](notes/jpa/concept.md) 4-2 · 5-1에서 이어지는 실무 노트예요. `equals`만 쓰면 `HashSet` · `HashMap`이 못 찾는 것, Lombok `@EqualsAndHashCode`의 생성 코드를 delombok으로 열어 본 것(기본형 먼저 · getter 호출 · `final`이면 `canEqual` 없음 · `equals`만 쓰면 둘 다 안 만듦), `callSuper` 경고와 `HashSet`에서 사라지는 주문, 양방향 연관의 `StackOverflowError`(다시 읽은 `List`는 `hashCode`가 안 돌고 `Set`은 `ConcurrentModificationException`), 프록시는 `canEqual`에서 SELECT, id `null` 엔티티와 저장 뒤 해시(102 → 60), 세 가지 쓰는 법 비교, `@Data` 엔티티는 조회에서 터지는 것, `lombok.config`를 쟀어요. Lombok 1.18.46을 `src/same`에만 받음(`compileOnly` · `annotationProcessor`).
- ✅ **[배치가 느릴 때](notes/profiling/concept.md)** (2026-12-24): 느린 배치가 CPU를 쓰는지 기다리는지 가르는 법을 쟀어요(self와 포함, 불꽃 그래프, wall 모드, 스레드 덤프의 RUNNABLE, 락, 떠 있는 JVM에 붙기). 이 노트가 생겨 1BRC 노트가 그 아래 심화로 옮겨 갔어요.
- ✅ **[샤딩 — 한 DB에 안 들어갈 때](notes/sharding/concept.md)** (2026-12-26): 기초 13 6절의 개념 지도를 MySQL 두 대 · Redis 세 대로 손으로 대 봤어요. 파티셔닝으로 먼저 되는지, 범위 키의 뜨거운 샤드, 키에 없는 칸으로 찾기, `% 2 → % 3`에서 옮길 행, 샤드를 넘는 페이징 · 유니크 · TOP 5 · 이체(kill -9), 샤드마다 AUTO_INCREMENT와 시간순 ID, `MOVED` · `CROSSSLOT`을 쟀어요. 새 다운로드는 없어요.
- ✅ **[백업과 시점 복구](notes/backup/concept.md)** (2026-12-26): [기초 13 5-3](notes/basics/13-scale.md#5-3-실험--복제는-백업이-아니다) "복제는 백업이 아니다" 다음 질문이에요. 쓰기가 들어오는 중의 덤프 세 가지(기본값은 쓰기를 세우고 때로 앱 트랜잭션을 데드락으로 실패시킴 · 락을 빼면 상품 없는 주문 · `--single-transaction`), 뜨는 시간과 되살리는 시간, `WHERE` 없는 `DELETE`를 binlog에서 찾아 위치 · GTID · 시각으로 사고 하나만 빼고 이어 붙이기(시각은 같은 초가 잘림, 사고 뒤 0행 `UPDATE`는 안 돌아옴), 새 서버에서 지운 행만 옮기기, 지워진 binlog · 잘린 덤프가 오류 없이 지나가는 장면을 쟀어요. `mysql:8.0` 이미지에 없는 `mysqlbinlog` 때문에 같은 버전의 클라이언트 RPM(3.7MB)을 받았어요. 데이터 정합성 줄기의 기본 노트예요.
- ✅ **[Redis를 하나 더 알 때](notes/redis/concept.md)** (2026-12-26): [캐시 노트](notes/cache/concept.md)가 캐시 쪽에서 본 Redis를 Redis 자체에서 본 실무 노트예요. Redis 넷(혼자 하나 · 마스터 하나 · 레플리카 둘)을 띄워, `KEYS *` 한 번에 옆 `GET`이 230ms쯤 기다리는 것과 `SLOWLOG`로 찾기, 큰 키를 읽고 지우는 시간(`DEL` · `UNLINK`), Boot가 타임아웃을 안 적으면 Lettuce 기본 60초인 것과 타임아웃 난 `SET`도 들어간 것, 레플리카에서 바로 읽으면 안 보이는 쓰기, 네트워크가 끊긴 동안 OK를 받은 쓰기가 장애 조치 뒤 사라지는 것과 `WAIT`의 한계를 쟀어요.
- ✅ **[리버스 프록시 앞에서](notes/reverse-proxy/concept.md)** (2026-12-26): [스레드 모델 노트](notes/thread-model/concept.md) 6절에서 갈라진 실무 노트예요. Spring 앱 앞에 nginx(또는 Caddy)를 세우고 프록시의 기본값이 앱에 무엇을 하는지 쟀어요. 502와 504가 가르는 것, 504 · 499 뒤에도 앱은 끝까지 일하는 타임아웃 사슬, `X-Forwarded-For`를 누가 믿나(위조), GET · PUT은 다음 서버로 다시 가 두 번 처리되고 POST는 안 가는 재시도, nginx 1.29.7부터 기본이 된 keepalive, 앱 로그에 아무것도 없는 413, reload예요.
- ✅ **[DNS — 이름이 주소가 되기까지](notes/dns/concept.md)** (2026-12-27): [외부 호출과 장애 전파](notes/resilience/concept.md) 5 · 6절 아래 실무 노트예요. DB 장애 조치로 IP만 바뀌었을 때 자바 앱이 언제 새 기계로 가는지 쟀어요. JVM이 이름을 30초 기억하고 레코드 TTL은 읽지 않는 것(`networkaddress.cache.ttl`은 `-D`로 안 듣는 보안 속성), 리졸버가 바꾸기 전 TTL만큼 옛 답을 드는 것, 연결은 IP에 붙어 있어 풀이 옛 서버에 남는 것, 없는 이름도 캐시되는 것, `ndots:5`면 바깥 이름 한 번에 질의 8번, `/etc/hosts`가 DNS를 이기는 것이에요.
- ✅ **[TLS/HTTPS — 인증서가 거절될 때](notes/tls/concept.md)** (2026-12-27): [외부 호출 5절](notes/resilience/concept.md#5-연결은-비싸다--keep-alive--tls--time_wait)이 빈칸으로 남긴 세션 재개를 채운 실무 노트예요. 실습 CA(루트 → 중간 → 서버)를 만들고 일부러 틀린 인증서를 단 nginx에 curl · openssl · 자바로 붙어, `PKIX path building failed`를 중간 빠짐 · 자체 서명 · 모르는 루트로 가르는 법, curl은 되는데 자바만 거절하는 서버, SAN · 만료 오류 글자, `trustStore` · trust-all이 잃는 것, TLS 1.2는 2왕복 · 1.3은 1왕복과 재개의 효과, 프록시에서 TLS를 풀 때와 mTLS 맛보기를 쟀어요.
- ✅ **[HTTP/2 · HTTP/3 — 연결 하나에 요청 여럿](notes/http2/concept.md)** (2026-12-27): [스레드 모델 6절](notes/thread-model/concept.md#6-nginx--tomcat-앞에-세우는-이유)에서 갈라져 [리버스 프록시](notes/reverse-proxy/concept.md)와 [외부 호출 6절](notes/resilience/concept.md#6-커넥션-풀--상한과-대기열)이 미룬 HTTP/2를 받은 심화 노트예요. 자바 `HttpClient`가 `HTTP_2`로 설정돼도 평문 nginx에는 HTTP/1.1로 붙는 것(ALPN과 h2c), 느린 응답 하나가 막는 연결 수, 손실 5%에서는 버전보다 연결 수가 정하는 것, HTTP/3(QUIC)와 `Alt-Svc`, 프록시 뒤에서 위로는 무엇으로 가는지를 쟀어요.
- ✅ **[패킷 직접 보기 — tcpdump · ss · tc netem](notes/packets/concept.md)** (2026-12-27): [외부 호출과 장애 전파](notes/resilience/concept.md) 2 · 4 · 5절이 자바 쪽 시간으로만 잰 장면을 선 위의 패킷으로 본 실무 노트예요. [TCP 심화](notes/tcp/concept.md)가 건너뛴 SYN · ACK 찍기도 여기서 해요. 요청 하나가 패킷 몇 개인지, `Connection reset`과 `read() = -1`은 누가 먼저 끊었나, SYN에 답이 없으면 132 ~ 137초에 포기하는 것, `ss`로 지금 연결 보기, `tc netem`으로 손실을 넣으면 응답 시간이 재전송 계단에 서는 것을 쟀어요.
- (2026-12-24 씀 → [notes/legacy-seams](notes/legacy-seams/concept.md)) **테스트 없는 코드 바꾸기 — 이음매 · 동작 고정 테스트** (2026-12-18): 단위 테스트가 하나도 없는 코드에서, 참조가 수백 곳인 유틸을 고쳐야 할 때 어디서부터 테스트를 쌓나. Feathers의 이음매(seam)와 고치기 전 동작을 고정하는 테스트(characterization test)가 중심이에요. 맛보기는 [기초 07. 웹 8절](notes/basics/07-web.md#8-직접-해-보기--세션-값-덮어쓰기)의 연습이에요. LEARNING-DESIGN 원칙 1(소화가 병목)에 따라 학습자가 이 줄기를 시작할 때 만들어요.

### 후순위 (이유)

- **Java 메모리 모델 · happens-before**: → 2026-12-24 [Java 메모리 모델 노트](notes/jmm/concept.md)로 썼어요. 걱정과 달리 x86에서도 두 가지(쓰고 나서 읽기, JIT의 읽기 순서)가 실제로 보였어요. 처음 메모: x86에서는 재배치가 거의 안 보여요. 그래서 결과 대부분이 "안 터짐"이고 시각 자료도 빈약해요. JCStress 다운로드도 필요해요.
- **거짓 공유 · 메모리 계층**: JMH 다운로드가 필요하고, 열 · 전원의 영향이 커요. → 2026-12-24 [거짓 공유 노트](notes/false-sharing/concept.md)로 썼어요(JMH 1.37 · JOL 0.17).
- (2026-12-24 씀 → [notes/security-chain](notes/security-chain/concept.md), 실험 소스 세트 `src/sec`에만 의존성을 넣어 기존 엔드포인트와 격리했다. JWT는 그 노트의 "건너뛰어도 되는 것") **Spring Security 필터 체인 · JWT**: 기존 엔드포인트를 막지 않도록 격리해야 하고, 의존성 승인도 필요해요.
- **TCP (SYN 재전송 · TIME_WAIT · Nagle · 지연 ACK)**: → 2026-12-24 [TCP 연결이 느릴 때](notes/tcp/concept.md)로. netem 없이 Linux 컨테이너 루프백 · `--sysctl`만으로 쟀다. 남은 `tcpdump` · netem은 2026-12-27 [패킷 직접 보기](notes/packets/concept.md)로 찍었다.
- **B-트리 vs LSM 직접 구현 · 부하 분산 수학(두 번 고르기 · 일관된 해싱)**: 흥미롭지만 분량이 커요. 기존 노트와의 연결도 약해요.

## 실측할 때 주의할 점 (교차 검토)

- **InnoDB 주제(3 · 4 · 5)**: 데이터 디렉터리를 bind mount에 두느냐 named volume에 두느냐로 fsync 비용이 크게 달라져요. 볼륨 종류를 고정하고 명시해요. 수치는 상대값으로만 말해요.
- **복제 지연(3)**: 로컬 컨테이너 사이라 지연이 거의 0이에요. 레플리카에 부하를 주거나 `SOURCE_DELAY`를 걸어 지연을 일부러 만들어야 해요.
- **꼬리 지연(1)**: 부하기와 서버가 같은 8코어를 나눠 써요. 서버 스레드 수와 부하기 수를 고정해요.
- **참고 문헌**: 대부분 실재하고 연도도 맞아요(Dean · Barroso CACM 2013, RFC 9562 등). 다만 Idempotency-Key는 IETF 드래프트라 "드래프트"로만 표기해요. Gil Tene 강연 연도는 확인한 뒤에 써요.
