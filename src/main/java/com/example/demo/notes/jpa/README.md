# jpa 패키지 — JPA 성능 실험

[JPA 성능 노트](../../../../../../../../docs/notes/jpa/concept.md)의 실험 코드다.
`JpaLabApplication`은 이 패키지만 스캔하는 별도의 `main`이고, 웹 서버 없이 H2 인메모리 DB로 시나리오를 돌리고 끝난다.
`-Pdb=mysql`을 붙이면 같은 시나리오를 Docker MySQL(`docs/notes/jpa`의 jpa-mysql, 포트 3309)에서 돌린다.
실험 빈은 전부 `@Profile("jpa")`라 평소 앱(`bootRun`)에는 등록되지 않는다. 패키지째 지워도 나머지는 동작한다.

```bash
./gradlew -q jpaLab -Pscenario=nplus1
```

데이터: 고객 100명, 고객마다 주문 2건(200), 주문마다 상품 줄 3개(600), 고객마다 쿠폰 2장(200).
시나리오마다 지우고 다시 넣는다. 넣는 시간은 측정에 들어가지 않는다.

| `-Pscenario` | 무엇을 보나                                                                                                    | 클래스                  |
| ------------ | -------------------------------------------------------------------------------------------------------------- | ----------------------- |
| `pc`         | 1차 캐시(같은 id 두 번 find → SQL 1번), 변경 감지, 쓰기 지연(SEQUENCE vs IDENTITY), 자동 flush, 준영속         | `PersistenceContextLab` |
| `nplus1`     | 주문 200건 + 고객 이름 / 상품 줄 수. LAZY · EAGER(fetch profile) · join fetch · @EntityGraph · 배치 페치 · DTO | `NPlusOneLab`           |
| `paging`     | 컬렉션 fetch join + 페이징 → HHH90003004 경고, 읽은 행 수 vs 배치 페치 · id 먼저 페이징                        | `PagingLab`             |
| `bags`       | List 두 개 fetch join → `MultipleBagFetchException`, Set 으로 바꾸면 행이 곱으로 불어나는 것                   | `BagsLab`               |
| `batch`      | 1만 행 INSERT: IDENTITY · SEQUENCE · JDBC 배치 50 · JdbcTemplate.batchUpdate                                   | `BatchLab`              |
| `lazyinit`   | 트랜잭션이 끝난 뒤 LAZY 연관 → `LazyInitializationException`                                                   | `LazyInitLab`           |
| `bulk`       | JPQL 벌크 UPDATE 뒤 영속성 컨텍스트의 옛 값, `clear()` · `clearAutomatically`, 벌크 전 auto flush              | `BulkLab`               |
| `all` (기본) | 위 전부 차례로                                                                                                 | —                       |

쉼표로 여러 개를 줄 수 있다: `-Pscenario=pc,bulk`.

옵션:

| 속성     | 뜻                                                    | 예                        |
| -------- | ----------------------------------------------------- | ------------------------- |
| `-Pdb`   | `mysql`이면 `jpamysql` 프로필로 Docker MySQL에 붙는다 | `-Pdb=mysql`              |
| `-Pargs` | 그 밖의 스프링 설정 (공백으로 구분)                   | `-Pargs=--jpa.rows=50000` |

`-Pargs`로 줄 수 있는 실험용 값:

| 설정                | 기본  | 뜻                                                              |
| ------------------- | ----- | --------------------------------------------------------------- |
| `jpa.runs`          | 5     | `nplus1`에서 방식마다 잴 횟수 (중앙값을 찍는다)                 |
| `jpa.rows`          | 10000 | `batch`에서 넣을 행 수                                          |
| `jpa.batch-runs`    | 3     | `batch`에서 방식마다 잴 횟수                                    |
| `jpa.spy`           | true  | `false`면 JDBC 프록시를 끈다 (숫자는 0, 시간만 비교할 때)       |
| `jpa.strict-paging` | false | 컬렉션 fetch join + 페이징을 경고 대신 예외로                   |
| `jpa.rewrite`       | false | MySQL 드라이버의 `rewriteBatchedStatements` (`-Pdb=mysql`일 때) |

MySQL에서 JDBC 배치를 한 문장으로 합치게 하려면 (`batch` 비교용):

```bash
./gradlew -q jpaLab -Pscenario=batch -Pdb=mysql -Pargs=--jpa.rewrite=true
```

(`application-jpamysql.properties`의 접속 URL 끝이 `rewriteBatchedStatements=${jpa.rewrite:false}`라서 이 값 하나로 켜고 끈다.)

컬렉션 fetch join + 페이징을 경고 대신 예외로 바꾸려면:

```bash
./gradlew -q jpaLab -Pscenario=paging -Pargs=--jpa.strict-paging=true
```

(`application-jpa.properties`에서 `hibernate.query.fail_on_pagination_over_collection_fetch`를 이 값에 묶어 두었다.)

## SQL 을 어떻게 세나

