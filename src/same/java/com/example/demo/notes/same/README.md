# notes.same — 같은 객체란

노트: [docs/notes/same-object](../../../../../../../../docs/notes/same-object/concept.md)

| 파일 · 폴더 | 하는 일 |
| --- | --- |
| `contract/` | 1절. `equals`만 손으로 쓴 `EqOnly`, 둘 다 안 쓴 `NoEq`, 둘 다 Lombok인 `Both`, 넣은 뒤 필드가 바뀌는 `Mutable`, `@Value`인 `ValueDto` |
| `gen/` | 2절. delombok · javap로 볼 클래스. getter 없는 `Plain`, `@Getter`를 더한 `WithGetter`, `final` 클래스 `FinalOne`, `equals`만 손으로 쓰고 `@EqualsAndHashCode`도 붙인 `EqualsOnly`, `@Data`에 `equals`만 손으로 쓴 `DataEqualsOnly`, `final`이지만 부모가 있는 `FinalChild`, 7절의 `@Builder`만 붙인 `Built` |
| `family/` | 3절. 부모 `BaseDto`와 `callSuper`를 안 적은 `OrderDto` · 적은 `OrderDtoCall`, `equals` 없는 부모 `NoEqBase` · `NoEqChild`, `Point` · `ColorPoint`, canEqual 없이 손으로 쓴 `HandPoint`, 7절의 `DataChild`(`@Data`) |
| `pick/` | 4절. 기본 + `@Exclude`인 `ExcludeStyle`, `onlyExplicitlyIncluded` + `@Include`인 `IncludeStyle`, `@Include`를 하나도 안 단 `NoneIncluded` |
| `loop/` | 5-1. 양방향 연관 `Team` ↔ `Member`(`List`), `SetTeam` ↔ `SetMember`(`Set`), `ListTeam` ↔ `ListMember`(`@OrderColumn List`). Lombok 기본 `@EqualsAndHashCode` · `@ToString` |
| `proxy/` | 5-2. getter로 읽는 `Item`, 필드로 읽는 `FieldItem`(`doNotUseGetters`), IDE 모양 `getClass()` 비교 `IdeItem`, protected `canEqual`을 부르는 `Probe` |
| `newid/` | 5-3 · 5-4. id 하나만 비교하는 `Ticket`(Lombok). 8-2 "할 수 있다"의 고칠 파일 |
| `fix/` | 6절. A `Book` · `Shelf`(id + 실제 클래스 + 클래스 상수 hashCode), B `Account`(`@NaturalId` email), C `Memo`(재정의 안 함) |
| `data/` | 7절. `@Data`를 붙인 엔티티 `Coupon`(`final` 필드 → 기본 생성자 없음) |
| `*Jpa` (`loop/LoopJpa` 등) | 그 패키지의 엔티티만 올리는 작은 Boot 설정. 컴포넌트 스캔이 없고, 엔티티 찾기는 그 패키지 안에서만 한다 |
| `SqlLog` | Hibernate가 보내는 SQL을 세는 `StatementInspector`. `start()` ~ `stop()` 사이만 센다. SQL 줄은 그 SQL을 낸 결과 줄 바로 아래에 찍힌다(`SameLab.p`) |
| `SameLab` · `JpaScenes` | 시나리오를 골라 실행한다. JPA 장면은 H2 메모리 DB, 웹 서버 없음 |

```bash
./gradlew -q sameLab -Pscenario=contract
```

시나리오: `contract` · `lombok` · `warn` · `parent` · `include` · `loop` · `proxy` · `newid` · `fix` · `data`. 자세한 것은 [runbook](../../../../../../../../docs/notes/same-object/runbook.md).

의존성은 소스 세트 `same`에만 있다. `org.projectlombok:lombok:1.18.46`(새로 받음)은 `sameCompileOnly` · `sameAnnotationProcessor`로만 들어가서 **실행 클래스패스에는 없다**. data-jpa · h2 · junit-jupiter-api는 캐시에 있던 것이다. 레포 앱(`src/main`)의 클래스패스와 컴포넌트 스캔은 바뀌지 않는다(`build/classes/java/same`은 `main` · `test` 클래스패스에 들어가지 않는다).

`lombok` · `warn` 시나리오는 lombok jar 경로를 `-Dsame.lombokJar`로 받아 `java -jar lombok.jar delombok`과 javac를 따로 부른다. lombok jar는 그 javac의 클래스패스 · 프로세서 경로에만 들어간다.
