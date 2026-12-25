# 테스트가 느릴 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-25(04:24 ~ 04:33, 슬라이스는 출력 모양을 고친 뒤 04:38 ~ 04:40, 검토를 반영한 `mockbase` · `flush` · `http`와 풀을 줄인 `diff`는 09:28 ~ 09:31)에 이 맥에서 얻은 출력이다. 시나리오마다 JVM을 새로 띄워 3회 돌렸다(순서를 섞는 실험은 seed마다 1회). 컨텍스트 수 · 통과 수 · 닫힘 · 메모 줄은 3회 모두 같았다. 달라진 것은 시간과 JVM 스레드 수(`diff` 19 · 20개, `order` 역순 24 · 28개, `http` 29 · 30개)뿐이다. JVM은 `-Xshare:off`로 띄운다(`build.gradle`의 `tspeedLab`). 아래에는 한 회의 출력을 그대로 옮기고, 시간은 3회 범위를 따로 적는다.

## 목차

- [준비](#준비)
- [명령과 옵션](#명령과-옵션)
- [출력 읽는 법](#출력-읽는-법)
- [① 같은 설정 10개 — same](#-같은-설정-10개--same)
- [② 조금씩 다른 10개 — diff](#-조금씩-다른-10개--diff)
- [③ @MockitoBean — mock · mockbase](#-mockitobean--mock--mockbase)
- [④ @DirtiesContext — dirty · dirtymethod](#-dirtiescontext--dirty--dirtymethod)
- [⑤ 캐시 최대 크기 — maxsize](#-캐시-최대-크기--maxsize)
- [⑥ 슬라이스 — slice](#-슬라이스--slice)
- [⑦ 제약 위반 — flush](#-제약-위반--flush)
- [⑧ 지연 로딩 — lazy](#-지연-로딩--lazy)
- [⑨ RANDOM_PORT — http](#-random_port--http)
- [⑩ 순서 — order · fixtx · fix](#-순서--order--fixtx--fix)
- [내 프로젝트에서 세기](#내-프로젝트에서-세기)
- [단서 — 확인한 것과 추론](#단서--확인한-것과-추론)

## 준비

- Docker는 필요 없다. DB는 컨텍스트마다 따로 뜨는 H2 인메모리다(`jdbc:h2:mem:app-${random.uuid}`).
- 새로 받은 jar는 없다. 소스 세트 `tspeed`(`src/tspeed`)는 레포의 다른 소스 세트가 이미 받아 둔 web · data-jpa · starter-test(JUnit 5.12.2 · Mockito 5.17.0 · AssertJ · spring-test 6.2.19) · H2 · junit-platform-launcher 1.12.2만 쓴다. `--offline`으로 돌려 확인했다.
- 웹 테스트는 `RANDOM_PORT`(127.0.0.1의 빈 포트)만 쓴다. 맥의 8080은 건드리지 않는다. 시나리오가 끝나면 JVM이 내려간다(열린 Tomcat도 함께).
- 기본 `./gradlew test`에는 들어가지 않는다. 일부러 깨지는 테스트(6 · 7절)가 있다.
- 명령은 레포 루트(`build.gradle`이 있는 곳)에서 친다. Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙). fish · zsh 모두에서 도는 `env` 형태다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q tspeedLab -Pscenario=same
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q tspeedLab ...`으로 적는다. 한 시나리오는 Gradle을 포함해 10초 안팎이다.

## 명령과 옵션

| 시나리오      | 노트 | 패키지     | 하는 일                                                           |
| ------------- | ---- | ---------- | ----------------------------------------------------------------- |
| `same`        | 2-1  | `s1same`   | 같은 `@SpringBootTest` 10개                                       |
| `diff`        | 2-2  | `s1diff`   | 프로필 · 속성 · `@TestPropertySource` · `@Import` · 안쪽 설정     |
| `mock`        | 3-1  | `s2mock`   | 클래스마다 다른 `@MockitoBean`, 옛 `@MockBean` 하나               |
| `mockbase`    | 3-2  | `s2base`   | 목을 쓰는 일곱은 공통 부모에, C07(진짜 가격)은 그대로             |
| `dirty`       | 4-1  | `s3dirty`  | 6개 중 하나에 클래스 `@DirtiesContext`                            |
| `dirtymethod` | 4-2  | `s3method` | `AFTER_EACH_TEST_METHOD` · 메서드 `@DirtiesContext`               |
| `maxsize`     | 4-3  | `s3max`    | 캐시 상한 2에서 설정 셋을 a b c a b c로                           |
| `slice`       | 5    | `s4slice`  | `@SpringBootTest` + MockMvc · `@WebMvcTest` · `@DataJpaTest`      |
| `flush`       | 6-1  | `s5flush`  | 제약 위반 × 트랜잭션 · `flush()` · 없음 · `clear()` · `findAll`   |
| `lazy`        | 6-2  | `s5lazy`   | 트랜잭션 밖의 지연 로딩                                           |
| `http`        | 6-3  | `s5http`   | MockMvc · `RANDOM_PORT` + `@Transactional`, 준비 데이터           |
| `order`       | 7    | `s6order`  | 데이터 · static을 남기는 테스트와 읽는 테스트                     |
| `fixtx`       | 7    | `s6fixtx`  | 뒷정리 `@AfterEach`, `@Transactional`은 그대로                    |
| `fix`         | 7    | `s6fixed`  | 뒷정리 `@AfterEach`, `@Transactional`을 뺌                        |

| 옵션                                    | 하는 일                                                                            |
| --------------------------------------- | ---------------------------------------------------------------------------------- |
| `-Porder=reverse`                       | 클래스 이름 역순(`ReverseClassOrder`). 기본은 이름순(`ClassOrderer$ClassName`)     |
| `-Porder=random:7`                      | `ClassOrderer$Random`에 seed 7                                                     |
| `-Pargs='--only=S2WebMvc'`              | 이름에 그 글자가 든 클래스만(JUnit의 `ClassNameFilter`)                            |
| `-Pargs='--maxSize=32'`                 | `spring.test.context.cache.maxSize`(시스템 속성)                                   |
| `-Pargs='--cachelog'`                   | Spring 캐시 DEBUG 로그(조회마다 통계 한 줄)                                        |
| `-Pargs='--cachelog=trace'`             | Spring 캐시 TRACE 로그(새로 넣은 키 · 꺼낸 키 전체)                                |
| `-Pargs='--prop=k=v'`                   | 시스템 속성 하나. Spring 설정도 이것으로 줄 수 있다                                |

## 출력 읽는 법

```text
## same — 2-1 같은 설정의 @SpringBootTest 10개      ← 시나리오 · 노트 절
순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
A01Test             #1 새로       247   2693ms   3886ms  2/2
A02Test             #1 재사용                      13ms  2/2
   · 닫힌 컨텍스트: #1                   ← 이 클래스가 도는 동안 닫힌 것
   · 테스트가 받은 컨텍스트: #1 #2       ← 한 클래스가 둘 이상을 받았을 때
   · 메모                                ← 테스트 · 리스너가 남긴 것
   ✗ 테스트 이름 — 예외                  ← 실패한 테스트
       ← 맨 안쪽 원인: 메시지 앞부분

합계: … · 컨텍스트 새로 뜸 N번 · 닫힘 N번   ← ContextCounter 가 센 것
전체 … ms · 그중 컨텍스트 뜨는 데 … ms
Spring 캐시 통계: size · maxSize · hit · miss  ← Spring 이 스스로 센 것
열려 있는 컨텍스트 N개 · 그 DB 연결 합계 N개 · JVM 스레드 N개
힙 사용(끝난 뒤 GC 한 번): N MB
```

- `컨텍스트` 칸: 이 클래스가 도는 동안 **새로 뜬** 컨텍스트 번호, 없으면 테스트가 받은 컨텍스트 번호와 `재사용`. Spring 없는 테스트는 `-`.
- `빈`: 새로 뜬 컨텍스트의 빈 정의 수(`getBeanDefinitionCount`, 자동 설정 포함). `뜨는 데`: `ContextCounter.initialize`에서 `ContextRefreshedEvent`까지. 여럿이 뜨면 합.
- `클래스`: JUnit이 그 클래스를 시작해서 끝낼 때까지. 컨텍스트 준비 · 테스트 · 뒷정리를 다 포함한다.
- `새로 뜸`과 Spring의 `miss`는 모든 실행에서 같았다. `hit`는 테스트가 컨텍스트를 달라고 한 횟수라 테스트 수보다 훨씬 크다.
- `열려 있는 컨텍스트`는 끝난 시점에 닫히지 않은(캐시에 남은) 것이다. DB 연결은 그 컨텍스트들의 HikariCP 풀 연결 수다. 풀이 연결을 뒤에서 채우므로 1초 기다린 뒤 센다. 스레드는 JVM 전체(`ThreadMXBean.getThreadCount`)다.
- 라이브러리 로그는 경고 이상만, 한 줄 72자까지 `[log]`로 찍는다(`logback-test.xml`). 제약 위반 때 Hibernate가 찍는 SQL 오류 로그는 껐다. 같은 내용이 `✗` 줄에 나온다.

## ① 같은 설정 10개 — same

```bash
./gradlew -q tspeedLab -Pscenario=same
./gradlew -q tspeedLab -Pscenario=same -Pargs='--only=A01'
```

```text
## same — 2-1 같은 설정의 @SpringBootTest 10개
순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
A01Test             #1 새로       247   2693ms   3886ms  2/2
A02Test             #1 재사용                      13ms  2/2
A03Test             #1 재사용                      10ms  2/2
A04Test             #1 재사용                      10ms  2/2
A05Test             #1 재사용                      10ms  2/2
A06Test             #1 재사용                       9ms  2/2
A07Test             #1 재사용                       9ms  2/2
A08Test             #1 재사용                      10ms  2/2
A09Test             #1 재사용                       9ms  2/2
A10Test             #1 재사용                      10ms  2/2

합계: 클래스 10개 · 테스트 20개(통과 20) · 컨텍스트 새로 뜸 1번 · 닫힘 0번
전체 4253 ms · 그중 컨텍스트 뜨는 데 2693 ms
Spring 캐시 통계: size=1 · maxSize=32 · hit=328 · miss=1
열려 있는 컨텍스트 1개 · 그 DB 연결 합계 10개 · JVM 스레드 8개
힙 사용(끝난 뒤 GC 한 번): 26 MB
```

(04:30:19 실행)

`--only=A01`(A01 하나만):

```text
## same — 2-1 같은 설정의 @SpringBootTest 10개
고른 클래스: *A01* · 순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
A01Test             #1 새로       247   2702ms   3827ms  2/2

합계: 클래스 1개 · 테스트 2개(통과 2) · 컨텍스트 새로 뜸 1번 · 닫힘 0번
전체 4062 ms · 그중 컨텍스트 뜨는 데 2702 ms
Spring 캐시 통계: size=1 · maxSize=32 · hit=31 · miss=1
열려 있는 컨텍스트 1개 · 그 DB 연결 합계 10개 · JVM 스레드 8개
힙 사용(끝난 뒤 GC 한 번): 26 MB
```

(04:31:50 실행)

| 3회 범위             | same(10개)                 | same --only=A01  |
| -------------------- | -------------------------- | ---------------- |
| A01 뜨는 데          | 2646 ~ 3840ms              | 2649 ~ 2702ms    |
| A02 ~ A10 클래스 하나 | 9 ~ 14ms                   | -                |
| 전체                 | 4153 ~ 5757ms              | 4056 ~ 4114ms    |

`same`의 5757ms는 그날 첫 실행이다. 그 회만 A01이 뜨는 데 3840ms였다. 나머지 두 회는 4153 · 4253ms다.

## ② 조금씩 다른 10개 — diff

```bash
./gradlew -q tspeedLab -Pscenario=diff
./gradlew -q tspeedLab -Pscenario=diff -Pargs='--cachelog=trace'
```

```text
## diff — 2-2 설정이 조금씩 다른 10개
순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
B01Test             #1 새로       247   2589ms   3690ms  2/2
B02Test             #1 재사용                      12ms  2/2
B03Test             #2 새로       247    442ms    478ms  2/2
B04Test             #2 재사용                      11ms  2/2
B05Test             #3 새로       247    323ms    352ms  2/2
B06Test             #4 새로       247    301ms    329ms  2/2
B07Test             #5 새로       247    268ms    296ms  2/2
B08Test             #6 새로       250    294ms    324ms  2/2
B09Test             #7 새로       249    290ms    317ms  2/2
B10Test             #1 재사용                       9ms  2/2

합계: 클래스 10개 · 테스트 20개(통과 20) · 컨텍스트 새로 뜸 7번 · 닫힘 0번
전체 6092 ms · 그중 컨텍스트 뜨는 데 4507 ms
Spring 캐시 통계: size=7 · maxSize=32 · hit=316 · miss=7
열려 있는 컨텍스트 7개 · 그 DB 연결 합계 70개 · JVM 스레드 20개
힙 사용(끝난 뒤 GC 한 번): 47 MB
```

(04:30:26 실행)

3회 범위: B01이 뜨는 데 2589 ~ 3681ms, 새로 뜬 B03 ~ B09는 하나에 264 ~ 442ms, 재사용한 클래스는 8 ~ 13ms, 전체 6092 ~ 7990ms. 힙은 3회 모두 47MB(`same`은 26MB)다.

연결 풀을 2개로 줄여 같은 `diff`를 3회 돌렸다(Spring 설정을 시스템 속성으로 준다).

```bash
./gradlew -q tspeedLab -Pscenario=diff \
  -Pargs='--prop=spring.datasource.hikari.maximum-pool-size=2'
```

```text
합계: 클래스 10개 · 테스트 20개(통과 20) · 컨텍스트 새로 뜸 7번 · 닫힘 0번
전체 6068 ms · 그중 컨텍스트 뜨는 데 4435 ms
Spring 캐시 통계: size=7 · maxSize=32 · hit=316 · miss=7
열려 있는 컨텍스트 7개 · 그 DB 연결 합계 14개 · JVM 스레드 20개
힙 사용(끝난 뒤 GC 한 번): 47 MB
```

(09:29:59 실행, 끝 5줄)

컨텍스트 7번 · 통과 20/20은 같고, 열린 연결이 70개에서 14개가 됐다. 전체 6068 ~ 6181ms.

TRACE 로그는 컨텍스트를 새로 넣을 때 `Storing ApplicationContext [...] in cache under key [...]`를 찍는다. 키 하나가 한 줄(약 2,000자)이다. 클래스마다 다른 칸만 골라 적는다(`classes`의 패키지와 customizer 목록은 줄였다).

```text
B01  (기본 키)
B03  activeProfiles = ["local"]
B05  propertySourceProperties = ["tspeed.greeting=hi", "…Bootstrapper=true"]
B06  propertySourceProperties = ["tspeed.greeting=hello", "…Bootstrapper=true"]
B07  propertySourceDescriptors = [PropertySourceDescriptor[locations=[],
       ignoreResourceNotFound=false, name=null, propertySourceFactory=null,
       encoding=null]]
     propertySourceProperties = ["tspeed.greeting=hi", "…Bootstrapper=true"]
B08  contextCustomizers 에 ImportsContextCustomizer key = [….FixedClockConfig]
B09  classes = [….TspeedApp, ….B09Test.ClockConfig]
```

기본 키의 `contextCustomizers`에는 11개가 들어 있었다. 실패 시 조건 보고, 관측(Observability) 끄기, 속성 매핑, `MockitoContextCustomizer`(옛 `@MockBean`용, 비어 있어도 들어간다), `DynamicPropertiesContextCustomizer`, `TestRestTemplateContextCustomizer` 등이다. `@SpringBootTest`만 붙인 클래스는 모두 같은 11개라 서로 같다.

## ③ @MockitoBean — mock · mockbase

```bash
./gradlew -q tspeedLab -Pscenario=mock
./gradlew -q tspeedLab -Pscenario=mockbase
```

```text
## mock — 3-1 클래스마다 다른 @MockitoBean
순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
C01Test             #1 새로       247   2957ms   3766ms  1/1
C02Test             #2 새로       247    385ms    508ms  1/1
C03Test             #1 재사용                       7ms  1/1
C04Test             #3 새로       247    324ms    347ms  1/1
C05Test             #4 새로       247    291ms    320ms  2/2
C06Test             #4 재사용                      12ms  2/2
C07Test             #5 새로       247    297ms    317ms  1/1
C08Test             #6 새로       247    296ms    319ms  1/1

합계: 클래스 8개 · 테스트 10개(통과 10) · 컨텍스트 새로 뜸 6번 · 닫힘 0번
전체 5873 ms · 그중 컨텍스트 뜨는 데 4550 ms
Spring 캐시 통계: size=6 · maxSize=32 · hit=171 · miss=6
열려 있는 컨텍스트 6개 · 그 DB 연결 합계 60개 · JVM 스레드 18개
힙 사용(끝난 뒤 GC 한 번): 42 MB
```

(04:30:35 실행)

```text
## mockbase — 3-2 목을 공통 부모로 모으면
순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
C01Test             #1 새로       247   2924ms   3723ms  1/1
C02Test             #1 재사용                     113ms  1/1
C03Test             #1 재사용                       9ms  1/1
C04Test             #1 재사용                       8ms  1/1
C05Test             #1 재사용                      15ms  2/2
C06Test             #1 재사용                      13ms  2/2
C07Test             #2 새로       247    356ms    383ms  1/1
C08Test             #1 재사용                       7ms  1/1

합계: 클래스 8개 · 테스트 10개(통과 10) · 컨텍스트 새로 뜸 2번 · 닫힘 0번
전체 4542 ms · 그중 컨텍스트 뜨는 데 3280 ms
Spring 캐시 통계: size=2 · maxSize=32 · hit=179 · miss=2
열려 있는 컨텍스트 2개 · 그 DB 연결 합계 20개 · JVM 스레드 10개
힙 사용(끝난 뒤 GC 한 번): 29 MB
```

(09:29:35 실행)

3회 범위: `mock` 전체 5717 ~ 6318ms(새로 뜬 C02 · C04 · C05 · C07 · C08은 하나에 258 ~ 427ms), `mockbase` 전체 4534 ~ 4561ms(C07이 새로 뜨는 데 346 ~ 358ms). 힙은 42MB 대 29MB, 끝에 열린 DB 연결은 60개 대 20개였다.

**확인 방법 시험.** `mockbase`를 고쳐 C04 하나에만 `@MockitoBean PriceClient client`(부모의 `priceClient`와 같은 빈, 다른 이름)를 더해 1회 돌렸다(임시 패키지, 돌린 뒤 지웠다). 테스트 10개는 모두 초록이었고 `miss`는 정답 판의 2가 아니라 3이었다. 초록만 보고는 못 거른다. `miss`로 거른다.

```text
C04Test             #2 새로       247    369ms    399ms  1/1
C05Test             #1 재사용                      13ms  2/2
C06Test             #1 재사용                      12ms  2/2
C07Test             #3 새로       247    324ms    346ms  1/1
C08Test             #1 재사용                       7ms  1/1

합계: 클래스 8개 · 테스트 10개(통과 10) · 컨텍스트 새로 뜸 3번 · 닫힘 0번
전체 5183 ms · 그중 컨텍스트 뜨는 데 3893 ms
Spring 캐시 통계: size=3 · maxSize=32 · hit=177 · miss=3
열려 있는 컨텍스트 3개 · 그 DB 연결 합계 30개 · JVM 스레드 12개
힙 사용(끝난 뒤 GC 한 번): 32 MB
```

(09:31:51 실행, 끝 11줄)

C07까지 부모를 상속시키면 `miss`는 1이 되지만 `realPrice`가 `expected: 4500 but was: 0`으로 깨진다(초보 검토자 실측, 이 레포 밖 사본).

`mockbase`의 C02가 다른 재사용 클래스(6 ~ 15ms)보다 긴 107 ~ 131ms인 것은 `MemberService.join`이 처음 INSERT를 보내서다(추론: C01은 가격만 묻는다).

## ④ @DirtiesContext — dirty · dirtymethod

```bash
./gradlew -q tspeedLab -Pscenario=dirty
./gradlew -q tspeedLab -Pscenario=dirtymethod
```

```text
## dirty — 4-1 @DirtiesContext 하나
순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
D01Test             #1 새로       247   2604ms   3703ms  1/1
D02Test             #1 재사용                       9ms  1/1
D03Test             #1 재사용                      16ms  1/1
   · 닫힌 컨텍스트: #1
D04Test             #2 새로       247    334ms    366ms  1/1
D05Test             #2 재사용                       7ms  1/1
D06Test             #2 재사용                       6ms  1/1

합계: 클래스 6개 · 테스트 6개(통과 6) · 컨텍스트 새로 뜸 2번 · 닫힘 1번
전체 4358 ms · 그중 컨텍스트 뜨는 데 2938 ms
Spring 캐시 통계: size=1 · maxSize=32 · hit=104 · miss=2
열려 있는 컨텍스트 1개 · 그 DB 연결 합계 10개 · JVM 스레드 8개
힙 사용(끝난 뒤 GC 한 번): 28 MB
```

(04:30:49 실행)

```text
## dirtymethod — 4-2 classMode = AFTER_EACH_TEST_METHOD
순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
M01Test             #1 새로       247   2598ms   3691ms  1/1
M02Test             #2 #3 #4 새로   247    959ms   1125ms  4/4
   · 닫힌 컨텍스트: #1 #2 #3 #4
   · 테스트가 받은 컨텍스트: #1 #2 #3 #4
M03Test             #5 새로       247    258ms    285ms  1/1
M04Test             #5 재사용                      18ms  2/2
   · 닫힌 컨텍스트: #5
M05Test             #6 새로       247    293ms    320ms  1/1

합계: 클래스 5개 · 테스트 9개(통과 9) · 컨텍스트 새로 뜸 6번 · 닫힘 5번
전체 5690 ms · 그중 컨텍스트 뜨는 데 4108 ms
Spring 캐시 통계: size=1 · maxSize=32 · hit=137 · miss=6
열려 있는 컨텍스트 1개 · 그 DB 연결 합계 10개 · JVM 스레드 8개
힙 사용(끝난 뒤 GC 한 번): 35 MB
```

(04:30:56 실행)

3회 범위: D04가 다시 뜨는 데 333 ~ 339ms. M02(컨텍스트 3개를 새로)는 954 ~ 1260ms, M03 · M05는 하나에 257 ~ 354ms. M04에서 `@DirtiesContext`를 붙인 `dirties()`는 3회 모두 `clean()` 뒤에 돌았다(M04 안에서 새로 뜨지 않았다).

## ⑤ 캐시 최대 크기 — maxsize

```bash
./gradlew -q tspeedLab -Pscenario=maxsize
./gradlew -q tspeedLab -Pscenario=maxsize -Pargs='--maxSize=32'
```

E01 · E04는 `tspeed.tag=a`, E02 · E05는 `b`, E03 · E06은 `c`다(`@SpringBootTest(properties = …)`).

```text
## maxsize — 4-3 캐시 최대 크기 2
순서: 클래스 이름순 · 캐시 최대 크기: 2

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
E01Test             #1 새로       247   2757ms   3897ms  1/1
E02Test             #2 새로       247    350ms    380ms  1/1
E03Test             #3 새로       247    315ms    348ms  1/1
   · 닫힌 컨텍스트: #1
E04Test             #4 새로       247    292ms    323ms  1/1
   · 닫힌 컨텍스트: #2
E05Test             #5 새로       247    256ms    287ms  1/1
   · 닫힌 컨텍스트: #3
E06Test             #6 새로       247    274ms    303ms  1/1
   · 닫힌 컨텍스트: #4

합계: 클래스 6개 · 테스트 6개(통과 6) · 컨텍스트 새로 뜸 6번 · 닫힘 4번
전체 5799 ms · 그중 컨텍스트 뜨는 데 4244 ms
Spring 캐시 통계: size=2 · maxSize=2 · hit=96 · miss=6
열려 있는 컨텍스트 2개 · 그 DB 연결 합계 20개 · JVM 스레드 10개
힙 사용(끝난 뒤 GC 한 번): 37 MB
```

(04:31:04 실행)

상한 32:

```text
## maxsize — 4-3 캐시 최대 크기 2
순서: 클래스 이름순 · 캐시 최대 크기: 32

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
E01Test             #1 새로       247   2686ms   3807ms  1/1
E02Test             #2 새로       247    366ms    398ms  1/1
E03Test             #3 새로       247    325ms    352ms  1/1
E04Test             #1 재사용                       8ms  1/1
E05Test             #2 재사용                       6ms  1/1
E06Test             #3 재사용                       7ms  1/1

합계: 클래스 6개 · 테스트 6개(통과 6) · 컨텍스트 새로 뜸 3번 · 닫힘 0번
전체 4831 ms · 그중 컨텍스트 뜨는 데 3377 ms
Spring 캐시 통계: size=3 · maxSize=32 · hit=102 · miss=3
열려 있는 컨텍스트 3개 · 그 DB 연결 합계 30개 · JVM 스레드 12개
힙 사용(끝난 뒤 GC 한 번): 33 MB
```

(04:31:43 실행)

3회 범위: 상한 2에서 전체 5761 ~ 6323ms(새로 뜸 6번), 상한 32에서 4810 ~ 5134ms(3번).

## ⑥ 슬라이스 — slice

```bash
./gradlew -q tspeedLab -Pscenario=slice
./gradlew -q tspeedLab -Pscenario=slice -Porder=reverse
./gradlew -q tspeedLab -Pscenario=slice -Pargs='--only=S1Full'
./gradlew -q tspeedLab -Pscenario=slice -Pargs='--only=S2WebMvc'
./gradlew -q tspeedLab -Pscenario=slice -Pargs='--only=S3DataJpa'
```

이름순:

```text
## slice — 5 같은 컨트롤러 · 리포지토리를 세 꼴로
순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
S1FullTest          #1 새로       255   2705ms   3881ms  1/1
   · 있는 빈: 컨트롤러 서비스 리포지토리 PriceClient
   · DB: jdbc:h2:mem:app-<uuid>
S2WebMvcTest        #2 새로       124    313ms    396ms  1/1
   · 있는 빈: 컨트롤러 서비스
   · DB: 없음
S3DataJpaTest       #3 새로        87    264ms    425ms  1/1
   · 있는 빈: 리포지토리
   · DB: jdbc:h2:mem:<uuid>
   · 테스트 안 트랜잭션: true

합계: 클래스 3개 · 테스트 3개(통과 3) · 컨텍스트 새로 뜸 3번 · 닫힘 0번
전체 5016 ms · 그중 컨텍스트 뜨는 데 3282 ms
Spring 캐시 통계: size=3 · maxSize=32 · hit=48 · miss=3
열려 있는 컨텍스트 3개 · 그 DB 연결 합계 10개 · JVM 스레드 8개
힙 사용(끝난 뒤 GC 한 번): 31 MB
```

(04:39:47 실행)

역순:

```text
## slice — 5 같은 컨트롤러 · 리포지토리를 세 꼴로
순서: 클래스 이름 역순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
S3DataJpaTest       #1 새로        87   1920ms   3131ms  1/1
   · 있는 빈: 리포지토리
   · DB: jdbc:h2:mem:<uuid>
   · 테스트 안 트랜잭션: true
S2WebMvcTest        #2 새로       124    654ms    840ms  1/1
   · 있는 빈: 컨트롤러 서비스
   · DB: 없음
S1FullTest          #3 새로       255    735ms    790ms  1/1
   · 있는 빈: 컨트롤러 서비스 리포지토리 PriceClient
   · DB: jdbc:h2:mem:app-<uuid>

합계: 클래스 3개 · 테스트 3개(통과 3) · 컨텍스트 새로 뜸 3번 · 닫힘 0번
전체 5062 ms · 그중 컨텍스트 뜨는 데 3309 ms
Spring 캐시 통계: size=3 · maxSize=32 · hit=48 · miss=3
열려 있는 컨텍스트 3개 · 그 DB 연결 합계 10개 · JVM 스레드 8개
힙 사용(끝난 뒤 GC 한 번): 31 MB
```

(04:40:12 실행)

하나씩(`--only`):

```text
## slice — 5 같은 컨트롤러 · 리포지토리를 세 꼴로
고른 클래스: *S2WebMvc* · 순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
S2WebMvcTest        #1 새로       124   1133ms   1997ms  1/1
   · 있는 빈: 컨트롤러 서비스
   · DB: 없음

합계: 클래스 1개 · 테스트 1개(통과 1) · 컨텍스트 새로 뜸 1번 · 닫힘 0번
전체 2258 ms · 그중 컨텍스트 뜨는 데 1133 ms
Spring 캐시 통계: size=1 · maxSize=32 · hit=16 · miss=1
열려 있는 컨텍스트 1개 · 그 DB 연결 합계 0개 · JVM 스레드 6개
힙 사용(끝난 뒤 GC 한 번): 18 MB
```

(04:40:01 실행)

| 3회 범위          | 빈  | 하나만 뜨는 데 | 하나만 클래스 | 이름순 뜨는 데      | 역순 뜨는 데        |
| ----------------- | --- | -------------- | ------------- | ------------------- | ------------------- |
| S1 앱 전체        | 255 | 2704 ~ 2761ms  | 4000 ~ 4048ms | 2705 ~ 3105ms(첫째) | 735 ~ 756ms         |
| S2 `@WebMvcTest`  | 124 | 1133 ~ 1174ms  | 1997 ~ 2027ms | 312 ~ 321ms         | 631 ~ 701ms         |
| S3 `@DataJpaTest` | 87  | 1968 ~ 2105ms  | 3146 ~ 3304ms | 264 ~ 271ms         | 1920 ~ 1963ms(첫째) |

"하나만"은 `--only`로 그 클래스 하나만 돌린 것이다. `--only=S1Full` · `--only=S3DataJpa`의 출력은 위 이름순 · 역순의 해당 줄과 모양이 같다(빈 수 · 메모가 같고 시간만 위 표). 메모를 한 줄로 찍던 앞 판(04:24 ~ 04:33)도 범위가 겹쳤다(하나만 클래스: S1 3940 ~ 4045ms, S2 1967 ~ 2040ms, S3 3043 ~ 3098ms).

## ⑦ 제약 위반 — flush

```bash
./gradlew -q tspeedLab -Pscenario=flush
```

```text
## flush — 6-1 롤백되는 테스트와 제약 위반
순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
F1TxTest            #1 새로       247   2681ms   3700ms  2/3
   ✗ joinSameEmailTwice — DataIntegrityViolationException
       ← JdbcSQLIntegrityConstraintViolationException: Unique index or primar…
F2TxFlushTest       #1 재사용                      48ms  0/3
   ✗ changeEmailToTakenOne — DataIntegrityViolationException
       ← JdbcSQLIntegrityConstraintViolationException: Unique index or primar…
   ✗ joinSameEmailTwice — DataIntegrityViolationException
       ← JdbcSQLIntegrityConstraintViolationException: Unique index or primar…
   ✗ renameToNull — DataIntegrityViolationException
       ← PropertyValueException: not-null property references a null or trans…
F3NoTxTest          #1 재사용                      45ms  0/3
   ✗ changeEmailToTakenOne — DataIntegrityViolationException
       ← JdbcSQLIntegrityConstraintViolationException: Unique index or primar…
   ✗ joinSameEmailTwice — DataIntegrityViolationException
       ← JdbcSQLIntegrityConstraintViolationException: Unique index or primar…
   ✗ renameToNull — DataIntegrityViolationException
       ← PropertyValueException: not-null property references a null or trans…
F4TxClearTest       #1 재사용                      25ms  2/3
   ✗ joinSameEmailTwice — DataIntegrityViolationException
       ← JdbcSQLIntegrityConstraintViolationException: Unique index or primar…
F5TxQueryTest       #1 재사용                      87ms  1/2
   ✗ checkByFindAll — DataIntegrityViolationException
       ← JdbcSQLIntegrityConstraintViolationException: Unique index or primar…

합계: 클래스 5개 · 테스트 14개(통과 5) · 컨텍스트 새로 뜸 1번 · 닫힘 0번
전체 4173 ms · 그중 컨텍스트 뜨는 데 2681 ms
Spring 캐시 통계: size=1 · maxSize=32 · hit=234 · miss=1
열려 있는 컨텍스트 1개 · 그 DB 연결 합계 10개 · JVM 스레드 8개
힙 사용(끝난 뒤 GC 한 번): 26 MB
```

(09:29:42 실행)

3회 모두 F1 2/3 · F2 0/3 · F3 0/3 · F4 2/3 · F5 1/2(`checkByFindById` 초록, `checkByFindAll` 빨강). 메시지 앞부분만 찍는다. `renameToNull`의 원인 전문은 `not-null property references a null or transient value: member.Member.name`이다(Hibernate가 flush 때 검사한다).

F3은 트랜잭션이 없어 가입(`join`)은 커밋된다. 그래서 F3이 끝나면 `f3-a@x` 등이 이 컨텍스트의 DB에 남는다. 이메일을 클래스마다 다르게(`f1-` · `f2-` …) 지어 서로 부딪치지 않게 했다.

## ⑧ 지연 로딩 — lazy

```bash
./gradlew -q tspeedLab -Pscenario=lazy
```

```text
## lazy — 6-2 테스트 트랜잭션과 지연 로딩
순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
L1TxTest            #1 새로       247   2697ms   3636ms  1/1
L2NoTxTest          #1 재사용                      43ms  0/1
   ✗ report — LazyInitializationException
       failed to lazily initialize a collection of role: member.Team.members:…
L3TxClearTest       #1 재사용                      22ms  1/1

합계: 클래스 3개 · 테스트 3개(통과 2) · 컨텍스트 새로 뜸 1번 · 닫힘 0번
전체 3950 ms · 그중 컨텍스트 뜨는 데 2697 ms
Spring 캐시 통계: size=1 · maxSize=32 · hit=54 · miss=1
열려 있는 컨텍스트 1개 · 그 DB 연결 합계 10개 · JVM 스레드 8개
힙 사용(끝난 뒤 GC 한 번): 26 MB
```

(04:31:26 실행)

처음에는 `Member` 생성자가 팀의 `members` 목록에 자신을 넣지 않았다(연관관계 편의 메서드 없음). 그때 L1은 `l1 팀 0명`으로 깨졌다. 같은 트랜잭션에서 방금 저장한 팀 객체를 1차 캐시에서 그대로 받았는데, 그 객체의 `members`는 빈 목록이었기 때문이다. 생성자에서 양쪽을 맞추게 고친 뒤의 결과가 위다. 고치기 전 출력(L3을 더하기 전, 칸 너비를 다듬기 전이다):

```text
## lazy — 6-2 테스트 트랜잭션과 지연 로딩
순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)

테스트 클래스     컨텍스트       빈  뜨는 데   클래스  통과
L1TxTest          #1 새로       247   2846ms   3815ms  0/1
   ✗ report — AssertionFailedError
        expected: "l1 팀 2명" but was: "l1 팀 0명"
L2NoTxTest        #1 재사용                      50ms  0/1
   ✗ report — LazyInitializationException
       failed to lazily initialize a collection of role: com.example.demo.not…

합계: 클래스 2개 · 테스트 2개(통과 0) · 컨텍스트 새로 뜸 1번 · 닫힘 0번
전체 4117 ms · 그중 컨텍스트 뜨는 데 2846 ms
Spring 캐시 통계: size=1 · maxSize=32 · hit=35 · miss=1
열려 있는 컨텍스트 1개 · 그 DB 연결 합계 10개 · JVM 스레드 8개
힙 사용(끝난 뒤 GC 한 번): 25 MB
```

(04:19:43 실행)

## ⑨ RANDOM_PORT — http

```bash
./gradlew -q tspeedLab -Pscenario=http
```

```text
## http — 6-3 RANDOM_PORT + @Transactional
순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
H1MockMvcTxTest     #1 새로       255   2710ms   3994ms  1/1
   · 가입을 처리한 스레드: main · 테스트 스레드: main
   · 가입을 처리한 트랜잭션: s5http.H1MockMvcTxTest.signup
   · 테스트 안에서 센 회원 행: 1
   · 클래스가 끝난 뒤 DB의 회원 행: 0
H2RandomPortTxTest  #2 새로       252    722ms    915ms  1/1
   · 응답 201
   · 가입을 처리한 스레드: http-nio-auto-1-exec-1 · 테스트 스레드: main
   · 가입을 처리한 트랜잭션: member.MemberService.join
   · 테스트 안에서 센 회원 행: 1
   · 클래스가 끝난 뒤 DB의 회원 행: 1
H3RandomPortTxTest  #2 재사용                      33ms  0/1
   · 응답 409
   · 가입을 처리한 스레드: http-nio-auto-1-exec-2 · 테스트 스레드: main
   · 가입을 처리한 트랜잭션: member.MemberService.join
   · 테스트 안에서 센 회원 행: 1
   · 클래스가 끝난 뒤 DB의 회원 행: 1
   ✗ signup — AssertionFailedError
       expected: 201 but was: 409
H4FixtureTxTest     #2 재사용                      21ms  0/1
   · 서버 응답: 넣기 전 {"count":1} · 넣은 뒤 {"count":1}
   · 테스트 안에서 센 회원 행: 2
   · 클래스가 끝난 뒤 DB의 회원 행: 1
   ✗ serverSeesFixture — AssertionError
       Expecting actual: "{"count":1}" not to be equal to: "{"count":1}"

합계: 클래스 4개 · 테스트 4개(통과 2) · 컨텍스트 새로 뜸 2번 · 닫힘 0번
전체 5225 ms · 그중 컨텍스트 뜨는 데 3432 ms
Spring 캐시 통계: size=2 · maxSize=32 · hit=73 · miss=2
열려 있는 컨텍스트 2개 · 그 DB 연결 합계 20개 · JVM 스레드 30개
힙 사용(끝난 뒤 GC 한 번): 34 MB
```

(09:31:41 실행)

`가입을 처리한 스레드` · `트랜잭션`은 `MemberService.join`의 첫 줄에서 적는다(`Seen`). 트랜잭션 이름은 `TransactionSynchronizationManager.getCurrentTransactionName()`이다. 테스트가 연 트랜잭션은 `테스트 클래스.메서드` 이름을, 서비스가 연 트랜잭션은 `클래스.메서드` 이름을 갖는다. `클래스가 끝난 뒤 DB의 회원 행`은 `ClassContextListener.afterTestClass`(테스트 트랜잭션이 롤백된 뒤)가 센다.

H4의 `서버 응답`은 `GET /members/count`의 본문 그대로다. 넣기 전의 1은 H2가 남긴 행이다. H4는 테스트 트랜잭션 안에서 `MemberService.join`으로 넣었으니 서버에는 그대로 1이다.

H2의 컨텍스트(#2)가 `RANDOM_PORT`라 Tomcat 스레드가 생겨 JVM 스레드가 29 · 30개다(다른 시나리오는 8개 안팎). 첫 회는 H1이 뜨는 데 4262ms로 길었다(다른 두 회 2710 · 3361ms).

## ⑩ 순서 — order · fixtx · fix

```bash
./gradlew -q tspeedLab -Pscenario=order
./gradlew -q tspeedLab -Pscenario=order -Porder=reverse
./gradlew -q tspeedLab -Pscenario=order -Porder=random:1
./gradlew -q tspeedLab -Pscenario=fixtx -Porder=reverse
./gradlew -q tspeedLab -Pscenario=fix -Porder=reverse
```

이름순:

```text
## order — 7 클래스 순서
순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
O1EmptyListTest     #1 새로       252   3074ms   4223ms  1/1
   · 클래스가 끝난 뒤 DB의 회원 행: 0
O2SignupHttpTest    #1 재사용                     230ms  1/1
   · 클래스가 끝난 뒤 DB의 회원 행: 1
O3DefaultPriceTest  -                               1ms  1/1
O4NewPricingTest    -                               0ms  1/1

합계: 클래스 4개 · 테스트 4개(통과 4) · 컨텍스트 새로 뜸 1번 · 닫힘 0번
전체 4709 ms · 그중 컨텍스트 뜨는 데 3074 ms
Spring 캐시 통계: size=1 · maxSize=32 · hit=35 · miss=1
열려 있는 컨텍스트 1개 · 그 DB 연결 합계 10개 · JVM 스레드 28개
힙 사용(끝난 뒤 GC 한 번): 30 MB
```

(04:32:21 실행)

역순:

```text
## order — 7 클래스 순서
순서: 클래스 이름 역순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
O4NewPricingTest    -                              72ms  1/1
O3DefaultPriceTest  -                              10ms  0/1
   ✗ defaultPrice — AssertionFailedError
       expected: 4500 but was: 4000
O2SignupHttpTest    #1 새로       252   3040ms   4339ms  1/1
   · 클래스가 끝난 뒤 DB의 회원 행: 1
O1EmptyListTest     #1 재사용                      12ms  0/1
   · 클래스가 끝난 뒤 DB의 회원 행: 1
   ✗ noMembersYet — AssertionFailedError
       expected: 0L but was: 1L

합계: 클래스 4개 · 테스트 4개(통과 2) · 컨텍스트 새로 뜸 1번 · 닫힘 0번
전체 4692 ms · 그중 컨텍스트 뜨는 데 3040 ms
Spring 캐시 통계: size=1 · maxSize=32 · hit=35 · miss=1
열려 있는 컨텍스트 1개 · 그 DB 연결 합계 10개 · JVM 스레드 24개
힙 사용(끝난 뒤 GC 한 번): 30 MB
```

(04:32:30 실행)

seed 1(seed 1 ~ 8은 순서 · 결과만 concept 7절에 적었다):

```text
## order — 7 클래스 순서
순서: 무작위(seed 1) · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
O4NewPricingTest    -                              74ms  1/1
O3DefaultPriceTest  -                              11ms  0/1
   ✗ defaultPrice — AssertionFailedError
       expected: 4500 but was: 4000
O1EmptyListTest     #1 새로       252   3009ms   4140ms  1/1
   · 클래스가 끝난 뒤 DB의 회원 행: 0
O2SignupHttpTest    #1 재사용                     282ms  1/1
   · 클래스가 끝난 뒤 DB의 회원 행: 1

합계: 클래스 4개 · 테스트 4개(통과 3) · 컨텍스트 새로 뜸 1번 · 닫힘 0번
전체 4768 ms · 그중 컨텍스트 뜨는 데 3009 ms
Spring 캐시 통계: size=1 · maxSize=32 · hit=35 · miss=1
열려 있는 컨텍스트 1개 · 그 DB 연결 합계 10개 · JVM 스레드 28개
힙 사용(끝난 뒤 GC 한 번): 30 MB
```

(04:32:58 실행)

`fixtx`(역순):

```text
## fixtx — 7 뒷정리 — @Transactional 은 둔 채 @AfterEach
순서: 클래스 이름 역순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
O4NewPricingTest    -                              74ms  1/1
O3DefaultPriceTest  -                               1ms  1/1
O2SignupHttpTest    #1 새로       252   3032ms   4337ms  1/1
   · 클래스가 끝난 뒤 DB의 회원 행: 1
O1EmptyListTest     #1 재사용                      19ms  0/1
   · 클래스가 끝난 뒤 DB의 회원 행: 1
   ✗ noMembersYet — AssertionFailedError
       expected: 0L but was: 1L

합계: 클래스 4개 · 테스트 4개(통과 3) · 컨텍스트 새로 뜸 1번 · 닫힘 0번
전체 4694 ms · 그중 컨텍스트 뜨는 데 3032 ms
Spring 캐시 통계: size=1 · maxSize=32 · hit=35 · miss=1
열려 있는 컨텍스트 1개 · 그 DB 연결 합계 10개 · JVM 스레드 24개
힙 사용(끝난 뒤 GC 한 번): 30 MB
```

(04:32:39 실행)

`fix`(역순):

```text
## fix — 7 뒷정리 — @Transactional 을 빼고 @AfterEach
순서: 클래스 이름 역순 · 캐시 최대 크기: 32(기본)

테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
O4NewPricingTest    -                              74ms  1/1
O3DefaultPriceTest  -                               1ms  1/1
O2SignupHttpTest    #1 새로       252   3037ms   4367ms  1/1
   · 클래스가 끝난 뒤 DB의 회원 행: 0
O1EmptyListTest     #1 재사용                      12ms  1/1
   · 클래스가 끝난 뒤 DB의 회원 행: 0

합계: 클래스 4개 · 테스트 4개(통과 4) · 컨텍스트 새로 뜸 1번 · 닫힘 0번
전체 4705 ms · 그중 컨텍스트 뜨는 데 3037 ms
Spring 캐시 통계: size=1 · maxSize=32 · hit=34 · miss=1
열려 있는 컨텍스트 1개 · 그 DB 연결 합계 10개 · JVM 스레드 24개
힙 사용(끝난 뒤 GC 한 번): 30 MB
```

(04:32:49 실행)

3회 모두 같은 통과 수였다(이름순 4/4, 역순 2/4, `fixtx` 3/4, `fix` 4/4).

`new java.util.Random(seed).nextInt(4)`를 seed 1 ~ 8로 찍은 것(JDK 21, 한 줄 Java 프로그램):

```text
1:2 2:2 3:2 4:2 5:2 6:2 7:2 8:2
```

## 내 프로젝트에서 세기

`logging.level.org.springframework.test.context.cache=DEBUG`를 테스트용 설정(`src/test/resources/application.properties`)에 넣으면, Spring 테스트가 컨텍스트를 달라고 할 때마다 통계 한 줄을 찍는다. 이 레포에서는 같은 값을 시스템 속성으로 줘서 확인했다.

```bash
./gradlew -q tspeedLab -Pscenario=same \
  -Pargs='--prop=logging.level.org.springframework.test.context.cache=DEBUG'
```

329줄이 찍혔고(`hit` 328 + `miss` 1), 마지막 줄은 이렇다(한 줄을 접었다).

```text
Spring test ApplicationContext cache statistics: [DefaultContextCache@10efb806
  size = 1, maxSize = 32, parentContextCount = 0, hitCount = 328,
  missCount = 1, failureCount = 0]
```

컨텍스트가 몇 번 떴는지는 `missCount`다. 이 로그는 Spring Boot가 로그 설정을 읽은 뒤부터 나온다. 첫 컨텍스트가 뜨기 전의 조회는 찍히지 않을 수 있다. 마지막 줄만 보면 된다.

`./gradlew test`에서는 이 줄이 **콘솔에 나오지 않는다.** 이 레포의 기본 `test`(테스트 클래스 `DemoApplicationTests` 하나)에 같은 설정을 환경 변수로 줘서 돌려 확인했다(Spring Boot는 `LOGGING_LEVEL_…` 환경 변수를 같은 설정으로 읽는다).

```bash
env LOGGING_LEVEL_ORG_SPRINGFRAMEWORK_TEST_CONTEXT_CACHE=DEBUG \
  ./gradlew test --tests com.example.demo.DemoApplicationTests --rerun-tasks
grep -ho 'missCount = [0-9]*' build/test-results/test/*.xml | tail -1
```

```text
missCount = 1
```

콘솔에는 `BUILD SUCCESSFUL`까지 통계 줄이 0개였다. 통계 16줄(`hitCount` 15 + `missCount` 1)은 `build/test-results/test/TEST-….xml`의 `<system-out>`과 `build/reports/tests/test/` 보고서의 클래스 페이지(Standard output 탭)에 있었다. 콘솔에서 보려면 `test` 태스크의 `testLogging`에 `showStandardStreams = true`를 준다(Gradle 설정, 재지 않았다).

## 단서 — 확인한 것과 추론

| 내용                                                                                                  | 근거                                                                                                   |
| ----------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------ |
| 캐시 키의 `equals`가 비교하는 칸, 테스트 클래스는 안 본다                                             | 소스: `MergedContextConfiguration.equals`(spring-test 6.2.19)                                          |
| 프로필은 중복만 지우고 순서를 지킨다(순서가 다르면 다른 키)                                           | 소스: `MergedContextConfiguration.processActiveProfiles`. 순서만 다른 판은 재지 않았다                  |
| `@SpringBootTest(properties)`는 `@TestPropertySource` 값과 같은 칸에 들어간다                         | 소스: `SpringBootTestContextBootstrapper.processPropertySourceProperties` · TRACE 로그                  |
| `RANDOM_PORT`면 `server.port=0`, `NONE`이면 `web-application-type=none`이 키에 더해진다               | 소스: 같은 메서드                                                                                      |
| `@MockitoBean`(타입으로 찾기)은 필드 이름 · 한정자까지 키에 넣는다. `reset`은 넣지 않는다            | 소스: `BeanOverrideHandler.equals` · `MockitoBeanOverrideHandler.equals` · 실측(C04)                    |
| `@MockBean`은 3.4.0부터 deprecated, 4.0.0에서 지울 예정                                               | 소스: `@Deprecated(since = "3.4.0", forRemoval = true)`. spring-boot-test 4.2.0 jar에 그 패키지 없음    |
| 캐시 상한 기본 32, `spring.test.context.cache.maxSize`, LRU로 닫는다                                  | 소스: `ContextCache` · `DefaultContextCache.LruCache` · 실측(`maxsize`)                                |
| `@DirtiesContext` 기본 `classMode = AFTER_CLASS` · `methodMode = AFTER_METHOD`                        | 소스: `DirtiesContext`                                                                                 |
| `@DataJpaTest`는 `@Transactional` · `@AutoConfigureTestDatabase`(`replace = NON_TEST`) · `showSql = true` | 소스: `DataJpaTest` · `AutoConfigureTestDatabase`. 이 실험은 출력이 길어 `showSql = false`로 돌렸다  |
| 테스트 트랜잭션은 기본 롤백, `@BeforeEach` · `@AfterEach`도 그 안, 밖에서 돌리려면 `@AfterTransaction` | 소스: `SpringExtension.beforeEach` · `afterEach`(JUnit 콜백이 `@BeforeEach` · `@AfterEach`를 감싼다) · `TransactionalTestExecutionListener` 문서 주석(`@AfterTransaction`은 밖) · 실측(`fixtx`). `@AfterTransaction`은 재지 않았다 |
| `@Sql`은 테스트 트랜잭션이 있으면 그 안에서 돈다(기본 `INFERRED`)                                     | 소스: `SqlConfig.TransactionMode` 문서 주석. 재지 않았다                                               |
| JUnit은 따로 정하지 않으면 클래스를 정렬하지 않는다                                                   | 소스: `ClassOrderer.DEFAULT_ORDER_PROPERTY_NAME` 문서 주석                                             |
| `ClassOrderer.Random`은 `Collections.shuffle(…, new Random(seed))`, 기본 seed는 `System.nanoTime()`   | 소스: `ClassOrderer.Random` · `RandomOrdererUtils`(junit-jupiter-api 5.12.2)                           |
| 붙은 seed에 클래스 4개면 맨 뒤 자리가 늘 같다                                                         | 실측: `new Random(seed).nextInt(4)`가 seed 1 ~ 100 · 20261225 ~ 20261325에서 모두 2, `nextInt(5)`는 퍼짐(팀장 · 사실 검토자). 범위가 2의 거듭제곱이면 윗비트를 쓴다(소스: `java.util.Random.nextInt`) |
| Gradle `test`도 기본으로 JVM 하나에서 클래스를 차례로 돌린다                                          | Gradle 문서(`forkEvery` 0 · `maxParallelForks` 1이 기본). 재지 않았다. 출력이 콘솔이 아니라 XML · 보고서로 가는 것은 확인했다 |
| 첫 컨텍스트의 2 ~ 3초는 클래스를 처음 읽는 일과 덜 데워진 코드에 몰린 값                              | 실측: `diff`에서 첫 컨텍스트 동안 클래스 8,971개, 뒤의 새 컨텍스트 6개는 합쳐 72개를 읽었다(`-Xlog:class+load`, 사실 검토자). 무엇이 첫째든 첫째만 2초대(실측). 둘의 몫은 나누지 않았다(추론) |
| 슬라이스도 `@SpringBootTest`도 `contextLoader`는 `SpringBootContextLoader`                             | 소스: `SpringBootTestContextBootstrapper.getDefaultContextLoaderClass` · TRACE(사실 검토자). 다른 칸은 `propertySourceProperties` · `contextCustomizers` |
| `-Xshare:off`가 첫 컨텍스트 값을 키웠을 수 있다                                                         | 추론. 기본 `./gradlew test`는 클래스 공유 아카이브를 켠 채 돈다. 재지 않았다                          |
| 큰 앱 · 실제 DB에서의 값                                                                              | 재지 않았다                                                                                            |
