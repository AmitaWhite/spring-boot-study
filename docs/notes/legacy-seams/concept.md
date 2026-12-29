# 테스트 없는 코드 바꾸기 — 이음매 · 동작 고정 테스트

테스트가 하나도 없는 금액 계산 유틸을 고쳐야 한다. 부르는 곳이 수백 군데다. 무엇부터 할까?
테스트를 쓰려고 했더니 "DB에 연결할 수 없다"며 터진다. 테스트를 쓰려면 코드를 고쳐야 하고, 코드를 고치려면 테스트가 있어야 한다. 어디서 끊나?
리팩터링한 판이 일곱 개 있다. "기능이 맞나"를 보는 흔한 테스트 세 개로 그중 몇 판의 실수를 잡을까?
지금 코드가 음수 결제 금액을 낸다. 고치기 전에 쓰는 테스트에는 무엇을 적어야 할까?

이 노트는 작은 계산기 하나로 세 걸음을 직접 해 본다. 예제는 처음부터 끝까지 1절의 주문 금액 계산기 `PriceCalculator` 하나다.

- **이음매(seam)** 를 내서, 부르는 곳을 한 줄도 안 바꾸고 테스트 안에서만 DB와 날짜를 갈아 끼운다
- **동작 고정 테스트(characterization test)** 와 **골든 마스터** 로 "지금 코드가 내는 값"을 고정한다
- 리팩터링 일곱 판을 세 가지 테스트 묶음으로 시험해, 어느 묶음이 어떤 실수를 놓치는지 센다

절차는 [runbook.md](runbook.md), 그림은 [visual.html](visual.html).

