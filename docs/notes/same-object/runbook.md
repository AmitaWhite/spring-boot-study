# 같은 객체란 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-25에 이 맥에서 얻은 출력이다. 시나리오 열을 3번씩 돌렸고, 세 번의 출력이 바이트 단위로 같았다(`md5`로 비교). 시간을 재는 실험은 없다. `true` · `false`, 개수, 예외 이름, SQL 수만 본다.

## 목차

- [준비](#준비)
- [명령과 옵션](#명령과-옵션)
- [출력 읽는 법](#출력-읽는-법)
- [① 약속을 어기면 — contract](#-약속을-어기면--contract)
- [② Lombok이 심는 코드 — lombok](#-lombok이-심는-코드--lombok)
- [③ 컴파일 경고 · lombok.config — warn](#-컴파일-경고--lombokconfig--warn)
- [④ 부모와 자식 — parent](#-부모와-자식--parent)
- [⑤ 비교할 필드 고르기 — include](#-비교할-필드-고르기--include)
- [⑥ 양방향 연관 — loop](#-양방향-연관--loop)
- [⑦ 프록시 — proxy](#-프록시--proxy)
- [⑧ 새 엔티티 · persist 뒤 해시 — newid](#-새-엔티티--persist-뒤-해시--newid)
- [⑨ 세 가지 쓰는 법 — fix](#-세-가지-쓰는-법--fix)
- [⑩ 엔티티에 @Data — data](#-엔티티에-data--data)
- [클래스패스 확인](#클래스패스-확인)
- [단서 — 확인한 것과 추론](#단서--확인한-것과-추론)
- [직접 해 본 결과(스포일러)](#직접-해-본-결과스포일러)

## 준비

- Docker도 외부 DB도 서버도 필요 없다. JPA 장면(`loop` · `proxy` · `newid` · `fix` · `data`)은 H2 메모리 DB에 웹 없는 작은 Boot 컨텍스트를 띄운다. 맥의 8080은 건드리지 않는다.
- 새로 받은 의존성은 하나다. `org.projectlombok:lombok:1.18.46`(jar 2,045,364바이트 · pom 1,484바이트)을 2026-12-25에 Maven Central에서 Gradle로 받았다(새로 받음). 버전은 Spring Boot 3.5.15가 관리하는 값이다. `sameCompileOnly` · `sameAnnotationProcessor`에만 넣어서 실행 클래스패스에는 없다([클래스패스 확인](#클래스패스-확인)). data-jpa(Hibernate ORM 6.6.53) · h2 · junit-jupiter-api는 캐시에 있던 것이다(`--offline`으로 빌드해 확인). 모두 소스 세트 `same`(`src/same`)에만 넣었다.
- delombok은 받은 lombok jar 안의 명령(`java -jar lombok.jar delombok`)을 쓴다. 따로 받은 것은 없다.
- 명령은 레포 루트(`build.gradle`이 있는 곳)에서 친다. Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙). fish · zsh 모두에서 도는 `env` 형태다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q --offline sameLab -Pscenario=contract
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q sameLab ...`으로 적는다. 한 시나리오는 3 ~ 8초쯤 걸린다.

- 환경: macOS 15.8.3(i5-8259U) · JDK 21.0.10 · Spring Boot 3.5.15 · Hibernate ORM 6.6.53 · Spring Data JPA 3.5.12 · H2 2.3.232 · Lombok 1.18.46 · JUnit Jupiter API 5.12.2.
- **소스를 고친 뒤 첫 실행**에는 출력 맨 위에 Gradle이 다시 컴파일하며 낸 Lombok 경고 4개(`warning: Generating equals/hashCode …` 둘, `warning: Not generating …` 둘)가 찍힌다. `-q`여도 나온다. 아래 출력은 컴파일이 끝난 뒤의 실행이라 그 줄이 없다. 경고 문구 자체는 ③에서 따로 본다.

## 명령과 옵션

| 시나리오 | 노트 | 띄우는 것 | 하는 일 |
| --- | --- | --- | --- |
| `contract` | 1 | 없음 | `equals`만 · 둘 다 안 씀 · 둘 다 Lombok · `@Value`, `distinct` · `groupingBy`, 넣은 뒤 필드를 바꾸면 |
| `lombok` | 2 · 3 · 7 | 없음 · delombok · javap | 생성 코드, 필드 순서, getter, `final`(부모 없음 · 있음), `equals`만 쓴 클래스, 보존 정책, 실행 클래스패스, `@Value`, `@Builder`의 생성자 |
| `warn` | 2 · 3 · 7 · 8 | javac를 따로 부름 | Lombok 경고 문구(`@Data` + `equals`만 포함), `lombok.config` 세 가지 |
| `parent` | 3 | 없음 | `callSuper` 없음 · `true` · 부모에 `equals` 없음, `canEqual` 대칭 |
| `include` | 4 | 없음 | `@Exclude` · `onlyExplicitlyIncluded` · `@Include` 없음 |
| `loop` | 5-1 | Boot + H2 | 양방향 연관의 `hashCode` · `toString`, bag `List` · `Set` · `@OrderColumn List`, 따로 읽은 `Team`끼리 `equals` |
| `proxy` | 5-2 | Boot + H2 | 프록시 클래스 이름, 한 단계씩 SQL 수, 세션 밖, 필드 접근, `getClass()` |
| `newid` | 5-3 · 5-4 · 8-2 | Boot + H2 | id가 `null`인 둘, `HashSet`에 넣고 persist, 다른 EM의 프록시와 비교 |
| `fix` | 6 | Boot + H2 | 세 가지 쓰는 법을 ② ~ ⑥에 대 본다 |
| `data` | 7 | Boot + H2 | `@Data` 엔티티의 메서드, 시작 로그 `HHH000182`(INFO), 기본 생성자 없음 |

앱 설정은 `-Pargs`로 넘긴다. JPA 시나리오가 띄우는 Boot 컨텍스트에 들어간다.

```bash
./gradlew -q sameLab -Pscenario=proxy \
  -Pargs='--logging.level.org.hibernate.SQL=debug'
```

## 출력 읽는 법

```text
## (2) ...                              ← 장면
  a.equals(b)              → true       ← 한 일 → 결과
  team.hashCode()  → StackOverflowError
      돌던 메서드: A.hashCode · B.hashCode   ← 스택 위쪽 60개 중 hashCode · toString ·
                                              equals 만(java.lang 클래스는 뺌), 이름순
      SQL select ...                    ← 바로 위 줄을 만드는 동안 Hibernate 가 보낸 SQL
    SQL 1번 · 초기화됐나 true           ← 위 SQL 의 개수, 프록시 · 컬렉션이 채워졌나
  → LazyInitializationException: ...   ← 예외 이름: 메시지 첫 줄
```

- SQL 줄은 모아 두었다가 **그 SQL을 낸 결과 줄 바로 아래**에 들여 찍는다.
- "돌던 메서드"에서 이름순 · `java.lang` 제외는 넘친 자리(맨 위 프레임)가 실행마다 달라서다(예: `Long.hashCode`가 끼었다 빠졌다).
- 패키지 이름 `com.example.demo.notes.same.`는 지워 찍는다(`contract.NoEq`, `proxy.Item`). javap 출력 안의 이름은 그대로다.
- 객체마다 다른 16진수 해시(`NoEq@1b2c3d`)는 `@…`로 바꿔 찍는다.
- 로그는 WARN 이상만, 스택 트레이스 없이(`%nopex`) 찍는다. ⑩ (2)만 로거 하나를 INFO로 연다.

## ① 약속을 어기면 — contract

concept 1절.

```bash
./gradlew -q sameLab -Pscenario=contract
```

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
## (2) 둘 다 안 씀 — NoEq("kim") 두 개 (toString 만 Lombok)
  a.equals(b)              → false
  a.hashCode() == b.hash…  → false
  List.contains(b)         → false
  HashSet.contains(b)      → false
  HashSet 에 a, b 를 넣으면 → size 2
  HashMap.get(b)           → null
  stream().distinct()      → 2개
  groupingBy(x -> x)       → 묶음 2개
  assertEquals(a, b)       → 실패
    expected: contract.NoEq@…<NoEq(name=kim)> but was: contract.NoEq@…<NoEq(name=kim)>
## (3) 둘 다 Lombok — Both("kim") 두 개
  a.equals(b)              → true
  a.hashCode() == b.hash…  → true
  List.contains(b)         → true
  HashSet.contains(b)      → true
  HashSet 에 a, b 를 넣으면 → size 1
  HashMap.get(b)           → 주문 1
  stream().distinct()      → 1개
  groupingBy(x -> x)       → 묶음 1개
  assertEquals(a, b)       → 통과
## (4) HashSet 에 넣은 뒤 비교 필드를 바꾸면 — Mutable (Lombok)
  set.add(m)  name=kim  hashCode=106250  칸(16칸)=11
  m.setName("lee")      hashCode=107079  칸(16칸)=6
  set.contains(m)          → false
  set.remove(m)            → false
  set.size()               → 1
  반복으로 찾기(x == m)    → true
  set.add(m) 한 번 더      → true · size 2
## (5) @Value — ValueDto(1, "kim") 두 개
  a.equals(b)              → true
  a.hashCode() == b.hash…  → true
  List.contains(b)         → true
  HashSet.contains(b)      → true
  HashSet 에 a, b 를 넣으면 → size 1
  HashMap.get(b)           → 주문 1
  stream().distinct()      → 1개
  groupingBy(x -> x)       → 묶음 1개
  assertEquals(a, b)       → 통과
```

- (1)의 `HashSet.contains`가 `false`인 것은 두 객체의 `hashCode`(객체마다 다른 값)가 달라서다. 우연히 같으면 `true`가 될 수 있지만 3번 모두 `false`였다.
- (4)의 `hashCode`는 Lombok 식 `59 × 1 + "kim".hashCode()`다. 칸은 기초 03 5-1의 `(h ^ h>>>16) & 15`.
- (4)의 마지막 줄은 **같은 객체가 두 번** 들어간 것이다.
- `distinct`는 `Stream.of(a, b).distinct().count()`, `groupingBy`는 `collect(groupingBy(x -> x)).size()`다. `HashSet`과 같은 답이 나온다.
- (5) `@Value`는 (3)과 같은 답이다. 클래스 모양은 ② (10).

## ② Lombok이 심는 코드 — lombok

concept 2 · 3절.

```bash
./gradlew -q sameLab -Pscenario=lombok
```

```text
## (1) delombok — gen/Plain.java (getter 없음 · name 다음 age 순서로 적음)
  /**
   * 2절. getter 가 없는 클래스. 필드 순서: 참조형 name 을 먼저, 기본형 age 를 뒤에 적었다.
   */
  public class Plain {
      private String name;
      private int age;
      private transient String cache; // transient
      private static int count; // static
  
      public Plain(String name, int age) {
          this.name = name;
          this.age = age;
      }
  
      @java.lang.Override
      @java.lang.SuppressWarnings("all")
      @lombok.Generated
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
  
      @java.lang.SuppressWarnings("all")
      @lombok.Generated
      protected boolean canEqual(final java.lang.Object other) {
          return other instanceof Plain;
      }
  
      @java.lang.Override
      @java.lang.SuppressWarnings("all")
      @lombok.Generated
      public int hashCode() {
          final int PRIME = 59;
          int result = 1;
          result = result * PRIME + this.age;
          final java.lang.Object $name = this.name;
          result = result * PRIME + ($name == null ? 43 : $name.hashCode());
          return result;
      }
  }
## (2) delombok — gen/WithGetter.java 에서 getName() · getAge() 를 부르는 줄만
          if (this.getAge() != other.getAge()) return false;
          final java.lang.Object this$name = this.getName();
          final java.lang.Object other$name = other.getName();
          result = result * PRIME + this.getAge();
          final java.lang.Object $name = this.getName();
## (3) delombok — gen/FinalOne.java (final 클래스) 의 메서드 선언만
      public FinalOne(String name) {
      public boolean equals(final java.lang.Object o) {
      public int hashCode() {
## (4) delombok — gen/EqualsOnly.java (equals 를 손으로 씀) 의 메서드 선언만
      public EqualsOnly(String name) {
      public boolean equals(Object o) {
## (5) 컴파일된 Plain.class — javap -p
  Compiled from "Plain.java"
  public class com.example.demo.notes.same.gen.Plain {
    private java.lang.String name;
    private int age;
    private transient java.lang.String cache;
    private static int count;
    public com.example.demo.notes.same.gen.Plain(java.lang.String, int);
    public boolean equals(java.lang.Object);
    protected boolean canEqual(java.lang.Object);
    public int hashCode();
  }
  javap -v 에 EqualsAndHashCode 가 나오는 줄 → 0개
  메서드에 붙은 lombok.Generated (RuntimeInvisibleAnnotations) → 3개
## (6) lombok.jar 안의 어노테이션 — 보존 정책(javap -v)
  lombok.EqualsAndHashCode   → SOURCE
  lombok.Getter              → SOURCE
  lombok.Data                → SOURCE
  lombok.ToString            → SOURCE
  lombok.NonNull             → CLASS
  lombok.Generated           → CLASS
## (7) 실행 클래스패스에 lombok 이 있나
  java.class.path 에서 이름에 lombok 이 든 항목 → 0개
  Class.forName("lombok.EqualsAndHashCode") → ClassNotFoundException
  new Plain("kim", 1).equals(new Plain("kim", 1)) → true
## (8) delombok — family/OrderDtoCall.java (callSuper = true) 에서 super 를 부르는 줄
  if (!super.equals(o)) return false;
  int result = super.hashCode();
## (9) delombok — gen/FinalChild.java (final 이지만 Plain 을 상속) 의 메서드 선언만
      public FinalChild(String name, int age, String tag) {
      public boolean equals(final java.lang.Object o) {
      protected boolean canEqual(final java.lang.Object other) {
      public int hashCode() {
## (10) @Value ValueDto — javap -p
  Compiled from "ValueDto.java"
  public final class com.example.demo.notes.same.contract.ValueDto {
    private final java.lang.Long id;
    private final java.lang.String name;
    public com.example.demo.notes.same.contract.ValueDto(java.lang.Long, java.lang.String);
    public java.lang.Long getId();
    public java.lang.String getName();
    public boolean equals(java.lang.Object);
    public int hashCode();
    public java.lang.String toString();
  }
## (11) @Builder 만 붙인 Built 의 생성자 — javap -p 에서 생성자 줄만
  com.example.demo.notes.same.gen.Built(java.lang.Long, java.lang.String);
```

- (1)은 delombok 출력 그대로다(`package` · `import` 줄만 뺐다). `@lombok.Generated`는 7절 `addLombokGeneratedAnnotation`의 기본값 때문에 붙는다(③ (7)).
- (1)에서 **`age`(기본형)를 `name`보다 먼저 비교**한다. 소스에는 `name`을 먼저 적었다.
- (3)에 `canEqual`이 없다. (9)는 `final`인데 부모(`Plain`)가 있어서 `canEqual`이 **있다.** `final` + 부모가 `Object`일 때만 빠진다.
- (4)에는 손으로 쓴 `equals`만 있고 `hashCode`가 없다.
- (10) `@Value`는 `final` 클래스 · `final` 필드이고 `canEqual`이 없다. (11) `@Builder`만 붙이면 생성자는 모든 필드를 받는 것 하나(패키지 접근)이고 기본 생성자가 없다.
- (6)은 lombok.jar 안 클래스의 `RuntimeVisibleAnnotations`에서 `Retention` 값을 읽었다.
- delombok을 직접 돌리려면(이 레포의 lombok jar 경로는 아래 명령으로 찾는다):

```bash
find ~/.gradle/caches/modules-2 -name 'lombok-1.18.46.jar'
java -jar <위 경로> delombok -p \
  src/same/java/com/example/demo/notes/same/gen/Plain.java
```

## ③ 컴파일 경고 · lombok.config — warn

concept 2 · 3 · 7절. Gradle 컴파일과 따로, javac를 같은 JVM에서 다시 불러 진단(경고 · 에러)을 모은다. 클래스패스는 실행 클래스패스 + lombok jar, 프로세서 경로는 lombok jar다. (5) ~ (7)은 파일을 `build/same-work/` 아래로 복사하고 그 옆에 `lombok.config`(맨 위 줄 `config.stopBubbling = true` + 적은 줄)를 둔다.

```bash
./gradlew -q sameLab -Pscenario=warn
```

```text
## (0) 위로 올라가며 lombok.config 찾기 (src/same/java 의 패키지 폴더부터)
  찾은 lombok.config → 0개
## (1) callSuper 를 안 적은 OrderDto (부모 BaseDto)
  WARNING OrderDto.java:8 — Generating equals/hashCode implementation but without a call to superclass, even though this class does not extend java.lang.Object. If this is intentional, add '@EqualsAndHashCode(callSuper=false)' to your type.
## (2) equals 만 손으로 쓰고 @EqualsAndHashCode 를 붙인 EqualsOnly
  WARNING EqualsOnly.java:7 — Not generating equals and hashCode: A method with one of those names already exists. (Either both or none of these methods will be generated).
## (3) 자식 클래스에 @Data — DataChild (부모 BaseDto)
  WARNING DataChild.java:6 — Generating equals/hashCode implementation but without a call to superclass, even though this class does not extend java.lang.Object. If this is intentional, add '@EqualsAndHashCode(callSuper=false)' to your type.
## (3b) @Data 인데 equals 만 손으로 쓴 DataEqualsOnly
  WARNING DataEqualsOnly.java:7 — Not generating hashCode: One of equals or hashCode exists. You should either write both of these or none of these (in the latter case, lombok generates them).
  delombok 의 메서드 선언: public boolean equals(Object o) · public DataEqualsOnly() · public String getName() · public void setName(final String name) · public java.lang.String toString()
## (4) 자식 클래스에 @EqualsAndHashCode(callSuper = true) — OrderDtoCall
  진단 0건 (경고 · 에러 없음)
## (5) lombok.config: lombok.equalsAndHashCode.callSuper = <값>  + OrderDto
  warn → 진단 1건 · BaseDto.equals 호출 없음 · BaseDto.hashCode 호출 없음
  skip → 진단 0건 · BaseDto.equals 호출 없음 · BaseDto.hashCode 호출 없음
  call → 진단 0건 · BaseDto.equals 호출 있음 · BaseDto.hashCode 호출 있음
## (6) lombok.config: lombok.data.flagUsage = error  + DataChild
  ERROR DataChild.java:6 — Use of @Data is flagged according to lombok configuration.
  WARNING DataChild.java:6 — Generating equals/hashCode implementation but without a call to superclass, even though this class does not extend java.lang.Object. If this is intentional, add '@EqualsAndHashCode(callSuper=false)' to your type.
  → 컴파일 실패
## (7) @lombok.Generated 가 .class 에 남나 — lombok.addLombokGeneratedAnnotation
  (설정 없음)      → 진단 0건 · 메서드에 붙은 lombok.Generated 3개
  false        → 진단 0건 · 메서드에 붙은 lombok.Generated 0개
  true         → 진단 0건 · 메서드에 붙은 lombok.Generated 3개
```

- (0): 소스 폴더부터 위로 `lombok.config`가 하나도 없다. 그래서 (1) ~ (4)는 Lombok 기본값이다.
- (3): **`@Data`도 자식 클래스에서 같은 경고를 낸다.**
- (3b): `@Data`에 `equals`만 손으로 쓰면 문구가 (2)와 다르다(`Not generating hashCode: …`). `@Data`의 나머지(getter · setter · `toString` · 생성자)는 그대로 만든다.
- (5): 설정 없음(1)과 `warn`이 같다. `skip`은 경고도 없이 부모를 안 부른다.
- (7): 설정이 없으면 `@lombok.Generated`가 **붙는다.** `false`로 꺼야 없어진다.
- Gradle로 컴파일할 때도 (1) ~ (3b)의 경고가 같은 문구로 나온다(`./gradlew compileSameJava`, 소스를 고친 뒤 첫 번).

## ④ 부모와 자식 — parent

concept 3절.

```bash
./gradlew -q sameLab -Pscenario=parent
```

```text
## (1) callSuper 를 안 적은 OrderDto — 부모 필드 createdBy 는?
  a = OrderDto(createdBy=kim, orderId=1)
  b = OrderDto(createdBy=lee, orderId=1)
  a.equals(b) → true
  HashSet 에 a, b → size 1 · 남은 createdBy [kim]
## (2) callSuper = true 인 OrderDtoCall
  (kim,1).equals((lee,1)) → false
  (kim,1).equals((kim,1)) → true
  HashSet 에 (kim,1), (lee,1) → size 2
## (3) 부모에 equals 가 없는데 callSuper = true — NoEqChild
  x = (kim,1), y = (kim,1)  — 값이 똑같다
  x.equals(y) → false
  x.equals(x) → true
  HashSet 에 x, y → size 2
## (4) Point / ColorPoint — Lombok (canEqual 있음)
  p = Point(1,2), cp = ColorPoint(1,2,red)
  p.equals(cp) → false
  cp.equals(p) → false
## (5) HandPoint / HandPoint.Color — 손으로 쓴 instanceof equals (canEqual 없음)
  p.equals(cp) → true
  cp.equals(p) → false
  List.of(p).contains(cp) → false   (contains 는 cp.equals(p) 를 부른다)
  List.of(cp).contains(p) → true
```

- (1)의 `HashSet`은 넣은 순서를 지키는 `LinkedHashSet`이다. 먼저 넣은 `kim`이 남고 `lee`가 버려졌다.
- (5)의 `List.contains(x)`는 안에서 `x.equals(원소)`를 부른다(`ArrayList.indexOf`).

## ⑤ 비교할 필드 고르기 — include

concept 4절.

```bash
./gradlew -q sameLab -Pscenario=include
```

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

- (3)은 컴파일 경고도 없었다(Gradle 컴파일 경고는 ③의 셋뿐).

## ⑥ 양방향 연관 — loop

concept 5-1. `Team`(`@OneToMany(mappedBy = "team") List<Member>`) ↔ `Member`(`@ManyToOne(fetch = LAZY) Team`), 둘 다 `@Getter @EqualsAndHashCode @ToString`. `SetTeam` ↔ `SetMember`는 컬렉션만 `Set`, `ListTeam` ↔ `ListMember`는 `List`에 `@OrderColumn`만 더했다.

```bash
./gradlew -q sameLab -Pscenario=loop
```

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
## (3) 다시 읽은 뒤 — 새 EntityManager 에서 find(Member), team 은 프록시
  member.getTeam() 프록시인가 → true · 초기화됐나 false
  member.hashCode()  → 정수 하나 (예외 없음)
      SQL select t1_0.id,t1_0.name from team t1_0 where t1_0.id=?
    SQL 1번 · team 초기화됐나 true
## (4) members 가 Set 이면 — 주인 쪽(team)만 채워 저장하고 다시 읽는다
  members 클래스 → PersistentSet · 초기화됐나 false
  team.hashCode()  → ConcurrentModificationException: null
      SQL select m1_0.team_id,m1_0.id,m1_0.name from set_member m1_0 where m1_0.team_id=?
      SQL select m1_0.team_id,m1_0.id,m1_0.name from set_member m1_0 where m1_0.team_id=?
    SQL 2번
## (5) Set 이고 저장 전 — kim 을 넣은 뒤 lee 를 members 에 add
  members.add(lee)  → StackOverflowError
      돌던 메서드: AbstractSet.hashCode · SetMember.hashCode · SetTeam.hashCode
## (6) members 가 @OrderColumn List 면 — 저장하고 다시 읽는다
  members 클래스 → PersistentList · 초기화됐나 false
  team.hashCode()  → StackOverflowError
      돌던 메서드: ArrayList.hashCode · ListMember.hashCode · ListTeam.hashCode · PersistentList.hashCode
      SQL select m1_0.team_id,m1_0.members_order,m1_0.id,m1_0.name from list_member m1_0 where m1_0.team_id=?
    SQL 1번 · members 초기화됐나 true
## (7) 같은 행의 Team 을 EntityManager 둘에서 따로 읽어 equals (List · bag)
  id · name 같나 → true
  r1.equals(r2)  → false
  r1.getMembers().equals(r2.getMembers()) → false
```

- (2) `PersistentBag.hashCode()`는 원소를 보지 않는다. hibernate-core 6.6.53의 `javap -c org.hibernate.collection.spi.PersistentBag`에서 `hashCode`는 `Object.hashCode`를 부르고 끝난다. 그래서 SQL도 0번이다.
- (2) `toString`은 컬렉션을 채우고(SQL 1번) 원소를 돈다.
- (4) `PersistentSet.hashCode()`는 컬렉션을 채운다(`read()`). 채우면서 원소를 `HashSet`에 넣을 때 `SetMember.hashCode` → `SetTeam.hashCode` → 같은 컬렉션을 또 채우러 들어가(SQL 2번째) 바깥 쪽이 돌던 목록이 바뀐 것으로 읽힌다(SQL 2번에서 본 추론). 예외는 `PersistentSet.injectLoadedState`에서 났다. 스택은 아래처럼 찍는다(실행 JVM에 `same.trace`가 넘어가도록 `JAVA_TOOL_OPTIONS`를 쓴다. 맨 위에 `Picked up JAVA_TOOL_OPTIONS` 줄이 붙는다).

```bash
env JAVA_TOOL_OPTIONS=-Dsame.trace=true ./gradlew -q sameLab -Pscenario=loop
```
- (5)는 저장 전이다. 두 번째 `add`가 첫 원소의 `hashCode`를 계산하다 넘친다.
- (6) `@OrderColumn`이 있으면 `PersistentList`다. `hashCode`가 컬렉션을 채우고(SQL 1번) 원소를 돌아 넘친다. 다시 읽은 뒤에도 넘치지 않는 것은 bag(`@OrderColumn` 없는 `List`)뿐이다.
- (7) `PersistentBag.equals`도 `Object.equals`(객체 정체성)를 부른다(hibernate-core 소스 `PersistentBag.equals`). 그래서 id · name이 같아도 `members` 비교에서 갈려 Lombok `equals`가 `false`다.

## ⑦ 프록시 — proxy

concept 5-2. `real`은 다른 `EntityManager`에서 `find`로 읽은 진짜 엔티티, `px`는 줄마다 새 `EntityManager`에서 `getReference`로 받은 프록시다.

```bash
./gradlew -q sameLab -Pscenario=proxy
```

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
## (4) doNotUseGetters = true — FieldItem (생성 코드가 필드를 직접 읽는다)
  real.equals(px) → false
      SQL select fi1_0.id,fi1_0.name from field_item fi1_0 where fi1_0.id=?
    SQL 1번 · 초기화됐나 true
  프록시 객체 자신의 필드 → id=null, name=null
  px.getId(), px.getName() → 1, kim
## (5) IDE 모양 getClass() 비교 — IdeItem
  real.equals(px) → false
    SQL 0번
  real.getClass() == px.getClass() → false
```

- (1) 클래스 이름 끝에 무작위 글자가 **없다.** 3번 모두 `Item$HibernateProxy`였다. JPA 노트 5-1의 `Customer$HibernateProxy`와 같은 모양이다.
- (2) `canEqual`을 부르는 순간 SQL이 나가고 초기화된다. `instanceof`만으로는 안 나간다.
- (4) 프록시 객체 **자신의** 필드는 비어 있다(리플렉션으로 읽음). 값은 프록시가 대신하는 진짜 엔티티에 있고, getter는 거기로 넘어간다.

## ⑧ 새 엔티티 · persist 뒤 해시 — newid

concept 5-3 · 5-4 · 8-2. `Ticket`은 `@EqualsAndHashCode(onlyExplicitlyIncluded = true)` + id에 `@Include`, `@GeneratedValue`(H2에서 SEQUENCE)다. 8-2 ①에서 이 파일을 고친다.

```bash
./gradlew -q sameLab -Pscenario=newid
```

```text
## (1) persist 전 Ticket 둘 — kim, lee
  a.getId(), b.getId() → null, null
  a.equals(b)          → true
  hashCode             → 102, 102
  HashSet 에 a, b      → size 1 · 남은 이름 [kim]
## (2) HashSet 에 넣고 나서 persist
  set.add(c)   id=null  hashCode=102  칸(16칸)=6
  persist(c)   id=1  hashCode=60  칸(16칸)=12
  set.contains(c)        → false
  set.remove(c)          → false
  set.size()             → 1
  반복으로 찾기(x == c)  → true
## (3) real = 다른 EntityManager 에서 find 한 Ticket(1) · px = 새 EntityManager 의 getReference
  real.equals(px) → true · SQL 1번
      SQL select t1_0.id,t1_0.name from ticket t1_0 where t1_0.id=?
  px.equals(real) → true · SQL 1번
      SQL select t1_0.id,t1_0.name from ticket t1_0 where t1_0.id=?
```

- `102 = 59 × 1 + 43`(id가 `null`이면 43), `60 = 59 × 1 + 1`. 칸은 `(h ^ h>>>16) & 15`.
- SEQUENCE라 id는 `persist` 때 정해진다(커밋 전, 위 출력의 `persist(c)` 줄).
- (3)은 고치기 전에도 `true`다. Lombok `equals`가 `canEqual`에서 프록시를 초기화해서(⑦ (2)) SQL 1번이다. 8-2 ①의 A 패턴이면 SQL 0번이 된다.

## ⑨ 세 가지 쓰는 법 — fix

concept 6절. A `Book` · `Shelf`(id + 프록시의 실제 클래스 + 클래스 상수 `hashCode`, `equals` · `hashCode`는 `final`), B `Account`(`@NaturalId email`에 `@EqualsAndHashCode.Include`), C `Memo`(재정의 안 함). "real"은 다른 `EntityManager`에서 읽은 것, "프록시"는 새 `EntityManager`의 `getReference`다.

```bash
./gradlew -q sameLab -Pscenario=fix
```

```text
## A ① 연관 — Shelf ↔ Book 양쪽을 이었다 (id 패턴, @ToString 은 id · 이름만)
  저장 전 shelf.hashCode()  → 정수 하나 (예외 없음)
  저장 전 shelf.toString()  → Shelf(id=null, name=s1)
  다시 읽은 뒤 shelf.hashCode()  → 정수 하나 (예외 없음)
  다시 읽은 뒤 shelf.toString()  → Shelf(id=1, name=s1)
    SQL 0번
## A. Book — id + 실제 클래스 + 클래스 상수 hashCode
  ② real.equals(프록시)          → true · SQL 0번
  ② 프록시.equals(real)          → true · SQL 0번
  ② 세션 닫힌 뒤 real.equals(프록시) → true
  ③ 새 엔티티 둘 a.equals(b)     → false · HashSet size 2
  ④ add 뒤 persist, contains     → true
  ⑤ 다른 EM 에서 읽은 같은 행     → equals true · == false
  ⑥ 같은 EM 에서 두 번 find      → equals true · == true
## B. Account — @NaturalId email 하나만 (Lombok @Include)
  ② real.equals(프록시)          → true · SQL 1번
      SQL select a1_0.id,a1_0.email,a1_0.nickname from account a1_0 where a1_0.id=?
  ② 프록시.equals(real)          → true · SQL 1번
      SQL select a1_0.id,a1_0.email,a1_0.nickname from account a1_0 where a1_0.id=?
  ② 세션 닫힌 뒤 real.equals(프록시) → LazyInitializationException: Could not initialize proxy [fix.Account#1] - no session
  ③ 새 엔티티 둘 a.equals(b)     → false · HashSet size 2
  ④ add 뒤 persist, contains     → true
  ⑤ 다른 EM 에서 읽은 같은 행     → equals true · == false
  ⑥ 같은 EM 에서 두 번 find      → equals true · == true
## C. Memo — 재정의 안 함 (Object 그대로)
  ② real.equals(프록시)          → false · SQL 0번
  ② 프록시.equals(real)          → false · SQL 0번
  ② 세션 닫힌 뒤 real.equals(프록시) → false
  ③ 새 엔티티 둘 a.equals(b)     → false · HashSet size 2
  ④ add 뒤 persist, contains     → true
  ⑤ 다른 EM 에서 읽은 같은 행     → equals false · == false
  ⑥ 같은 EM 에서 두 번 find      → equals true · == true
## A 의 비용 — 서로 다른 Book 둘의 hashCode
  같나 → true (클래스마다 상수 하나)
```

- A의 ①: `Shelf` ↔ `Book`을 양쪽 다 이었는데 예외가 없다. `equals` · `hashCode` · `toString`이 연관 필드를 안 본다.
- A의 ②: `getHibernateLazyInitializer().getPersistentClass()`는 hibernate-core 6.6.53에 있다(`javap org.hibernate.proxy.LazyInitializer`). 프록시에서도 SQL 0번이다. `final` 메서드인데도 시작 로그에 경고가 없었다. `-Pargs='--logging.level.org.hibernate=debug'`로 열어도 WARN · ERROR는 0줄이고, `Initializing proxy` DEBUG 줄은 B의 `Account`에만 나왔다(2줄).
- A의 `hashCode` 값(`Class.hashCode()`)은 실행마다 다르다. 그래서 값 대신 "같나"만 찍었다.

## ⑩ 엔티티에 @Data — data

concept 7절. `Coupon`은 `@Entity @Data`, `@Id private final Long id`, `private final String code`, `private String owner`.

```bash
./gradlew -q sameLab -Pscenario=data
```

```text
## (1) @Data 엔티티 Coupon 이 가진 것 — javap -p
  Compiled from "Coupon.java"
  public class data.Coupon {
    private final java.lang.Long id;
    private final java.lang.String code;
    private java.lang.String owner;
    public data.Coupon(java.lang.Long, java.lang.String);
    public java.lang.Long getId();
    public java.lang.String getCode();
    public java.lang.String getOwner();
    public void setOwner(java.lang.String);
    public boolean equals(java.lang.Object);
    protected boolean canEqual(java.lang.Object);
    public int hashCode();
    public java.lang.String toString();
  }
## (2) 컨텍스트 띄우기 (EntityInstantiatorPojoStandard 로그만 INFO 로 연다 — Boot 기본 레벨이 INFO)
INFO  EntityInstantiatorPojoStandard - HHH000182: No default (no-argument) constructor for class: com.example.demo.notes.same.data.Coupon (class must be instantiated by Interceptor)
  → 성공
## (3) persist(new Coupon(1L, "A100")) 후 커밋
  → 성공
## (4) 새 EntityManager 에서 find(Coupon.class, 1L)
  → org.hibernate.InstantiationException: No default constructor for entity 'data.Coupon'
## (5) 새 EntityManager 에서 getReference(Coupon.class, 1L).getCode()
ERROR ByteBuddyProxyFactory - HHH000143: Bytecode enhancement failed because no public, protected or package-private default constructor was found for entity: com.example.demo.notes.same.data.Coupon. Private constructors don't work with runtime proxies
  → org.hibernate.HibernateException: HHH000143: Bytecode enhancement failed because no public, protected or package-private default constructor was found for entity: data.Coupon. Private constructors don't work with runtime proxies
      원인 java.lang.NoSuchMethodException: data.Coupon$HibernateProxy.<init>()
```

- 시작도, 저장도 된다. **읽을 때** 터진다.
- 기본 생성자가 없다는 신호는 WARN 이상에는 없다. Boot 기본 레벨(INFO)에서는 시작 때 `HHH000182` 한 줄이 나온다. (2)는 그 로거(`EntityInstantiatorPojoStandard`)만 INFO로 열어 그 줄을 보였다. `-Pargs='--logging.level.org.hibernate=info'`로 `org.hibernate` 전체를 열면 같은 줄이 다른 INFO 줄(`HHH000412` 버전 등) 사이에 나온다.

## 클래스패스 확인

```bash
./gradlew -q dependencies --configuration sameRuntimeClasspath \
  | grep -c lombok
./gradlew -q dependencies --configuration sameCompileClasspath \
  | grep lombok
```

```text
0
+--- org.projectlombok:lombok -> 1.18.46
```

- 레포 앱(`main`)의 실행 클래스패스에는 `build/classes/java/main` · `build/resources/main`만 있고 `build/classes/java/same`과 lombok은 없다(Gradle 초기화 스크립트로 `sourceSets.main.runtimeClasspath`를 찍어 확인). `test`도 같다. 그래서 `same` 패키지의 `@Entity` · `*Jpa` 설정은 `DemoApplication`의 컴포넌트 스캔 · 엔티티 스캔에 잡히지 않는다.
- `same`의 실행 클래스패스에는 `main` 출력이 없다. 각 `*Jpa`는 `@SpringBootConfiguration @EnableAutoConfiguration`만 있고 `@ComponentScan`이 없어서, 엔티티 찾기가 그 패키지(`…same.loop` 등) 안에서만 된다.

## 단서 — 확인한 것과 추론

| 노트의 문장 | 근거 |
| --- | --- |
| `equals`만 재정의하면 `List.contains` · `assertEquals`는 같다, `HashSet` · `HashMap` · `distinct` · `groupingBy`는 못 찾는다 | 실측(①) |
| `Collectors.toSet()`은 `HashSet`에 모은다 | JDK 21 바이트코드(`javap -v java.util.stream.Collectors`, `HashSet."<init>"`) |
| `@Value`는 `final` · `canEqual` 없음, 값이 같으면 하나 | 실측(② (10) · ① (5)) |
| 넣은 뒤 비교 필드를 바꾸면 `contains` · `remove`가 `false`, 같은 객체가 두 번 들어간다 | 실측(① (4)) |
| `HashSet`은 해시 값이 다르면 `equals`를 부르지 않는다(다른 칸이거나, 같은 칸이어도 저장된 해시부터 비교) | JDK 21 소스 `HashMap.getNode`(`e.hash == hash &&` 뒤에 `equals`). 호출 횟수를 세지는 않았다 |
| 기본형 필드를 먼저 비교한다(소스 순서와 다르게) | 실측(② (1), Lombok 1.18.46) |
| getter가 있으면 생성 코드가 getter를 부른다 | 실측(② (2)) |
| `final`이고 부모가 `Object`일 때만 `canEqual`을 안 만든다 | 실측(② (3) · (9)) |
| `equals`만 있으면 경고 + 둘 다 안 만든다 · `@Data`면 문구가 `Not generating hashCode` | 실측(② (4) · ③ (2) · (3b)) |
| `@Builder`만 붙이면 기본 생성자가 없다 | 실측(② (11), javap). 그 엔티티로 `find`까지는 재지 않았다 |
| `@EqualsAndHashCode` · `@Getter` · `@Data` · `@ToString`은 SOURCE, `@NonNull` · `@Generated`는 CLASS | 실측(② (6)) |
| 실행 클래스패스에 lombok이 없어도 생성된 `equals`가 돈다 | 실측(② (7), 클래스패스 확인) |
| `callSuper` 경고 문구 · `@Data`도 경고 | 실측(③ (1) · (3)) |
| `lombok.equalsAndHashCode.callSuper` 기본은 `warn`과 같다 · `skip`은 경고 없이 안 부른다 · `call`이면 경고 없이 `super` 호출 | 실측(③ (1) · (5), 설정 없음과 `warn`의 결과가 같다) |
| `lombok.data.flagUsage = error`면 컴파일 에러 | 실측(③ (6)) |
| `@lombok.Generated`는 기본으로 붙는다 | 실측(③ (7)) |
| 부모 필드가 빠져 `HashSet`에서 값이 사라진다 | 실측(④ (1)) |
| 부모에 `equals`가 없는데 `callSuper = true`면 값이 같아도 `false` | 실측(④ (3)) |
| `canEqual`이 대칭을 지킨다 · 없으면 깨진다 | 실측(④ (4) · (5)) |
| `@Include`가 하나도 없으면 전부 같다, 경고 없음 | 실측(⑤ (3)) |
| `@OrderColumn` 없는 `List`(bag) 연관은 저장 전에만 `hashCode`가 넘친다 · `toString`은 늘 넘친다 | 실측(⑥ (1) · (2)) + 바이트코드(`PersistentBag.hashCode`) |
| `Set` 연관은 다시 읽은 뒤에도 `hashCode`가 터진다(예외는 다르다) | 실측(⑥ (4)). 같은 컬렉션을 또 채우러 들어갔다는 것은 SQL 2번에서 본 추론 |
| `@OrderColumn List` 연관은 다시 읽은 뒤에도 `hashCode`가 넘친다 | 실측(⑥ (6)) |
| 따로 읽은 같은 행의 `Team`끼리 Lombok `equals`가 `false` | 실측(⑥ (7)) + 소스(`PersistentBag.equals` → `super.equals`) |
| 프록시 클래스 이름 `Item$HibernateProxy` | 실측(⑦ (1), 3번 같음) |
| `canEqual`에서 초기화된다 · `instanceof`는 아니다 | 실측(⑦ (2)) |
| 세션 밖이면 `LazyInitializationException` | 실측(⑦ (3)) |
| OSIV 기본값이 켜져 있어 컨트롤러에서는 안 터질 때가 많다 | JPA 노트 10-2에 기댐. 이 노트에서는 재지 않았다 |
| 필드로 읽으면 프록시의 빈 필드를 봐서 `false` | 실측(⑦ (4)) |
| `getClass()` 비교는 프록시와 `false` | 실측(⑦ (5)) |
| id `null` 둘이 같다 · 102 · persist 뒤 60 · `contains` `false` | 실측(⑧ (1) · (2)) |
| 다른 EM의 프록시와 비교: Lombok은 `true` · SQL 1번, A 패턴은 `true` · SQL 0번, `getClass()` 비교는 `false` | 실측(⑧ (3), 직접 해 본 결과) |
| `set.remove`가 실패하면 `orphanRemoval` 등이 이상해진다 | 재지 않았다. 노트에서 뺐다 |
| A 패턴이 ② ~ ⑥을 다 푼다 · B는 프록시에서 SQL · 세션 밖 예외 · C는 다른 EM에서 `false` | 실측(⑨) |
| 프록시는 초기화 전 id getter에 SELECT 없이 답한다 · `equals`를 재정의 안 한 엔티티의 프록시는 `==`로 답한다 | hibernate-core 6.6.53 소스 `BasicLazyInitializer.invoke` + 실측(⑨ A · C의 SQL 0번) |
| A의 `final` 메서드에 경고 없음(DEBUG에서도) | 실측(⑨, `org.hibernate=debug`로 한 번) |
| A도 필드로 읽으면 프록시와 `false` | 추론(⑦ (4)에서). A를 필드로 바꿔 재지는 않았다 |
| `Hibernate.getClass`는 프록시를 초기화 · `getClassLazy`는 하위 클래스가 있으면 초기화 | 6.6.53 javadoc + 바이트코드(`getImplementation()` → `initialize()`). 재지 않았다 |
| `save()`는 새 엔티티면 넘긴 객체를, 아니면 `merge()`의 반환값을 준다 | spring-data-jpa 3.5.12 소스 `SimpleJpaRepository.save` |
| 같은 EM 안에서는 같은 id면 같은 객체 | 실측(⑨ ⑥) · JPA 노트 4-2 실측 |
| A 패턴의 `hashCode`가 상수라 한 칸에 모인다 | 실측(⑨ 끝 "같나 → true"). 많을 때 얼마나 느린지는 재지 않았다 |
| `@Data` 엔티티는 시작 · 저장은 되고 읽을 때 `InstantiationException`, 프록시는 HHH000143 | 실측(⑩) |
| 기본 생성자가 없다는 신호는 시작 로그 INFO `HHH000182` 한 줄, WARN 이상엔 없다 | 실측(⑩ (2), `org.hibernate=info`로도 한 번) |
| 엔티티에서는 부모의 `createdAt` · `updatedAt`을 비교에 넣는 쪽이 더 위험하다 | 추론(1-2) |
| MyBatis `lazyLoadingEnabled`면 `equals` · `hashCode` · `toString` · `clone`이 지연 속성을 전부 읽는다 | mybatis 3.5.19 소스(`Configuration.lazyLoadTriggerMethods` 기본값, `JavassistProxyFactory`). 재지 않았다 |
| jackson `BeanSerializer` 스택 · AssertJ `usingRecursiveComparison` | 재지 않았다(점검 표의 안내만) |
| `@Setter`가 변경 감지와 만나 뜻하지 않은 UPDATE | JPA 노트 4-3 실측에 기댄 추론. 이 노트에서는 재지 않았다 |
| `@ToString`이 비밀값을 로그에 남긴다 | 기초 11 실측(record). Lombok `@ToString`으로는 재지 않았다 |

## 직접 해 본 결과(스포일러)

concept 8-2의 "할 수 있다" 항목을 직접 해 보고 되돌린 결과다. 먼저 해 보고 맞춰 본다.

| 고친 곳 | 시나리오 | 결과 |
| --- | --- | --- |
| `newid/Ticket.java`에서 Lombok을 빼고 `final equals`(실제 클래스 비교 + `getId() != null`)를 직접 씀, `hashCode`는 **`Objects.hash(getId())`** (중간 상태) | `newid` | (1) `false` · size 2로 고쳐졌지만 (2) `hashCode=31` → persist 뒤 `32`, `contains` **`false`** 그대로. (3)은 `true` · SQL 0번 |
| 위에서 `hashCode`만 `real(this).hashCode()`(클래스 상수)로 | `newid` | (1) `false` · size 2 · 남은 이름 `[kim, lee]`, (2) persist 앞뒤 `hashCode` 같음, `contains` `true` · `remove` `true` · size 0 · 반복으로 찾기 `false`(이미 빠졌다), (3) 둘 다 `true` · SQL 0번. `hashCode` 숫자는 실행마다 다르다 |
| 위에서 실제 클래스 대신 `getClass() != o.getClass()`로 (IDE 모양) | `newid` | (1) · (2)는 맞는데 (3)이 **`false` · `false`**(SQL 0번) |
| 위에서 `hashCode`를 `return 1`로 | `newid` | (1) · (2) · (3) 모두 맞는다(`hashCode → 1, 1`). A와 같은 대가(한 칸 몰림)라 통과로 친다 |
| `family/OrderDto.java`의 `@EqualsAndHashCode` → `(callSuper = true)` | `parent` · `warn` | `parent` (1) `a.equals(b) → false` · size 2 · `[kim, lee]`, `warn` (1) 진단 0건 |
| 같은 곳을 `(callSuper = false)`로 (잘못 고친 것) | `parent` · `warn` | `warn` (1)은 진단 0건(경고가 사라짐)인데 `parent` (1)은 **`true` · size 1** 그대로 |
| `loop/Team.java`의 `members`에 `@EqualsAndHashCode.Exclude` · `@ToString.Exclude` | `loop` | (1) `team.hashCode() → 6083` · `toString → Team(id=null, name=A)`, (2) `toString → Team(id=1, name=A)` · SQL 0번. (3)은 그대로 SQL 1번(`Member`의 `team`은 여전히 비교한다). (4) ~ (6)은 다른 클래스라 그대로. (7) `r1.equals(r2)`가 `true`가 됐다(`members`를 안 본다) |
| 같은 곳에 `@ToString.Exclude`만 (잘못 고친 것) | `loop` | (1) `toString → Team(id=null, name=A)`로 고쳐졌지만 `team.hashCode()`는 **`StackOverflowError`** 그대로(`ArrayList.hashCode · Member.hashCode · Team.hashCode`). (2)는 둘 다 예외 없음이라 다시 읽은 엔티티만 보면 고쳐진 것처럼 보인다. (7)은 `false` 그대로 |