| 도구         | 무엇을 센다                                                  | 쓰는 곳                  |
| ------------ | ------------------------------------------------------------ | ------------------------ |
| `JdbcSpy`    | DataSource 를 JDK 동적 프록시로 감싸 실제 JDBC 실행을 센다   | 출력의 모든 "SQL" 숫자   |
| `SqlCounter` | Hibernate `StatementInspector` — SQL 을 준비할 때마다 불린다 | 교차 확인 (다르면 표시)  |
| MySQL 카운터 | `SHOW GLOBAL STATUS` 의 `Com_insert` · `Questions` 증가분    | `batch` 의 서버I · 서버Q |

`JdbcSpy`가 기준인 이유: StatementInspector 는 "준비" 횟수라 JDBC 배치(한 번 준비, 여러 행)를
적게 세고, JdbcTemplate 처럼 Hibernate 를 거치지 않는 SQL 이나 MySQL 의 시퀀스 흉내 테이블
갱신(Hibernate 가 별도 커넥션으로 처리)은 보지 못한다. `JdbcSpy`는 이 셋을 모두 잡고,
`ResultSet.next()`를 세어 DB 가 돌려준 행 수("읽은 행")도 알려 준다.

## 파일

```text
jpa
├── JpaLabApplication.java   jpa 패키지만 스캔, jpa 프로필을 켜고 시작
├── domain
│   ├── Customer             고객 — List 컬렉션 둘 (orders, coupons)
│   ├── PurchaseOrder        주문 (jpa_orders) — LAZY customer, List lines,
│   │                        nplus1 ② 용 @FetchProfile 둘
│   ├── OrderLine · Coupon
│   ├── CustomerSetView      bags 전용: 같은 테이블을 Set 컬렉션으로 읽기
│   ├── IdentityItem         IDENTITY id   ┐ batch · pc 비교용,
│   ├── SequenceItem         SEQUENCE id   ┘ 컬럼은 같다
│   ├── OrderCustomerName · OrderLineCount   DTO 프로젝션 (record)
│   └── ...Repository        @EntityGraph · @Modifying 메서드
└── lab
    ├── JpaLabRunner.java    시나리오 고르기 (CommandLineRunner)
    ├── LabSupport.java      TransactionTemplate · EntityManager · 측정
    ├── Seeder.java          기본 데이터 넣기
    ├── JdbcSpy.java         DataSource 프록시 — 실행 · 배치 · 읽은 행 수
    ├── SqlCounter.java      StatementInspector
    ├── WarningCapture.java  Hibernate 경고를 콘솔 대신 메모리로
    ├── Out.java             80칸 출력 도우미 (한글 2칸)
    └── ...Lab.java          시나리오별 코드
```

설정 파일은 `src/main/resources/application-jpa.properties`(H2, StatementInspector 등록)와
`application-jpamysql.properties`(MySQL 접속)다.
MySQL 은 `docs/notes/jpa/docker-compose.yml`로 띄운다.

```bash
cd docs/notes/jpa && docker compose up -d
# ... 실험 ...
docker compose down -v
```

## 주의

- 시간(ms)은 참고용이다. H2 는 같은 JVM 안이라 SQL 한 번이 매우 싸서 N+1 의 차이가 작게 보인다.
  MySQL(Docker)은 SQL 마다 왕복이 붙어 차이가 커진다. 비교는 SQL 수 · 읽은 행 수를 먼저 본다.
- `nplus1`의 ② 는 진짜 `@ManyToOne(fetch = EAGER)` 엔티티가 아니라 fetch profile 로 연관을 세션 단위로
  EAGER(따로 SELECT)로 바꾼 것이다. SQL 수는 EAGER 와 같지만, 시간에는 프로필용 로더를 만드는 비용이
  붙어 ① 보다 느리게 나올 수 있다.
- 배치 페치(`⑤`)는 `hibernate.default_batch_fetch_size` 대신 `Session#setFetchBatchSize(100)`로 세션
  단위로 켰다. 효과(IN 절에 ? 100개)는 같다. 전역으로 켜려면
  `-Pargs=--spring.jpa.properties.hibernate.default_batch_fetch_size=100`.
- JDBC 배치도 `hibernate.jdbc.batch_size` 대신 `Session#setJdbcBatchSize(50)`로 세션 단위로 켰다.
- `CustomerSetView`는 `jpa_customers`를 읽기만 하는 두 번째 엔티티다. Customer 의 List 를 Set 으로 바꾸면
  다른 시나리오가 흔들려서 따로 뒀다.
- MySQL 에는 시퀀스가 없어서 SEQUENCE 엔티티는 `xxx_seq` 테이블(SELECT + UPDATE)로 흉내 낸다. `pc` ·
  `batch`의 "기타 SQL"이 H2 의 두 배인 이유다.
- `JdbcSpy`는 리플렉션 프록시라 JDBC 호출마다 조금 느려진다. `--jpa.spy=false`로 끄고 시간을 비교해
  볼 수 있다.