> 초안을 수준이 다른 검토자 셋(초보 독자 · 사실과 실험 · 실무)이 따로 읽었다. 검토에서 이음매의 모양이 바뀌었고(`Clock` → `Supplier`, [3-2 가장 작은 변경](#3-2-가장-작은-변경)의 예측), 해 볼 거리 다섯이 생겼다. 받은 지적과 받지 않은 지적은 [review.md](review.md)에 있다.

> **먼저 읽으면 좋은 것**
>
> - [기초 07. 웹 8절](../basics/07-web.md#8-직접-해-보기--세션-값-덮어쓰기) **(가장 중요)** — 같은 생각(이음매)을 세션 유틸에 써 본 연습. 이 노트는 그 연습의 "왜"를 일반화한다
> - [기초 06. 동시성](../basics/06-concurrency.md) — [3-3 static 이음매의 대가](#3-3-static-이음매의-대가--병렬-테스트)의 "여러 스레드가 static 필드 하나를 바꾸면"
> - JUnit 5의 `@Test` · `assertEquals`를 써 본 적이 있으면 충분하다

환경: JDK 21, JUnit 5.12, 순수 Java(Spring · DB 없음). 계산이 결정적이라 같은 명령은 매번 같은 숫자를 낸다. 판 8개 × 테스트 묶음 셋의 표는 네 번 돌려 같았고, 병렬 실험(3-3)은 매번 달라서 10번(락 일부만은 5번) 돌렸다.

## 목차

1. [상황 — 테스트 없는 금액 계산기](#1-상황--테스트-없는-금액-계산기)
2. [그냥 테스트를 써 보면](#2-그냥-테스트를-써-보면)
3. [이음매 내기 — 부르는 곳은 그대로, 테스트에서만 갈아 끼운다](#3-이음매-내기--부르는-곳은-그대로-테스트에서만-갈아-끼운다)
4. [동작 고정 테스트 — "맞는 값"이 아니라 "지금 값"](#4-동작-고정-테스트--맞는-값이-아니라-지금-값)
5. [일곱 판으로 시험하기 — 어느 테스트가 무엇을 잡나](#5-일곱-판으로-시험하기--어느-테스트가-무엇을-잡나)
6. [일부러 바꿀 때 — 동작 변경은 따로](#6-일부러-바꿀-때--동작-변경은-따로)
7. [순서도 — 테스트 없는 코드를 고쳐야 할 때](#7-순서도--테스트-없는-코드를-고쳐야-할-때)
8. [체크리스트](#8-체크리스트)
9. [핵심 정리](#9-핵심-정리)

---

## 1. 상황 — 테스트 없는 금액 계산기

```java
// legacy/before/PriceCalculator.java · calculate()
public static long calculate(Order order) {
    Grade grade = CustomerDirectory.gradeOf(order.customerId()); // DB
    double total = 0;
    for (Order.Line line : order.lines()) {
        total += line.unitPrice() * line.qty();
    }
    if (grade == Grade.VIP) {
        total = total * 0.9;
    } else if (grade == Grade.GOLD && total >= 50_000) {
        total = total * 0.95;
    }
    if (order.coupon() != null) {
        total -= order.coupon().amount();
    }
    DayOfWeek day = LocalDate.now().getDayOfWeek();             // 오늘
    if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) {
        total = total * 0.97;
    }
    if (total < 30_000) {
        total += 3_000;                                          // 배송비
    }
    return Math.round(total);
}
```

파일: [`before/PriceCalculator.java`](../../../src/legacy/java/com/example/demo/notes/legacy/before/PriceCalculator.java)

- `Order`는 고객 번호 · 주문 줄 목록 · 쿠폰(없으면 `null`)을 담은 record이고, 줄(`Order.Line`)은 상품 · 단가 · 수량이다([`Order.java`](../../../src/legacy/java/com/example/demo/notes/legacy/Order.java)). 등급(`Grade`)은 `BASIC` · `GOLD` · `VIP` 셋이다.
- 규칙은 다섯 개다. VIP 10% · 골드는 5만 원 이상이면 5% · 쿠폰 · 주말 3% · 3만 원 미만이면 배송비 3,000원.
- 바깥을 부르는 곳이 **두 군데** 있다. 고객 등급을 읽는 `CustomerDirectory.gradeOf`(운영 DB)와 `LocalDate.now()`(오늘 날짜).
- 부르는 곳은 `PriceCalculator.calculate(order)` 한 줄씩이다. 예: [`callers/OrderService`](../../../src/legacy/java/com/example/demo/notes/legacy/callers/OrderService.java) · [`CartPreview`](../../../src/legacy/java/com/example/demo/notes/legacy/callers/CartPreview.java). 실제라면 이런 곳이 수백 군데다.

해야 할 일: 이 메서드를 읽기 좋게 고친다(리팩터링). **동작은 하나도 바꾸지 않는다.** 그걸 무엇으로 확인할까?

## 2. 그냥 테스트를 써 보면

일반 회원(고객 1)이 2만 원짜리 하나를 산다. 3만 원 미만이니 배송비가 붙어 23,000원이어야 한다.

```java
// before/NaiveTest.java · 일반_회원_2만원() (Order.Line을 Line으로 줄임)
@Test
void 일반_회원_2만원() {
    Order order = new Order(1, List.of(new Line("A", 20_000, 1)), null);
    assertEquals(23_000, PriceCalculator.calculate(order));
}
```

**실험 준비** — 테스트는 [`before/NaiveTest.java`](../../../src/legacyTest/java/com/example/demo/notes/legacy/before/NaiveTest.java)의 이것 하나이고, 1절의 원본(`before/PriceCalculator`)을 아무것도 갈아 끼우지 않고 부른다. `-Pnaive`가 이 테스트만 골라 돌린다(runbook ① 고치기 전 코드에 그냥 쓴 테스트).

```bash
# build.gradle · legacyTest 태스크(-Pnaive) → before/NaiveTest.java
./gradlew --console=plain legacyTest -Pnaive
```

**출력 읽는 법** — Gradle은 테스트가 끝날 때마다 `클래스 > 테스트() PASSED` 또는 `FAILED`를 한 줄 찍고, 실패면 그 아래 들여 쓴 줄에 예외 이름과 메시지를 찍는다(스택 트레이스는 끄게 설정했다). 실패가 있으면 끝에 `1 test completed, 1 failed` 같은 요약 줄이 붙는다. `-q`로 돌리면 테스트별 줄은 안 나오고 이 요약 줄만 나온다. 이 노트의 다른 테스트 출력도 같은 모양이다.

**예측** — 이 테스트는 초록일까, 빨강일까? 빨강이라면 무슨 메시지일까?

<details><summary>결과</summary>

```text
NaiveTest > 일반_회원_2만원() FAILED
    java.lang.IllegalStateException: 고객 DB 연결 없음 (customerId=1)
```

계산에 들어가기도 전에 터진다. 테스트 JVM에는 운영 DB의 커넥션 풀이 없다.

</details>

DB를 어떻게든 띄웠다고 치자. 그래도 문제가 하나 더 남는다. **같은 주문이 수요일에는 23,000원, 토요일에는 22,400원**이다(2만 × 0.97 + 3,000. 날짜를 토요일로 고정해 잰 값이다. 고정하는 법은 [3-2 가장 작은 변경](#3-2-가장-작은-변경)의 이음매). 목요일에 초록이던 테스트가 토요일 밤 CI에서 빨강이 된다.

- 테스트를 쓰려면 바깥 두 곳을 갈아 끼울 수 있어야 한다. 그러려면 코드를 고쳐야 한다.
- 코드를 고치려면 테스트가 있어야 한다.

레거시 코드 책(Michael Feathers, [『Working Effectively with Legacy Code』, 2004](https://www.informit.com/store/working-effectively-with-legacy-code-9780131177055))은 이 닭과 달걀을 **테스트 없이도 할 수 있을 만큼 작고 기계적인 변경**으로 끊자고 한다(책의 기법 이름으로는 시그니처를 그대로 두기 · Preserve Signatures, 컴파일러에 기대기 · Lean on the Compiler). 그 변경으로 내는 것이 3절의 이음매다.

## 3. 이음매 내기 — 부르는 곳은 그대로, 테스트에서만 갈아 끼운다

### 3-1. 이음매란

Feathers의 정의를 옮기면 이렇다. **이음매는 그 자리를 고치지 않고도 프로그램의 동작을 바꿀 수 있는 곳**이다([책 4장 발췌 "Seams"](https://www.informit.com/articles/article.aspx?p=359417&seqNum=2)). 이음매마다 "무엇을 끼울지 정하는 곳"(enabling point)이 따로 있다([같은 발췌 "Seam Types"](https://www.informit.com/articles/article.aspx?p=359417&seqNum=3)).

이 노트의 이음매는 두 개다.

| 이음매   | 운영에서 끼운 것            | 테스트에서 끼운 것 | 정하는 곳          |
| -------- | --------------------------- | ------------------ | ------------------ |
| `today`  | `LocalDate::now`            | 고정한 날짜        | `Seams.fixDate(…)` |
| `grades` | `CustomerDirectory.gradeOf` | 고객 번호 → 등급표 | `Seams.grades(…)`  |

### 3-2. 가장 작은 변경

```java
// legacy/PriceCalculator.java · today · grades · calculate() 일부
// ↓ 이음매. 기본값은 원본이 부르던 그대로다.
static Supplier<LocalDate> today = LocalDate::now;
static LongFunction<Grade> grades = CustomerDirectory::gradeOf;

public static long calculate(Order order) {
    Grade grade = grades.apply(order.customerId());   // ← 바뀐 줄
    ...
    DayOfWeek day = today.get().getDayOfWeek();       // ← 바뀐 줄
    ...
}
```

파일: [`PriceCalculator.java`](../../../src/legacy/java/com/example/demo/notes/legacy/PriceCalculator.java) · 손잡이 [`Seams.java`](../../../src/legacyTest/java/com/example/demo/notes/legacy/Seams.java)(테스트 소스에 있다)

- 계산 로직은 한 글자도 안 바뀌었다. 바깥을 부르는 두 줄과 필드 두 개만 늘었다.
- `calculate(order)`의 모양이 그대로라 **부르는 곳은 0줄** 바뀐다.
- 기본값이 원본이 부르던 메서드 그대로라, 테스트가 아무것도 안 하면 예전과 똑같이 DB와 `LocalDate.now()`를 부른다.
- `Supplier<LocalDate>`는 [기초 07 8절 직접 해 보기 — 세션 값 덮어쓰기](../basics/07-web.md#8-직접-해-보기--세션-값-덮어쓰기)에서 쓴 그 `Supplier<T>`다. `LongFunction<Grade>`는 "`long` 하나를 받아 `Grade`를 돌려주는 함수"로, 같은 집안이다([JDK 21 `LongFunction` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/function/LongFunction.html)).
- 필드는 `private`가 아니라 **package-private**(접근 제한자 없음, [JLS 6.6.1](https://docs.oracle.com/javase/specs/jls/se21/html/jls-6.html#jls-6.6.1))이다. 같은 패키지의 테스트만 바꿀 수 있게 하려는 것이다. 바꾸는 손잡이 `Seams`는 **테스트 소스**(`src/legacyTest`)에 둔다. 운영 소스에 public 손잡이를 두면 운영 코드가 JVM 전체의 날짜 · 등급을 바꿀 길이 열린다.

운영 코드에서 이음매에 대입하는 줄이 없는지는 이렇게 본다.

```bash
grep -rnE 'PriceCalculator\.(today|grades) *=' src/legacy/java
```

아무것도 안 나와야 한다. 같은 명령을 `src/legacyTest/java`에 돌리면 `Seams.java`의 네 줄만 나온다.

테스트는 이렇게 쓴다.

```java
// ExampleTest.java · seams() · reset() — 날짜 상수 WEEKDAY를 풀어 씀
@BeforeEach
void seams() {
    Seams.fixDate(LocalDate.of(2026, 12, 23));   // 수요일
    Seams.grades(Fixtures::grade);                // 고객 번호 → 등급표
}

@AfterEach
void reset() { Seams.reset(); }                  // 운영 값으로 되돌린다
```

`Seams`의 속은 대입 한 줄씩이다. `fixDate(day)`는 `PriceCalculator.today = () -> day;`, `grades(표)`는 `PriceCalculator.grades = 표;`. `reset()`은 "바꾸기 전 값"을 되살리는 게 아니라 운영 기본값(`LocalDate::now` · `CustomerDirectory::gradeOf`)을 다시 넣는다. `Fixtures::grade`는 테스트 도우미 [`Fixtures`](../../../src/legacyTest/java/com/example/demo/notes/legacy/Fixtures.java)의 등급표다(고객 1 = BASIC · 2 = GOLD · 3 = VIP).

이제 2절에서 DB 때문에 터진 테스트(일반 회원 2만 원)가 초록이 된다(23,000원). 날짜를 토요일로 고정하면 22,400원이 나온다. 요일에 따라 흔들리지 않는다.

**직접 해 보기** — 이음매를 직접 낸다. 레포의 `before/PriceCalculator.java`가 1절에서 보고 2절에서 테스트한 그 원본이고, 2절에서 터진 테스트가 [`before/NaiveTest.java`](../../../src/legacyTest/java/com/example/demo/notes/legacy/before/NaiveTest.java)다. 학습용 브랜치를 만들고(`git switch -c practice/legacy-1`), `Seams` 없이 두 파일만 고쳐 `./gradlew --console=plain legacyTest -Pnaive`를 초록으로 만든다.

- `before/PriceCalculator`에 필드 두 개를 내고 바깥을 부르는 두 줄을 바꾼다.
- `NaiveTest`는 같은 패키지(`…legacy.before`)라 그 필드에 바로 대입할 수 있다. `@BeforeEach`에서 날짜 · 등급을 고정하고, `@AfterEach`에서 운영 기본값으로 되돌린다.
- 다 되면 `git diff --stat`을 본다. `before/`를 부르는 [`callers/ReceiptPrinter`](../../../src/legacy/java/com/example/demo/notes/legacy/callers/ReceiptPrinter.java)는 목록에 없어야 한다.

<details><summary>확인한 결과</summary>

이 순서대로 고쳐 보니 `NaiveTest > 일반_회원_2만원() PASSED`. `git diff --stat`에는 `before/PriceCalculator.java`(9줄 바뀜)와 `NaiveTest.java`(15줄 늘어남) 두 파일만 나왔다. 막히면 같은 모양으로 고친 `PriceCalculator.java`(이 절의 코드)와 `Seams.java`를 본다.

</details>

**예측** — 이음매를 `static Clock clock = Clock.systemDefaultZone();`으로 내고 `LocalDate.now(clock)`으로 읽어도 될까? 흔히 권하는 모양이다. 원본 `LocalDate.now()`와 언제나 같은 날짜를 낼까?

<details><summary>답</summary>

**아니다.** 이 노트의 첫 초안이 실제로 그렇게 썼고, 검토에서 잡혔다. `Clock.systemDefaultZone()`은 **만들어질 때의** 기본 시간대를 붙잡아 둔다(`system(ZoneId.systemDefault())`와 같다, [JDK 21 `Clock` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/time/Clock.html#systemDefaultZone())). 원본 `LocalDate.now()`는 **부를 때마다** 기본 시간대를 읽는다([JDK 21 `LocalDate.now()`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/time/LocalDate.html#now())).

앱이 UTC로 뜬 뒤 어떤 코드가 기본 시간대를 서울로 바꿨다고 치고, 서울 12월 26일(토) 0시 30분이라는 같은 순간을 두 방식의 시간대로 날짜로 바꿔 봤다(JDK 21).

```bash
# LegacyLab.java · timeZone()
./gradlew -q legacyLab -Pargs=tz
```

```text
기본 시간대 Asia/Seoul · Clock 이음매의 시간대 UTC
서울 12-26 00:30 — 원본 SATURDAY · Clock 이음매 FRIDAY
```

첫 줄은 비교하는 순간의 기본 시간대와 `Clock` 이음매가 붙잡아 둔 시간대, 둘째 줄은 같은 순간을 원본 방식과 `Clock` 이음매 방식으로 바꾼 요일이다.

서울 토요일 0시 ~ 9시에는 원본은 토요일(주말 할인), 그 이음매는 UTC 기준 금요일로 본다. 앱이 뜬 뒤에 시간대를 바꾸는 코드(라이브러리 초기화 등)가 있으면 "동작을 안 바꾼 줄 알았던" 변경이 금액을 바꾼다. 그래서 이 노트는 원본과 **같은 메서드**를 부르는 `Supplier<LocalDate> today = LocalDate::now`로 바꿨다(판 8개 × 세 묶음의 결과는 바꾸기 전과 같았다).

</details>

> **이 변경은 테스트 없이 했다. 안전한가?** 바꾼 것은 "같은 값을 어디서 읽나"뿐이고, 기본값은 원래 부르던 메서드 그대로다. 이런 변경은 작고 기계적이어서 눈으로 확인할 수 있어야 한다(책 25장의 기법 중 이 모양에 가까운 것은 Introduce Static Setter다). IDE의 자동 리팩터링(필드 추출 · 메서드 추출)을 쓰면 더 안전하다. 그래도 위 예측처럼 위험은 0이 아니다. [4-3 골든 마스터](#4-3-골든-마스터--손으로-못-고르는-곳을-무작위로)도 이음매를 **낸 뒤**의 코드로 기록하므로, 이음매 변경 자체는 어떤 테스트도 지켜 주지 않는다. 그래서 이음매를 내는 커밋(또는 PR)은 **그것만** 담고, 눈으로 리뷰한다.

### 3-3. static 이음매의 대가 — 병렬 테스트

이음매가 static 필드라서 JVM 전체에 하나뿐이다. 테스트 둘이 동시에 돌면 어떻게 될까?

```bash
# build.gradle · legacyTest 태스크(-Pparallel)
./gradlew -q legacyTest -Pparallel
```

`-Pparallel`은 JUnit의 병렬 실행을 켠다(기본은 차례로, [JUnit 5.12.2 사용자 가이드 2.21절](https://docs.junit.org/5.12.2/user-guide/#writing-tests-parallel-execution)). 테스트는 16개이고, 차례로 돌리면 모두 초록이다. 깨지는 수는 기계(코어 수)와 그때그때의 겹침에 따라 다르다. 아래는 이 맥(논리 코어 8개)의 값이다.

**실험 준비** — 16개는 테스트 클래스 셋에 나뉘어 있다. `ExampleTest`(예제 3개, [5절](#5-일곱-판으로-시험하기--어느-테스트가-무엇을-잡나)에서 쓴다) · `CharacterizationTest`(동작 고정 12개, [4-2](#4-2-어디를-찌르나--분기-경계-양쪽)) · `GoldenMasterTest`(골든 마스터 1개, [4-3](#4-3-골든-마스터--손으로-못-고르는-곳을-무작위로))다. `build.gradle`의 `legacyTest` 태스크는 `-Pparallel`이면 클래스끼리도, 한 클래스 안의 테스트끼리도 동시에 돌린다. `-q`로는 2절에서 본 요약 줄(깨진 수)만 나온다. 아래의 실패 메시지는 `--console=plain`으로 돌려야 보인다(runbook ⑤ 병렬 실행 — static 이음매 덮어쓰기).

**예측** — 각 테스트 클래스의 `@BeforeEach`(무엇으로 바꾸나)와 `@AfterEach`(무엇으로 되돌리나)를 먼저 읽는다. `ExampleTest`는 평일 · 등급표 A(3-2의 `Fixtures::grade`), `CharacterizationTest`는 평일인데 일부 테스트가 토요일로 바꾸고, `GoldenMasterTest`는 주문마다 날짜와 등급표 B(`GoldenMaster.gradeOf`)로 바꾼다.

1. 매번 같은 수가 깨질까?
2. 어떤 실패 메시지가 나올까? 예를 들어 `VIP는_10퍼센트_할인`(10만 원 → 90,000 기대)이 깨진다면 어떤 값이 나올까?

<details><summary>결과 (10번)</summary>

| 실행    | 1   | 2   | 3   | 4   | 5   | 6   | 7   | 8   | 9   | 10  |
| ------- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 깨진 수 | 7   | 10  | 8   | 7   | 9   | 8   | 7   | 7   | 7   | 8   |

1. **매번 달랐고, 0개인 실행은 없었다.** 같은 코드인데 결과가 바뀐다 — 그날 스레드가 어떤 순서로 겹쳤느냐에 달려 있다.
2. 메시지를 "누가 무엇을 덮어썼나"로 나누면 셋이다.

```text
ExampleTest > VIP는_10퍼센트_할인() FAILED
    org.opentest4j.AssertionFailedError: expected: <90000> but was: <87300>
CharacterizationTest > 빈_주문() FAILED
    java.lang.IllegalStateException: 고객 DB 연결 없음 (customerId=1)
```

| 메시지                                     | 누가 무엇을                                                                                                                                                                                    |
| ------------------------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 87,300 = 9만 × 0.97                        | 다른 테스트가 날짜를 **토요일로** 바꿔 놓았다. 가장 많았다                                                                                                                                     |
| `IllegalStateException: 고객 DB 연결 없음` | 다른 테스트의 `@AfterEach`가 먼저 `reset()`해서 운영 값(DB)으로 돌아갔다                                                                                                                       |
| 등급이 엉뚱한 값(할인이 빠지거나 붙음)     | 골든 마스터의 등급표 B(1 = GOLD · 2 = VIP · 3 = BASIC)가 등급표 A(1 = BASIC · 2 = GOLD · 3 = VIP)를 덮었다. 검토자의 실행에서는 `IllegalArgumentException: 고객 50`(표 A에 없는 번호)도 나왔다 |

[기초 07 5절 같은 세션을 동시에](../basics/07-web.md)에서 본 "같은 세션을 두 요청이 덮어쓰기"와 같은 모양이다. 공유된 값 하나를 여럿이 바꾼다.

</details>

**직접 해 보기** — 세 테스트 클래스 위에 `@ResourceLock("seams")`를 붙이고 다시 `-Pparallel`로 돌린다.

```java
// 설명용 예시 (레포에 없음) — 붙일 곳은 테스트 세 클래스의 선언
import org.junit.jupiter.api.parallel.ResourceLock;

@ResourceLock("seams")
class ExampleTest { … }
```

같은 이름의 자원을 쥔 테스트끼리는 JUnit이 차례로 돌린다([JUnit 5.12.2 사용자 가이드 2.21.2절](https://docs.junit.org/5.12.2/user-guide/#writing-tests-parallel-execution-synchronization)). 10번 돌려 10번 모두 16개 초록이었다.

**예측** — 그럼 `GoldenMasterTest`에만 안 붙이면? 두 클래스는 서로 차례를 지키니 괜찮을까?

<details><summary>결과 (5번)</summary>

깨진 수 4 · 2 · 4 · 3 · 3. 줄었지만 0이 아니다. 락은 **공유 값을 만지는 쪽이 모두** 같은 이름으로 쥐어야 한다. 하나라도 빠지면 그 하나가 나머지의 값을 덮는다. 다 보면 붙인 줄을 지운다(4절 이후의 명령은 붙이지 않은 상태 기준이다).

</details>

### 3-4. 이음매를 고르는 법

static 필드만 있는 게 아니다. **먼저 이미 있는 이음매를 찾고**, 없으면 바깥 호출이 어디 있느냐에 따라 고른다.

| 방법                                  | 생김새                                                                          | 부르는 곳                                    | 병렬 테스트 | 쓸 때                                                                |
| ------------------------------------- | ------------------------------------------------------------------------------- | -------------------------------------------- | ----------- | -------------------------------------------------------------------- |
| **이미 있는 이음매 찾기**             | 인터페이스(MyBatis Mapper · Spring 빈), `RequestContextHolder`에 가짜 요청 묶기 | 0줄                                          | 경우마다    | **가장 먼저 본다.** 코드를 안 고치고 테스트할 길이 이미 있을 수 있다 |
| **static 필드 이음매** (이 노트)      | `static Supplier<LocalDate> today = …`                                          | 0줄                                          | 서로 덮어씀 | 바깥 호출이 깊은 곳에 흩어져 있고, 부르는 곳이 너무 많을 때 첫걸음   |
| **인자로 빼기** (Parameterize Method) | `calculate(order)`는 그대로 두고 `calculate(order, grade, day)` 추가            | 0줄                                          | 안전        | 바깥 호출이 메서드 맨 앞에 있을 때. 계산이 순수 함수가 된다          |
| **생성자 주입**                       | `new PriceCalculator(today, grades)` 인스턴스                                   | 전부 수정(static 메서드를 남겨 위임하면 0줄) | 안전        | Spring 빈이 될 클래스. 부르는 곳을 차례로 옮길 수 있을 때            |
| **ThreadLocal 이음매**                | 기초 07 8절의 `SessionUtility.runAs`                                            | 0줄                                          | 스레드별    | 값이 "지금 이 요청"에 묶여 있을 때(세션 · 사용자)                    |

- 이 계산기는 바깥 호출 하나가 맨 앞, 하나가 중간에 있다. "인자로 빼기"도 된다. 이 노트가 static 필드를 고른 건 **가장 흔한 레거시 모양(static 유틸 + 깊은 곳의 호출)** 에서도 쓸 수 있어서다.
- 첫걸음으로 static 이음매를 내고, 테스트가 쌓이면 생성자 주입으로 옮기는 순서도 흔하다.
- **사용자 · 세션처럼 "요청마다 다른 값"에는 static 필드 이음매를 쓰지 않는다.** JVM에 하나라서 다른 요청이 그 값을 본다(기초 07 5절 같은 세션을 동시에). 그런 값은 ThreadLocal 이음매나 이미 있는 이음매(`RequestContextHolder`)를 쓴다.
- 이미 있는 이음매의 예: 기초 07 8절의 테스트는 `Requests.bind(session)`으로 `RequestContextHolder`(요청을 스레드에 묶어 두는 곳, [Spring 6.2 javadoc](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/web/context/request/RequestContextHolder.html))에 가짜 요청을 묶는다. 세션 유틸이 `RequestContextHolder`에서 요청을 꺼낸다면, 유틸을 한 줄도 안 고치고 그 유틸의 지금 동작을 고정하는 테스트를 쓸 수 있다.

## 4. 동작 고정 테스트 — "맞는 값"이 아니라 "지금 값"

### 4-1. 기대값을 모르는 테스트를 쓰는 법

리팩터링 전에 필요한 것은 **"지금 코드가 무엇을 내나"** 다. 맞는지는 묻지 않는다. Feathers는 이것을 characterization test(동작을 그려 두는 테스트, 이 노트에서는 **동작 고정 테스트**)라고 부른다([Feathers, "Characterization Testing"](https://michaelfeathers.silvrback.com/characterization-testing) — 아래의 "틀린 기대값을 적고 실패 메시지에서 받아 적기"도 이 글의 순서다).

기대값을 모르니 일부러 틀린 값(0)을 적고 돌린다.

**실험 준비** — 아래 코드의 `calc(…)`는 `-Pimpl`로 고른 판(기본은 이음매만 낸 지금 코드 `v0`)을 부르는 테스트 안 도우미다. `order(고객, 금액[, 쿠폰])`은 단가 하나짜리 줄 하나로 주문을 만든다. 여기의 `BASIC` · `GOLD` · `VIP`는 등급이 아니라 그 등급인 고객 번호(1 · 2 · 3)다([`Fixtures.java`](../../../src/legacyTest/java/com/example/demo/notes/legacy/Fixtures.java)). 날짜는 `@BeforeEach`에서 평일(12월 23일 수요일)로 고정해 둔다. 기대값을 0으로 적고 `./gradlew --console=plain legacyTest`로 돌린다. 12개를 모두 0으로 적었을 때의 출력은 runbook ② 동작 고정 테스트 — 0을 적고 받아 적기에 있다.

```java
// 설명용 예시 (레포에 없음) — 실제 코드는 CharacterizationTest.java
@Test void 배송비_경계_아래() {
    assertEquals(0, calc(order(BASIC, 29_999)));
}
@Test void 쿠폰이_금액보다_크면() {
    assertEquals(0, calc(order(BASIC, 3_000, 10_000))); // 3천 원, 쿠폰 1만
}
```

실패 메시지가 지금 값을 알려 준다.

```text
CharacterizationTest > 배송비_경계_아래() FAILED
    org.opentest4j.AssertionFailedError: expected: <0> but was: <32999>
CharacterizationTest > 쿠폰이_금액보다_크면() FAILED
    org.opentest4j.AssertionFailedError: expected: <0> but was: <-4000>
```

그 값을 받아 적는다.

**예측** — `쿠폰이_금액보다_크면`의 −4,000원은 버그처럼 보인다(3천 원어치를 사고 1만 원 쿠폰을 쓰면 결제 금액이 음수). 동료가 "맞는 값인 3,000원(배송비만)으로 적자"고 한다. 그렇게 적으면

1. 리팩터링을 시작하기 전, 지금 코드에서 이 테스트는 어떻게 될까?
2. [5절](#5-일곱-판으로-시험하기--어느-테스트가-무엇을-잡나)에서 쓸 판 `fix`(쿠폰이 더 크면 0원에서 멈춘다)로 바꾸면 이 테스트는 무엇을 말할까?

<details><summary>답</summary>

1. **처음부터 빨강이다.** 리팩터링을 하기도 전에 빨강인 테스트는 "고치는 동안 동작이 안 바뀌었나"를 지키지 못한다. 빨강을 무시하는 버릇도 생긴다.
2. **`fix`에서 초록이 된다.** `fix`는 이 주문에 3,000원을 낸다(runbook ④ 판마다 세 묶음 돌리기). 동작을 **바꾼** 판에서 초록이 되니, 이 테스트로는 "리팩터링이 동작을 안 바꿨다"와 "동작이 바뀌었다"를 가를 수 없다.

그래서 **−4,000을 그대로 적는다.**

```java
// CharacterizationTest.java · 쿠폰이_금액보다_크면()
// 음수 결제 금액. 버그로 보이지만 "지금 동작"이라 그대로 적는다.
// 고칠지는 6절에서 따로 정한다.
@Test void 쿠폰이_금액보다_크면() {
    assertEquals(-4_000, calc(order(BASIC, 3_000, 10_000)));
}
```

찾은 버그는 따로 적어 두고(이슈 · 주석), 고치는 건 **리팩터링이 끝난 뒤 별도 커밋**으로 한다([6절 일부러 바꿀 때](#6-일부러-바꿀-때--동작-변경은-따로)).

</details>

**직접 해 보기** — 바로 다음 [4-2 어디를 찌르나](#4-2-어디를-찌르나--분기-경계-양쪽)의 표(동작 고정 12개)에 **없는** 조합을 하나 골라 0을 적고 받아 적는다. 예: 골드 6만 원에 쿠폰 1만, 토요일(`Seams.fixDate(SATURDAY)`). 받아 적은 뒤 `-Pimpl=r2`(주말 할인을 쿠폰보다 먼저 하는 판, 5절)로도 돌려 본다.

<details><summary>결과</summary>

v0(이음매만 낸 지금 코드)에서 `expected: <0> but was: <45590>`. 45,590을 적고 r2로 돌리면 `expected: <45590> but was: <45290>`으로 깨진다. 규칙 셋(골드 할인 · 쿠폰 · 주말)이 겹치는 곳은 순서를 바꾼 실수를 잡는다.

</details>

### 4-2. 어디를 찌르나 — 분기 경계 양쪽

12개를 이렇게 골랐다. 숫자 조건문마다 **경계 바로 아래와 경계**, 그리고 규칙 둘이 겹치는 곳이다.

| 테스트                              | 주문                      | 지금 값 | 무엇을 지키나                |
| ----------------------------------- | ------------------------- | ------- | ---------------------------- |
| 배송비\_경계\_아래                  | 일반 29,999               | 32,999  | `< 30_000`                   |
| 배송비\_경계                        | 일반 30,000               | 30,000  | 경계는 배송비 없음           |
| 골드\_할인\_경계\_아래              | 골드 49,999               | 49,999  | `>= 50_000`                  |
| 골드\_할인\_경계                    | 골드 50,000               | 47,500  | 경계는 할인                  |
| VIP\_할인으로\_배송비\_경계\_밑으로 | VIP 33,000                | 32,700  | 할인 뒤 금액으로 배송비 판단 |
| 쿠폰\_빼고\_배송비                  | 일반 32,000 − 5,000       | 30,000  | 쿠폰 뒤 금액으로 배송비 판단 |
| 쿠폰이\_금액보다\_크면              | 일반 3,000 − 10,000       | −4,000  | 음수도 그대로                |
| 빈\_주문                            | 줄 없음                   | 3,000   | 0원에도 배송비               |
| 주말\_할인                          | 일반 40,000 · 토          | 38,800  | 주말 3%                      |
| 주말\_쿠폰\_순서                    | 일반 40,000 − 10,000 · 토 | 32,100  | 쿠폰 **뒤**에 주말 할인      |
| VIP\_주말\_쿠폰                     | VIP 50,000 − 5,000 · 토   | 38,800  | 할인 셋의 순서               |
| 원\_단위\_반올림                    | VIP 33,333 · 토           | 32,100  | 32,099.709 → 반올림          |

파일: [`CharacterizationTest.java`](../../../src/legacyTest/java/com/example/demo/notes/legacy/CharacterizationTest.java)

**예측** — 주말 조건 `day == SATURDAY || day == SUNDAY`를 누가 실수로 `day == SATURDAY`로 줄였다. 12개 중 몇 개가 잡을까? 표의 "주문" 열에서 요일을 본다.

<details><summary>결과</summary>

**0개다.** 주말 테스트 넷이 모두 토요일이라, 일요일이 빠진 걸 아무도 모른다. 이 판(r7)을 따로 만들어 돌리면 예제 3개도 0개, 골든 마스터만 1만 건 중 1,325건이 다르다며 잡았다(날짜가 12월 한 달에 고루 퍼져 일요일이 섞인다).

숫자 조건은 경계 양쪽을 찌른다. **숫자가 아닌 조건(요일 · 등급 · 상태 값)은 값마다 하나씩** 찌른다. 일요일 테스트 하나면 잡힌다.

</details>

### 4-3. 골든 마스터 — 손으로 못 고르는 곳을 무작위로

손으로 고른 12개는 생각난 곳만 지킨다. 생각 못 한 조합은 **많이 만들어서** 지킨다.

1. 씨앗을 고정한 `Random`으로 주문 1만 건을 만든다. 고객 · 줄 수 · 단가 · 수량 · 쿠폰 · 날짜(12월 한 달)가 무작위다. 같은 씨앗이면 언제 돌려도 같은 주문이 나온다([JDK 21 `Random` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/Random.html)가 알고리즘을 정해 두어서다).
2. 리팩터링 **시작 전** 코드(이음매만 낸 v0)로 계산해 결과를 파일에 줄마다 적는다. 이 파일이 골든 마스터다. 원본(`before/`)은 DB 때문에 돌릴 수 없다. 그래서 이음매를 내는 변경 자체는 골든 마스터가 지켜 주지 못한다(3-2 가장 작은 변경 끝의 상자).
3. 고친 뒤 같은 주문을 다시 계산해 파일과 견준다. 다르면 몇 건이 다른지, 처음 건이 무엇인지 보여 준다.

**실험 준비** — 씨앗은 `LegacyLab.SEED`(20261224), 건수는 `LegacyLab.N`(10,000)이다. 고객 번호는 1 ~ 300이고, 등급은 번호를 3으로 나눈 나머지로 정한다(0 BASIC · 1 GOLD · 2 VIP, `GoldenMaster.gradeOf` — 3-3에서 말한 등급표 B). 날짜는 주문마다 12월 1일 ~ 31일 중 하나로 고정해 계산한다. 출력은 건수 · 파일 · 크기 한 줄이고, 기록 파일은 `번호 금액`이 한 줄씩이다(예: 2번 주문은 `2 -4570`, runbook ③ 골든 마스터 기록).

```bash
# LegacyLab.java · record()
./gradlew -q legacyLab -Pargs=record
```

```text
기록: 10,000건 → src/legacyTest/resources/golden/orders.txt (109,738바이트)
```

파일: [`GoldenMaster.java`](../../../src/legacyTest/java/com/example/demo/notes/legacy/GoldenMaster.java) · [`GoldenMasterTest.java`](../../../src/legacyTest/java/com/example/demo/notes/legacy/GoldenMasterTest.java)

- 1만 건을 견주는 테스트 하나가 0.07초 걸렸다(JUnit 리포트의 `time`).
- 기록 파일은 레포에 커밋한다. 리뷰어가 "기록이 바뀌었나"를 diff로 볼 수 있다.
- 계산 결과에 오늘 날짜 · 무작위 · 순서가 정해지지 않은 컬렉션(`HashMap` 순회, [JDK 21 `HashMap` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/HashMap.html))이 섞이면 기록이 매번 달라진다. 이음매로 고정한 뒤에 기록한다.

골든 마스터를 쓸 때의 함정:

- **빨강이면 다시 기록하는 버릇.** 다른 목록을 읽지 않고 `record`부터 하면 테스트가 아무것도 지키지 않는다. 다시 기록은 [6절 일부러 바꿀 때](#6-일부러-바꿀-때--동작-변경은-따로)의 순서로만 한다.
- **입력에 운영 데이터를 쓸 때.** 실제 주문 · 고객 정보가 레포에 들어간다. 무작위로 만들거나, 개인정보를 지운 뒤 쓴다.
- **파일이 커지면 아무도 diff를 안 읽는다.** 리뷰할 수 있는 크기로 둔다.
- **비계다.** 리팩터링이 끝나고 손으로 쓴 테스트가 쌓이면 지우거나 줄인다. 생성기(씨앗 · 건수 · 단가 목록)를 바꾸는 커밋은 따로 둔다.

## 5. 일곱 판으로 시험하기 — 어느 테스트가 무엇을 잡나

"같은 일을 하도록" 고쳐 쓴 판이 일곱 개 있다. 하나만 맞고, 다섯은 흔한 실수, 하나는 일부러 동작을 바꾼 것이다.

| 판  | 무엇을 바꿨나                                                  |
| --- | -------------------------------------------------------------- |
| r0  | 메서드 추출(`memberDiscount` · `withShipping`) — 맞는 리팩터링 |
| r1  | `double` → `BigDecimal`, 마지막에 `HALF_UP`                    |
| r2  | 주말 할인을 쿠폰보다 먼저                                      |
| r3  | 배송비 조건 `<` 를 `<=` 로                                     |
| r4  | `long`으로 다루려고 할인마다 바로 반올림                       |
| r5  | `Math.round` 대신 `(long)` 변환                                |
| fix | 쿠폰이 더 크면 0원에서 멈춘다 — 일부러 고친 동작               |

파일: [`Refactors.java`](../../../src/legacy/java/com/example/demo/notes/legacy/Refactors.java). 같은 테스트를 판만 바꿔 돌린다.

```bash
# build.gradle · legacyTest 태스크(-Pimpl) → Refactors.java · current()
./gradlew -q legacyTest -Pimpl=r2
```

테스트 묶음은 셋이다.

- **예제 3개**([`ExampleTest`](../../../src/legacyTest/java/com/example/demo/notes/legacy/ExampleTest.java)) — "기능이 맞나"를 떠올리며 흔히 쓰는 모양. 평일 · 쿠폰 없음 · 경계에서 먼 금액(일반 2만 · VIP 10만 · 골드 10만)
- **동작 고정 12개**(4-2)
- **골든 마스터 1만 건**(4-3)

**실험 준비** — 판마다 `-Pimpl=<판>`만 바꿔 같은 16개를 돌린다. 날짜 · 등급표는 4절과 같다. 깨진 수는 `--console=plain`의 `FAILED` 줄, 또는 `build/test-results/legacyTest/*.xml`의 `failures=`로 센다(runbook ④의 "같은 테스트를 판만 바꿔"). 골든 마스터 테스트는 깨지면 `10,000건 중 9건 다름`처럼 다른 건수와 처음 다른 주문 한 건을 메시지로 찍는다. 맞는 리팩터링이면 v0(이음매만 낸 원본)처럼 16개 모두 초록이어야 한다.

**예측** — 예제 3개는 여섯 판(r1 ~ r5 · fix) 중 몇 판을 잡을까? 골든 마스터 1만 건이 놓치는 판이 있을까?

<details><summary>결과</summary>

각 칸은 "깨진 테스트 수 / 테스트 수"다. 골든 마스터 칸의 괄호는 1만 건 중 다른 건수다.

| 판  | 예제 3 | 동작 고정 12 | 골든 마스터 1       |
| --- | ------ | ------------ | ------------------- |
| v0  | 0 / 3  | 0 / 12       | 0 / 1               |
| r0  | 0 / 3  | 0 / 12       | 0 / 1               |
| r1  | 0 / 3  | 0 / 12       | **1 / 1** (9건)     |
| r2  | 0 / 3  | **2 / 12**   | **1 / 1** (1,059건) |
| r3  | 0 / 3  | **1 / 12**   | 0 / 1               |
| r4  | 0 / 3  | 0 / 12       | **1 / 1** (134건)   |
| r5  | 0 / 3  | **1 / 12**   | **1 / 1** (1,189건) |
| fix | 0 / 3  | **1 / 12**   | **1 / 1** (665건)   |

v0는 이음매만 낸 원본이다. 네 번 돌려 같은 표가 나왔다.

- **예제 3개는 하나도 못 잡았다.** 세 주문 모두 주말 · 쿠폰 · 경계 · 반올림이 없는 "평범한 길"이라, 실수가 숨는 곳을 안 지나간다. 일부러 그렇게 고른 예제다. 규칙마다 하나씩 쓰면 사정이 다르다 — 검토자가 "평일 일반 4만 − 쿠폰 1만"을 더했더니 둥근 숫자(정확히 30,000원) 덕에 r3를 잡았고, 나머지 다섯 판은 그래도 못 잡았다.
- **동작 고정 12개는 넷**(r2 · r3 · r5 · fix). r1 · r4는 놓쳤다. 손으로 고른 12개 중에는 반올림이 갈리는 주문이 없었다.
- **골든 마스터는 다섯**(r1 · r2 · r4 · r5 · fix). **r3를 놓쳤다.** 이 씨앗의 1만 건에는 금액이 정확히 30,000원인 주문이 한 건도 없었다(다른 건수 0). **씨앗 운이다.** 씨앗을 1 ~ 50으로 바꿔 1만 건씩 돌리면 43개가 r3를 잡았다. 잡은 씨앗도 1만 건 중 1 ~ 4건뿐이다(runbook ④의 "씨앗을 바꾸면 — 골든 마스터가 r3를 놓친 건 운인가"). 무작위 입력은 경계에 정확히 떨어지는 일이 드물어서, 경계를 믿고 맡길 수 없다.
- **둘을 합치면 여섯 판 모두** 잡는다. 경계는 손으로, 조합은 무작위로 지킨다.
- r0(맞는 리팩터링)은 모두 초록이다. 테스트가 "다르게 생겼다"가 아니라 "다른 값을 낸다"만 잡는다는 뜻이다.

</details>

### 5-1. r1이 9건만 다른 이유 — 음수의 반올림

`BigDecimal`로 바꾸면 더 정확해질 것 같지만, 9건이 달랐고 **9건 모두 기록이 음수**였다.

아래 줄은 `./gradlew -q legacyLab -Pargs='diff r1'`이 찍은 처음 다른 주문이다. **출력 읽는 법** — `diff`는 기록 파일과 그 판의 결과를 견주고, 다른 주문을 `#번호 등급 요일 단가×수량 … 쿠폰 금액 → 기록 / 지금`으로 찍는다. 수량 1은 생략하고, 요일은 그 주문에 고정한 날짜의 요일이다. 이 주문은 VIP 고객이 일요일에 900원 둘 · 4,900원 · 900원 · 9,900원을 사고 5만 원 쿠폰을 썼다. 기록(v0)은 −30,222원, r1은 −30,223원이다.

```text
#121 VIP 일 900×2 4900 900 9900 쿠폰 50000 → -30,222 / -30,223
```

이 주문의 반올림 전 금액은 정확히 −30,222.5다. 둘이 반올림하는 방향이 다르다.

| 방법                        | 2.5 | −2.5 | −30,222.5   |
| --------------------------- | --- | ---- | ----------- |
| `Math.round` (원본)         | 3   | −2   | **−30,222** |
| `RoundingMode.HALF_UP` (r1) | 3   | −3   | **−30,223** |

`Math.round`는 .5를 **양의 방향**으로([JDK 21 `Math.round`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Math.html#round(double))), `HALF_UP`은 **0에서 먼 쪽**으로([JDK 21 `RoundingMode.HALF_UP`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/math/RoundingMode.html#HALF_UP)) 올린다(JDK 21에서 확인). 정확히 .5인 동점이 음수일 때 갈린다. 이 1만 건에서 갈린 9건은 모두 그 경우였다. 음수 결제 금액이라는 숨은 버그(4-1) 위에서만 드러난 차이다.

### 5-2. r4 · r5 — 1원 차이

- r4는 할인 단계마다 `Math.round`를 한다. 134건이 달랐는데 차이가 한쪽이 아니다. 1원 적음 60건 · 1원 많음 51건, 그리고 **3,000원 적음 23건**. 중간 반올림이 29,999.x를 30,000으로 올려 배송비 조건을 넘긴 주문이다. 반올림 위치를 옮기면 1원이 경계를 건너 3,000원이 된다.
- r5는 마지막 `Math.round`를 `(long)`으로 바꿨다. `(long)`은 소수를 **버린다**(0 쪽으로, [JLS 5.1.3](https://docs.oracle.com/javase/specs/jls/se21/html/jls-5.html#jls-5.1.3)). 1,167건이 1원 적었고, 기록이 음수인 22건은 1원 **많았다**. 0 쪽으로 버리면 음수는 커지기 때문이다. 동작 고정 테스트 `원_단위_반올림`(32,099.709)이 32,100 대신 32,099를 받아 잡았다.

위 건수는 `diff r4` · `diff r5` 출력의 앞 세 줄에서 읽었다(처음 몇 건은 뺐다). 셋째 줄의 "차이(지금 − 기록)"는 판이 기록보다 몇 원 많은지이고, 종류가 셋 이하면 차이마다 건수를 찍는다.

```text
r4 (할인마다 바로 반올림)
  10,000건 중 134건 다름 · 그중 기록이 음수 0건
  차이(지금 − 기록)별 건수: -3,000원 23건 · -1원 60건 · +1원 51건
r5 (Math.round 대신 (long) 변환)
  10,000건 중 1,189건 다름 · 그중 기록이 음수 22건
  차이(지금 − 기록)별 건수: -1원 1,167건 · +1원 22건
```

1원 차이는 예제 테스트로는 거의 안 걸린다. 그런데 정산 · 대사(두 시스템 금액 맞추기)에서는 1만 건 중 1,189건(약 12%)의 불일치가 된다. 골든 마스터의 `diff`가 차이를 원 단위로 묶어 보여 주는 것은 이 때문이다(runbook ④ 판마다 세 묶음 돌리기의 "차이(지금 − 기록)별 건수").

**직접 해 보기** — 셋 다 못 잡는 실수 만들기. `Refactors.java`에 판 `r6`를 더한다. 등급 if-else를 요즘 문법인 `switch`로 바꾼 판이다.

```java
// 설명용 예시 (레포에 없음) — 넣을 곳은 Refactors.java
static long r6(Order o) {
    double total = subtotal(o);
    total = switch (PriceCalculator.grades.apply(o.customerId())) {
        case VIP -> total * 0.9;
        case GOLD -> total >= 50_000 ? total * 0.95 : total;
        case BASIC -> total;
    };
    total -= coupon(o);
    if (weekend()) total = total * 0.97;
    return Math.round(withShipping(total));
}
```

`ABOUT`과 `get`의 `switch`에 `r6`를 한 줄씩 넣고 `-Pimpl=r6`로 세 묶음을 돌린다. 몇 묶음이 잡을지 먼저 적는다.

<details><summary>결과</summary>

**셋 다 초록이다.** 골든 마스터도 1만 건 중 0건 다름. 그런데 이 판은 원본과 다르게 동작한다. 등급이 `null`이면(DB에 등급이 비어 있는 고객) 원본 if-else는 어느 조건에도 안 걸려 일반 회원처럼 계산하고, `switch`는 `NullPointerException`을 던진다. 세 묶음 모두 `null` 등급을 만든 적이 없어서 못 잡았다.

그럼 동작 고정 테스트를 하나 더한다. 4-1 기대값을 모르는 테스트를 쓰는 법 그대로 0을 적고 돌린다.

```java
// 설명용 예시 (레포에 없음) — 넣을 곳은 CharacterizationTest.java
@Test void 등급_없음() {
    Seams.grades(id -> null);
    assertEquals(0, calc(order(BASIC, 20_000)));
}
```

v0에서는 `expected: <0> but was: <23000>`, r6에서는 `java.lang.NullPointerException: Cannot invoke "…Grade.ordinal()" …`이 나왔다. 23,000을 받아 적으면 r6가 잡힌다. **테스트가 지키는 것은 테스트가 만든 입력뿐이다.** null · 빈 값 · 예외도 "지금 동작"이다.

</details>

## 6. 일부러 바꿀 때 — 동작 변경은 따로

리팩터링이 끝났다. 이제 4-1에서 미뤄 둔 음수 결제 금액을 고친다(판 `fix`: 쿠폰이 더 크면 0원에서 멈춘다).

```bash
# LegacyLab.java · diff()
./gradlew -q legacyLab -Pargs='diff fix'
```

출력은 5-1 · 5-2에서 본 `diff`와 같은 모양이다. "그중 기록이 음수"는 다른 건 가운데 v0 기록이 음수였던 건수이고, 차이가 셋보다 여러 가지면 셋째 줄은 가장 작은 값 ~ 가장 큰 값만 찍는다.

```text
fix (쿠폰이 더 크면 0원 — 일부러 고친 동작)
  10,000건 중 665건 다름 · 그중 기록이 음수 526건
  차이(지금 − 기록) 314가지: +97원 ~ +49,190원
  처음 몇 건 — 주문 → 기록 / 지금
  #2 VIP 금 900×3 쿠폰 10000 → -4,570 / 3,000
  #8 GOLD 화 25000×2 쿠폰 50000 → 500 / 3,000
  #9 BASIC 토 900×2 9900 1500 쿠폰 50000 → -32,696 / 3,000
```

**예측** — 기록이 음수가 아닌데 달라진 139건(665 − 526)은 무엇일까? #8을 보고 답해 본다.

<details><summary>답</summary>

#8: 5만 × 0.95 = 47,500 − 쿠폰 50,000 = **−2,500**. 3만 원 미만이라 배송비 3,000원이 붙어 기록은 **500원**이었다. 고친 판은 0원에서 멈춘 뒤 배송비를 붙여 3,000원이다.

"쿠폰 뺀 금액이 음수"인 주문 중 배송비 덕에 결과가 0 이상으로 올라온 것들이다. 최종 금액만 보면 멀쩡해 보여서, 손으로 고른 테스트로는 떠올리기 어렵다. 이 139건은 기획에 "배송비를 받는 게 맞나"를 물어야 할 목록이다.

</details>

이때의 순서:

1. **다른 목록을 읽는다.** 665건이 모두 "쿠폰 뺀 금액이 음수"인지 본다. 다른 이유로 달라진 건이 섞였으면 리팩터링 실수다.
2. **지금 값에 기대는 곳을 찾는다.** 부르는 곳 중에 음수를 "환불할 금액"으로 쓰는 코드가 있으면, 고치는 순간 그쪽이 깨진다. `grep -rn 'PriceCalculator.calculate'`로 부르는 곳을 모아 결과를 어떻게 쓰는지 본다.
3. **정할 사람과 정한다.** 139건처럼 뜻밖의 결과가 있으면 같이 가져간다.
4. **테스트를 바꾼다.** 동작 고정 테스트의 −4,000을 새 값으로 고치고, 골든 마스터를 다시 기록한다(`-Pargs=record`).
5. **커밋을 나눈다.** "리팩터링(동작 그대로 · 테스트 그대로 초록)"과 "동작 변경(테스트 기대값과 기록이 바뀜)"을 다른 커밋으로 둔다. 리뷰어는 앞 커밋에서 테스트 파일이 안 바뀐 것을, 뒤 커밋에서 바뀐 기대값만 보면 된다. 레포가 PR을 squash로 머지하면 커밋 구분이 사라지니([GitHub 문서](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/configuring-pull-request-merges/about-merge-methods-on-github#squashing-your-merge-commits)) **PR을 나눈다**(이음매 → 리팩터링 → 동작 변경). 이음매 PR은 동작이 그대로이니 먼저 배포해 두면, 문제가 생겼을 때 어느 단계 탓인지 갈린다.

## 7. 순서도 — 테스트 없는 코드를 고쳐야 할 때

```text
고칠 곳이 정해졌다
  │
  ├─ 그 코드에 테스트를 쓸 수 있나? (DB · 시계 · 세션 · 네트워크)
  │     ├─ 이미 있는 이음매(인터페이스 · RequestContextHolder)가 있나
  │     │     → 있으면 코드 0줄로 테스트를 쓴다
  │     └─ 없다 → 이음매를 낸다 (3절). 그 커밋 · PR은 그것만 담는다
  │
  ├─ 동작 고정 테스트 (4-1 · 4-2)
  │     기대값 0 → 돌려서 받아 적기
  │     숫자는 경계 양쪽, 요일 · 등급은 값마다, null · 빈 값도
  │     이상한 값도 그대로 적고, 따로 메모
  │
  ├─ 입력 조합이 많으면 골든 마스터 (4-3)
  │     씨앗 고정 · 리팩터링 시작 전 코드로 기록 · 커밋
  │
  ├─ 리팩터링. 작은 걸음마다 테스트를 돌린다
  │     빨강이면 → 리팩터링 실수. 되돌린다 (테스트를 고치지 않는다)
  │
  └─ 동작을 바꿀 차례면 → 별도 커밋 · PR (6절)
        다른 목록 읽기 → 지금 값에 기대는 곳 찾기
        → 정할 사람과 정하기 → 기대값 · 기록 갱신
```

## 8. 체크리스트

**8-0. 할 수 있다** — 이 노트를 끝내면 손으로 할 수 있는 것.

- [ ] `before/PriceCalculator`의 `LocalDate.now()` · DB 호출을 static 필드 이음매로 바꾸고, 부르는 곳(`ReceiptPrinter`)이 0줄 바뀐 것을 `git diff --stat`으로 보인다(3-2 직접 해 보기).
- [ ] `Seams` 없이, `@BeforeEach`에서 이음매를 바꾸고 `@AfterEach`에서 되돌리는 테스트를 안 보고 쓴다(3-2 직접 해 보기).
- [ ] 운영 코드에서 이음매에 대입하는 줄이 0줄인지 `grep`으로 보인다(3-2).
- [ ] 기대값을 0으로 적고 돌려, 실패 메시지의 값으로 동작 고정 테스트를 채운다(4-1).
- [ ] 조건문 하나를 보고 찌를 값을 고른다. 숫자면 경계 양쪽 둘, 요일 · 등급이면 값마다 하나(4-2).
- [ ] 리팩터링 판을 하나 만들어 `-Pimpl`로 세 묶음에 돌리고, 아무도 못 잡으면 그 판을 잡는 동작 고정 테스트를 더한다(5절 직접 해 보기).

아래는 테스트 없는 코드를 고치는 PR을 쓰거나 리뷰할 때 보는 질문이다.

**8-1. 고치기 전에**

- [ ] 고칠 코드가 지금 무엇을 내는지 고정한 테스트가 있나? "맞는 값" 테스트만 있으면 리팩터링 실수를 놓친다(5절의 예제 3개).
- [ ] 이상한 값(음수 · null · 0원)을 테스트에서 "맞는 값"으로 고쳐 적지 않았나? 고치기 전 테스트는 지금 값을 적는다.
- [ ] 테스트가 오늘 날짜 · 무작위 · 환경(DB · 시간대)에 따라 흔들리지 않나?

**8-2. 이음매**

- [ ] 이음매의 기본값이 원본이 부르던 **그 메서드**인가? (`Clock.systemDefaultZone()`처럼 비슷한 것으로 바꾸면 시간대 같은 차이가 숨는다, 3-2)
- [ ] 이음매를 바꾸는 손잡이가 테스트 소스에만 있나? 운영 코드에서 대입이 0줄인가(`grep -rnE '필드명 *=' src/main`)?
- [ ] 사용자 · 세션처럼 요청마다 다른 값에 static 필드 이음매를 쓰지 않았나(3-4)?
- [ ] static 이음매를 바꾼 테스트가 `@AfterEach`에서 되돌리나? 병렬 실행을 켰다면 `@ResourceLock`이 있나(3-3)?
- [ ] 이음매를 내는 변경과 로직을 바꾸는 변경이 다른 커밋(squash 머지면 다른 PR)인가?

**8-3. 리팩터링 · 동작 변경**

- [ ] 리팩터링 커밋에서 테스트 파일 · 골든 마스터 기록이 안 바뀌었나? (`git show --stat <커밋>`에 `src/test` · 기록 파일이 없어야 한다)
- [ ] 반올림 · 형 변환(`double` → `BigDecimal`, `Math.round` → `(long)`)을 바꿨다면 음수 · .5 · 경계 값을 따로 봤나(5-1 · 5-2)?
- [ ] 동작을 바꾸는 커밋이라면 골든 마스터의 다른 목록을 읽었나? 다른 이유로 달라진 건이 섞이지 않았나(6절)?
- [ ] 바뀌는 지금 값(음수 등)에 기대는 호출자를 찾아봤나(6절)?
- [ ] `if-else` → `switch`처럼 모양만 바꾼 곳에서 null · 빈 값의 동작이 같은가(5절 직접 해 보기)?

## 9. 핵심 정리

**이것만은**

1. 테스트 없는 코드는 **이음매** 부터 낸다. 부르는 곳은 그대로 두고, 테스트 안에서만 바깥(DB · 시계)을 갈아 끼우는 자리다. 기본값은 원래 동작이다.
2. 고치기 전 테스트는 **"지금 값"** 을 적는다. 기대값 0으로 돌려 받아 적는다. 이상한 값도 그대로 적는다.
3. 손으로 고른 테스트는 **경계**를, 골든 마스터는 **조합**을 지킨다. 이 노트에서는 각자 한두 판을 놓쳤고, 합치면 여섯 판 모두 잡았다. 골든 마스터가 경계를 잡는 건 씨앗 운이다. "기능이 맞나" 예제 3개는 0판이었다. 아무도 만든 적 없는 입력(null 등급)은 아무도 지키지 않는다.
4. 리팩터링과 동작 변경은 **다른 커밋** 이다. 리팩터링 커밋에서는 테스트가 안 바뀐다.
5. static 이음매는 JVM에 하나다. 병렬 테스트에서는 서로 덮어쓴다.

**지금은 건너뛰어도 되는 것**

| 무엇                                                                                                                                                                                       | 언제 펼치나                                                                                                                                                                                                                                                       |
| ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 새 기능은 옆에 따로(Sprout Method · Wrap Method)                                                                                                                                           | 테스트 없는 메서드에 기능을 **더해야** 할 때(리팩터링보다 흔하다). 새 코드를 새 메서드 · 클래스로 만들어 그것만 테스트한다                                                                                                                                        |
| 커버리지(IntelliJ · JaCoCo)                                                                                                                                                                | 테스트가 어느 줄을 한 번도 안 지났는지 볼 때. 지났다고 값을 확인한 것은 아니다 — 5절 r1 · r4처럼 지나가도 못 잡는 실수가 있다                                                                                                                                     |
| 뮤테이션 테스트(PIT)                                                                                                                                                                       | 커버리지는 다 초록인데 실수가 빠져나갔을 때. 5절의 "일부러 틀린 판"을 도구가 수백 개 만들어 돌린다([PIT](https://pitest.org/))                                                                                                                                    |
| 승인 테스트 라이브러리(ApprovalTests) · 가리기(scrubbing)                                                                                                                                  | 골든 마스터 파일 관리(기록 · 비교 · 승인)가 번거롭거나, 결과에 시각 · id처럼 매번 바뀌는 값이 섞여 기록 전에 가려야 할 때([ApprovalTests.Java Scrubbers](https://github.com/approvals/ApprovalTests.Java/blob/master/approvaltests/docs/Scrubbers.md))            |
| `Mockito.mockStatic`                                                                                                                                                                       | static 메서드가 고칠 수 없는 곳(다른 팀 jar · 라이브러리)에 있을 때. 만든 스레드에서만 바뀌고([Mockito 5.17.0 javadoc 48절](https://javadoc.io/static/org.mockito/mockito-core/5.17.0/org.mockito/org/mockito/Mockito.html#static_mocks)), 테스트가 구현에 묶인다 |
| 매퍼 XML · SQL을 고칠 때(`@MybatisTest` · Testcontainers)                                                                                                                                  | 고칠 곳이 자바가 아니라 SQL일 때. 실제 DB를 띄워 쿼리 결과를 고정한다                                                                                                                                                                                             |
| Spring `Clock` 빈                                                                                                                                                                          | 날짜를 쓰는 클래스가 Spring 빈일 때. 3-4 표의 생성자 주입으로 `Clock`을 받는다                                                                                                                                                                                    |
| 속성 기반 테스트(jqwik)                                                                                                                                                                    | "어떤 주문이든 결과 ≥ 0" 같은 규칙을 무작위 입력으로 검사하고 싶을 때([jqwik](https://jqwik.net/)). 골든 마스터와 달리 기록 없이 규칙을 본다                                                                                                                      |
| 큰 덩어리를 조금씩 바꾸기([Strangler Fig](https://martinfowler.com/bliki/StranglerFigApplication.html) · [Branch by Abstraction](https://martinfowler.com/bliki/BranchByAbstraction.html)) | 유틸 하나가 아니라 모듈 · 서비스 전체를 바꿀 때                                                                                                                                                                                                                   |

**더 해 볼 거리**

- 골든 마스터를 10만 건으로 늘리면 r3(경계 `<=`)를 잡을까? `LegacyLab`의 `N`을 바꿔 기록부터 다시 해 본다(끝나면 `git checkout`으로 되돌린다).
- [기초 07 8절](../basics/07-web.md#8-직접-해-보기--세션-값-덮어쓰기)의 테스트가 쓰는 `Requests.bind`는 3-4 표의 어느 이음매인가? 그 이음매가 이미 있는데 `SessionUtility.runAs`는 왜 ThreadLocal을 또 넣었을까?
- 이 계산기를 "인자로 빼기"(3-4)로 바꿔 보고, `-Pparallel`이 그때도 깨지는지 본다.
- 지금 맡은 코드에서 고칠 유틸 하나를 골라 이 노트에 대 본다. 바깥(DB · 시계 · 세션 · 네트워크)을 부르는 줄은 몇 개인가? 이미 있는 이음매가 있나? 경계 · 값마다 찌를 입력은 무엇인가? null · 빈 값일 때 지금은 무엇을 하나?

**이전 / 다음** (줄기 순서)

- 이전: [배치가 느릴 때](../profiling/concept.md) — 배포 · 운영 줄기의 마지막 기본 노트(목차에서 바로 위는 그 아래 심화 [거짓 공유](../false-sharing/concept.md))
- 다음: 그 아래 실무 노트 [테스트가 느릴 때](../test-speed/concept.md) — 테스트를 쓰기 시작한 뒤 `./gradlew test`가 느려지거나, 순서에 따라 깨지거나, 테스트는 초록인데 운영에서 터질 때. 목차의 마지막 노트다
- 이 노트는 1년 차 추천 경로 밖이다. 추천 경로는 [배포 생명주기](../deploy/concept.md)에서 끝난다
