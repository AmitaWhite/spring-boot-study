# notes.valid — 검증 규칙을 직접 만들 때

노트: [docs/notes/validation-custom](../../../../../../../../docs/notes/validation-custom/concept.md)

| 파일                              | 하는 일                                                                                                                                    |
| --------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------ |
| `Phone` · `PhoneValidator`        | 이 노트의 주인공. 휴대폰 번호 모양만 보고 `null`은 통과시킨다. 검사기는 실험용으로 인스턴스 수 · `initialize` 수를 센다(1 · 3 · 8절)      |
| `Broken`                          | `message` · `groups` · `payload`를 하나씩 뺀 제약, `@Retention`을 뺀 제약, `@Phone Long`(2절)                                               |
| `Pw`                              | 클래스 레벨 `@PasswordMatch` 세 구현(A `return false`만 · B ①②③ · C ②③)과 DTO(4절)                                                         |
| `Groups`                          | `OnCreate` · `OnUpdate`(`Default` 상속 안 함)와 `OnCreateD` · `OnUpdateD`(상속함), 각각의 DTO(5-1)                                         |
| `Nickname`                        | 합성 제약. `@ReportAsSingleViolation`이 있는 것과 그 한 줄만 없는 `Each`(5-2)                                                             |
| `Messages`                        | 메시지 키를 쓰는 DTO, 입력을 메시지에 넣는 검사기 셋(이어 붙이기 · 메시지 매개변수 · EL 변수)(6절)                                          |
| `Inject`                          | `@Autowired`로 저장소를 받는 `@UniqueEmail` 검사기와 저장소 흉내(7절)                                                                     |
| `Nested`                          | 안쪽 객체 · 목록 · `List<@Phone String>`(9절)                                                                                              |
| `JavaxForm` · `PathCheck` · `jpa/` | javax 어노테이션(10-1), `@Validated` 서비스(10-2), 엔티티 · 리포지토리(10-3)                                                              |
| `WebApp`                          | 컨트롤러와 advice. advice는 error-response 노트 4-1처럼 `getFieldErrors()`만 `errors`로 옮긴다. `127.0.0.1:18340`에 뜬다                    |
| `ValidLab`                        | 시나리오를 골라 Validator를 직접 부르거나 작은 Boot 컨텍스트 · 서버를 띄우고, 위반 · 응답을 찍는다. 로캘은 `Locale.ENGLISH`로 고정        |
| `../../../../../../resources/ValidationMessages.properties` | 사용자 메시지 번들(6절)                                                                                     |

```bash
./gradlew -q validLab -Pscenario=define
```

시나리오: `define` · `nulls` · `type` · `classlevel` · `groups` · `compose` · `message` · `inject` · `share` · `nested` · `javax` · `path` · `jpa` · `model`. 자세한 것은 [runbook](../../../../../../../../docs/notes/validation-custom/runbook.md).

의존성은 소스 세트 `valid`(`validImplementation`)에만 있다. `spring-boot-starter-validation` · web · data-jpa · h2는 캐시에 있던 것이고, `javax.validation:validation-api:2.0.1.Final`(새로 받음)은 `javax` 시나리오만 쓴다. 레포 앱(`src/main`)의 클래스패스와 컴포넌트 스캔은 바뀌지 않는다. 컨텍스트는 컴포넌트 스캔 없이 `ValidLab.boot(…, sources)`로 필요한 빈만 올린다(JPA 엔티티 · 리포지토리 찾기는 `jpa` 시나리오에서만 켜진다).

검사기 클래스에 `@Component`가 없는 것은 일부러가 아니라 원래 그렇다. `@Constraint(validatedBy = …)`가 등록이다(노트 1-1).
