# 같은 객체란 — `equals` · `hashCode` 약속 · Lombok `@EqualsAndHashCode` · `callSuper` · JPA 엔티티

> **실무 노트** — [JPA 성능 4-2](../jpa/concept.md#4-2-1차-캐시--같은-걸-두-번-읽으면)에서 "한 트랜잭션 안에서는 같은 행이 같은 자바 객체"라는 것을 봤다. 그 밖에서 "같다"를 정하는 것은 `equals` · `hashCode`다. 이 노트는 Lombok `@EqualsAndHashCode`가 심는 코드를 직접 열어 보고, 그 코드가 `HashSet` · 상속 · 프록시 · `persist` 앞에서 어디서 깨지는지 잰다.

`@EqualsAndHashCode` 한 줄을 붙였을 뿐인데 이런 일이 생긴다.

- `HashSet`에 주문 둘을 넣었는데 하나가 사라졌다. 오류는 없다.
- 엔티티를 로그로 찍는 한 줄에서 `StackOverflowError`가 났다.
- `equals` 한 번에 SELECT가 나가고, 트랜잭션 밖에서는 `LazyInitializationException`이 났다.
- 저장 전에 `Set`에 넣은 엔티티를 저장 뒤에 `contains`로 못 찾는다.

가져갈 것은 셋이다. **해시를 쓰는 컬렉션은 `hashCode`로 먼저 칸을 찾는다**(1절), **Lombok이 무엇을 비교하는지는 delombok으로 본다**(2절), **엔티티의 `equals`는 Lombok에 맡기지 않는다**(6절).

예제는 절마다 작은 클래스 한두 개다. 1 ~ 4절은 DB 없는 보통 클래스(`EqOnly` · `OrderDto` · `Point` 등)를 `kim` · `lee` 같은 값으로 두 개씩 만들어 비교하고, 5 ~ 7절은 H2 메모리 DB에 저장하는 JPA 엔티티(`Team` ↔ `Member` · `Item` · `Ticket` · `Book` · `Coupon` 등)를 비교한다. 클래스는 시나리오마다 `src/same`의 패키지 하나(`contract` · `family` · `loop` …)에 있다.

절차 · 원본 출력은 [runbook.md](runbook.md), 코드는 [`src/same`](../../../src/same/java/com/example/demo/notes/same/README.md), 용어는 [용어집 같은 객체 · Lombok](../basics/glossary.md#같은-객체--lombok).

> **먼저 읽으면 좋은 것**
>
> - [기초 03 5절 `==`와 `equals`](../basics/03-jvm.md#5-객체와-참조---와-equals) · [5-1 HashMap이 한 번 찾을 때](../basics/03-jvm.md#5-1-hashmap이-한-번-찾을-때--칸--해시--충돌) **(가장 중요)** — 칸 번호를 고르는 식 `(h ^ h>>>16) & (칸 수 - 1)`을 이 노트가 그대로 쓴다
> - [JPA 성능 4-2 1차 캐시](../jpa/concept.md#4-2-1차-캐시--같은-걸-두-번-읽으면) · [5-1 지연 로딩의 가짜 객체](../jpa/concept.md#5-1-지연-로딩은-가짜-객체로-한다) · [10-1 LazyInitializationException](../jpa/concept.md#10-1-메모장이-닫힌-뒤-프록시를-건드리면) — 5절 엔티티에 붙이면 · 6절 그러면 어떻게 쓰나가 기댄다
> - [기초 12 3절 보존 정책](../basics/12-annotations.md#3-보존-정책--어디까지-살아남나) — 2절 Lombok이 심는 코드가 기댄다

환경: JDK 21.0.10 · Spring Boot 3.5.15 · Hibernate ORM 6.6.53 · H2 2.3.232 · Lombok 1.18.46(새로 받음). 2026-12-25, 시나리오마다 3번 돌려 출력이 같았다. 실행마다 달라지는 값(기본 `hashCode`)은 "같나 · 다르나"로 찍었다.

## 목차

1. [약속 두 줄 — 어기면 무엇이 못 찾나](#1-약속-두-줄--어기면-무엇이-못-찾나)
2. [Lombok이 심는 코드 — delombok으로 연다](#2-lombok이-심는-코드--delombok으로-연다)
3. [부모와 자식 — `callSuper` · `canEqual`](#3-부모와-자식--callsuper--canequal)
4. [비교할 필드 고르기 — `@Exclude`와 `@Include`](#4-비교할-필드-고르기--exclude와-include)
5. [엔티티에 붙이면 — 끝없는 호출 · 프록시 · 새 엔티티 · 저장 뒤 해시](#5-엔티티에-붙이면--끝없는-호출--프록시--새-엔티티--저장-뒤-해시)
6. [그러면 어떻게 쓰나 — 세 가지를 대 본다](#6-그러면-어떻게-쓰나--세-가지를-대-본다)
7. [`@Data`를 엔티티에 쓰지 않는 이유 · `lombok.config`](#7-data를-엔티티에-쓰지-않는-이유--lombokconfig)
8. [다 했다면 — 점검 표 · 할 수 있다 · PR에서 물어볼 것](#8-다-했다면--점검-표--할-수-있다--pr에서-물어볼-것)
9. [핵심 정리 · 지금은 건너뛰어도 되는 것](#9-핵심-정리--지금은-건너뛰어도-되는-것)

읽기 전에 답을 적는다. 답은 각 절과 [9절 핵심 정리](#9-핵심-정리--지금은-건너뛰어도-되는-것)에 있다.

1. `equals`만 재정의한 클래스. `List.contains` · `HashSet.contains` · `HashMap.get` · `assertEquals` 중 "같다"고 보는 것은? (1절)
2. 부모에 `createdBy`가 있는 `OrderDto`에 `@EqualsAndHashCode`만 붙였다. `(kim, 1)`과 `(lee, 1)`을 `HashSet`에 넣으면 size는? (3절)
3. 양방향 연관 `Team` ↔ `Member`(`members`는 `@OrderColumn` 없는 `List`)에 Lombok 기본. DB에서 다시 읽은 `team.hashCode()`는? ① 정수 ② `StackOverflowError` (5-1)
4. `real.equals(프록시)`. 프록시가 처음 SELECT를 보내는 곳은 `instanceof` · `canEqual` · getter 중 어디? (5-2)
5. id만 비교하는 엔티티를 `HashSet`에 넣고 `persist`했다. `contains`는? (5-4)
6. `@Data` 엔티티(`final` 필드 있음). 앱 시작 · 저장 · 조회 중 어디서 터지나? (7절)

이 노트의 ① ② ③은 예측 보기 번호다. 다만 6절 표의 ① ~ ⑥은 `fix` 출력이 장면 앞에 찍는 번호이고, "runbook ①" ~ "runbook ⑩"은 runbook의 시나리오 절 번호다.

---

## 1. 약속 두 줄 — 어기면 무엇이 못 찾나

`Object`에서 물려받은 `equals`는 `==`와 같다. "같은 객체인가"만 본다([기초 03 5절](../basics/03-jvm.md#5-객체와-참조---와-equals)). 값으로 비교하고 싶으면 `equals`를 재정의하는데, 그때 지켜야 하는 약속이 있다([JDK 21 `Object` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Object.html)의 `equals` · `hashCode`).

1. **`a.equals(b)`면 `a.hashCode() == b.hashCode()`다.** 거꾸로는 아니다. 해시가 같아도 다를 수 있다.
2. **대칭 · 일관.** `a.equals(b)`면 `b.equals(a)`다. 비교에 쓰는 값이 안 바뀌면 몇 번을 물어도 결과가 같다.

첫째 약속(같으면 해시도 같다)이 왜 필요한지는 [기초 03 5-1](../basics/03-jvm.md#5-1-hashmap이-한-번-찾을-때--칸--해시--충돌)의 그림에 있다. `HashSet` · `HashMap`은 `hashCode()`로 **칸을 먼저 고르고**, 그 칸 안에서만 `equals`를 부른다.

### 1-1. `equals`만 재정의하면

```java
// contract/EqOnly.java (줄여 옮김) + 마지막 줄은 SameLab.java · contract()
public class EqOnly {                       // hashCode 는 안 썼다
    private final String name;
    @Override public boolean equals(Object o) {
        return o instanceof EqOnly other && Objects.equals(name, other.name);
    }
}
EqOnly a = new EqOnly("kim"), b = new EqOnly("kim");
```

**예측**: `a.equals(b)`는 `true`다. 아래 넷 중 `b`를 "같다"고 보는 것은? 근거를 하나씩 댄다.
① `List.of(a)` 에 `contains(b)` ② `HashSet{a}`에 `contains(b)` ③ `HashMap{a → 주문 1}`에 `get(b)` ④ JUnit `assertEquals(a, b)`

**실험 준비**: DB도 서버도 없다. 시나리오 `contract`는 `name`이 `kim`인 객체를 클래스마다 둘(`a`, `b`)씩 만들어 같은 질문을 차례로 던진다. 장면은 (1) 위의 `EqOnly`, (2) `NoEq`(`equals` · `hashCode`를 안 쓰고 `toString`만 Lombok), (3) `Both`(`equals` · `hashCode`를 Lombok이 만든다), (4) 1-2의 `Mutable`, (5) `@Value`를 붙인 `ValueDto`다.

명령을 치는 곳 · `JAVA_HOME`은 [runbook 준비](runbook.md#준비).

```bash
# SameLab.java · main() → contract()
./gradlew -q sameLab -Pscenario=contract
```

처음 실행하면 출력 맨 위에 Gradle이 컴파일하며 낸 Lombok 경고 4개(`warning: …`)가 먼저 찍힌다. 일부러 넣은 것이고 2절 Lombok이 심는 코드 · 3절 부모와 자식에서 본다.

**출력 읽는 법**([runbook 출력 읽는 법](runbook.md#출력-읽는-법)과 같다): `## (1) …`이 장면 머리이고, 그 아래 한 줄이 `한 일 → 결과`다. 패키지 이름 `com.example.demo.notes.same.`는 지워 찍고(`contract.NoEq`), 객체마다 다른 16진수 해시는 `@…`로 가린다. 5절부터 나오는 SQL 줄은 5-1에서 본다.

<details>
<summary>답 펼치기</summary>

```text
## (1) equals 만 재정의 — EqOnly("kim") 두 개
  a.equals(b)              → true
  a.hashCode() == b.hash…  → false
  List.contains(b)         → true
  HashSet.contains(b)      → false
  HashSet 에 a, b 를 넣으면 → size 2
  HashMap.get(b)           → null
  stream().distinct()      → 2개
  groupingBy(x -> x)       → 묶음 2개
  assertEquals(a, b)       → 통과
```

**①④는 같다, ②③은 못 찾는다.** `List.contains`와 `assertEquals`는 `equals`만 부른다. `HashSet`과 `HashMap`은 `hashCode`가 다르니 다른 칸을 보거나, 같은 칸이어도 저장해 둔 해시부터 달라 `equals`를 부르지 않는다([JDK 21 `HashMap.getNode`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/java/util/HashMap.java#L573)). 테스트(`assertEquals`)는 초록인데 운영 코드의 `Set`에서는 중복이 쌓이는 모양이다. **`stream().distinct()` · `groupingBy`도 해시로 모은다**(위 두 줄). `Collectors.toSet()`도 `HashSet`에 모은다(JDK 바이트코드, [JDK 21 `Collectors.toSet` 소스](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/java/util/stream/Collectors.java#L289)).

같은 시나리오의 (3)은 둘 다 Lombok이 만든 `Both`다. 넷 다 `true`, `HashSet`에 둘을 넣으면 size 1이다. 둘 다 안 쓴 (2)는 넷 다 "다르다"인데, JUnit 메시지가 이렇게 나온다.

```text
expected: contract.NoEq@…<NoEq(name=kim)> but was: contract.NoEq@…<NoEq(name=kim)>
```

`toString`은 똑같은데 실패한다. 이 메시지를 보면 `equals`가 없는 것부터 의심한다(`@…`는 객체마다 다른 해시라 가렸다).

</details>

### 1-2. 넣은 뒤 비교 필드를 바꾸면 — 일관

```java
// contract/Mutable.java (줄임) + 아래 넉 줄은 SameLab.java · contract() 일부
@EqualsAndHashCode @Getter @Setter
public class Mutable { private String name; }

Mutable m = new Mutable("kim");
Set<Mutable> set = new HashSet<>();
set.add(m);
m.setName("lee");                           // 넣은 뒤에 바꾼다
```

**예측**: `set.contains(m)`은? `set.remove(m)`은? 그다음 `set.add(m)`을 한 번 더 하면 size는 1일까 2일까?

같은 `contract` 시나리오의 (4)다. 출력의 `칸(16칸)`은 해시를 [기초 03 5-1](../basics/03-jvm.md#5-1-hashmap이-한-번-찾을-때--칸--해시--충돌)의 식 `(h ^ h>>>16) & 15`에 넣은 칸 번호다(`SameLab.bucket()`).

<details>
<summary>답 펼치기</summary>

```text
## (4) HashSet 에 넣은 뒤 비교 필드를 바꾸면 — Mutable (Lombok)
  set.add(m)  name=kim  hashCode=106250  칸(16칸)=11
  m.setName("lee")      hashCode=107079  칸(16칸)=6
  set.contains(m)          → false
  set.remove(m)            → false
  set.size()               → 1
  반복으로 찾기(x == m)    → true
  set.add(m) 한 번 더      → true · size 2
```

`m`은 11번 칸에 들어갔는데, 이름이 바뀌어 해시가 달라지자 6번 칸을 찾는다. **같은 객체인데** `contains`도 `remove`도 실패하고, 다시 넣으면 같은 객체가 두 번 들어간다. 반복문으로 하나씩 보면 있다. `HashMap`의 키도 같다.

규칙: **`hashCode` 계산에 들어가는 필드는 컬렉션에 넣은 뒤 바꾸지 않는다.** [5-4 `HashSet`에 넣고 저장하면](#5-4-hashset에-넣고-저장하면)의 "저장하니 id가 생겨 해시가 바뀐다"가 이 장면의 JPA판이다.

</details>

대칭이 깨지는 장면(부모 객체와 자식 객체를 서로 비교할 때)은 [3-3 `canEqual` — 대칭을 지키는 장치](#3-3-canequal--대칭을-지키는-장치)에서 본다.

---

## 2. Lombok이 심는 코드 — delombok으로 연다

**Lombok**은 컴파일 중에 끼어드는 **어노테이션 프로세서**다([기초 12 1-2](../basics/12-annotations.md#1-2-읽는-쪽-셋)). 보통의 프로세서는 새 파일을 만드는데, Lombok은 javac가 만든 코드 나무(AST)에 메서드를 **직접 끼워 넣는다**([Lombok 1.18.46 `HandleEqualsAndHashCode` 소스](https://github.com/projectlombok/lombok/blob/v1.18.46/src/core/lombok/javac/handlers/HandleEqualsAndHashCode.java#L190)의 `injectMethod`). 그래서 소스에는 없는 `equals`가 `.class`에는 있다. 무엇이 들어갔는지는 **delombok**(Lombok을 걷어 낸 자바 소스를 보여 주는 명령, lombok.jar 안에 있다, [Lombok delombok 문서](https://projectlombok.org/features/delombok))으로 본다.

```java
// gen/Plain.java (생성자 생략)
@EqualsAndHashCode
public class Plain {
    private String name;                 // 참조형을 먼저 적었다
    private int age;                     // 기본형은 뒤에
    private transient String cache;
    private static int count;
}
```

**예측**: `transient` 필드 `cache`와 `static` 필드 `count`는 생성된 `equals`에 들어갈까?

**실험 준비**: DB 없음. `lombok`은 `gen` 패키지의 클래스(`Plain` · `WithGetter` · `FinalOne` · `EqualsOnly` …)에 delombok과 javap를 돌려 (1) ~ (11)을 찍는다. (1)이 위 `Plain`의 delombok 결과다.

```bash
# SameLab.java · main() → lombok()
./gradlew -q sameLab -Pscenario=lombok
```

<details>
<summary>답 펼치기</summary>

delombok 출력에서 세 메서드만 옮겼다(어노테이션 줄 `@java.lang.Override` · `@java.lang.SuppressWarnings("all")` · `@lombok.Generated`는 뺐다. 전체는 [runbook ② Lombok이 심는 코드](runbook.md#-lombok이-심는-코드--lombok)).

```java
public boolean equals(final java.lang.Object o) {
    if (o == this) return true;
    if (!(o instanceof Plain)) return false;
    final Plain other = (Plain) o;
    if (!other.canEqual((java.lang.Object) this)) return false;
    if (this.age != other.age) return false;
    final java.lang.Object this$name = this.name;
    final java.lang.Object other$name = other.name;
    if (this$name == null ? other$name != null : !this$name.equals(other$name)) return false;
    return true;
}

protected boolean canEqual(final java.lang.Object other) {
    return other instanceof Plain;
}

public int hashCode() {
    final int PRIME = 59;
    int result = 1;
    result = result * PRIME + this.age;
    final java.lang.Object $name = this.name;
    result = result * PRIME + ($name == null ? 43 : $name.hashCode());
    return result;
}
```

- **`transient` · `static` 필드는 빠졌다.**
- 기본형 `age`를 먼저 비교한다. 소스에는 `name`을 먼저 적었다. 싸게 갈리는 것부터 본다(기본 순위가 기본형 1000 · 래퍼 800, [Lombok 1.18.46 `@EqualsAndHashCode.Include` 소스](https://github.com/projectlombok/lombok/blob/v1.18.46/src/core/lombok/EqualsAndHashCode.java#L135)).
- 참조형은 `null`끼리 같다고 본다(`null` 안전). `hashCode`에서 `null`은 **43**, 곱하는 수는 **59**다. 5-3 id가 `null`인 새 엔티티끼리의 `hashCode`를 이 두 숫자로 계산한다.

</details>

같은 시나리오의 나머지가 보여 주는 것을 표로 모은다. 오른쪽 열은 runbook ② Lombok이 심는 코드 안의 장면 번호다.

| 붙인 모양                        | 생성 코드                                                                                      | runbook ② |
| -------------------------------- | ---------------------------------------------------------------------------------------------- | --------- |
| `@Getter`도 있다                 | 필드 대신 **getter를 부른다**(`this.getName()`, `other.getName()`). 5-2절 프록시 장면의 전제다 | (2)       |
| `final` 클래스 + 부모가 `Object` | `canEqual`이 없다(하위 클래스가 없으니). 부모가 있으면 `final`이어도 만든다                    | (3) · (9) |
| `equals`를 손으로 썼다           | **`hashCode`도 안 만든다.** 컴파일 경고만 하나 나온다(아래)                                    | (4)       |

마지막 줄이 1-1의 `EqOnly`와 같은 상태다. 컴파일 경고는 `Not generating equals and hashCode: A method with one of those names already exists.`로 시작한다([runbook ③ 컴파일 경고 · lombok.config](runbook.md#-컴파일-경고--lombokconfig--warn) (2)). 둘 중 하나라도 손으로 썼으면 Lombok은 손을 뗀다. 둘 다 쓰거나, 둘 다 Lombok에 맡긴다.

### 2-1. `.class`에는 무엇이 남나

`.class`에는 생성된 메서드만 있고 `@EqualsAndHashCode` · `@Getter` · `@Data` · `@ToString`은 남지 않는다. 보존 정책이 `SOURCE`라서다([Lombok 1.18.46 `@EqualsAndHashCode` 소스](https://github.com/projectlombok/lombok/blob/v1.18.46/src/core/lombok/EqualsAndHashCode.java#L35), [기초 12 3절](../basics/12-annotations.md#3-보존-정책--어디까지-살아남나), runbook ② Lombok이 심는 코드 (5) ~ (7)). 그래서 Lombok은 `compileOnly` + `annotationProcessor`로만 넣어도 되고([Lombok Gradle 설정 안내](https://projectlombok.org/setup/gradle)), 실행 클래스패스에 lombok이 없어도 생성된 `equals`가 돈다.

---

## 3. 부모와 자식 — `callSuper` · `canEqual`

### 3-1. 부모 필드가 빠진다

```java
// family/BaseDto.java · family/OrderDto.java (생성자 생략)
@Getter @EqualsAndHashCode
public class BaseDto { private final String createdBy; }

@Getter @EqualsAndHashCode                // callSuper 를 안 적었다
public class OrderDto extends BaseDto { private final Long orderId; }
```

컴파일하면 경고가 하나 나온다.

```text
warning: Generating equals/hashCode implementation but without a call to
superclass, even though this class does not extend java.lang.Object. If
this is intentional, add '@EqualsAndHashCode(callSuper=false)' to your type.
```

(줄바꿈만 했다.) 경고는 지나치기 쉽다. 결과를 본다.

**예측**: `a = OrderDto(kim, 1)`, `b = OrderDto(lee, 1)`. `a.equals(b)`는? 둘을 `HashSet`에 넣으면 size는?

**실험 준비**: DB 없음. `parent`는 (1) 위의 `a` · `b`, (2) 같은 값을 `callSuper = true`로 고친 `OrderDtoCall`에 넣은 것, (3) 3-2의 `NoEqChild`, (4) · (5) 3-3의 `Point` · `HandPoint`를 차례로 찍는다. 클래스는 `family` 패키지에 있다.

```bash
# SameLab.java · main() → parent()
./gradlew -q sameLab -Pscenario=parent
```

<details>
<summary>답 펼치기</summary>

```text
## (1) callSuper 를 안 적은 OrderDto — 부모 필드 createdBy 는?
  a = OrderDto(createdBy=kim, orderId=1)
  b = OrderDto(createdBy=lee, orderId=1)
  a.equals(b) → true
  HashSet 에 a, b → size 1 · 남은 createdBy [kim]
```

`callSuper`의 기본값은 `false`다([Lombok 1.18.46 소스](https://github.com/projectlombok/lombok/blob/v1.18.46/src/core/lombok/EqualsAndHashCode.java#L65), [Lombok `@EqualsAndHashCode` 문서](https://projectlombok.org/features/EqualsAndHashCode)). 생성 코드는 **자기 클래스의 필드(`orderId`)만** 비교한다. 작성자가 다른 두 주문이 같다고 나와서 `lee`의 주문이 `Set`에서 에러 없이 버려졌다.

`@EqualsAndHashCode(callSuper = true)`로 고치면 생성 코드에 두 줄이 생긴다(delombok, runbook ② Lombok이 심는 코드 (8)).

```java
if (!super.equals(o)) return false;      // equals 안
int result = super.hashCode();           // hashCode 의 시작값(1 대신)
```

같은 시나리오의 (2)에서 `(kim,1)`과 `(lee,1)`은 `false`, `HashSet` size 2다.

</details>

### 3-2. 반대 문제 — 부모에 `equals`가 없는데 `callSuper = true`

```java
// family/NoEqBase.java · family/NoEqChild.java (생성자 생략)
@Getter
public class NoEqBase { private final String createdBy; }    // equals 없음

@Getter @EqualsAndHashCode(callSuper = true)
public class NoEqChild extends NoEqBase { private final Long orderId; }
```

**예측**: `x = (kim, 1)`, `y = (kim, 1)`로 값이 똑같다. `x.equals(y)`는?

<details>
<summary>답 펼치기</summary>

```text
## (3) 부모에 equals 가 없는데 callSuper = true — NoEqChild
  x = (kim,1), y = (kim,1)  — 값이 똑같다
  x.equals(y) → false
  x.equals(x) → true
  HashSet 에 x, y → size 2
```

`super.equals(o)`가 `Object.equals`, 즉 `==`다. 같은 객체일 때만 통과하니 **값이 같아도 늘 `false`**다. `callSuper = true`는 부모도 값으로 비교하는 `equals`를 가질 때만 뜻이 있다. 경고를 없애려고 아무 데나 `true`를 붙이면 이렇게 된다.

</details>

### 3-3. `canEqual` — 대칭을 지키는 장치

부모 `Point(x, y)`와 자식 `ColorPoint(x, y, color)`. 자식은 `callSuper = true`다. 같은 모양을 `canEqual` 없이 손으로 쓴 `HandPoint`도 둔다.

```java
// family/HandPoint.java · equals() 둘 (몸통만)
// HandPoint (부모)       equals: return o instanceof HandPoint p && x == p.x && y == p.y;
// HandPoint.Color (자식) equals: return o instanceof Color c && super.equals(o) && color.equals(c.color);
```

**예측**: `p = Point(1,2)`, `cp = ColorPoint(1,2,red)`. Lombok이 만든 경우 `p.equals(cp)` · `cp.equals(p)`는? `HandPoint`라면?

<details>
<summary>답 펼치기</summary>

```text
## (4) Point / ColorPoint — Lombok (canEqual 있음)
  p = Point(1,2), cp = ColorPoint(1,2,red)
  p.equals(cp) → false
  cp.equals(p) → false
## (5) HandPoint / HandPoint.Color — 손으로 쓴 instanceof equals (canEqual 없음)
  p.equals(cp) → true
  cp.equals(p) → false
```

손으로 쓴 쪽은 **대칭이 깨졌다.** `p.equals(cp)`는 "`cp`도 `HandPoint`이고 x, y가 같다"로 `true`인데, 거꾸로는 "`p`는 `Color`가 아니다"로 `false`다. 그러면 어느 쪽 목록에서 어느 쪽을 찾느냐에 따라 `List.contains`의 답이 갈린다([runbook ④ 부모와 자식](runbook.md#-부모와-자식--parent) (5)).

Lombok의 `p.equals(cp)`는 `cp.canEqual(p)`를 묻는다. `ColorPoint`의 `canEqual`은 `other instanceof ColorPoint`라서 `p`를 거절한다. 그래서 양쪽 다 `false`로 대칭이 지켜진다(Lombok 문서가 가리키는 Odersky · Spoon · Venners의 [How to Write an Equality Method in Java](https://www.artima.com/articles/how-to-write-an-equality-method-in-java)). 2절 표의 "`final`이고 부모가 `Object`면 `canEqual`이 없다"는 하위 클래스가 생길 수 없으니 물을 필요가 없어서다. 부모가 있으면 `final`이어도 부모 쪽 대칭 때문에 만든다(runbook ② Lombok이 심는 코드 (9)).

</details>

---

## 4. 비교할 필드 고르기 — `@Exclude`와 `@Include`

필드를 고르는 방법은 둘이다.

```java
// pick/ExcludeStyle.java · pick/IncludeStyle.java (생성자 · private final 생략)
@EqualsAndHashCode                                 // @Exclude 방식: 뺄 것 표시
class ExcludeStyle {
    String email;
    @EqualsAndHashCode.Exclude String nickname;
    LocalDateTime lastLoginAt;                     // 나중에 더한 필드
}

@EqualsAndHashCode(onlyExplicitlyIncluded = true)  // @Include 방식: 넣을 것만
class IncludeStyle {
    @EqualsAndHashCode.Include String email;
    String nickname;
    LocalDateTime lastLoginAt;                     // 나중에 더한 필드
}
```

`lastLoginAt`은 나중에 더했고, `@Exclude` 방식(`ExcludeStyle`)에서는 여기에 `@Exclude`를 깜빡했다.

**예측**: 같은 회원(`kim@example.com`)인데 마지막 로그인 시각만 다른 두 객체. 두 방식의 `equals`는 각각?

**실험 준비**: DB 없음. `include`는 (1) · (2)에서 같은 회원 둘을 두 클래스로 각각 만들어 비교하고, (3)에서 `NoneIncluded`(`onlyExplicitlyIncluded = true`인데 `@Include`가 하나도 없다)로 `kim@example.com` · `lee@example.com` 둘을 비교한다. 클래스는 `pick` 패키지에 있다.

```bash
# SameLab.java · main() → include()
./gradlew -q sameLab -Pscenario=include
```

<details>
<summary>답 펼치기</summary>

```text
## (1) 같은 회원(kim@example.com) — 닉네임만 다르다 (kim → kim2)
  기본 + @Exclude(nickname)       → true
  onlyExplicitlyIncluded + email → true
## (2) 같은 회원 — 나중에 더한 필드 lastLoginAt 만 다르다 (09:00 → 18:00)
  기본 + @Exclude(nickname)       → false
  onlyExplicitlyIncluded + email → true
## (3) onlyExplicitlyIncluded = true 인데 @Include 가 하나도 없다 — NoneIncluded
  kim.equals(lee) → true
  hashCode → 1, 1
  HashSet 에 kim, lee → size 1
```

</details>

| 방식                                                   | 새 필드를 더하면             | 실수하면                                                                                       | 위 결과                |
| ------------------------------------------------------ | ---------------------------- | ---------------------------------------------------------------------------------------------- | ---------------------- |
| `@Exclude` 방식(기본 + `@Exclude`)                     | 저절로 비교에 들어간다       | 연관 필드를 더하는 순간 5-1 양방향 연관의 순환. 바뀌는 값이 들어가 1-2(넣은 뒤 바뀌어 못 찾음) | (2) `false`            |
| `@Include` 방식(`onlyExplicitlyIncluded` + `@Include`) | 안 들어간다(적어야 들어간다) | `@Include`를 빠뜨리면 너무 많이 같다. **하나도 없으면 전부 같다**(경고 없음)                   | (2) `true`, (3) size 1 |

연관이 있는 클래스 · 엔티티에는 `@Include` 방식이 안전하다. 새 필드가 몰래 들어오지 않는다. `callSuper = true, onlyExplicitlyIncluded = true`를 같이 쓰면 "부모의 `equals` + 이 클래스의 `@Include` 필드"다.

---

## 5. 엔티티에 붙이면 — 끝없는 호출 · 프록시 · 새 엔티티 · 저장 뒤 해시

여기서부터는 JPA 엔티티다. 4절까지는 메모리 안의 객체였는데, 엔티티는 DB에서 다시 읽거나 프록시로 받으면 모양이 달라지니 실제로 저장하고 읽어 본다. H2 메모리 DB에 작은 Boot 컨텍스트를 띄우고, `EntityManager`를 직접 열고 닫으며 SQL 수를 센다.

**실험 준비**(5 ~ 7절 공통): 시나리오마다 그 패키지의 엔티티만 올린 H2 메모리 DB(`jdbc:h2:mem:same-<시나리오>`)를 새로 띄운다. 표는 Hibernate가 엔티티에서 만들어(`ddl-auto=create-drop`) 처음엔 비어 있고, 행은 장면마다 `persist`로 넣는다. 표 이름은 엔티티 이름을 소문자 · 밑줄로 바꾼 것이다(`Member` → `member`, `SetMember` → `set_member`). 설정은 `SameLab.java` · `boot()`에 있다.

### 5-1. 양방향 연관 — 끝없이 도나

```java
// loop/Team.java · loop/Member.java (생성자 생략)
@Entity @Getter @EqualsAndHashCode @ToString
public class Team {
    @Id @GeneratedValue private Long id;
    private String name;
    @OneToMany(mappedBy = "team") private List<Member> members = new ArrayList<>();
}

@Entity @Getter @EqualsAndHashCode @ToString
public class Member {
    @Id @GeneratedValue private Long id;
    private String name;
    @ManyToOne(fetch = FetchType.LAZY) private Team team;
}
```

```java
// JpaScenes.java · loop() · 일부 (세 줄을 한 줄로)
Team t = new Team("A");  new Member("kim", t);  new Member("lee", t);   // Member 생성자가 t.getMembers().add(this) — 양쪽을 이었다
```

`team.hashCode()`는 `members.hashCode()`를 부르고, 그건 원소마다 `member.hashCode()`를, 그건 다시 `team.hashCode()`를 부를 것 같다.

**예측**: 네 칸을 채운다. ① 정수(또는 문자열) ② `StackOverflowError`

|                                                    | `team.hashCode()` | `team.toString()` |
| -------------------------------------------------- | ----------------- | ----------------- |
| 저장 전 (`members`는 `new ArrayList`)              | ?                 | ?                 |
| DB에서 다시 읽은 뒤 (`members`는 Hibernate 컬렉션) | ?                 | ?                 |

**실험 준비**: `loop`는 위의 `t`(팀 A, 회원 kim · lee)로 (1) 저장 전에 부르고, 저장한 뒤 (2) 새 `EntityManager`에서 `find(Team)`으로 다시 읽어 부른다. 뒷부분은 `members` 타입만 바꾼 같은 모양의 엔티티다. (4)는 `SetTeam` ↔ `SetMember`(`members`가 `Set`, 표 `set_member`), (6)은 `ListTeam` ↔ `ListMember`(`members`가 `@OrderColumn` `List`, 표 `list_member`)이고, 둘 다 회원 kim · lee를 저장한 뒤 다시 읽는다.

**출력 읽는 법**(여기서 처음 나오는 줄): `돌던 메서드:`는 넘쳤을 때 스택 위쪽 60개 중 `hashCode` · `toString` · `equals` 프레임만 이름순으로 모은 것이다(`java.lang` 클래스는 뺌). `SQL select …`는 바로 위 결과 줄을 만드는 동안 Hibernate가 보낸 SQL이고, `SQL N번 · 초기화됐나 …`는 그 개수와 컬렉션 · 프록시가 채워졌는지다.

```bash
# SameLab.java · main() → JpaScenes.java · loop()
./gradlew -q sameLab -Pscenario=loop
```

<details>
<summary>답 펼치기</summary>

```text
## (1) 저장 전 — members 는 new ArrayList, 양쪽을 다 이었다 (kim · lee)
  members 클래스 → ArrayList
  team.hashCode()  → StackOverflowError
      돌던 메서드: ArrayList.hashCode · Member.hashCode · Team.hashCode
  team.toString()  → StackOverflowError
      돌던 메서드: AbstractCollection.toString · Member.toString · Team.toString
## (2) 다시 읽은 뒤 — 새 EntityManager 에서 find(Team)
  members 클래스 → PersistentBag · 초기화됐나 false
  team.hashCode()  → 정수 하나 (예외 없음)
    SQL 0번 · members 초기화됐나 false
  team.toString()  → StackOverflowError
      돌던 메서드: AbstractCollection.toString · Member.toString · PersistentBag.toString · Team.toString
      SQL select m1_0.team_id,m1_0.id,m1_0.name from member m1_0 where m1_0.team_id=?
    SQL 1번
```

저장 전은 둘 다 넘친다. 다시 읽은 뒤에는 **`hashCode`가 정수(SQL 0번)**, `toString`은 SQL 1번으로 채운 뒤 넘친다. 다시 읽은 `members`는 `PersistentBag`(bag: 순서가 없고 중복을 허용하는 `List`, `@OrderColumn`이 없으면 이것이 된다, [Hibernate 6.6 사용자 안내서 원본 Mapping Lists](https://github.com/hibernate/hibernate-orm/blob/6.6.53/documentation/src/main/asciidoc/userguide/chapters/domain/collections.adoc?plain=1#L85))이다. 이 클래스의 `hashCode()`는 **원소를 보지 않고** `Object.hashCode()`를 돌려준다(hibernate-core 6.6.53 바이트코드, [`PersistentBag` 소스](https://github.com/hibernate/hibernate-orm/blob/6.6.53/hibernate-core/src/main/java/org/hibernate/collection/spi/PersistentBag.java#L592)). 그래서 고리가 끊긴다. `equals`도 객체 정체성 비교라서(소스), **따로 읽은 같은 행의 `Team`끼리는 Lombok `equals`가 늘 `false`**다([runbook ⑥ 양방향 연관](runbook.md#-양방향-연관--loop) (7)). `toString`은 컬렉션을 채우고 원소를 돌아서 넘친다. 로그 한 줄(`log.info("{}", team)`)이 SELECT를 보내고 스레드를 넘치게 한다.

</details>

**고리가 끊기는 것은 bag뿐이다.** 같은 시나리오의 뒷부분이다.

```text
## (4) members 가 Set 이면 — 주인 쪽(team)만 채워 저장하고 다시 읽는다
  members 클래스 → PersistentSet · 초기화됐나 false
  team.hashCode()  → ConcurrentModificationException: null
      SQL select m1_0.team_id,m1_0.id,m1_0.name from set_member m1_0 where m1_0.team_id=?
      SQL select m1_0.team_id,m1_0.id,m1_0.name from set_member m1_0 where m1_0.team_id=?
    SQL 2번
## (6) members 가 @OrderColumn List 면 — 저장하고 다시 읽는다
  members 클래스 → PersistentList · 초기화됐나 false
  team.hashCode()  → StackOverflowError
      돌던 메서드: ArrayList.hashCode · ListMember.hashCode · ListTeam.hashCode · PersistentList.hashCode
      SQL select m1_0.team_id,m1_0.members_order,m1_0.id,m1_0.name from list_member m1_0 where m1_0.team_id=?
    SQL 1번 · members 초기화됐나 true
```

`Set`(`PersistentSet`)과 `@OrderColumn` `List`(`PersistentList`)는 `hashCode`에서 컬렉션을 채우고 원소를 본다. `@OrderColumn` `List`는 넘치고, `Set`은 이름이 다른 예외(`ConcurrentModificationException`)라 순환인 줄 알아보기 어렵다. 채우는 도중 같은 컬렉션을 또 채우러 들어간 것으로 읽힌다(SQL 2번에서 본 추론).

규칙: **연관 필드는 `equals` · `hashCode` · `toString` 어디에도 넣지 않는다.** 4절의 `@Include` 방식(`onlyExplicitlyIncluded`)과 `@ToString.Exclude`(또는 `@ToString(onlyExplicitlyIncluded = true)`)로 막는다.

### 5-2. 프록시가 `equals`에 오면

[JPA 5-1](../jpa/concept.md#5-1-지연-로딩은-가짜-객체로-한다)의 가짜 객체(프록시)는 엔티티 클래스를 상속한 클래스다(그래서 엔티티가 `final`이면 못 만든다, [Hibernate 6.6 사용자 안내서 원본 Prefer non-final classes](https://github.com/hibernate/hibernate-orm/blob/6.6.53/documentation/src/main/asciidoc/userguide/chapters/domain/entity.adoc?plain=1#L48)). id만 알고 나머지는 비어 있다가, id 말고 다른 것을 처음 물으면 SELECT를 보낸다.

```java
// proxy/Item.java (생성자 생략)
@Entity @Getter @EqualsAndHashCode      // 생성 코드는 getter 로 읽는다(2절 표)
public class Item { @Id @GeneratedValue private Long id; private String name; }
```

`real`은 다른 `EntityManager`에서 `find`로 읽은 `Item(1, kim)`, `px`는 `getReference(Item.class, 1L)`로 받은 프록시다. `getReference`는 SELECT 없이 id만 든 프록시를 주는 메서드다([Jakarta Persistence 3.1 `EntityManager.getReference`](https://jakarta.ee/specifications/persistence/3.1/apidocs/jakarta.persistence/jakarta/persistence/EntityManager.html), Spring Data의 [`getReferenceById`](https://docs.spring.io/spring-data/jpa/docs/3.5.x/api/org/springframework/data/jpa/repository/JpaRepository.html)). `canEqual`은 `protected`라 같은 패키지의 도우미 `Probe`로 불렀다.

**예측**: 줄마다 새 프록시로 하나씩 한다. 어느 줄에서 SQL이 처음 나갈까?
① `px instanceof Item` ② `px.canEqual(real)` ③ `real.equals(px)` ④ `px.equals(real)`

**실험 준비**: `proxy`는 시작할 때 `Item("kim")` 한 행(id 1)을 저장해 둔다(5-2 끝에서 쓰는 `FieldItem` · `IdeItem`도 `kim` 한 행씩). (1)은 프록시 하나를 살펴보고, (2)는 위 넷과 `hashCode` 비교 하나를 줄마다 새 `EntityManager` · 새 프록시로 해서 SQL 수를 센다. (3)은 `EntityManager`를 닫은 뒤의 비교다.

```bash
# SameLab.java · main() → JpaScenes.java · proxy()
./gradlew -q sameLab -Pscenario=proxy
```

<details>
<summary>답 펼치기</summary>

```text
## (1) getReference(Item.class, 1L) 로 받은 것
  getClass().getName() → proxy.Item$HibernateProxy
  HibernateProxy 인가  → true · 초기화됐나 false
  getId()              → 1
    SQL 0번 · 초기화됐나 false
## (2) real = 다른 EntityManager 에서 find 한 Item(1, kim) · px = 새 프록시 (줄마다 새로)
  px instanceof Item             → true · SQL 0번 · 초기화 안 됨
  px.canEqual(real)              → true · SQL 1번 · 초기화 됨
      SQL select i1_0.id,i1_0.name from item i1_0 where i1_0.id=?
  real.equals(px)                → true · SQL 1번 · 초기화 됨
      SQL select i1_0.id,i1_0.name from item i1_0 where i1_0.id=?
  px.equals(real)                → true · SQL 1번 · 초기화 됨
      SQL select i1_0.id,i1_0.name from item i1_0 where i1_0.id=?
  real.hashCode()==px.hashCode() → true · SQL 1번 · 초기화 됨
      SQL select i1_0.id,i1_0.name from item i1_0 where i1_0.id=?
## (3) 세션이 닫힌 뒤 — em.close() 다음에 real.equals(px)
  real.equals(px)  → LazyInitializationException: Could not initialize proxy [proxy.Item#1] - no session
```

- 프록시 클래스 이름은 `Item$HibernateProxy`다(3번 같음, JPA 5-1의 `Customer$HibernateProxy`와 같은 모양).
- `instanceof`는 통과하고 SQL도 없다(프록시는 `Item`의 자식이다). **`canEqual`이 첫 SQL이다.** `canEqual`도 프록시가 가로채는 보통 메서드라서, 부르는 순간 진짜 엔티티를 읽는다. 결과는 맞게 `true`다.
- 비교 한 번에 SELECT 한 번이다. 프록시 N개를 `Set`에 모으면 N번일 것이다([JPA 5-2 N+1](../jpa/concept.md#5-2-n1--목록-1번--하나씩-n번), 재지 않음).
- 세션(영속성 컨텍스트)이 닫힌 뒤면 `equals`가 `LazyInitializationException`을 던진다([JPA 10-1](../jpa/concept.md#10-1-메모장이-닫힌-뒤-프록시를-건드리면)). OSIV를 끈 앱, `@Async` · 스케줄러 · 배치처럼 트랜잭션 밖에서 비교할 때, 캐시에 담아 둔 엔티티를 다음 요청에서 비교할 때 터진다. Boot 기본은 OSIV가 켜져 있어 컨트롤러에서는 안 터질 때가 많다([JPA 10-2](../jpa/concept.md#10-2-osiv--spring-boot가-기본으로-켜-두는-것)).

</details>

비교하는 모양을 바꾸면 같은 행인데 **"다르다"**가 나온다. IDE가 만든 모양(`IdeItem`, `getClass() != o.getClass()`)은 `real.equals(px) → false`, SQL 0번이다. `Item`과 `Item$HibernateProxy`는 다른 클래스다([runbook ⑦ 프록시](runbook.md#-프록시--proxy) (5)). 필드를 직접 읽는 모양(`FieldItem`, `doNotUseGetters = true`)도 프록시 객체 자신의 빈 필드를 읽어 `false`다(runbook ⑦ 프록시 (4)). 오류가 없어서 찾기 어렵다.

### 5-3. id가 `null`인 새 엔티티끼리

"엔티티는 id로 비교하면 된다"며 id 하나만 넣었다.

```java
// newid/Ticket.java (생성자 생략) + 마지막 줄은 JpaScenes.java · newid() 일부
@Entity @Getter @EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class Ticket {
    @Id @GeneratedValue @EqualsAndHashCode.Include private Long id;
    private String name;
}
Ticket a = new Ticket("kim"), b = new Ticket("lee");   // 아직 persist 전
```

**예측**: `a.equals(b)`는? `hashCode`는 얼마일까(2절의 59와 43으로 계산)? `HashSet`에 둘을 넣으면 size는?

**실험 준비**: `newid`의 표 `ticket`은 빈 채로 시작한다. (1)은 위의 `a` · `b`를 저장하지 않고 비교하고, (2)는 아래 5-4의 장면, (3)은 (2)에서 저장한 행을 프록시와 비교한다(8-2 연습에서 쓴다).

```bash
# SameLab.java · main() → JpaScenes.java · newid()
./gradlew -q sameLab -Pscenario=newid
```

<details>
<summary>답 펼치기</summary>

```text
## (1) persist 전 Ticket 둘 — kim, lee
  a.getId(), b.getId() → null, null
  a.equals(b)          → true
  hashCode             → 102, 102
  HashSet 에 a, b      → size 1 · 남은 이름 [kim]
```

id가 둘 다 `null`이고, Lombok의 `equals`는 `null`끼리 같다고 본다. `hashCode = 59 × 1 + 43 = 102`. 새 티켓 여러 장을 `Set`에 모아 한 번에 저장하는 코드라면 한 장만 남는다.

</details>

### 5-4. `HashSet`에 넣고 저장하면

같은 `newid`의 (2)다. 새 티켓은 `c = new Ticket("kim")`이다.

**예측**: 같은 `Ticket`을 새로 하나 만들어 `HashSet`에 넣고, 그다음 `persist`했다. id가 생긴다. `set.contains(c)`는?

<details>
<summary>답 펼치기</summary>

```text
## (2) HashSet 에 넣고 나서 persist
  set.add(c)   id=null  hashCode=102  칸(16칸)=6
  persist(c)   id=1  hashCode=60  칸(16칸)=12
  set.contains(c)        → false
  set.remove(c)          → false
  set.size()             → 1
  반복으로 찾기(x == c)  → true
```

1-2(넣은 뒤 비교 필드를 바꾸면)와 같은 일이다. `persist`가 id를 채우자 `hashCode`가 `102`에서 `60`(`59 × 1 + 1`)으로 바뀌었다. 칸은 [기초 03 5-1](../basics/03-jvm.md#5-1-hashmap이-한-번-찾을-때--칸--해시--충돌)의 식 `(h ^ h>>>16) & 15`로 6번에서 12번이 됐다. `Set`은 6번 칸에 넣어 두고 12번 칸을 찾는다. 같은 객체가 안에 있는데 `contains`도 `remove`도 실패한다.

(SEQUENCE라서 id는 커밋이 아니라 `persist` 때 정해졌다.)

</details>

---

## 6. 그러면 어떻게 쓰나 — 세 가지를 대 본다

5절의 깨짐을 다시 적으면 넷이다. ① 연관을 돌며 넘침, ② 프록시에서 SQL · 예외 · 오판, ③ 새 엔티티끼리 같음, ④ 저장 뒤 해시가 바뀜(번호는 `fix` 출력이 장면 앞에 찍는 번호다). 세 가지 쓰는 법을 같은 장면에 대 봤다.

세 방법을 엔티티 하나씩에 심었다. A는 `Book`(반대편 `Shelf`와 양방향 연관), B는 `Account`(`email`에 `@NaturalId`), C는 `Memo`다. 클래스는 `fix` 패키지에 있다.

**A. id + 실제 클래스 + 클래스 상수 `hashCode`**

```java
// fix/Book.java · equals() · hashCode() · realClass()
@Override
public final boolean equals(Object o) {
    if (this == o) return true;
    if (o == null) return false;
    if (realClass(this) != realClass(o)) return false;   // 프록시면 진짜 클래스로
    Book other = (Book) o;
    return getId() != null && getId().equals(other.getId()); // id 없으면 '다르다'
}

@Override
public final int hashCode() {
    return realClass(this).hashCode();       // id 와 무관 → 저장 전후로 같다
}

static Class<?> realClass(Object o) {        // 초기화하지 않는다
    return o instanceof HibernateProxy p
            ? p.getHibernateLazyInitializer().getPersistentClass()
            : o.getClass();
}
```

`getHibernateLazyInitializer().getPersistentClass()`는 Hibernate 6.6에 있다(hibernate-core 6.6.53 javap, [`LazyInitializer` 소스](https://github.com/hibernate/hibernate-orm/blob/6.6.53/hibernate-core/src/main/java/org/hibernate/proxy/LazyInitializer.java#L66)). 연관 필드(`@ManyToOne Shelf shelf`)는 어디에도 안 들어가고, `@ToString(onlyExplicitlyIncluded = true)`로 id · 제목만 찍는다.

**B. 비즈니스 키** — 바뀌지 않고 겹치지 않는 값(`@NaturalId email`, [Hibernate 6.6 사용자 안내서 원본 Natural Ids](https://github.com/hibernate/hibernate-orm/blob/6.6.53/documentation/src/main/asciidoc/userguide/chapters/domain/natural_id.adoc))에만 `@EqualsAndHashCode.Include`(Lombok, `onlyExplicitlyIncluded = true`).

**C. 재정의 안 함** — `Object`의 `equals` · `hashCode` 그대로.

**예측**: 세 가지 중 다른 `EntityManager`에서 읽은 **같은 행** 둘을 `equals`로 "같다"고 보지 못하는 것은? 프록시와 비교할 때 SQL이 나가는 것은?

**실험 준비**: `fix`는 엔티티마다 `kim` 한 행(B는 `kim@example.com`)을 저장해 두고 ② ~ ⑥을 차례로 돈다. ⑤ 다른 EM에서 읽은 같은 행 · ⑥ 같은 EM에서 두 번 `find`는 5절에 없던 장면이다. ①은 A에만 있다(`Shelf` s1 ↔ `Book` kim · lee를 잇고, 저장 전과 다시 읽은 뒤에 `shelf`의 `hashCode` · `toString`을 부른다).

```bash
# SameLab.java · main() → JpaScenes.java · fix()
./gradlew -q sameLab -Pscenario=fix
```

<details>
<summary>답 펼치기</summary>

출력([runbook ⑨ 세 가지 쓰는 법](runbook.md#-세-가지-쓰는-법--fix))을 표로 옮겼다. 왼쪽 열의 ① ~ ⑥이 출력 줄 앞의 번호다.

| 장면                                         | A. id 패턴             | B. 비즈니스 키                    | C. 재정의 안 함            |
| -------------------------------------------- | ---------------------- | --------------------------------- | -------------------------- |
| ① 양방향으로 이은 뒤 `hashCode` · `toString` | 예외 없음              | 재지 않음(비교에 연관이 없다)     | 재지 않음(`Object` 그대로) |
| ② `real.equals(프록시)`                      | `true` · SQL 0번       | `true` · **SQL 1번**              | **`false`** · SQL 0번      |
| ② `프록시.equals(real)`                      | `true` · SQL 0번       | `true` · **SQL 1번**              | **`false`** · SQL 0번      |
| ② 세션 닫힌 뒤 `real.equals(프록시)`         | `true`                 | **`LazyInitializationException`** | `false`                    |
| ③ 새 엔티티 둘 `equals` · `HashSet` size     | `false` · 2            | `false` · 2                       | `false` · 2                |
| ④ `HashSet`에 넣고 `persist` → `contains`    | `true`                 | `true`                            | `true`                     |
| ⑤ 다른 EM에서 읽은 같은 행                   | `true`                 | `true`                            | **`false`**                |
| ⑥ 같은 EM에서 두 번 `find`                   | `true` (`==`도 `true`) | `true` (`==`도 `true`)            | `true` (`==`도 `true`)     |

- **A는 ① ~ ⑥을 다 푼다.** 프록시는 초기화 전에 id getter가 오면 SELECT 없이 `getIdentifier()`로 답한다([hibernate-core 6.6.53 소스 `BasicLazyInitializer.invoke`](https://github.com/hibernate/hibernate-orm/blob/6.6.53/hibernate-core/src/main/java/org/hibernate/proxy/pojo/BasicLazyInitializer.java#L55)). `equals` · `hashCode`는 `final`이라 프록시가 덮어쓰지 못해([JLS 8.4.3.3](https://docs.oracle.com/javase/specs/jls/se21/html/jls-8.html#jls-8.4.3.3)) 프록시 객체에서 그대로 돌고, 그 안의 `getId()`만 프록시가 받는다. 그래서 `프록시.equals(real)`도 SQL 0번이다. 그러니 A도 `getId()`로 읽어야 한다(필드로 읽으면 5-2 끝의 `FieldItem`처럼 `false` — 추론). `final`인데도 시작 로그에 경고가 없었고, `org.hibernate`를 DEBUG로 열어도 없었다. 다만 [Jakarta Persistence 3.1 명세 2.1절](https://jakarta.ee/specifications/persistence/3.1/jakarta-persistence-spec-3.1.html#a18)은 엔티티의 메서드를 `final`로 두지 말라고 적는다. Hibernate는 지연 로딩 프록시를 만들 때 접근자(getter · setter)의 `final`만 막고 `equals` · `hashCode`는 보지 않아서 돈다([hibernate-core 6.6.53 소스 `ProxyFactoryHelper`](https://github.com/hibernate/hibernate-orm/blob/6.6.53/hibernate-core/src/main/java/org/hibernate/proxy/pojo/ProxyFactoryHelper.java#L69-L88)). 대가는 **같은 클래스의 엔티티가 전부 한 칸**에 모인다는 것이다(서로 다른 `Book` 둘의 `hashCode`가 같았다). 수만 개면 느려질 수 있다(재지 않음).
- **B는 ②에서 SELECT를 보내고 세션 밖에서 터진다.** Lombok이 `canEqual` · `getEmail()`로 프록시를 연다(5-2 프록시 실험과 같다). 키가 정말 안 바뀌고 겹치지 않을 때만 쓴다.
- **C는 ⑤에서 `false`다.** 같은 EM 안이라면 ⑥처럼 [JPA 4-2](../jpa/concept.md#4-2-1차-캐시--같은-걸-두-번-읽으면)의 1차 캐시가 같은 행을 같은 객체로 주니 `==`로 충분하다. 트랜잭션을 넘겨 들고 다닌 엔티티끼리 비교하거나, 프록시와 비교하면 "다르다"가 나온다. ②의 SQL 0번 · `false`도 같은 `invoke`다. 재정의 안 한 엔티티면 프록시가 `equals`를 직접 받아 `==`로 답한다. MyBatis도 한 트랜잭션 안에서 같은 조회를 다시 하면 같은 객체를 준다([캐시 3-3](../cache/concept.md#3-3-덤--mybatis-1차-캐시)).

</details>

**1년 차 결론: 엔티티의 `equals`는 Lombok에 맡기지 않는다. 재정의하지 않는 것(C)에서 시작하고, 서로 다른 트랜잭션(EM)에서 온 엔티티끼리 비교하거나 그런 엔티티를 한 `Set` · `Map`에 모을 때만 A를 쓴다(⑤ · ②).**

C로 시작하는 이유는 같은 트랜잭션 안에서는 C가 이미 맞기 때문이다(⑥). Hibernate 안내서도 같은 세션 안에서는 같은 행이 같은 객체임을 보장한다며 재정의하지 않는 것을 먼저 권한다([Hibernate 6.6 사용자 안내서 원본 Implementing equals() and hashCode()](https://github.com/hibernate/hibernate-orm/blob/6.6.53/documentation/src/main/asciidoc/userguide/chapters/domain/entity.adoc?plain=1#L236)). ③ · ④의 `Set`도 C로 된다. 비교가 필요한 곳이 생기면 그때 A로 바꾼다. 어느 쪽이든 Lombok `@EqualsAndHashCode` · `@Data`는 엔티티에 붙이지 않는다.

---

## 7. `@Data`를 엔티티에 쓰지 않는 이유 · `lombok.config`

### 7-1. `@Data`가 심는 것

`@Data`는 `@Getter` + `@Setter` + `@RequiredArgsConstructor` + `@ToString` + `@EqualsAndHashCode`다([Lombok `@Data` 문서](https://projectlombok.org/features/Data)). `@Entity @Data`인 `Coupon`(`final Long id`, `final String code`, `String owner`)을 javap로 열면 생성자는 `Coupon(Long, String)` 하나뿐이고, getter 셋 · `setOwner` · `equals` · `canEqual` · `hashCode` · `toString`이 있다([runbook ⑩ 엔티티에 @Data](runbook.md#-엔티티에-data--data) (1)). 하나씩 엔티티와 부딪힌다.

| 구성                            | 엔티티에서                                                                                                                                                                                                                                                                                                                                      | 어디서 봤나                                                                                |
| ------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------ |
| `@EqualsAndHashCode`(모든 필드) | 5-1 ~ 5-4 전부                                                                                                                                                                                                                                                                                                                                  | 5절                                                                                        |
| `@ToString`(모든 필드)          | 연관이면 넘침 + 로그 한 줄이 SELECT. 비밀번호 필드가 있으면 로그에 남는다                                                                                                                                                                                                                                                                       | 5-1, [기초 11 4절](../basics/11-security.md#4-비밀값이-새는-길--tostring--예외-메시지--깃) |
| `@Setter`(모든 필드)            | 아무 데서나 값을 바꾸면 커밋 때 UPDATE가 나간다. 어디서 바꿨는지 찾기 어렵다                                                                                                                                                                                                                                                                    | [JPA 4-3 변경 감지](../jpa/concept.md#4-3-변경-감지--save를-안-불러도-update가-나간다)     |
| `@RequiredArgsConstructor`      | `final` 필드가 있으면 기본 생성자가 없다 → 아래                                                                                                                                                                                                                                                                                                 | 이 절                                                                                      |
| `callSuper = false`             | **`@Data`도 3-1(부모 필드가 빠진다)과 같은 경고를 낸다.** 그런데 엔티티에서는 부모(예: `BaseTimeEntity` — 이 레포에는 없는 이름)의 `createdAt` · `updatedAt`을 **넣는 쪽이 더 위험하다.** 저장 · 수정 때 바뀌어 1-2(넣은 뒤 바뀌어 못 찾음)가 된다(추론). 경고를 `callSuper = true`로 끄지 말고 `@Data`를 뗀다. DTO의 3-1 · 3-2와 다른 이야기다 | runbook ③ 컴파일 경고 (3)                                                                  |

**예측**: `Coupon`에는 기본 생성자가 없다. 앱 시작 · `persist` · 다른 EM에서 `find` 중 어디서 터질까?

**실험 준비**: `data`는 (1) javap로 `Coupon`을 열고, (2) 컨텍스트를 띄우고, (3) 빈 표에 `Coupon(1L, "A100")`을 저장해 커밋하고, (4) 새 `EntityManager`에서 `find`, (5) `getReference`로 읽는다. (2)의 `INFO` 줄은 그 로거 하나만 INFO로 열어 찍힌 것이다(나머지 로그는 WARN 이상).

```bash
# SameLab.java · main() → JpaScenes.java · data()
./gradlew -q sameLab -Pscenario=data
```

<details>
<summary>답 펼치기</summary>

```text
## (2) 컨텍스트 띄우기 (EntityInstantiatorPojoStandard 로그만 INFO 로 연다 — Boot 기본 레벨이 INFO)
INFO  EntityInstantiatorPojoStandard - HHH000182: No default (no-argument) constructor for class: com.example.demo.notes.same.data.Coupon (class must be instantiated by Interceptor)
  → 성공
## (3) persist(new Coupon(1L, "A100")) 후 커밋
  → 성공
## (4) 새 EntityManager 에서 find(Coupon.class, 1L)
  → org.hibernate.InstantiationException: No default constructor for entity 'data.Coupon'
```

**시작도 저장도 되고, 읽을 때 터진다.** 저장은 이미 만든 객체를 쓰니 생성자가 필요 없고, 읽을 때 Hibernate가 빈 객체를 만들 생성자가 없다(엔티티에는 인자 없는 생성자가 있어야 한다, [Jakarta Persistence 3.1 명세 2.1절](https://jakarta.ee/specifications/persistence/3.1/jakarta-persistence-spec-3.1.html#a18) · [Hibernate 6.6 사용자 안내서 원본](https://github.com/hibernate/hibernate-orm/blob/6.6.53/documentation/src/main/asciidoc/userguide/chapters/domain/entity.adoc?plain=1#L64)). 저장만 하는 테스트는 통과한다. 미리 아는 신호는 시작 로그의 `HHH000182` 한 줄이다. INFO라서 Boot 기본 레벨에서는 찍히지만, WARN 이상만 보면 없다. 프록시(`getReference`)는 다른 오류 `HHH000143`(기본 생성자가 없어 프록시를 못 만든다)를 낸다(runbook ⑩ 엔티티에 @Data (5)).

</details>

엔티티에는 `@Getter` + `@NoArgsConstructor(access = AccessLevel.PROTECTED)` + 필요한 것만 `@ToString(onlyExplicitlyIncluded = true)`를 쓰고, `equals`는 6절(C에서 시작, 필요할 때 A)대로 한다. `@Builder`만 붙여도 기본 생성자가 없다(javap: `Built(Long, String)` 하나, runbook ② Lombok이 심는 코드 (11), [Lombok `@Builder` 문서](https://projectlombok.org/features/Builder)). `@NoArgsConstructor(access = PROTECTED)` + `@AllArgsConstructor`를 같이 둔다.

DTO는 `@Data` 대신 **record**([JDK 21 `Record` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Record.html))나 **`@Value`**([Lombok `@Value` 문서](https://projectlombok.org/features/Value))를 쓴다. 둘 다 모든 필드로 `equals` · `hashCode` · `toString`을 만들고 값을 못 바꾼다. `@Value`는 `final` 클래스 · `final` 필드에 `canEqual`이 없다(javap, runbook ② Lombok이 심는 코드 (10) · [runbook ① 약속을 어기면](runbook.md#-약속을-어기면--contract) (5)). `@Data` DTO를 이미 `Set` · `Map` 키로 쓰고 있다면 넣은 뒤 setter를 부르지 않는다(1-2). `toString`에 모든 필드가 들어가는 것은 같다(기초 11 4절).

### 7-2. `lombok.config` — 팀 규칙으로 막기

프로젝트 루트(또는 패키지 폴더)에 `lombok.config`를 두면 그 아래 소스에 적용된다(runbook ③ 컴파일 경고 · lombok.config (5) ~ (7), [Lombok configuration system](https://projectlombok.org/features/configuration)).

```properties
# 설명용 예시 — 실험은 SameLab.java · warn()이 (5) · (6)에서 따로 쓴다
lombok.equalsAndHashCode.callSuper = call
lombok.data.flagUsage = error
```

- `callSuper = call`: 경고 없이 부모의 `equals` · `hashCode`를 부른다. 3-2의 반대 문제(부모에 `equals`가 없으면 늘 `false`)은 그대로 남는다. 기본값은 `warn`(3-1의 경고)이다([Lombok `@EqualsAndHashCode` 문서](https://projectlombok.org/features/EqualsAndHashCode)의 설정 키).
- `data.flagUsage = error`: `@Data`를 쓴 곳이 컴파일 에러 `Use of @Data is flagged according to lombok configuration.`가 된다. 엔티티 패키지 폴더에 두면 7-1의 사고를 컴파일에서 막는다.

---

## 8. 다 했다면 — 점검 표 · 할 수 있다 · PR에서 물어볼 것

### 8-1. "같은 객체" 버그 점검 표

| 증상                                                                                                              | 확인 하나                                                                                                                                                                              | 절                                                                                                                 |
| ----------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------ |
| `HashSet` · `HashMap` · `distinct` · `groupingBy` · `toSet`에서 못 찾는데 `List.contains` · `assertEquals`는 같다 | `hashCode`가 있나. `equals`만 손으로 쓰고 Lombok을 붙였나(경고 `Not generating …`. `@Data`면 `Not generating hashCode: One of equals or hashCode exists.`, runbook ③ 컴파일 경고 (3b)) | 1-1, 2                                                                                                             |
| 넣은 것을 `contains` · `remove`가 못 찾는다, 같은 객체가 두 번                                                    | 넣은 뒤 비교 필드가 바뀌었나. 엔티티면 넣은 뒤 `persist`했나                                                                                                                           | 1-2, 5-4                                                                                                           |
| `JUnit`이 `expected: X@…<같은 글자> but was: X@…<같은 글자>`                                                      | `equals`가 없다                                                                                                                                                                        | 1-1                                                                                                                |
| 값이 다른데 `Set`에서 하나가 사라졌다                                                                             | 부모 필드가 빠졌나(`callSuper`), `@Include`가 빠졌나 · 하나도 없나, id가 둘 다 `null`인가                                                                                              | 3-1, 4, 5-3                                                                                                        |
| 값이 같은데 늘 `false`                                                                                            | 부모에 `equals`가 없는데 `callSuper = true`인가, 프록시와 `getClass()` · 필드로 비교했나                                                                                               | 3-2, 5-2                                                                                                           |
| 같은 행의 엔티티인데 `equals`가 `false`                                                                           | 재정의 안 함(C)인데 다른 트랜잭션에서 왔나. `save()` · `merge()`의 반환값 대신 넘긴 객체를 들고 있나                                                                                   | 6절 표 ⑤(다른 EM에서 읽은 같은 행), [JPA 4-6](../jpa/concept.md#4-6-준영속--트랜잭션-밖에서-고치면-아무-일도-없다) |
| `a.equals(b)`와 `b.equals(a)`가 다르다                                                                            | 상속 + `instanceof`만 쓴 손 `equals`인가(canEqual 없음)                                                                                                                                | 3-3                                                                                                                |
| `toString` · `hashCode`에서 `StackOverflowError`, `hashCode`에서 `ConcurrentModificationException`                | 스택에 두 클래스의 `toString` · `hashCode`가 번갈아 나오나 → delombok으로 연관 필드 확인. jackson `BeanSerializer`가 보이면 다른 문제다(엔티티 대신 DTO로 응답, 재지 않음)             | 5-1                                                                                                                |
| `equals` 한 번에 SELECT, 세션 밖에서 `LazyInitializationException`                                                | Lombok `equals`에 프록시가 왔나                                                                                                                                                        | 5-2                                                                                                                |
| 저장은 되는데 조회에서 `No default constructor for entity`                                                        | `@Data` · `@RequiredArgsConstructor` + `final` 필드, `@Builder`만 붙였나. 미리 아는 신호는 시작 로그 INFO `HHH000182`                                                                  | 7-1                                                                                                                |
| `@Cacheable`이 늘 놓친다, Redis로 바꾸니 예외                                                                     | 키 객체에 `equals` · `toString`이 있나                                                                                                                                                 | [캐시 4-2](../cache/concept.md#4-2-읽는-법) (b1)                                                                   |

어느 줄이든 첫 확인은 같다. **delombok으로 생성 코드를 열어 무엇을 비교하는지 본다**(runbook ② Lombok이 심는 코드의 명령).

### 8-2. 할 수 있다

고친 뒤에는 되돌린다(`git checkout -- src/same`). 직접 해 본 결과는 runbook 맨 끝.

- [ ] **노트를 닫고** `newid/Ticket.java`에서 Lombok `@EqualsAndHashCode`를 지우고 6절 A 패턴(`final equals` · `final hashCode`, 프록시의 실제 클래스)을 직접 쓴다. 프록시 타입은 `HibernateProxy`를 쳐서 자동 완성으로 찾는다. 확인: `newid`의 (1)이 `a.equals(b) → false` · size 2, (2)가 `contains → true` · `remove → true`, (3)이 둘 다 `true` · SQL 0번. **셋 다** 맞아야 한다. `hashCode`를 `Objects.hash(getId())`로 쓰면 (2)가, `getClass()`로 비교하면 (3)이 `false`다. 성공하면 (2)의 "반복으로 찾기"는 `false`다(`remove`로 이미 빠졌다). `hashCode`를 `return 1`로 써도 셋 다 맞는다(A와 같은 대가, 한 칸 몰림).
- [ ] `family/OrderDto.java`의 어노테이션 한 곳을 고친다. 확인: `parent` (1)이 `false` · size 2, `warn` (1)이 진단 0건. `warn`만 보면 안 된다. `callSuper = false`로 적어도 경고는 사라지는데 `parent` (1)은 `true` · size 1 그대로다.
- [ ] `loop/Team.java`의 `members` 필드에 어노테이션 둘을 더해 순환을 끊는다(이번엔 `Team` 쪽만, 4절 `@Exclude` 방식으로). 확인: `loop` (1)의 두 줄이 넘치지 않고, (2)의 `toString`이 SQL 0번. (3)의 SQL 1번은 남는다(`Member`는 여전히 `team`을 비교한다). `@ToString.Exclude`만 붙이면 (1)의 `hashCode`가 여전히 넘친다.
- [ ] 8-1 표의 증상 하나를 골라, 표를 안 보고 "확인 하나"와 그 이유(어느 절의 어떤 실측)를 말한다.
- [ ] `data/Coupon.java`와 `loop/Team.java`가 PR로 왔다고 치고, 파일마다 8-3 표의 질문 둘을 적는다.

### 8-3. PR에서 물어볼 것

| 코드                                                              | 물어볼 것                                                                                                                                                                                       |
| ----------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `equals`나 `hashCode` 하나만 손으로 씀 · 거기에 Lombok도          | 둘 다 있나? 경고 `Not generating …`이 빌드 로그에 있나?(1-1, 2)                                                                                                                                 |
| `Set` · `Map` 키로 쓰는 객체에 `@Setter`                          | 넣은 뒤 비교 필드를 바꾸지 않나?(1-2)                                                                                                                                                           |
| `extends`가 있는 클래스의 `@EqualsAndHashCode` · `@Data`          | `callSuper`를 정했나? `true`라면 부모가 값 `equals`를 갖나?(3-1, 3-2)                                                                                                                           |
| 상속 계층의 손 `equals`(`instanceof`)                             | 대칭이 지켜지나? `canEqual`이나 `final`이 있나?(3-3)                                                                                                                                            |
| `@EqualsAndHashCode(onlyExplicitlyIncluded = true)`               | `@Include`가 정말 붙었나? 빠진 키는 없나?(4)                                                                                                                                                    |
| 엔티티의 `@EqualsAndHashCode` · `@Data` · `@ToString`             | 연관 필드가 들어가지 않나? 프록시와 비교하지 않나? 새 엔티티를 `Set`에 모으지 않나? 6절 C나 A로 바꿀 수 있나?(5, 6)                                                                             |
| 엔티티 `equals`의 `getClass() != o.getClass()` · 필드 직접 비교   | 프록시가 오면 "다르다"가 되지 않나?(5-2)                                                                                                                                                        |
| 엔티티를 담는 `HashSet`에 넣고 나서 `save` · `persist`            | `hashCode`가 id에 기대지 않나?(5-4)                                                                                                                                                             |
| 엔티티의 `final` 필드 · `@RequiredArgsConstructor` · `@Builder`만 | 기본 생성자(`protected`)가 있나? 조회 테스트가 있나?(7-1)                                                                                                                                       |
| 테스트 때문에 엔티티 · DTO에 `equals`를 더함                      | AssertJ `usingRecursiveComparison()`으로 비교하면 되지 않나?([AssertJ 3.27 recursive comparison](https://docs.assertj.dev/assertj-core/3.27/assertions-guide/recursive-comparison/), 재지 않음) |
| `lombok.config`                                                   | 엔티티 패키지에 `lombok.data.flagUsage = error`가 있나? `callSuper = call`이 3-2를 숨기지 않나?(7-2)                                                                                            |

---

## 9. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 머리의 예측 답 맞춰 보기)</summary>

1. **`List.contains` · `assertEquals`만 같다.** `HashSet` · `HashMap`은 `hashCode`로 칸부터 고르니 못 찾는다.
2. **size 1.** `callSuper` 기본이 `false`라 부모 필드가 빠진다. 경고 하나가 유일한 신호다. `callSuper = true`로 고친다(부모도 값 `equals`가 있을 때).
3. **① 정수.** `@OrderColumn` 없는 `List`는 다시 읽으면 `PersistentBag`이고 그 `hashCode`는 원소를 안 본다. 저장 전이거나 `toString`이거나 `Set` · `@OrderColumn` `List`면 터진다.
4. **`canEqual`.** `instanceof`는 SQL 없이 통과한다. 세션 밖이면 그 자리에서 `LazyInitializationException`.
5. **`false`.** `persist`가 id를 채워 `hashCode`가 102 → 60, 칸이 6 → 12로 바뀐다.
6. **조회.** 시작 · 저장은 되고 `find`에서 `InstantiationException: No default constructor`.

그리고 하나 더. **엔티티는 C에서 시작, 다른 트랜잭션의 엔티티끼리 비교 · 모을 때만 A. Lombok은 엔티티에 붙이지 않는다.**

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                                            | 언제 볼까                                                                                                                                                                                                                                                                                                                                                                                                         |
| ------------------------------------------------------------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `of` · `exclude` 속성                                                                | 옛 코드에서 `@EqualsAndHashCode(of = "id")`를 만날 때. 4절의 `@Include` · `@Exclude`와 같은 일을 문자열로 한다([Lombok 문서](https://projectlombok.org/features/EqualsAndHashCode): 1.16.22 전 방식)                                                                                                                                                                                                              |
| `@Include(rank = …)` · `@Include(replaces = …)` · 메서드에 `@Include`                | 비교 순서를 바꾸거나 필드 대신 계산값으로 비교해야 할 때([Lombok 1.18.46 소스](https://github.com/projectlombok/lombok/blob/v1.18.46/src/core/lombok/EqualsAndHashCode.java#L120))                                                                                                                                                                                                                                |
| `cacheStrategy = LAZY`                                                               | 불변 객체의 `hashCode`가 프로파일에 보일 때. 처음 한 번만 계산해 둔다([Lombok 1.18.46 소스](https://github.com/projectlombok/lombok/blob/v1.18.46/src/core/lombok/EqualsAndHashCode.java#L143))                                                                                                                                                                                                                   |
| `BigDecimal`의 `equals`는 자릿수(scale)까지 본다                                     | 금액을 `Set` · `Map` 키로 쓰거나 Lombok `equals`에 금액 필드가 있을 때. `1.0`과 `1.00`이 다르다(재지 않았다, [JDK 21 `BigDecimal` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/math/BigDecimal.html)). `compareTo`로 비교하거나 정규화한다                                                                                                                                             |
| `lombok.config`의 나머지 키(`config.stopBubbling` · `doNotUseGetters` · `flagUsage`) | 팀 설정 파일을 만들 때. [Lombok 문서 "Configuration system"](https://projectlombok.org/features/configuration)                                                                                                                                                                                                                                                                                                    |
| `@lombok.Generated`와 커버리지 제외                                                  | 커버리지 도구(JaCoCo 등) 설정을 맡을 때. 이 버전은 설정 없이도 메서드마다 붙는다(runbook ③ 컴파일 경고 · lombok.config (7), 1.18.34부터 기본, [Lombok 변경 기록](https://github.com/projectlombok/lombok/blob/v1.18.46/doc/changelog.markdown?plain=1#L40))                                                                                                                                                       |
| `Hibernate.getClass` · `getClassLazy`                                                | A 패턴의 `realClass`를 다른 API로 쓰고 싶을 때. `getClass`는 프록시를 **초기화한다**(6.6.53 javadoc · 바이트코드 `getImplementation()` → `initialize()`, [`Hibernate` 소스](https://github.com/hibernate/hibernate-orm/blob/6.6.53/hibernate-core/src/main/java/org/hibernate/Hibernate.java#L240))라 A에는 쓰지 않는다. `getClassLazy`(6.3+)는 초기화를 피하지만 하위 클래스가 있는 엔티티면 초기화한다(javadoc) |
| MyBatis `lazyLoadingEnabled`                                                         | 지연 로딩을 켠 결과 객체를 `Set`에 담거나 로그로 찍을 때. `equals` · `hashCode` · `toString` · `clone` 호출이 지연 속성을 전부 읽는다(3.5.19 `lazyLoadTriggerMethods` 기본값 · 소스, [MyBatis 설정 문서](https://mybatis.org/mybatis-3/configuration.html), 재지 않음)                                                                                                                                            |

**이 노트가 확인하지 못한 것**

- `set.remove`가 실패할 때 `orphanRemoval` · cascade가 어떻게 되는지(재지 않아 뺐다).
- 상속 엔티티에서 A의 `getPersistentClass()`가 부모 타입을 주면 자식 엔티티와 `false`가 될 수 있다(재지 않음).
- A 패턴의 한 칸 몰림이 원소 수에 따라 얼마나 느린지.
- 다른 버전: Lombok 1.18.46 · Hibernate 6.6.53 하나. 옛 Hibernate 5의 프록시 이름 · `PersistentBag.hashCode`, 옛 Lombok의 `@lombok.Generated` 기본값은 보지 않았다.
- 바이트코드 강화(Hibernate enhancement)를 켠 엔티티, MySQL 등 다른 DB, Spring Data의 `save` · `saveAll`을 거친 장면(이 노트는 `EntityManager`를 직접 썼다).
- `@ToString`으로 비밀값이 새는 것은 기초 11의 record 실측에 기댔고 Lombok으로 따로 재지 않았다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 클래스패스 확인 · 확인한 것과 추론
- 관련: [기초 12 어노테이션](../basics/12-annotations.md) · [JPA 성능](../jpa/concept.md) · [캐시](../cache/concept.md)

**이전 / 다음**

- 이전: [시각이 9시간 어긋날 때](../datetime/concept.md) — 색인에서 바로 앞의 JPA 실무 노트
- 다음: [두 번 쓰기와 중복](../dual-write/concept.md) — DB와 브로커, 서로 다른 두 곳에 쓰는 틈
