# 테스트가 느릴 때 — 컨텍스트 캐시 · @MockitoBean · @DirtiesContext · 슬라이스 · 테스트의 @Transactional

> **실무 노트** — [테스트 없는 코드 바꾸기](../legacy-seams/concept.md)가 순수 Java 테스트로 "어디를 끊어 테스트하나"를 다뤘다면, 이 노트는 **Spring 테스트가 느려지고, 초록인데 틀리는 장면**을 판다. 바탕은 [Spring 기초 노트](../spring-fundamentals/concept.md)(컨테이너가 빈을 만드는 순서)와 테스트 없는 코드 바꾸기다. 1년 차 추천 경로에는 없다. `./gradlew test`가 몇 분씩 걸릴 때, 테스트 하나를 더했더니 전체가 느려졌을 때, CI에서만 순서 따라 깨질 때, 테스트는 초록인데 운영에서 같은 코드가 터졌을 때 본다.

`@SpringBootTest` 클래스가 10개다. 스프링 앱이 10번 뜰까?
테스트 클래스 하나에 `@MockitoBean` 한 줄을 더했더니 전체가 느려졌다. 그 한 줄이 무엇을 바꿨나?
테스트는 초록이었다. 운영에서 같은 메서드가 터졌다. 테스트와 운영은 무엇이 달랐나?
로컬에서는 통과하는데 CI에서는 깨진다. 코드는 같다. 무엇이 다른가?

모두 **테스트 하나하나가 어떤 스프링 앱 위에서, 어떤 트랜잭션 안에서 도는가**의 문제다. 이 노트는 테스트 묶음을 일부러 여러 꼴로 만들어 JVM 하나에서 돌리고, 클래스마다 **컨텍스트가 새로 떴나 · 걸린 시간**을 센다.

여기서 **테스트 컨텍스트**는 테스트가 쓰는 스프링 앱 하나(`ApplicationContext`, 빈을 담은 컨테이너)다. 앱을 띄우는 일이라 비싸다. Spring 테스트가 그것을 몇 번 하는지, 무엇을 보고 정하는지가 이 노트의 앞 절반이다.

예제 앱은 끝까지 하나다(`src/tspeed`의 `app` 패키지). 엔티티는 회원 `Member`(`members` 표: 이메일 유니크, 이름 NOT NULL)와 팀 `Team` 둘이다. 서비스 `MemberService`(가입 · 이메일 바꾸기 · 팀 만들기 · 회원 수 세기), 컨트롤러 `MemberController`(`POST /members` · `GET /members/count`), 바깥 연동을 흉내 낸 빈 `PriceClient`(가격 API, 늘 4500을 돌려준다) · `MailSender`(메일, 아무것도 안 한다)가 있다. 절마다 바뀌는 것은 이 앱을 띄우는 **테스트 클래스 묶음**(시나리오)이다. 클래스 이름의 앞 글자가 묶음을 가른다(2절 A · B, 3절 C, 4절 D · M · E, 5절 S, 6절 F · L · H, 7절 O).

실무와의 거리: 여섯 장면 모두 테스트를 쓰기 시작하면 반년 안에 만난다. 가져갈 것은 넷이다. 컨텍스트가 몇 번 떴는지 세는 법(2절). 그 수를 늘리는 흔한 한 줄들(2 ~ 4절). 슬라이스로 얼마나 줄고 무엇을 잃나(5절). 테스트의 `@Transactional`이 운영과 다르게 만드는 것과 순서에 기대는 테스트(6 · 7절).

나눠 읽는 예: **1일차** 1 ~ 4절(컨텍스트 캐시), **2일차** 5 ~ 7절(슬라이스 · 트랜잭션 · 순서). 명령 하나가 10초 안팎이다.

명령은 레포 루트에서 [런북 "준비"](runbook.md#준비)의 `env JAVA_HOME=…` 꼴로 친다. 이 노트에서는 짧게 `./gradlew -q tspeedLab …`으로 적는다. 절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/tspeed`](../../../src/tspeed/java/com/example/demo/notes/tspeed/README.md). 용어가 막히면 [용어집 Spring](../basics/glossary.md#spring) · [JPA](../basics/glossary.md#jpa)를 본다.

> **먼저 읽으면 좋은 것**
>
> - [Spring 기초 2절 애플리케이션 부팅 순서](../spring-fundamentals/concept.md#2-애플리케이션-부팅-순서) **(가장 중요)** — 앱 하나가 뜰 때 컴포넌트 스캔 · 자동 설정 · 빈 생성이 일어난다. 이 노트의 "컨텍스트가 새로 뜬다"가 그 전부를 다시 하는 일이다
> - [JPA 노트 4-5절 flush](../jpa/concept.md#4-5-flush--메모장을-db에-반영하는-순간) — 이 노트 [6-1절 제약 위반](#6-1-제약-위반)에서 쓴다. 바뀐 엔티티의 SQL이 언제 DB에 가나
> - [JPA 노트 10-1절 LazyInitializationException](../jpa/concept.md#10-1-메모장이-닫힌-뒤-프록시를-건드리면) — 이 노트 [6-2절 테스트 트랜잭션과 지연 로딩](#6-2-테스트-트랜잭션과-지연-로딩)에서 쓴다
>
> JUnit 5의 `@Test`와 `@SpringBootTest`로 테스트를 하나라도 써 봤으면 충분하다.

환경: MacBook Pro 2018(Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15.8.3 · JDK 21.0.10(Corretto) · Spring Boot 3.5.15 · Spring Framework 6.2.19 · JUnit 5.12.2 · Mockito 5.17.0 · Hibernate 6.6.53 · H2 2.3.232(인메모리). 2026-12-25에 쟀다. 시나리오마다 JVM을 새로 띄워 3회 돌렸다. 컨텍스트 수 · 통과 수 · 닫힘은 3회 모두 같았고, 시간은 범위로 적는다. JVM은 `-Xshare:off`(JDK 클래스 공유 아카이브를 끔, [JDK 21 `java` 명령 문서 "Application Class Data Sharing"](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html#application-class-data-sharing))로 띄웠다. 그래서 기본 설정의 `./gradlew test`보다 첫 컨텍스트가 길 수 있다(재지 않았다). 테스트 대상 앱은 작다. 엔티티 2개, 빈 정의 247개(대부분 자동 설정)다. 큰 앱에서 컨텍스트 하나의 값은 더 크다(재지 않았다. [9절 "이 노트가 확인하지 못한 것"](#9-핵심-정리--지금은-건너뛰어도-되는-것)).

## 목차

1. [먼저 찍어 보기](#1-먼저-찍어-보기)
2. [컨텍스트 캐시 — 몇 번 뜨나](#2-컨텍스트-캐시--몇-번-뜨나)
3. [`@MockitoBean` — 빈 하나를 목으로 바꾸면](#3-mockitobean--빈-하나를-목으로-바꾸면)
4. [`@DirtiesContext`와 캐시 크기](#4-dirtiescontext와-캐시-크기)
5. [슬라이스 — `@WebMvcTest` · `@DataJpaTest`](#5-슬라이스--webmvctest--datajpatest)
6. [테스트의 `@Transactional`이 숨기는 것](#6-테스트의-transactional이-숨기는-것)
7. [순서에 따라 깨지는 테스트](#7-순서에-따라-깨지는-테스트)
8. [할 수 있다 · PR에서 물어볼 것](#8-할-수-있다--pr에서-물어볼-것)
9. [핵심 정리 · 지금은 건너뛰어도 되는 것](#9-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 먼저 찍어 보기

읽기 전에 아래 질문에 답을 적는다. 번호 하나, 단어 하나여도 된다. 틀린 곳이 이 노트에서 가장 오래 남는다. 답은 각 절의 결과에 있고, [9절 핵심 정리](#9-핵심-정리--지금은-건너뛰어도-되는-것)에서 한 번에 맞춰 본다.

1. 설정이 똑같은 `@SpringBootTest` 클래스 10개를 한 번에 돌린다. 컨텍스트는 몇 번 뜰까? ① 1 ② 10 ③ 클래스마다 뜨지만 두 번째부터는 빠르다 (2절)
2. 첫 컨텍스트가 뜨는 데 약 3초 걸렸다. 설정이 다른 두 번째 컨텍스트는? ① 약 3초 ② 1초 아래 ③ 6초(앞의 것을 닫고 다시 뜨니까) (2절)
3. 다음 짝 중 두 클래스가 컨텍스트를 같이 쓰는 것을 모두 고른다. ① 둘 다 `@ActiveProfiles("local")` ② 한쪽은 `@SpringBootTest(properties = "k=v")`, 다른 쪽은 `@TestPropertySource(properties = "k=v")` ③ 같은 타입의 빈을 `@MockitoBean`으로 바꾸는데 필드 이름이 `priceClient` · `client` ④ 같은 빈 둘을 `@MockitoBean`으로 바꾸는데 적은 순서만 다르다 (2 · 3절)
4. 6개 클래스 중 3번째에만 `@DirtiesContext`를 붙였다. 4 ~ 6번째 클래스는? ① 그대로 같은 컨텍스트 ② 한 번 새로 뜨고 셋이 같이 쓴다 ③ 클래스마다 새로 뜬다 (4절)
5. 앱 전체(`@SpringBootTest`) 테스트 클래스 하나를 IDE에서 돌리면 4초다. `@WebMvcTest`(빈 정의 124개, 앱 전체의 절반)와 `@DataJpaTest`(87개)는 각각 몇 초쯤일까? (5절)
6. `@Transactional`을 붙인 테스트 클래스에 테스트가 셋이다. 이미 있는 이메일로 바꾸기(변경 감지: 엔티티의 필드만 바꾸면 JPA가 UPDATE를 만든다), 이름을 `null`로 바꾸기, 같은 이메일로 두 번 가입하기. 이메일 칸은 유니크, 이름 칸은 NOT NULL이다. 초록은 몇 개일까? (6절)
7. `@SpringBootTest(webEnvironment = RANDOM_PORT)` + `@Transactional` 테스트가 실제 HTTP로 회원 가입을 시켰다. 테스트가 끝나면 그 회원은? ① 롤백되어 없다 ② 남는다 (6절)
8. 테스트 클래스의 실행 순서를 바꾸면 깨지는 테스트를, 깨지기 전에 찾는 방법은? (7절)

---

## 2. 컨텍스트 캐시 — 몇 번 뜨나

시나리오 하나가 테스트 패키지 하나다. `tspeedLab`은 그 패키지의 테스트 클래스를 JUnit Platform 런처로 **JVM 하나에서** 이름순으로 돌린다. Gradle의 `test` 태스크도 기본으로 JVM 하나에서 클래스를 차례로 돌린다([Gradle 8.14 문서 "Test execution"](https://docs.gradle.org/8.14.5/userguide/java_testing.html#sec:test_execution) 기준, 이 노트에서 따로 재지 않았다).

**실험 준비(모든 시나리오 공통)** — 테스트 대상은 서문의 예제 앱 하나다. 컨텍스트가 뜰 때마다 H2 인메모리 DB를 새 이름으로 하나씩 만든다(`spring.datasource.url=jdbc:h2:mem:app-${random.uuid}`, `src/tspeed/resources/application.properties`). 그래서 새로 뜬 컨텍스트의 DB는 비어 있고, 컨텍스트를 같이 쓰는 클래스끼리는 DB도 같이 쓴다. 클래스는 따로 정하지 않으면 이름순으로 돈다(`-Porder=reverse`면 역순). 명령 하나가 JVM 하나라 컨텍스트 번호(`#1` …)는 명령마다 1부터 다시 센다.

컨텍스트 수는 두 곳에서 센다.

- **`ContextCounter`** — `ApplicationContextInitializer`다. Spring Boot는 컨텍스트를 **새로 만들 때만** 이것을 부른다. 캐시에서 꺼내 줄 때는 부르지 않는다. 그래서 불린 횟수가 새로 뜬 횟수다.
- **Spring 캐시 통계** — Spring 테스트가 스스로 세는 `miss`(캐시에 없어 새로 띄운 횟수)와 `size`(지금 캐시에 든 수)다. 위의 수와 늘 같아야 한다.

출력은 클래스마다 한 줄이다.

```text
테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
A01Test             #1 새로       247   ####ms   ####ms  2/2
```

`#1`은 컨텍스트 번호, `빈`은 그 컨텍스트의 빈 정의 수, `뜨는 데`는 initializer가 불린 뒤 `refresh`(컨텍스트가 빈을 다 만들고 준비를 끝내는 단계)가 끝날 때까지, `클래스`는 그 클래스의 테스트 전부가 도는 데 걸린 시간이다. 캐시에서 받은 클래스는 `#1 재사용`처럼 적고 빈 · 뜨는 데 칸을 비운다. 클래스 시간이 뜨는 시간보다 1초쯤 긴 것은 initializer 앞의 준비(테스트 설정 읽기, `SpringApplication` 준비, 처음 쓰는 클래스 읽기)다.

클래스 줄 아래에는 들여 쓴 줄이 붙기도 한다. 처음 나오는 절에서 한 줄씩 다시 짚는다.

- `· 닫힌 컨텍스트: #N` — 이 클래스가 도는 동안 닫힌 컨텍스트(4절)
- `· 테스트가 받은 컨텍스트: #N …` — 한 클래스의 테스트들이 둘 이상의 컨텍스트를 받았을 때(4-2절)
- 그 밖의 `·` 줄(`· 있는 빈: …` 등) — 테스트나 리스너가 남긴 메모(5 · 6절)
- `✗ 테스트 이름 — 예외`와 다음 줄 `← 원인 예외: 메시지` — 실패한 테스트, 그 예외, 맨 안쪽 원인과 메시지 앞부분(6절)
- 컨텍스트 칸의 `-` — Spring 없는 테스트(7절)

끝에는 합계 줄이 붙는다. `컨텍스트 새로 뜸 N번`은 `ContextCounter`가 센 수이고, `Spring 캐시 통계`의 `miss`는 Spring이 센 수다. `열려 있는 컨텍스트 N개 · 그 DB 연결 합계 N개`는 끝난 시점에 캐시에 남은 컨텍스트와 그것들이 쥔 DB 연결 수다.

### 2-1. 같은 설정 10개

`same`은 똑같은 클래스 10개다. 테스트 두 개씩이고, 서비스를 주입받아 부르기만 한다.

**실험 준비** — 패키지 `s1same`의 `A01Test` ~ `A10Test`. 두 테스트는 회원 수가 0 이상인지(`countIsNotNegative`), 가격이 `PriceClient`의 진짜 값 4500인지(`welcomePrice`) 본다. 비교용으로 A01 하나만 도는 판(`-Pargs='--only=A01'`, 이름에 그 글자가 든 클래스만)도 돌린다. 깨지는 실험이 아니라 통과는 20/20(A01만이면 2/2)이어야 한다.

```java
// s1same/A01Test.java · 클래스 전체 (줄여 옮김)
@SpringBootTest
class A01Test {
	@Autowired MemberService memberService;
	@Test void countIsNotNegative() { … }
	@Test void welcomePrice() { … }
}
```

### 2-2. 조금씩 다른 10개

`diff`는 같은 10개에서 몇 클래스에 한 줄씩을 붙인 것이다.

| 클래스        | 붙인 것                                                       |
| ------------- | ------------------------------------------------------------- |
| B01 · B02     | 없음                                                          |
| B03 · B04     | `@ActiveProfiles("local")` (둘이 같다)                        |
| B05           | `@SpringBootTest(properties = "tspeed.greeting=hi")`          |
| B06           | `@SpringBootTest(properties = "tspeed.greeting=hello")`       |
| B07           | `@TestPropertySource(properties = "tspeed.greeting=hi")`      |
| B08           | `@Import(FixedClockConfig.class)` (테스트용 `Clock` 빈 하나)  |
| B09           | 클래스 안의 `@TestConfiguration static class` (`Clock` 빈)    |
| B10           | 없음                                                          |

**실험 준비** — 패키지 `s1diff`. 두 테스트는 A와 같고, 클래스마다 표의 한 줄만 다르다. `local` 프로필용 설정 파일은 따로 없고, `tspeed.greeting`도 앱이 읽지 않는 속성이다. 설정의 내용이 아니라 적은 것이 캐시 키를 가르는지만 본다. 통과는 20/20이어야 한다.

> **예측.** 두 가지를 적는다. (가) `same`에서 컨텍스트는 몇 번 뜨고, 전체 시간은 클래스 하나(A01)만 돌릴 때의 몇 배쯤일까? (나) `diff`에서는 몇 번 뜰까? ① 2(설정을 붙인 것끼리 하나) ② 5 ③ 6 ④ 7 ⑤ 10. B07은 B05와 값이 같다.

```bash
# TspeedLab.java · main() → 패키지 app/s1same · app/s1diff
./gradlew -q tspeedLab -Pscenario=same
./gradlew -q tspeedLab -Pscenario=same -Pargs='--only=A01'
./gradlew -q tspeedLab -Pscenario=diff
```

<details>
<summary>답 펼치기</summary>

```text
## same — 2-1 같은 설정의 @SpringBootTest 10개
테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
A01Test             #1 새로       247   2646ms   3783ms  2/2
A02Test             #1 재사용                      13ms  2/2
A03Test             #1 재사용                      10ms  2/2
…(A04 ~ A09도 재사용, 9 ~ 10ms)
A10Test             #1 재사용                       9ms  2/2

합계: 클래스 10개 · 테스트 20개(통과 20) · 컨텍스트 새로 뜸 1번 · 닫힘 0번
전체 4153 ms · 그중 컨텍스트 뜨는 데 2646 ms
Spring 캐시 통계: size=1 · maxSize=32 · hit=328 · miss=1
```

A01 하나만 돌리면 전체 4056 ~ 4114ms였다. 10개(20 테스트)는 4153 ~ 4253ms였다(첫 회만 5757ms. 그 회는 A01이 뜨는 데 3840ms가 걸렸다). **10개를 돌린 값이 1개를 돌린 값과 거의 같다.** 컨텍스트는 한 번 뜨고, 뒤의 아홉 클래스는 각 9 ~ 14ms였다.

```text
## diff — 2-2 설정이 조금씩 다른 10개
B01Test             #1 새로       247   2762ms   3909ms  2/2
B02Test             #1 재사용                      12ms  2/2
B03Test             #2 새로       247    379ms    412ms  2/2
B04Test             #2 재사용                      10ms  2/2
B05Test             #3 새로       247    303ms    331ms  2/2
B06Test             #4 새로       247    291ms    318ms  2/2
B07Test             #5 새로       247    264ms    293ms  2/2
B08Test             #6 새로       250    305ms    342ms  2/2
B09Test             #7 새로       249    264ms    289ms  2/2
B10Test             #1 재사용                       8ms  2/2

합계: 클래스 10개 · 테스트 20개(통과 20) · 컨텍스트 새로 뜸 7번 · 닫힘 0번
전체 6197 ms · 그중 컨텍스트 뜨는 데 4568 ms
Spring 캐시 통계: size=7 · maxSize=32 · hit=316 · miss=7
열려 있는 컨텍스트 7개 · 그 DB 연결 합계 70개 · JVM 스레드 20개
```

- Spring 테스트는 한 번 띄운 컨텍스트를 **캐시**에 넣어 두고, 설정이 같은 다음 테스트 클래스에 다시 준다([Spring 6.2 레퍼런스 "Context Caching"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/testing/testcontext-framework/ctx-management/caching.adoc)). `same`이 1번인 이유다.
- **7번 떴다.** 같은 한 줄을 붙인 B03 · B04는 하나를 같이 썼고, 아무것도 안 붙인 B10은 B01의 #1을 다시 받았다. 순서가 떨어져 있어도 캐시에 남아 있으면 받는다.
- **B07은 B05와 값이 같은데도 새로 떴다.** 값을 적는 자리가 달라 키가 달랐다. 두 키는 [2-3절 캐시 키는 무엇으로 만드나](#2-3-캐시-키는-무엇으로-만드나)에서 나란히 본다.
- **두 번째부터는 0.26 ~ 0.44초였다**(3회 범위). 첫 컨텍스트가 뜨는 동안 이 JVM은 클래스 약 9,000개를 처음 읽었고, 뒤의 새 컨텍스트 6개는 합쳐 72개였다(`-Xlog:class+load`, 별도 실측). 첫째가 2.6 ~ 3.8초인 것은 클래스 읽기와 덜 데워진 코드가 첫째에 몰려서다(둘의 몫은 나누지 않았다). [5절 슬라이스](#5-슬라이스--webmvctest--datajpatest)에서 순서를 뒤집어 보면 어느 클래스든 맨 처음 뜬 것만 2 ~ 3초였다.
- `hit`는 테스트가 컨텍스트를 달라고 할 때마다 센다. 테스트 하나에도 여러 번 묻는다. 컨텍스트 수는 `miss`로 읽는다.
- 끝까지 캐시에 남은 컨텍스트는 닫히지 않는다. 7개가 HikariCP 연결 풀(DB 연결을 미리 열어 두고 빌려 주는 것)을 각각 10개씩, **DB 연결 70개**를 쥐고 있었다. 힙도 컨텍스트 1개일 때 26MB, 7개일 때 47MB였다.

</details>

이 앱에서는 컨텍스트 하나가 0.3초 안팎이라 7번 떠도 2초쯤 늘었다. 값은 앱 크기에 따라 커진다. 엔티티가 많아 Hibernate가 오래 걸리거나, DB 마이그레이션이 매번 돌거나, 외부 연결을 맺는 앱이면 컨텍스트 하나가 몇 초씩이다(추론, 레포 앱의 시작 내역은 [배포 노트 7절](../deploy/concept.md#7-시작은-어디서-어디까지--5초의-내역)). 연결 수도 문제다. 테스트가 실제 MySQL에 붙는다면 컨텍스트 16개 × 10개면 기본 최대 연결 수(151, [MySQL 8.0 `max_connections`](https://dev.mysql.com/doc/refman/8.0/en/server-system-variables.html#sysvar_max_connections))를 넘는다(추론, 재지 않았다).

### 2-3. 캐시 키는 무엇으로 만드나

캐시는 `Map<캐시 키, 컨텍스트>`다. **캐시 키**는 Spring이 테스트 클래스마다 만드는 `MergedContextConfiguration`(합쳐진 컨텍스트 설정) 객체이고, 두 키가 `equals`면 같은 컨텍스트를 준다. `equals`가 비교하는 칸은 이렇다([`MergedContextConfiguration.equals` 소스, spring-test 6.2.19](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-test/src/main/java/org/springframework/test/context/MergedContextConfiguration.java#L484-L529)).

| 칸                                        | 무엇이 들어가나                                                               |
| ----------------------------------------- | ----------------------------------------------------------------------------- |
| `locations` · `classes`                   | 설정 파일 · 설정 클래스. 앱 클래스와 **클래스 안의 `@TestConfiguration`**     |
| `contextInitializerClasses`               | `@ContextConfiguration(initializers = …)`                                    |
| `activeProfiles`                          | `@ActiveProfiles`. 배열을 **순서까지** 비교한다                               |
| `propertySourceDescriptors` · `…Properties` | `@TestPropertySource`의 파일 · 값, `@SpringBootTest(properties = …)`의 값  |
| `contextCustomizers`                      | `@Import` · `@MockitoBean` · `@DynamicPropertySource` 같은 것을 담은 객체들   |
| `parent` · `contextLoader`                | 부모 컨텍스트, 컨텍스트를 만드는 클래스(`@SpringBootTest`도 슬라이스도 같다)   |

**테스트 클래스 자체는 키에 없다.** 그래서 설정이 같은 클래스는 몇 개든 컨텍스트 하나를 같이 쓴다. 반대로 위 칸 중 하나라도 다르면 새로 뜬다.

B07이 새로 뜬 이유는 TRACE 로그로 두 키를 나란히 보면 나온다(`-Pargs='--cachelog=trace'`, 줄은 줄였다).

```text
B05Test
  propertySourceDescriptors = []
  propertySourceProperties = ["tspeed.greeting=hi", "…Bootstrapper=true"]
B07Test
  propertySourceDescriptors = [PropertySourceDescriptor[locations=[], …]]
  propertySourceProperties = ["tspeed.greeting=hi", "…Bootstrapper=true"]
```

값 칸(`propertySourceProperties`)은 같았다. Spring Boot가 `@SpringBootTest(properties)`의 값을 `@TestPropertySource` 값과 같은 칸에 넣기 때문이다([`SpringBootTestContextBootstrapper.processPropertySourceProperties` 소스](https://github.com/spring-projects/spring-boot/blob/v3.5.15/spring-boot-project/spring-boot-test/src/main/java/org/springframework/boot/test/context/SpringBootTestContextBootstrapper.java#L300-L308)). 그런데 `@TestPropertySource`를 쓰면 파일 목록 칸에 빈 항목 하나가 생겨 키가 달라졌다. 값이 같아 보여도 **적는 자리가 다르면 다른 키**다. B08의 `@Import`는 `ImportsContextCustomizer`로, B09의 안쪽 설정 클래스는 `classes` 칸에 `B09Test.ClockConfig`로 들어갔다. 안쪽 설정 클래스는 그 테스트 클래스만의 것이라, 같은 내용을 다른 클래스에 또 써도 키가 다르다.

---

## 3. `@MockitoBean` — 빈 하나를 목으로 바꾸면

**목(mock)** 은 진짜 객체 대신 넣는 가짜다. 무엇을 돌려줄지 테스트가 정하고(스텁), 불렸는지 확인한다. `@MockitoBean`은 컨텍스트 안의 빈 하나를 Mockito 목으로 바꿔 넣는다. Spring Framework 6.2(Boot 3.4)부터 쓰는 이름이다([`MockitoBean` 소스의 `@since 6.2`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-test/src/main/java/org/springframework/test/context/bean/override/mockito/MockitoBean.java#L112)). 예전 이름은 Spring Boot의 `@MockBean`이다.

빈을 바꿔 넣으면 그 컨텍스트는 원래 앱과 다른 앱이다. 그래서 어떤 빈을 어떻게 바꿨는지가 캐시 키(`contextCustomizers`)에 들어간다.

### 3-1. 클래스마다 다른 목

`mock`의 여덟 클래스다. 대상 빈은 `PriceClient`(가격 API) · `MailSender`(메일) 둘이다.

| 클래스 | `@MockitoBean` 필드                                              |
| ------ | ---------------------------------------------------------------- |
| C01    | `PriceClient priceClient`                                        |
| C02    | `MailSender mailSender`                                          |
| C03    | `PriceClient priceClient` (C01과 같다)                           |
| C04    | `PriceClient client` (타입은 C01과 같고 필드 이름만 다르다)       |
| C05    | `PriceClient priceClient` + `MailSender mailSender`              |
| C06    | C05와 같은 둘, 적은 순서만 거꾸로                                |
| C07    | 없음                                                             |
| C08    | 옛 `@MockBean PriceClient priceClient` (C01과 같은 타입 · 이름)   |

**실험 준비** — 패키지 `s2mock`. 가격 목을 쓰는 C01 · C03 · C04 · C08은 목이 1000을 돌려주게 스텁하고 `welcomePrice()`가 1000인지 본다. 메일 목을 쓰는 C02는 가입 뒤 `send`가 불렸는지 확인한다. C05 · C06은 둘 다 한다(테스트 둘). C07은 목 없이 진짜 가격 4500을 본다. 통과는 10/10이어야 한다.

> **예측.** 여덟 클래스에서 컨텍스트는 몇 번 뜰까? 그리고 C04 · C06 · C08이 각각 앞의 컨텍스트를 다시 받을지(재사용) 새로 뜰지 적는다.

```bash
# TspeedLab.java · main() → 패키지 app/s2mock
./gradlew -q tspeedLab -Pscenario=mock
```

<details>
<summary>답 펼치기</summary>

```text
## mock — 3-1 클래스마다 다른 @MockitoBean
테스트 클래스       컨텍스트       빈  뜨는 데   클래스  통과
C01Test             #1 새로       247   2894ms   3679ms  1/1
C02Test             #2 새로       247    376ms    506ms  1/1
C03Test             #1 재사용                       8ms  1/1
C04Test             #3 새로       247    302ms    325ms  1/1
C05Test             #4 새로       247    284ms    312ms  2/2
C06Test             #4 재사용                      12ms  2/2
C07Test             #5 새로       247    258ms    282ms  1/1
C08Test             #6 새로       247    296ms    319ms  1/1

합계: 클래스 8개 · 테스트 10개(통과 10) · 컨텍스트 새로 뜸 6번 · 닫힘 0번
Spring 캐시 통계: size=6 · maxSize=32 · hit=171 · miss=6
```

- 8개 중 **6번** 떴다. 목 조합이 다른 클래스마다 새로 떴다.
- **C04는 필드 이름만 다른데 새로 떴다.** 타입으로 찾는 `@MockitoBean`은 키를 비교할 때 필드 이름까지 본다([`BeanOverrideHandler.equals`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-test/src/main/java/org/springframework/test/context/bean/override/BeanOverrideHandler.java#L379-L384)의 `this.field.getName().equals(that.field.getName())`, 소스). 같은 빈을 바꾸더라도 클래스마다 필드 이름을 제멋대로 지으면 그만큼 뜬다.
- C06은 C05와 순서만 달라 재사용했다. 목 목록은 집합(`Set`)으로 비교한다([`BeanOverrideContextCustomizer` 소스](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-test/src/main/java/org/springframework/test/context/bean/override/BeanOverrideContextCustomizer.java#L72-L80)).
- C08(옛 `@MockBean`)은 C01과 타입 · 이름이 같은데 새로 떴다. 옛 것은 Spring Boot의 `MockitoContextCustomizer`, 새것은 Spring의 `BeanOverrideContextCustomizer`로 키에 들어가 서로 같을 수 없다. 둘을 섞어 쓰는 코드베이스는 그만큼 더 뜬다.
- C07(목 없음)도 새로 떴다. 이 묶음에 목 없는 다른 클래스가 없어서다.

</details>

### 3-2. 목 조합을 공통 부모로

**고치는 법 — 목 조합을 한 곳에 모은다.** 목을 쓰는 일곱 클래스(C07 빼고)를, 목 둘을 가진 공통 부모 하나를 상속하게 바꿨다(`mockbase`). 자식은 필요한 목만 스텁한다. C07은 진짜 가격(4500)을 확인하는 테스트라 그대로 둔다. 패키지는 `s2base`이고, 테스트 내용과 통과 기준(10/10)은 3-1과 같다.

```java
// s2base/MockedBase.java · s2base/C04Test.java (줄여 옮김)
@SpringBootTest
abstract class MockedBase {
	@Autowired protected MemberService memberService;
	@MockitoBean protected PriceClient priceClient;
	@MockitoBean protected MailSender mailSender;
}
class C04Test extends MockedBase { … }
```

```bash
# TspeedLab.java · main() → 패키지 app/s2base
./gradlew -q tspeedLab -Pscenario=mockbase
```

```text
C01Test             #1 새로       247   2927ms   3720ms  1/1
C02Test             #1 재사용                     132ms  1/1
…(C03 ~ C06 모두 #1 재사용, 8 ~ 17ms)
C07Test             #2 새로       247    346ms    375ms  1/1
C08Test             #1 재사용                       7ms  1/1
합계: 클래스 8개 · 테스트 10개(통과 10) · 컨텍스트 새로 뜸 2번 · 닫힘 0번
```

6번이 2번이 됐다. 목 묶음 하나와 목 없는 C07 하나다. C07까지 부모를 상속시키면 `miss`는 1이 되지만 C07이 목의 기본값 0을 받아 깨진다(`expected: 4500 but was: 0`, 다시 돌려 확인). 진짜 빈이 필요한 테스트는 목 없는 묶음으로 따로 모은다.

같은 컨텍스트를 여러 클래스가 같이 써도 목의 스텁은 다음 클래스로 새지 않는다. `@MockitoBean`은 기본으로 테스트가 끝날 때마다 목을 초기화한다(`reset = MockReset.AFTER`, [`MockitoBean` 소스](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-test/src/main/java/org/springframework/test/context/bean/override/mockito/MockitoBean.java#L193-L199)). 새지 않는 건 `@MockitoBean`으로 만든 목만이다. 공통 `@TestConfiguration`에서 `@Bean`으로 `Mockito.mock(...)`을 돌려주면 리셋 표시가 없어 Spring이 초기화하지 않고([`MockReset.get`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-test/src/main/java/org/springframework/test/context/bean/override/mockito/MockReset.java#L101-L118)이 `NONE`, 소스) 스텁이 다음 클래스로 샌다. 상속이 불편하면 클래스에 `@MockitoBean(types = {PriceClient.class, MailSender.class})`를 단 조합 애너테이션을 만들어 붙여도 같은 키가 된다(Spring 6.2.2부터, [`MockitoBean.types` 소스](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-test/src/main/java/org/springframework/test/context/bean/override/mockito/MockitoBean.java#L148-L155). 재지 않았다).

`@MockBean`은 Spring Boot 3.4.0부터 deprecated다. [소스의 주석](https://github.com/spring-projects/spring-boot/blob/v3.5.15/spring-boot-project/spring-boot-test/src/main/java/org/springframework/boot/test/mock/mockito/MockBean.java#L94-L98)은 "4.0.0에서 지운다"이고(`@Deprecated(since = "3.4.0", forRemoval = true)`), 받아 둔 spring-boot-test 4.2.0 jar에는 그 패키지가 없었다. 새로 쓰는 테스트는 `@MockitoBean`으로 쓰고, 옛 것과 섞지 않는다.

---

## 4. `@DirtiesContext`와 캐시 크기

`@DirtiesContext`는 "이 테스트가 컨텍스트를 더럽혔다(빈의 상태를 바꿨다)"고 Spring에 알리는 표시다.

### 4-1. 하나 붙이면

`dirty`는 같은 설정 6개 중 D03에만 클래스 `@DirtiesContext`를 붙였다.

**실험 준비** — 패키지 `s3dirty`. D01 ~ D06은 모두 `@SpringBootTest`에 회원 수가 0 이상인지 보는 테스트 하나다. D03의 `@DirtiesContext`는 기본(`classMode = AFTER_CLASS`)이다. 통과는 6/6이어야 한다. 출력에서 클래스 줄 아래 `· 닫힌 컨텍스트: #N`은 그 클래스가 도는 동안 닫힌 컨텍스트 번호다.

> **예측.** D04 ~ D06에서 컨텍스트는 몇 번 새로 뜰까? ① 0(D03만 영향을 받는다) ② 1 ③ 3

```bash
# TspeedLab.java · main() → 패키지 app/s3dirty
./gradlew -q tspeedLab -Pscenario=dirty
```

<details>
<summary>답 펼치기</summary>

```text
## dirty — 4-1 @DirtiesContext 하나
D01Test             #1 새로       247   2601ms   3690ms  1/1
D02Test             #1 재사용                       9ms  1/1
D03Test             #1 재사용                      15ms  1/1
   · 닫힌 컨텍스트: #1
D04Test             #2 새로       247    339ms    381ms  1/1
D05Test             #2 재사용                       7ms  1/1
D06Test             #2 재사용                       6ms  1/1

합계: 클래스 6개 · 테스트 6개(통과 6) · 컨텍스트 새로 뜸 2번 · 닫힘 1번
```

- D03은 앞의 #1을 받아 쓰고, 끝난 뒤 #1을 닫았다. **D04가 새로 띄웠고**(#2), D05 · D06은 그것을 받았다.
- 해가 D03이 아니라 **뒤 클래스**에 간다. 그래서 `@DirtiesContext`를 붙인 사람은 자기 테스트가 느려진 것을 못 느낀다. 어느 클래스가 늦게 도는지는 실행 순서에 달렸다.

</details>

Spring은 표시된 컨텍스트를 **닫고 캐시에서 지운다.** 붙인 곳에 따라 닫는 때가 다르다([`DirtiesContext` 소스](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-test/src/main/java/org/springframework/test/annotation/DirtiesContext.java#L55-L114)).

| 붙인 곳 · 속성                                          | 닫는 때                          |
| ------------------------------------------------------- | -------------------------------- |
| 클래스, 기본(`classMode = AFTER_CLASS`)                 | 그 클래스가 끝난 뒤              |
| 클래스, `classMode = AFTER_EACH_TEST_METHOD`            | 그 클래스의 테스트 하나마다      |
| 메서드, 기본(`methodMode = AFTER_METHOD`)               | 그 메서드가 끝난 뒤              |

### 4-2. 메서드마다 닫으면

`dirtymethod`는 테스트 4개짜리 M02에 `classMode = AFTER_EACH_TEST_METHOD`를, M04의 테스트 2개 중 하나에 메서드 `@DirtiesContext`를 붙였다.

**실험 준비** — 패키지 `s3method`. M01 · M03 · M05는 4-1의 D01과 같은 테스트 하나짜리다. M02는 같은 확인을 하는 테스트 넷(`t1` ~ `t4`), M04는 둘(`@DirtiesContext`를 붙인 `dirties`, 안 붙인 `clean`)이다. 통과는 9/9이어야 한다. `· 테스트가 받은 컨텍스트: #N …`은 한 클래스의 테스트들이 받은 컨텍스트 번호이고, 둘 이상일 때만 찍힌다.

```bash
# TspeedLab.java · main() → 패키지 app/s3method
./gradlew -q tspeedLab -Pscenario=dirtymethod
```

```text
M01Test             #1 새로       247   2602ms   3688ms  1/1
M02Test             #2 #3 #4 새로   247    954ms   1102ms  4/4
   · 닫힌 컨텍스트: #1 #2 #3 #4
   · 테스트가 받은 컨텍스트: #1 #2 #3 #4
M03Test             #5 새로       247    273ms    299ms  1/1
M04Test             #5 재사용                      47ms  2/2
   · 닫힌 컨텍스트: #5
M05Test             #6 새로       247    257ms    283ms  1/1
합계: 클래스 5개 · 테스트 9개(통과 9) · 컨텍스트 새로 뜸 6번 · 닫힘 5번
```

M02는 테스트 4개가 컨텍스트 4개(#1은 받은 것, #2 ~ #4는 새로)를 썼고 넷 다 닫았다. 테스트 수만큼 뜬다. 뒤의 M03도 새로 띄워야 했다. M04는 테스트 하나 뒤에 #5를 닫아 M05가 다시 띄웠다. 붙인 메서드가 3회 모두 나중에 돌아 M04 안에서는 새로 뜨지 않았다. JUnit의 메서드 기본 순서는 늘 같지만 일부러 뻔하지 않게 정한 순서다([`MethodOrderer` 문서 주석](https://github.com/junit-team/junit5/blob/r5.12.2/junit-jupiter-api/src/main/java/org/junit/jupiter/api/MethodOrderer.java#L60-L70), 소스). 순서가 중요하면 `@TestMethodOrder`로 정한다.

`@DirtiesContext`가 필요한 경우는 테스트가 **빈 안의 상태**(싱글톤 빈의 필드, 캐시, 스케줄러)를 바꾸고 되돌릴 수 없을 때다. 먼저 그 상태를 테스트 끝에 되돌릴 수 있는지 본다. DB 데이터는 컨텍스트를 닫아도 지워지지 않을 수 있다. 실제 DB를 쓰면 컨텍스트 밖에 있기 때문이다.

### 4-3. 캐시 최대 크기

캐시에는 상한이 있다. `spring.test.context.cache.maxSize`이고 기본 32다([Spring 6.2 레퍼런스 "Context Caching"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/testing/testcontext-framework/ctx-management/caching.adoc), 소스 [`ContextCache.DEFAULT_MAX_CONTEXT_CACHE_SIZE`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-test/src/main/java/org/springframework/test/context/cache/ContextCache.java#L66)). 넘치면 가장 오래 안 쓴 것부터 닫는다(LRU, [`DefaultContextCache.LruCache`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-test/src/main/java/org/springframework/test/context/cache/DefaultContextCache.java#L307-L330)). `maxsize`는 상한을 2로 줄이고 설정 셋(a · b · c)을 a b c a b c 순서로 돌린다.

**실험 준비** — 패키지 `s3max`. E01 ~ E06은 `@SpringBootTest(properties = "tspeed.tag=…")`의 값만 a · b · c로 다르다. 이 값은 키를 가르려고 붙인 이름표이고 앱은 읽지 않는다. 이름순이면 E01 · E04가 a, E02 · E05가 b, E03 · E06이 c다. 시나리오 `maxsize`가 시스템 속성 `spring.test.context.cache.maxSize=2`를 넣고, 둘째 명령은 `--maxSize=32`로 그 값을 덮는다. 통과는 6/6이어야 한다. 출력 둘째 줄 `순서: … · 캐시 최대 크기: N`이 그 실행의 순서와 상한이다(첫 줄의 제목은 시나리오 이름이라 둘째 명령에서도 "크기 2"로 찍힌다).

```bash
# TspeedLab.java · main() → 패키지 app/s3max
./gradlew -q tspeedLab -Pscenario=maxsize
./gradlew -q tspeedLab -Pscenario=maxsize -Pargs='--maxSize=32'
```

```text
## maxsize — 4-3 캐시 최대 크기 2
순서: 클래스 이름순 · 캐시 최대 크기: 2
E01Test             #1 새로       247   2728ms   3855ms  1/1
E02Test             #2 새로       247    344ms    375ms  1/1
E03Test             #3 새로       247    317ms    350ms  1/1
   · 닫힌 컨텍스트: #1
E04Test             #4 새로       247    269ms    300ms  1/1
   · 닫힌 컨텍스트: #2
…(E05 · E06도 새로 뜨고 하나씩 닫는다)
합계: 클래스 6개 · 테스트 6개(통과 6) · 컨텍스트 새로 뜸 6번 · 닫힘 4번
## maxsize — 4-3 캐시 최대 크기 2
순서: 클래스 이름순 · 캐시 최대 크기: 32
E04Test             #1 재사용                       8ms  1/1
…(E05 · E06도 재사용)
합계: 클래스 6개 · 테스트 6개(통과 6) · 컨텍스트 새로 뜸 3번 · 닫힘 0번
```

(E01 · E04는 a, E02 · E05는 b, E03 · E06은 c다. 원본은 [런북](runbook.md#-캐시-최대-크기--maxsize).) 상한을 넘기자 a를 닫았고, 다시 a가 필요할 때 또 띄웠다. 컨텍스트 종류가 상한보다 많은 묶음이 섞여 돌면 이런 일이 되풀이된다. 상한을 올리면 덜 뜨지만, 2-2절 `diff`에서 본 것처럼(컨텍스트 7개가 DB 연결 70개) 열린 컨텍스트마다 연결 · 메모리를 쥔다. 상한을 만지기 전에 **종류 수를 줄인다**.

종류 수를 바로 줄이기 어려우면 테스트 설정에서 연결 풀부터 줄인다. Hikari는 기본으로 최대 크기(10)만큼 연결을 미리 채운다([HikariCP 6.3.3 README](https://github.com/brettwooldridge/HikariCP/blob/HikariCP-6.3.3/README.md)의 `maximumPoolSize` · `minimumIdle` 기본값). `spring.datasource.hikari.maximum-pool-size=2`로 `diff`를 다시 돌리자 컨텍스트 7개가 쥔 연결이 70개에서 14개가 됐다(컨텍스트 수 · 통과 수는 같았다, [런북 "② 조금씩 다른 10개 — diff"](runbook.md#-조금씩-다른-10개--diff)).

---

## 5. 슬라이스 — `@WebMvcTest` · `@DataJpaTest`

**슬라이스 테스트**는 앱 전체가 아니라 한 층(slice)만 띄우는 테스트다. `@WebMvcTest(MemberController.class)`는 그 컨트롤러와 MVC에 딸린 빈(어드바이스 · 필터 · 컨버터 등)만 띄운다([Spring Boot 3.5 레퍼런스 "Auto-configured Spring MVC Tests"](https://docs.spring.io/spring-boot/3.5/reference/testing/spring-boot-applications.html#testing.spring-boot-applications.spring-mvc-tests)). 서비스 · 리포지토리는 없어서 목으로 넣는다. `@DataJpaTest`는 JPA · DataSource · 리포지토리만 띄운다([같은 문서 "Auto-configured Data JPA Tests"](https://docs.spring.io/spring-boot/3.5/reference/testing/spring-boot-applications.html#testing.spring-boot-applications.autoconfigured-spring-data-jpa)).

`slice`는 같은 일을 세 꼴로 한다. S1은 앱 전체 + MockMvc(가짜 HTTP 요청을 디스패처 서블릿에 바로 넣는 도구)로 `GET /members/count`를, S2는 `@WebMvcTest`로 같은 요청을, S3는 `@DataJpaTest`로 리포지토리 저장 · 세기를 한다. 각 테스트는 컨텍스트에 무엇이 있는지 메모를 남긴다.

**실험 준비** — 패키지 `s4slice`. 테스트는 클래스마다 하나다. S1(`@SpringBootTest` + `@AutoConfigureMockMvc`)과 S2(`@WebMvcTest(MemberController.class)`, 서비스는 `@MockitoBean`으로 넣고 0을 돌려주게 스텁)는 `GET /members/count`의 `count`가 0인지 본다. S3(`@DataJpaTest`)은 회원 하나(`s3@x`)를 저장한 뒤 수가 1인지 본다. 먼저 IDE처럼 한 클래스만 돌리고(`--only`), 이어서 셋을 한 JVM에서 이름순(`-Pscenario=slice`)과 역순(`-Porder=reverse`를 더해)으로 돌린다. 통과는 클래스마다 1/1이어야 한다. 클래스 줄 아래 `· 있는 빈`은 컨트롤러 · 서비스 · 리포지토리 · `PriceClient` 중 컨텍스트에 있는 것, `· DB`는 DataSource의 주소(없으면 `없음`), `· 테스트 안 트랜잭션`은 테스트가 트랜잭션 안에서 도는지다.

> **예측.** IDE에서 테스트 클래스 하나만 돌리는 상황(`--only`, JVM에 그 클래스 하나)을 잰다. 빈 정의 수는 S1 255개, S2 124개, S3 87개다. 클래스 시간이 빈 수에 비례해 줄까? S2 · S3 중 어느 쪽이 S1보다 더 빠를까?

```bash
# TspeedLab.java · main() → 패키지 app/s4slice
./gradlew -q tspeedLab -Pscenario=slice -Pargs='--only=S1Full'
./gradlew -q tspeedLab -Pscenario=slice -Pargs='--only=S2WebMvc'
./gradlew -q tspeedLab -Pscenario=slice -Pargs='--only=S3DataJpa'
```

<details>
<summary>답 펼치기</summary>

JVM에 클래스 하나만(각 3회):

| 클래스              | 빈  | 뜨는 데          | 클래스 시간      |
| ------------------- | --- | ---------------- | ---------------- |
| S1 `@SpringBootTest` | 255 | 2704 ~ 2761ms    | 4000 ~ 4048ms    |
| S2 `@WebMvcTest`     | 124 | 1133 ~ 1174ms    | 1997 ~ 2027ms    |
| S3 `@DataJpaTest`    | 87  | 1968 ~ 2105ms    | 3146 ~ 3304ms    |

```text
S1FullTest          #1 새로       255   2741ms   4004ms  1/1
   · 있는 빈: 컨트롤러 서비스 리포지토리 PriceClient
   · DB: jdbc:h2:mem:app-<uuid>
S2WebMvcTest        #1 새로       124   1161ms   2020ms  1/1
   · 있는 빈: 컨트롤러 서비스
   · DB: 없음
S3DataJpaTest       #1 새로        87   1968ms   3146ms  1/1
   · 있는 빈: 리포지토리
   · DB: jdbc:h2:mem:<uuid>
   · 테스트 안 트랜잭션: true
```

- **S2(웹 슬라이스)는 절반으로 줄었다.** S3(JPA 슬라이스)는 빈이 가장 적은데 S1의 5분의 4쯤이었다. 시간은 빈 수가 아니라 **무엇을 띄우느냐**를 따랐다. 뜨는 데 걸린 시간으로 보면 JPA를 뺀 S2가 1.6초, 웹을 뺀 S3가 0.7초 줄었다. 이 앱에서 무거운 쪽은 JPA(Hibernate의 엔티티 분석 · 스키마 생성)이고, S3는 그것을 그대로 띄운다.
- S2의 "서비스"는 진짜가 아니라 `@MockitoBean`으로 넣은 목이다. 리포지토리 · DB는 없다.
- S3의 DB 주소가 바뀌었다. 앱 설정은 `jdbc:h2:mem:app-…`인데 `@DataJpaTest`에서는 `jdbc:h2:mem:<uuid>`다. `@DataJpaTest`에 붙은 `@AutoConfigureTestDatabase`가 기본으로 DataSource를 내장 DB로 바꾼다([`replace = NON_TEST`](https://github.com/spring-projects/spring-boot/blob/v3.5.15/spring-boot-project/spring-boot-test-autoconfigure/src/main/java/org/springframework/boot/test/autoconfigure/jdbc/AutoConfigureTestDatabase.java#L59), 소스). 앱 설정(`application.properties`)이 MySQL이어도 H2로 바뀐다. Testcontainers로 띄운 DB는 3.4부터 그대로 둔다([`Replace.NON_TEST` 문서 주석](https://github.com/spring-projects/spring-boot/blob/v3.5.15/spring-boot-project/spring-boot-test-autoconfigure/src/main/java/org/springframework/boot/test/autoconfigure/jdbc/AutoConfigureTestDatabase.java#L74-L89)). 그리고 `@DataJpaTest`에는 `@Transactional`이 붙어 있어([`DataJpaTest` 소스](https://github.com/spring-projects/spring-boot/blob/v3.5.15/spring-boot-project/spring-boot-test-autoconfigure/src/main/java/org/springframework/boot/test/autoconfigure/orm/jpa/DataJpaTest.java#L51-L52)) 테스트마다 트랜잭션 안에서 돌고 롤백된다(`테스트 안 트랜잭션: true`). 롤백되는 테스트가 제약 위반 · 지연 로딩 실패를 숨기는 [6절 테스트의 `@Transactional`](#6-테스트의-transactional이-숨기는-것)의 문제를 그대로 갖는다.

전체 묶음에서는 이야기가 달라진다. 세 클래스를 이름순으로, 역순으로 한 JVM에서 돌리면 이렇다.

```text
이름순   S1 2705 ~ 3105ms(첫)  →  S2 312 ~ 321ms  →  S3 264 ~ 271ms
역순     S3 1920 ~ 1963ms(첫)  →  S2 631 ~ 701ms  →  S1 735 ~ 756ms
```

(뜨는 데 걸린 시간, 3회 범위. 원본은 [런북](runbook.md#-슬라이스--slice).) 무엇이든 **첫 번째**가 2 ~ 3초를 냈다. 클래스를 처음 읽는 일과 덜 데워진 코드가 첫째에 몰린다(2-2절 `diff` 결과). 두 번째부터는 앱 전체(S1)도 0.7 ~ 0.8초였다. 2-2절 `diff`의 "두 번째부터 0.3초"와 같은 이야기다.

</details>

슬라이스의 값은 두 가지다. IDE에서 테스트 하나를 여러 번 돌릴 때 빨리 돌고, 그 층만 띄우니 실패 원인이 좁다. 대신 묶음 전체에서는 **슬라이스 하나하나가 다른 캐시 키**다. `--cachelog=trace`로 세 키를 보면 `contextLoader`는 셋 다 `SpringBootContextLoader`였고, 부트스트래퍼 표시가 든 `propertySourceProperties`와 고르는 자동 설정 · 스캔 필터가 든 `contextCustomizers`가 달랐다. `@WebMvcTest(A.class)`와 `@WebMvcTest(B.class)`도 스캔 필터가 달라 서로 다른 키일 것이다(소스에서 추론, 재지 않았다). 앱 전체가 1초 안에 다시 뜨는 이 앱 같은 곳에서는 컨트롤러마다 슬라이스를 만들면 묶음 시간이 오히려 늘 수 있다(추론).

---

## 6. 테스트의 `@Transactional`이 숨기는 것

테스트 클래스에 `@Transactional`을 붙이면 Spring은 테스트 메서드마다 트랜잭션을 열고, 끝나면 **롤백**한다(`TransactionalTestExecutionListener`, [Spring 6.2 테스트 레퍼런스 "Transaction Management"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/testing/testcontext-framework/tx.adoc)). 데이터가 남지 않아 편하다. 서비스의 `@Transactional`은 이미 열린 테스트 트랜잭션에 **참여**한다(전파 `REQUIRED`). 그래서 서비스 메서드가 끝나도 커밋되지 않고, 테스트가 끝날 때 통째로 롤백된다.

이 차이가 운영과 다른 결과를 낸다. 세 장면을 같은 서비스 코드로 잰다. 테스트에 트랜잭션이 없는 판(`NoTx`, `F3NoTxTest` · `L2NoTxTest`처럼 클래스 이름에 붙인 표시)이 운영에서 서비스를 부르는 것과 같은 길이다.

### 6-1. 제약 위반

**flush**는 영속성 컨텍스트(JPA가 트랜잭션 동안 엔티티를 기억하는 곳)에 쌓인 변경을 SQL로 DB에 보내는 일이다. 보통 커밋 직전에 일어난다([JPA 4-5절](../jpa/concept.md#4-5-flush--메모장을-db에-반영하는-순간)). 서비스는 이렇다.

```java
// member/MemberService.java · changeEmail() (줄 끝 주석은 설명용)
@Transactional
public Member changeEmail(Long id, String email) {
	Member m = members.findById(id).orElseThrow();
	m.changeEmail(email);     // 변경 감지. UPDATE 는 flush 때 나간다
	return m;
}
```

테스트 셋은 같은 클래스 묶음(`F1` · `F2` · `F3`)에 든다. 메서드도 같다.

- `changeEmailToTakenOne` — 회원 둘을 가입시키고, 둘째의 이메일을 첫째의 것으로 바꾼다. 이메일 칸은 `unique`다.
- `renameToNull` — 이름을 `null`로 바꾼다. 이름 칸은 `nullable = false`다.
- `joinSameEmailTwice` — 같은 이메일로 두 번 가입한다(INSERT 둘).

F1은 클래스에 `@Transactional`, F2는 거기에 테스트 끝 `members.flush()` 한 줄, F3은 `@Transactional`이 없다. F4는 F2의 `flush()` 자리에 `em.clear()`(영속성 컨텍스트 비우기)를 넣은 판이다. F5는 F1과 같은 이메일 변경을 하고, 확인만 `findById`와 `findAll`로 나눠 한다(테스트 둘).

**실험 준비** — 패키지 `s5flush`. 다섯 클래스는 설정이 같아 컨텍스트 하나와 그 DB를 같이 쓴다. 테스트마다 이메일을 따로 쓰므로(`f1-a@x`, `f2-a@x` …) 테스트끼리는 부딪히지 않는다. `members`는 `MemberRepository`(Spring Data JPA 리포지토리), `em`은 `EntityManager`다. `members` 표의 id는 DB가 번호를 매기는 `IDENTITY`, 이메일은 `unique`, 이름은 `nullable = false`다(`member/Member.java`). 이 실험은 빨강이 나오는 것이 정상이다. 출력의 `✗` 줄이 실패한 테스트와 예외, 그 아래 `←` 줄이 맨 안쪽 원인과 메시지 앞부분이다(길면 `…`로 자른다).

> **예측.** F1(`@Transactional`만)의 세 테스트 중 초록은 몇 개일까? 어느 것이 빨강일까? 근거를 하나 적는다(SQL이 언제 나가나).

```bash
# TspeedLab.java · main() → 패키지 app/s5flush
./gradlew -q tspeedLab -Pscenario=flush
```

<details>
<summary>답 펼치기</summary>

```text
## flush — 6-1 롤백되는 테스트와 제약 위반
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
   …(F2와 같은 세 줄)
F4TxClearTest       #1 재사용                      25ms  2/3
   ✗ joinSameEmailTwice — DataIntegrityViolationException
       ← JdbcSQLIntegrityConstraintViolationException: Unique index or primar…
F5TxQueryTest       #1 재사용                      87ms  1/2
   ✗ checkByFindAll — DataIntegrityViolationException
       ← JdbcSQLIntegrityConstraintViolationException: Unique index or primar…
```

| 테스트                  | F1 `@Transactional` | F2 + `flush()` | F3 트랜잭션 없음(운영) | F4 + `clear()` |
| ----------------------- | ------------------- | -------------- | ---------------------- | -------------- |
| `changeEmailToTakenOne` | **초록**            | 빨강           | 빨강                   | **초록**       |
| `renameToNull`          | **초록**            | 빨강           | 빨강                   | **초록**       |
| `joinSameEmailTwice`    | 빨강                | 빨강           | 빨강                   | 빨강           |

- F1의 두 변경(UPDATE)은 **DB에 가지도 않았다.** 변경 감지는 flush 때 SQL을 만들고, flush는 커밋 직전에 일어난다. 테스트 트랜잭션은 커밋하지 않고 롤백하니 UPDATE가 없다. 테스트는 메모리의 엔티티만 보고 초록이 됐다. 같은 메서드가 운영(F3)에서는 커밋할 때 터졌다.
- **INSERT는 F1에서도 터졌다.** id를 `IDENTITY`(DB가 번호를 매기는 방식)로 만들면 Hibernate는 번호를 받으려고 `save()` 때 INSERT를 바로 보낸다([Hibernate 6.6 사용자 가이드 3.7.10 "Using IDENTITY columns"](https://docs.hibernate.org/orm/6.6/userguide/html_single/Hibernate_User_Guide.html#identifiers-generators-identity)). 그래서 "테스트의 `@Transactional`은 제약 위반을 다 숨긴다"는 틀리다. 숨는 것은 flush 때 나가는 SQL이다. 변경 감지 UPDATE가 그렇고(실측), 삭제와 `IDENTITY`가 아닌 id의 INSERT도 flush 때 나간다([JPA 4-4절](../jpa/concept.md#4-4-쓰기-지연--insert는-모아-뒀다가-나간다), 여기서는 재지 않았다).
- `renameToNull`의 원인은 DB가 아니라 Hibernate의 검사다(`PropertyValueException`, flush 때 not null 칸을 본다). 이것도 flush가 있어야 돈다.
- F2처럼 `flush()` 한 줄이면 테스트에서 드러난다([Spring 6.2 테스트 레퍼런스 "Avoid false positives when testing ORM code"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/testing/testcontext-framework/tx.adoc)). 리포지토리의 `flush()`라 예외도 운영과 같은 `DataIntegrityViolationException`으로 바뀌었다.
- F4의 `clear()`는 쌓인 변경을 **보내지 않고 버린다.** 그래서 F1처럼 초록이다. "영속성 컨텍스트를 비웠으니 DB를 거쳤겠지"는 틀린 확인이다.
- F5는 `findById`로 확인한 쪽이 초록, `findAll`로 확인한 쪽이 유니크 위반으로 빨강이었다(3회 모두). `findAll` 같은 JPQL 조회는 조회하는 테이블에 쌓인 변경이 있으면 그 직전에 flush한다(Hibernate의 기본 FlushMode AUTO, [Hibernate 6.6 사용자 가이드 7.1 "AUTO flush"](https://docs.hibernate.org/orm/6.6/userguide/html_single/Hibernate_User_Guide.html#flushing-auto)). `findById`는 1차 캐시에서 꺼내 SQL이 없다. 숨느냐는 **확인을 무엇으로 하느냐**에 달렸다. F1이 초록인 것은 서비스가 돌려준 객체로만 확인해서다.

</details>

`flush()`가 드러내는 것은 "SQL을 DB가 받아들이나"까지다. 커밋 뒤에 도는 것([`@TransactionalEventListener`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-tx/src/main/java/org/springframework/transaction/event/TransactionalEventListener.java#L78) 기본 `AFTER_COMMIT`, `afterCommit` 콜백)은 롤백되는 테스트에서 아예 불리지 않는다. `REQUIRES_NEW`로 연 트랜잭션은 다른 연결이라 테스트가 넣은 행을 못 본다. 커밋 때 검사하는 제약이나 H2와 운영 DB의 차이(MySQL 기본 콜레이션은 대소문자를 가리지 않는다, [MySQL 8.0 "Case Sensitivity in String Searches"](https://dev.mysql.com/doc/refman/8.0/en/case-sensitivity.html))도 `flush()`로는 안 보인다. 이런 코드는 `@Transactional` 없는 테스트로 확인한다(소스 · 추론, 이 노트에서 재지 않았다).

### 6-2. 테스트 트랜잭션과 지연 로딩

`TeamReportJob`은 웹 요청 밖에서 도는 일(스케줄러 · 배치)을 흉내 낸 빈이다. 트랜잭션 없이 서비스에서 팀을 받아 `team.getMembers().size()`를 센다. `members`는 지연 로딩(LAZY, 처음 건드릴 때 SQL로 읽는 것) 컬렉션이다.

**실험 준비** — 패키지 `s5lazy`. 세 클래스 모두 `createTeam("l1", "l1-1@x", "l1-2@x")`처럼 팀 하나와 그 팀의 회원 둘을 저장하고, `job.report(teamId)`가 `l1 팀 2명`인지 본다. L1은 `@Transactional`, L2는 트랜잭션 없음, L3은 `@Transactional`에 저장 뒤 `em.flush()` · `em.clear()`를 더했다.

```bash
# TspeedLab.java · main() → 패키지 app/s5lazy
./gradlew -q tspeedLab -Pscenario=lazy
```

<details>
<summary>결과 펼치기</summary>

```text
L1TxTest            #1 새로       247   2903ms   3840ms  1/1
L2NoTxTest          #1 재사용                      48ms  0/1
   ✗ report — LazyInitializationException
       failed to lazily initialize a collection of role: member.Team.members:…
L3TxClearTest       #1 재사용                      19ms  1/1
```

같은 `job.report(teamId)`가 L1(`@Transactional`)에서는 초록, L2(트랜잭션 없음, 운영과 같은 길)에서는 `LazyInitializationException`이다. 운영에서는 서비스의 트랜잭션이 끝나면 영속성 컨텍스트가 닫히고, 그 뒤에 컬렉션을 건드리면 읽을 길이 없다([JPA 10-1절](../jpa/concept.md#10-1-메모장이-닫힌-뒤-프록시를-건드리면)). 테스트에서는 테스트 트랜잭션이 끝까지 열려 있어 영속성 컨텍스트도 열려 있다.

L1은 실은 DB에서 읽지도 않았다. 같은 트랜잭션에서 방금 저장한 팀 객체를 1차 캐시(영속성 컨텍스트가 id로 기억해 둔 객체)에서 그대로 받았다. 팀 쪽 목록을 채우는 편의 메서드를 넣기 전에는 L1이 `l1 팀 0명`으로 깨졌다([런북 "⑧ 지연 로딩 — lazy"](runbook.md#-지연-로딩--lazy)). DB에서 읽었다면 2명이었다. L3은 저장 뒤 `em.flush()`와 `em.clear()`로 영속성 컨텍스트를 비워 팀을 DB에서 다시 읽게 했다. 그래도 초록이다. 지연 로딩이 열린 트랜잭션 안에서 돌았기 때문이다. **테스트의 트랜잭션이 열려 있는 한, 비워도 이 실패는 안 드러난다.**

</details>

웹 요청 안에서는 운영에서도 안 터질 수 있다. Spring Boot는 OSIV(요청이 끝날 때까지 영속성 컨텍스트를 열어 두는 설정)를 기본으로 켠다([JPA 10-2절](../jpa/concept.md#10-2-osiv--spring-boot가-기본으로-켜-두는-것)). 터지는 곳은 요청 밖, 즉 스케줄러 · 배치 · 메시지 소비자 · `@Async`나 OSIV를 끈 앱이다.

### 6-3. `RANDOM_PORT`와 테스트 트랜잭션

`@SpringBootTest`의 기본(`MOCK`)은 진짜 서버를 띄우지 않는다([Spring Boot 3.5 레퍼런스 "Testing Spring Boot Applications"](https://docs.spring.io/spring-boot/3.5/reference/testing/spring-boot-applications.html#testing.spring-boot-applications)). MockMvc 요청은 **테스트와 같은 스레드**에서 컨트롤러까지 간다. `webEnvironment = RANDOM_PORT`는 진짜 Tomcat을 빈 포트에 띄운다. 테스트는 HTTP로 요청하고, 요청은 **Tomcat의 스레드**가 처리한다.

H1은 MockMvc, H2 · H3는 `RANDOM_PORT`로 같은 가입 요청(`alice@x`)을 보낸다. H4는 거꾸로 테스트가 트랜잭션 안에서 회원을 넣고, 넣기 전후에 서버에 `GET /members/count`를 묻는다. 넷 다 `@Transactional`이다. 서비스는 가입을 처리한 스레드와 트랜잭션 이름을 적어 둔다. 클래스가 끝나면(테스트 롤백 뒤) 그 컨텍스트의 DB에 회원이 몇 행 남았는지 센다.

**실험 준비** — 패키지 `s5http`. H1(`@AutoConfigureMockMvc`, 기본 `MOCK`)과 H2 ~ H4(`RANDOM_PORT`)는 설정이 달라 컨텍스트와 DB가 따로이고, H2 ~ H4 셋은 설정이 같다. 가입 요청은 `POST /members`에 `{"email":"alice@x","name":"n"}`이다. H1 · H2 · H3는 응답이 201인지, H4는 넣은 뒤의 `count` 응답이 넣기 전과 다른지 본다. 시나리오 `http`는 `tspeed.probe=true`를 켜서 클래스가 끝난 뒤 DB를 센 값을 `· 클래스가 끝난 뒤 DB의 회원 행` 줄로 찍는다(`ClassContextListener.afterTestClass()`). 나머지 `·` 줄은 서비스와 테스트가 남긴 메모다.

```bash
# TspeedLab.java · main() → 패키지 app/s5http
./gradlew -q tspeedLab -Pscenario=http
```

<details>
<summary>결과 펼치기</summary>

```text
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
   …
   · 클래스가 끝난 뒤 DB의 회원 행: 1
   ✗ signup — AssertionFailedError
       expected: 201 but was: 409
H4FixtureTxTest     #2 재사용                      21ms  0/1
   · 서버 응답: 넣기 전 {"count":1} · 넣은 뒤 {"count":1}
   · 테스트 안에서 센 회원 행: 2
   ✗ serverSeesFixture — AssertionError
```

- H1에서 가입은 테스트 트랜잭션(`H1MockMvcTxTest.signup`) 안에서 일어났고 롤백되어 0행이 남았다.
- H2에서 가입은 Tomcat 스레드에서 서비스 자신의 트랜잭션(`MemberService.join`)으로 **커밋됐다.** 테스트의 `@Transactional`은 main 스레드의 트랜잭션만 연다. 다른 스레드에는 닿지 않는다. 롤백 뒤에도 1행이 남았다.
- 같은 컨텍스트(#2)를 받은 H3가 같은 가입을 다시 보내 409(이메일 중복)를 받았다. **H3 혼자 돌리면 통과하는 테스트다.** H2가 남긴 데이터가 깼다.
- H4는 반대 방향이다. 테스트 안에서는 2행(H2가 남긴 1행 + 넣은 1행)이 보이는데, 서버는 넣기 전후 모두 1이라고 답했다. 테스트가 넣은 행은 커밋되지 않아 Tomcat 스레드의 다른 연결에서 안 보인다. 기본 설정의 `@Sql`도 테스트 트랜잭션 안에서 돌아 같은 일이 난다([`SqlConfig.TransactionMode.INFERRED` 소스](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-test/src/main/java/org/springframework/test/context/jdbc/SqlConfig.java#L246-L251)).

</details>

**`RANDOM_PORT` 테스트에는 `@Transactional`을 붙이지 않는다.** 붙이면 서버가 넣은 것은 남고(H2, [Spring Boot 3.5 레퍼런스의 `RANDOM_PORT` · `@Transactional` 주의](https://docs.spring.io/spring-boot/3.5/reference/testing/spring-boot-applications.html#testing.spring-boot-applications)), 테스트가 넣은 준비 데이터는 서버가 못 본다(H4). 그런데 테스트 안에서는 행이 보이고 H2는 초록이라 "롤백되겠지"라고 믿게 된다. `@Async` · 메시지 소비자처럼 다른 스레드에서 도는 코드도 같다(추론, 같은 이유).

그렇다고 테스트의 `@Transactional`을 다 빼라는 것은 아니다. 같은 스레드에서 도는 테스트(기본 `@SpringBootTest` · MockMvc · `@DataJpaTest`)에서는 롤백이 가장 싼 뒷정리다. 그때는 확인 전에 `flush()`를 넣는다(6-1 제약 위반). 빼야 하는 것은 셋이다. 요청을 다른 스레드가 처리할 때(6-3 `RANDOM_PORT`), 트랜잭션 밖의 동작을 볼 때(6-2 지연 로딩), 커밋 뒤에 일어나는 일을 볼 때(6-1 끝의 `@TransactionalEventListener`).

---

## 7. 순서에 따라 깨지는 테스트

6-3절 `RANDOM_PORT` 실험의 H3는 H2 **뒤에** 돌 때만 깨진다. 이렇게 앞 테스트가 남긴 것(DB 데이터, static 필드, 바꾼 시스템 속성)에 기대는 테스트는 순서가 바뀌면 깨진다. JUnit은 따로 정하지 않으면 테스트 클래스를 **정렬하지 않는다**([`ClassOrderer`의 문서 주석](https://github.com/junit-team/junit5/blob/r5.12.2/junit-jupiter-api/src/main/java/org/junit/jupiter/api/ClassOrderer.java#L64-L77), 소스). 빌드 도구가 찾아 넘긴 순서대로 돈다. 그 순서는 도구 · 파일 시스템 · 병렬 설정에 따라 달라질 수 있다(추론). 로컬은 통과하는데 CI가 깨지는 흔한 이유다.

`order`의 네 클래스다.

| 클래스               | 하는 일                                                                                 |
| -------------------- | --------------------------------------------------------------------------------------- |
| `O1EmptyListTest`    | `RANDOM_PORT`. 회원 수가 0인지 본다                                                     |
| `O2SignupHttpTest`   | `RANDOM_PORT` + `@Transactional`. 실제 HTTP로 `bob@x`를 가입시킨다(6-3절 H2처럼 남는다) |
| `O3DefaultPriceTest` | Spring 없는 단위 테스트. 기본 가격(static 플래그 `newPricing = false`)이 4500인지       |
| `O4NewPricingTest`   | `FeatureFlags.newPricing = true`로 바꾸고 4000인지 본다. 되돌리지 않는다                |

**실험 준비** — 패키지 `s6order`. O1 · O2는 설정이 같아(`RANDOM_PORT`) 컨텍스트와 DB 하나를 같이 쓰고, O3 · O4는 Spring 없는 테스트라 출력의 컨텍스트 칸이 `-`다. 명령마다 JVM이 새로 떠서, 시작할 때 static 플래그는 `false`, DB의 회원은 0이다. 같은 묶음을 이름순(O1 → O4)과 역순(O4 → O1)으로 돌린다. 역순은 레포의 `ReverseClassOrder`(클래스 이름 역순으로 정렬하는 `ClassOrderer`)가 정한다.

```bash
# TspeedLab.java · main() → 패키지 app/s6order
./gradlew -q tspeedLab -Pscenario=order
./gradlew -q tspeedLab -Pscenario=order -Porder=reverse
```

```text
## order — 7 클래스 순서
순서: 클래스 이름순 · 캐시 최대 크기: 32(기본)
O1EmptyListTest     #1 새로       252   3054ms   4213ms  1/1
O2SignupHttpTest    #1 재사용                     261ms  1/1
O3DefaultPriceTest  -                               1ms  1/1
O4NewPricingTest    -                               0ms  1/1
합계: 클래스 4개 · 테스트 4개(통과 4) · …
## order — 7 클래스 순서
순서: 클래스 이름 역순 · 캐시 최대 크기: 32(기본)
O4NewPricingTest    -                              72ms  1/1
O3DefaultPriceTest  -                              13ms  0/1
   ✗ defaultPrice — AssertionFailedError
       expected: 4500 but was: 4000
O2SignupHttpTest    #1 새로       252   3001ms   4296ms  1/1
O1EmptyListTest     #1 재사용                      11ms  0/1
   ✗ noMembersYet — AssertionFailedError
       expected: 0L but was: 1L
```

이름순에서는 넷 다 초록이다. 읽는 쪽(O1 · O3)이 쓰는 쪽보다 먼저 돌아서다. 역순에서는 둘이 깨졌다. 원인은 앞에서 돈 O2 · O4가 남긴 것이다. 다만 O1도 깨끗하지는 않다. "공유 DB의 전체 회원 수가 0"은 컨텍스트와 DB를 같이 쓰는 한 다른 테스트에 기대는 단언이다.

**미리 드러내는 법.** 순서를 일부러 섞는다. JUnit은 클래스 순서를 `junit.jupiter.testclass.order.default`로 정한다([JUnit 5.12.2 사용자 가이드 2.11.2 "Class Order"](https://docs.junit.org/5.12.2/user-guide/#writing-tests-test-execution-order-classes)). `ClassOrderer$Random`을 주면 매번 섞고, `junit.jupiter.execution.order.random.seed`로 seed를 고정하면 같은 순서를 다시 낼 수 있다. 이 레포의 `-Porder=random:N`이 그 둘을 준다. seed 1 ~ 8로 돌린 결과다.

```text
seed 1: O4 O3✗ O1 O2      seed 5: O4 O3✗ O1 O2
seed 2: O4 O1 O3✗ O2      seed 6: O4 O1 O3✗ O2
seed 3: O1 O3 O4 O2       seed 7: O3 O1 O4 O2
seed 4: O3 O4 O1 O2       seed 8: O3 O4 O1 O2
```

8번 중 4번 O3가 깨졌다. **O1은 한 번도 안 깨졌다.** 여덟 번 모두 O2가 맨 뒤였기 때문이다. JUnit은 `Collections.shuffle(목록, new java.util.Random(seed))`로 섞는다([`ClassOrderer.Random` 소스](https://github.com/junit-team/junit5/blob/r5.12.2/junit-jupiter-api/src/main/java/org/junit/jupiter/api/ClassOrderer.java#L230-L238)). 섞기 전 순서는 `[O3, O1, O2, O4]`로 이름순이 아니었다(별도 실측). 그런데 `new java.util.Random(seed).nextInt(4)`가 seed 1 ~ 8에서 모두 2였다(실측, 1 ~ 100과 20261225 ~ 20261325도 모두 2). `nextInt`는 범위가 2의 거듭제곱(4 · 8 · 16 …)이면 난수의 윗비트를 쓰는데([JDK 21 `Random.nextInt(int)` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/Random.html#nextInt(int))), 붙어 있는 seed의 첫 난수는 윗비트가 거의 같다. 그래서 맨 뒤 자리가 늘 같았다(범위 5면 seed 1 ~ 8에서도 0 ~ 4로 퍼졌다, 실측). 섞기는 **찾는 도구**일 뿐이고, 돌린 횟수만큼만 찾는다. seed는 1, 2, 3이나 빌드 번호처럼 붙은 수를 쓰지 않는다.

내 프로젝트에서는 `src/test/resources/junit-platform.properties`에 한 줄을 적으면 `./gradlew test`가 섞어 돈다([JUnit 5.12.2 사용자 가이드 "Configuration Parameters"](https://docs.junit.org/5.12.2/user-guide/#running-tests-config-params)).

```properties
# 설명용 예시 (레포에 없음) — 실험에서는 TspeedLab.java · main()이 준다
junit.jupiter.testclass.order.default=org.junit.jupiter.api.ClassOrderer$Random
```

seed를 적지 않으면 JUnit이 `System.nanoTime()`으로 정한다([`RandomOrdererUtils.DEFAULT_SEED`](https://github.com/junit-team/junit5/blob/r5.12.2/junit-jupiter-api/src/main/java/org/junit/jupiter/api/RandomOrdererUtils.java#L29), [`ClassOrderer.Random` 문서 주석](https://github.com/junit-team/junit5/blob/r5.12.2/junit-jupiter-api/src/main/java/org/junit/jupiter/api/ClassOrderer.java#L185-L188)). 깨진 순서를 다시 내려면 그 seed가 필요한데, JUnit은 그것을 java.util.logging의 CONFIG 수준으로만 남긴다(소스). 보통 설정에서는 안 보인다. CI에서는 seed를 매번 다르게 두되 쓴 값을 남긴다. 예를 들어 CI가 임의 수를 만들어 `junit.jupiter.execution.order.random.seed`로 넘기고 로그에 찍는다. 빌드 번호를 그대로 쓰면 위처럼 붙은 seed가 된다. 고친 뒤에는 무작위 몇 번보다 역순과 깨지던 seed로 다시 돌리는 쪽이 확실하다.

**고치는 법 — 남긴 쪽이 치운다.** O4는 바꾼 static을 `@AfterEach`에서 되돌린다. O2는 가입시킨 행을 지운다. O2를 고친 판을 둘 만들었다. `fixtx`는 `@Transactional`을 둔 채 `@AfterEach`에 `members.deleteAll()`을 넣었고, `fix`는 `@Transactional`을 빼고 같은 `@AfterEach`를 넣었다.

**실험 준비** — 패키지 `s6fixtx` · `s6fixed`. 두 판 모두 O4에 `@AfterEach`(`newPricing = false`로 되돌리기)가 들어 있고, O1 · O3은 `order`와 같다. 역순으로만 돌린다. 시나리오가 `tspeed.probe=true`를 켜서 O2 아래에 `· 클래스가 끝난 뒤 DB의 회원 행` 줄이 찍힌다(6-3절 `http`와 같은 세기).

> **예측.** `fixtx`를 역순으로 돌리면 O1은 초록일까? `@AfterEach`는 테스트 메서드가 끝난 뒤에 돈다.

```bash
# TspeedLab.java · main() → 패키지 app/s6fixtx · app/s6fixed
./gradlew -q tspeedLab -Pscenario=fixtx -Porder=reverse
./gradlew -q tspeedLab -Pscenario=fix -Porder=reverse
```

<details>
<summary>답 펼치기</summary>

```text
## fixtx — 7 뒷정리 — @Transactional 은 둔 채 @AfterEach
O4NewPricingTest    -                              74ms  1/1
O3DefaultPriceTest  -                               1ms  1/1
O2SignupHttpTest    #1 새로       252   3102ms   4433ms  1/1
   · 클래스가 끝난 뒤 DB의 회원 행: 1
O1EmptyListTest     #1 재사용                      19ms  0/1
   ✗ noMembersYet — AssertionFailedError
       expected: 0L but was: 1L
## fix — 7 뒷정리 — @Transactional 을 빼고 @AfterEach
O2SignupHttpTest    #1 새로       252   2946ms   4204ms  1/1
   · 클래스가 끝난 뒤 DB의 회원 행: 0
O1EmptyListTest     #1 재사용                      10ms  1/1
합계: 클래스 4개 · 테스트 4개(통과 4) · …
```

- static은 `@AfterEach`로 되돌리자 O3가 초록이 됐다(두 판 모두).
- **`fixtx`의 `deleteAll()`은 아무것도 지우지 않았다.** `@BeforeEach` · `@AfterEach`도 테스트 트랜잭션 **안에서** 돈다([Spring 6.2 테스트 레퍼런스 "Transaction Management"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/testing/testcontext-framework/tx.adoc)). 지운 것까지 함께 롤백됐다. 서버가 커밋한 행은 그대로 1행이다.
- `@Transactional`을 빼자 `deleteAll()`이 커밋되어 0행이 됐다. `RANDOM_PORT` 테스트에서 `@Transactional`은 서버 쪽을 지우지 못하고(6-3절 H2), 뒷정리까지 무르게 만든다.
- 트랜잭션을 꼭 둬야 하면 뒷정리를 `@AfterTransaction` 메서드에 둔다. 테스트 트랜잭션이 끝난 뒤, 밖에서 돈다([`TransactionalTestExecutionListener`의 문서 주석](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-test/src/main/java/org/springframework/test/context/transaction/TransactionalTestExecutionListener.java#L98-L105), 이 노트에서 재지 않았다).

</details>

실무에서는 뒷정리를 `@BeforeEach`(앞)에 두는 편이 많다. 앞 테스트가 중간에 죽어도 다음 테스트가 깨끗하게 시작하고, 실패한 뒤 DB를 들여다볼 수 있다. 지우는 방법은 테이블 전체를 `TRUNCATE`하는 헬퍼나 `@Sql` 스크립트가 흔하다. `deleteAll()`은 전부 읽은 뒤 한 행씩 지워([`SimpleJpaRepository.deleteAll` 소스](https://github.com/spring-projects/spring-data-jpa/blob/3.5.12/spring-data-jpa/src/main/java/org/springframework/data/jpa/repository/support/SimpleJpaRepository.java#L301-L307)) 테이블이 크면 느리고, 외래 키가 있으면 지우는 순서를 맞춰야 한다. 아예 테스트마다 고유한 값(이메일에 UUID)을 쓰고 단언을 자기가 넣은 행에만 걸면, 정리 없이도 순서 · 병렬에 강하다. O1의 "전체 회원 수 0"도 그렇게 바꾸면 O2와 상관없어진다.

---

## 8. 할 수 있다 · PR에서 물어볼 것

이 노트를 끝내면 손으로 할 수 있는 것. 명령과 출력은 [runbook.md](runbook.md)에 있다. 아래 목록의 셋째(③, 목을 공통 부모로 모으기) · 다섯째(⑤, `RANDOM_PORT` 뒷정리) 항목은 테스트 패키지 `s2mock` · `s6order`를 직접 고쳐 `mock` · `order` 시나리오로 돌리고, 끝나면 `git restore src/tspeed`로 되돌린다. `s2base` · `s6fixed`가 정답 판이니 다 할 때까지 열지 않는다.

- [ ] **노트를 닫고** 내 프로젝트의 `src/test/resources/application.properties`에 `logging.level.org.springframework.test.context.cache=DEBUG`([Spring 6.2 레퍼런스 "Context Caching"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/testing/testcontext-framework/ctx-management/caching.adoc))를 넣고 `./gradlew test`를 돌린다. 이 로그는 콘솔에 나오지 않는다. `build/test-results/test/` 아래 XML이나 `build/reports/tests/test/index.html`의 Standard output 탭에 있다(이 레포의 `DemoApplicationTests`로 확인했다, [런북](runbook.md#내-프로젝트에서-세기)). 마지막 `cache statistics` 줄에서 컨텍스트가 몇 번 떴는지를 `missCount`로 읽는다. `hitCount`나 테스트 클래스 수로 읽으면 틀린다(2-2절 답의 `same` 출력: `hit=328`인데 1번 떴다).
- [ ] 두 테스트 클래스가 왜 컨텍스트를 같이 못 쓰는지, `--cachelog=trace`의 두 키에서 **다른 칸 하나**를 짚어 말한다. B05와 B07(2-3절 캐시 키의 TRACE 로그)로 먼저 해 본다. 값 칸만 보면 같아서 못 찾는다.
- [ ] **노트를 닫고** `mock`에서 목을 쓰는 클래스를 공통 부모 하나로 모아 `miss`가 6에서 2(목 묶음 하나 · 목 없는 C07 하나)가 되는 것을 보인다. C07은 진짜 가격 4500을 확인하는 그대로 둔다. 테스트가 초록인 것만으로는 부족하다. 자식 하나(C04)에 `@MockitoBean PriceClient client`를 남겨 두어도 전부 초록이었고, `miss`는 3였다([런북 "③ @MockitoBean — mock · mockbase"](runbook.md#-mockitobean--mock--mockbase)).
- [ ] 6-1절 제약 위반의 F1처럼 초록인 `@Transactional` 테스트에 `flush()` 한 줄을 넣어 빨강이 되는지로 "운영에서도 될까"를 확인한다. `em.clear()`만 넣으면 SQL이 나가지 않아 여전히 초록이다(6-1절 F4). flush를 넣어야 한다.
- [ ] `RANDOM_PORT` 테스트의 뒷정리를 고친 뒤 `-Porder=reverse`로 돌려 4/4를 보인다. `@Transactional`을 남긴 채 `@AfterEach`에서 지우면 7절 `fixtx`처럼 O1이 깨진다. 무작위 몇 번이 초록인 것은 증거가 아니다(seed 1 ~ 8에서 O1은 한 번도 안 깨졌다). 내 프로젝트에서는 고치기 전에 깨지던 seed를 적어 두고, 그 seed로 다시 돌린다.

PR에서 이런 코드를 보면 물어볼 것.

| 코드                                                          | 물어볼 것                                                                                               |
| ------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------- |
| Spring 없이 돌 수 있는 로직에 `@SpringBootTest`               | 컨텍스트가 필요한가? 생성자로 만들어 단위 테스트로 쓰면 컨텍스트 0번이다(7절 O3 · O4)                    |
| 테스트 클래스마다 다른 `@MockitoBean` 조합                    | 이 조합이 컨텍스트 하나를 더 띄운다. 공통 부모나 이미 있는 조합으로 맞출 수 있나?(3)                    |
| 공통 `@TestConfiguration`의 `@Bean Mockito.mock(...)`         | 이 목은 테스트 사이에 초기화되지 않는다. `@MockitoBean`으로 바꾸나?(3)                                  |
| 같은 빈을 다른 필드 이름으로 `@MockitoBean`                   | 필드 이름도 캐시 키다. 이름을 맞추나?(3)                                                                |
| `@MockBean`이 새로 들어옴                                     | 3.4부터 deprecated, 4.0에서 지워진다. `@MockitoBean`과 섞이면 따로 뜬다(3)                              |
| `@DirtiesContext`                                             | 무엇을 더럽히나? 되돌릴 수 없나? 뒤 클래스가 다시 띄운다. `AFTER_EACH_TEST_METHOD`면 테스트 수만큼(4)   |
| 클래스 안의 `@TestConfiguration` · 클래스마다 다른 `properties` | 그 클래스만의 키가 된다. 공통 설정으로 뺄 수 있나?(2)                                                 |
| `spring.test.context.cache.maxSize`를 올림                    | 종류 수부터 줄였나? 열린 컨텍스트마다 연결 풀을 쥔다. 테스트의 풀 크기는?(2, 4)                         |
| 컨트롤러마다 `@WebMvcTest`                                    | 슬라이스마다 컨텍스트가 하나씩이다. 묶음 전체 시간을 쟀나?(5)                                           |
| `@DataJpaTest`로 DB 제약 · 쿼리를 확인                        | 내장 DB(H2)로 바뀌고 롤백된다. 운영 DB의 제약 · 방언(DB마다 다른 SQL 문법)까지 확인하는 테스트가 따로 있나?(5, 6)             |
| `@Transactional` 테스트에서 변경 감지 · 삭제를 검증           | SQL이 안 나갔을 수 있다. `flush()`를 넣었나? 확인을 돌려받은 객체 · `findById`로만 하나?(6-1)           |
| `@Transactional` 테스트에서 지연 로딩 컬렉션을 검증           | 운영의 호출 위치(트랜잭션 · 요청 밖)에서도 되나? 트랜잭션 없는 테스트가 있나?(6-2)                      |
| `RANDOM_PORT` + `@Transactional`                              | 서버가 넣은 것은 남고, 테스트가 넣은 준비 데이터는 서버가 못 본다. `@Transactional`을 뺐나?(6-3, 7)    |
| 테스트가 static 필드 · 시스템 속성을 바꿈                     | 끝에 되돌리나? 순서를 섞어 돌려 봤나?(7)                                                                |
| 테스트가 전체 행 수 · 전체 목록을 단언                        | 다른 테스트도 같은 DB를 쓴다. 자기가 넣은 데이터에만 단언하나?(7)                                       |

---

## 9. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 1절 답 맞춰 보기)</summary>

1. ①. 같은 설정 10개는 컨텍스트 **1번**이었다. 10개를 돌린 전체 시간(첫 회를 빼면 4153 ~ 4253ms)이 1개만 돌린 시간(4056 ~ 4114ms)과 거의 같았다. 캐시 키에 테스트 클래스는 들어가지 않는다.
2. ②. 두 번째 컨텍스트부터는 0.26 ~ 0.44초였다. 첫째의 2.6 ~ 3.8초에는 클래스 약 9,000개를 처음 읽는 일과 덜 데워진 코드가 몰려 있다(슬라이스를 역순으로 돌려도 첫째만 2초대). 큰 앱에서는 한 번 더 뜨는 값이 더 크다.
3. ① · ④. `@SpringBootTest(properties)`와 `@TestPropertySource(properties)`는 값 칸이 같아도 파일 목록 칸이 달라 키가 다르다. 타입으로 찾는 `@MockitoBean`은 필드 이름까지 키에 넣는다. 목 목록은 집합이라 순서는 안 본다. `diff` 10개는 7번, `mock` 8개는 6번 떴고, 목을 공통 부모로 모으자 2번(목 없는 C07 따로)이었다.
4. ②. D03이 끝난 뒤 #1을 닫고, D04가 새로 띄워 D05 · D06과 같이 썼다. 해는 뒤 클래스에 간다. 메서드마다 닫으면(`AFTER_EACH_TEST_METHOD`) 테스트 수만큼 뜬다. 캐시 상한(기본 32)을 넘기면 오래 안 쓴 것부터 닫는다.
5. `@WebMvcTest` 2.0초 안팎, `@DataJpaTest` 3.1 ~ 3.3초(앱 전체 4.0초 안팎). 빈이 가장 적은 `@DataJpaTest`가 덜 줄었다. 시간은 Hibernate를 띄우느냐를 따랐다. `@DataJpaTest`는 DB를 내장 DB로 바꾸고 롤백한다.
6. 2개. 변경 감지 UPDATE와 not null 검사는 flush 때 일어나는데, 롤백되는 테스트에는 flush가 없다. `IDENTITY` INSERT는 `save()` 때 바로 나가 테스트에서도 터졌다. `flush()` 한 줄이나 `findAll` 확인이면 빨강, 운영 길(트랜잭션 없음)도 빨강, `clear()`는 그대로 초록.
7. ②. 서버는 Tomcat 스레드에서 자기 트랜잭션으로 커밋했다. 테스트 롤백 뒤에도 1행이 남아 다음 클래스의 같은 가입이 409로 깨졌다. 거꾸로 테스트가 넣은 행은 서버가 못 봤다.
8. 클래스 순서를 섞거나 뒤집는다(`ClassOrderer$Random`, seed는 기록해 둔다). 역순에서 둘이 깨졌고, seed 1 ~ 8에서는 O3만 4번 깨졌다(붙은 seed에 클래스 4개라 맨 뒤가 늘 O2였다). 고칠 때 `RANDOM_PORT` 테스트의 `@Transactional`을 빼야 `@AfterEach`의 뒷정리가 커밋된다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                   | 언제 볼까                                                                                                                                                                    |
| ----------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Testcontainers · `@ServiceConnection`                       | H2와 운영 DB(MySQL)의 차이로 테스트가 거짓 초록일 때. 클래스마다 `@Container static` + `@DynamicPropertySource`면 클래스마다 키가 달라지고, 멈춘 컨테이너를 캐시된 컨텍스트가 가리킬 수 있다(추론). 그래서 한 번 띄워 같이 쓰는 싱글턴 컨테이너를 함께 본다. Docker가 필요하다                         |
| 테스트 병렬 실행(JUnit `parallel` · Gradle `maxParallelForks`) | 컨텍스트를 다 줄였는데도 느릴 때. Gradle 포크(JVM)마다 캐시가 따로다(캐시는 JVM의 static 필드, [Spring 6.2 레퍼런스 "Context Caching"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/testing/testcontext-framework/ctx-management/caching.adoc)). 포크 수만큼 컨텍스트와 그 연결 풀이 곱해지고, 같은 외부 DB를 쓰면 포크끼리 데이터가 부딪힌다. `forkEvery`도 같은 이유로 캐시를 비운다([Gradle 8.14 문서 "Test execution"](https://docs.gradle.org/8.14.5/userguide/java_testing.html#sec:test_execution)). 7절 순서 실험의 공유 상태(DB 행 · static 필드)는 병렬에서 더 잘 깨진다([테스트 없는 코드 바꾸기 3-3](../legacy-seams/concept.md#3-3-static-이음매의-대가--병렬-테스트)) |
| Gradle 빌드 캐시 · 테스트 건너뛰기(up-to-date)              | 바뀐 것이 없는데 CI가 테스트를 다시 돌릴 때                                                                                                                                  |
| CI 테스트 분할(샤딩)                                        | 묶음 하나가 10분을 넘을 때. 분할마다 JVM이 따로라 컨텍스트도 따로 뜬다                                                                                                       |
| `@ContextHierarchy` · `@Nested`와 캐시                      | 부모 · 자식 컨텍스트를 나눈 테스트를 만났을 때                                                                                                                               |
| `@DynamicPropertySource`                                    | Testcontainers의 포트 같은 값을 넣을 때. 값을 만드는 메서드가 키에 들어간다([Spring 6.2 레퍼런스 "Context Caching"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/testing/testcontext-framework/ctx-management/caching.adoc))                                                                                                  |
| `spring.test.context.failure.threshold`                     | 컨텍스트가 뜨다 실패한 뒤 같은 키의 테스트가 "failure threshold exceeded"로 줄줄이 실패할 때([`DefaultCacheAwareContextLoaderDelegate` 소스](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-test/src/main/java/org/springframework/test/context/cache/DefaultCacheAwareContextLoaderDelegate.java#L138-L146)). 첫 실패의 원인부터 본다                                                         |
| `@MockitoSpyBean` · `@TestBean`                             | 진짜 빈을 감싸 일부만 바꾸거나, 메서드로 대체 빈을 줄 때. 이것도 캐시 키에 들어간다                                                                                          |
| `spring.main.lazy-initialization` · AOT 테스트              | 컨텍스트 하나의 시작 시간을 줄이고 싶을 때([배포 노트 8-3](../deploy/concept.md#8-3-lazy-초기화--줄어든-만큼-무엇이-사라지나))                                                |
| `@Sql` · `@Commit` · `TestTransaction`                      | 테스트 데이터를 스크립트로 넣거나, 테스트 트랜잭션을 직접 끝낼 때. `@Sql`도 기본으로 테스트 트랜잭션 안에서 돈다                                                             |

**이 노트가 확인하지 못한 것**

- **큰 앱의 컨텍스트 하나의 값.** 이 앱은 엔티티 2개, 빈 정의 247개다. 두 번째 컨텍스트가 0.3초 안팎이었다. 엔티티 · 마이그레이션 · 외부 연결이 많은 앱에서 얼마인지는 재지 않았다.
- **Gradle `test` 태스크.** 런처를 main에서 직접 불렀다. Gradle `test`도 JVM 하나에서 JUnit Platform으로 클래스를 차례로 돌린다는 것은 Gradle 문서 기준이다.
- **실제 DB의 연결 수 한도.** 열린 컨텍스트 7개가 H2 연결 70개를 쥔 것까지 봤다. MySQL에서 "Too many connections"가 나는지는 재지 않았다.
- **병렬 실행.** 병렬에서 캐시 · 공유 상태가 어떻게 되는지는 재지 않았다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 단서
- 실험 코드: [`src/tspeed/java/com/example/demo/notes/tspeed/`](../../../src/tspeed/java/com/example/demo/notes/tspeed/README.md)
- 관련: [JPA 노트 4-5절](../jpa/concept.md#4-5-flush--메모장을-db에-반영하는-순간) — flush · [JPA 노트 10절](../jpa/concept.md#10-lazyinitializationexception과-osiv) — 지연 로딩과 OSIV · [배포 노트 7절](../deploy/concept.md#7-시작은-어디서-어디까지--5초의-내역) — 앱 시작 시간의 내역

**이전 / 다음**

- 이전: [테스트 없는 코드 바꾸기 — 이음매 · 동작 고정 테스트](../legacy-seams/concept.md) — 부모 노트. 순수 Java 테스트로 이음매를 내고 동작을 고정했다
- 다음: 목차의 마지막 노트다
