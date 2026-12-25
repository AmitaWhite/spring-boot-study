# notes.tspeed — 테스트가 느릴 때

노트: [docs/notes/test-speed](../../../../../../../../docs/notes/test-speed/concept.md)

시나리오 하나가 테스트 패키지 하나다. `TspeedLab`이 JUnit Platform 런처로 그 패키지의 테스트 클래스를 **JVM 하나에서** 차례로 돌리고, 클래스마다 "컨텍스트가 새로 떴나 · 걸린 시간"을 한 줄씩 찍는다.

```bash
./gradlew -q tspeedLab -Pscenario=same
```

| 파일 · 패키지                 | 하는 일                                                                                                                                       |
| ----------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------- |
| `TspeedLab`                   | 시나리오를 골라 런처로 돌리고 표를 찍는다. 끝에 합계 · Spring 캐시 통계 · 열린 컨텍스트의 DB 연결 수 · 힙을 찍는다                            |
| `ContextCounter`              | `ApplicationContextInitializer`. 컨텍스트가 **새로 뜰 때만** 불린다(캐시에서 꺼낼 때는 안 불린다). 번호 · 빈 정의 수 · 뜨는 데 걸린 시간 · 닫힘 |
| `ClassContextListener`        | Spring `TestExecutionListener`. 테스트마다 받은 컨텍스트 번호를 적는다. `tspeed.probe=true`면 클래스가 끝난 뒤 DB의 회원 행 수를 센다          |
| `Report`                      | 테스트가 남기는 메모(출력의 `· …` 줄)                                                                                                         |
| `ReverseClassOrder`           | 클래스 이름 역순의 `ClassOrderer`(`-Porder=reverse`)                                                                                          |
| `app/`                        | 테스트 대상 앱. 회원 · 팀(JPA, H2) · 컨트롤러 · 바깥 호출 둘(`PriceClient` · `MailSender`). 관찰용 `Seen`(가입을 처리한 스레드 · 트랜잭션)     |
| `app/s1same` · `s1diff`       | `same` · `diff` — 같은 설정 10개, 조금씩 다른 10개(노트 2절)                                                                                  |
| `app/s2mock` · `s2base`       | `mock` · `mockbase` — 클래스마다 다른 `@MockitoBean`, 공통 부모로 모은 판(3절)                                                                |
| `app/s3dirty` · `s3method` · `s3max` | `dirty` · `dirtymethod` · `maxsize` — `@DirtiesContext`와 캐시 최대 크기(4절)                                                          |
| `app/s4slice`                 | `slice` — 같은 컨트롤러 · 리포지토리 테스트를 `@SpringBootTest` · `@WebMvcTest` · `@DataJpaTest`로(5절)                                       |
| `app/s5flush` · `s5lazy` · `s5http` | `flush` · `lazy` · `http` — 테스트의 `@Transactional`이 숨기는 것(6절)                                                                  |
| `app/s6order` · `s6fixtx` · `s6fixed` | `order` · `fixtx` · `fix` — 순서에 따라 깨지는 테스트와 뒷정리 두 판(7절)                                                             |

옵션

- `-Porder=reverse` · `-Porder=random:7` — 클래스 순서(기본은 이름순). `random`은 JUnit의 `ClassOrderer$Random`에 seed를 준다.
- `-Pargs='--only=S2WebMvc'` — 이름에 그 글자가 든 클래스만 돌린다(IDE에서 테스트 하나만 돌리는 것과 같다).
- `-Pargs='--maxSize=32'` — `spring.test.context.cache.maxSize`를 바꾼다(`maxsize` 시나리오의 기본은 2).
- `-Pargs='--cachelog'` · `-Pargs='--cachelog=trace'` — Spring 테스트 컨텍스트 캐시의 DEBUG(통계 줄) · TRACE(캐시 키 전체) 로그를 켠다.
- `-Pargs='--prop=k=v'` — 시스템 속성 하나를 준다. 예: `--prop=logging.level.org.springframework.test.context.cache=DEBUG`.

등록: `src/tspeed/resources/META-INF/spring.factories`에 `ContextCounter`(`ApplicationContextInitializer`)와 `ClassContextListener`(`TestExecutionListener`)를 적었다. 앱 설정은 `application.properties`(컨텍스트마다 다른 이름의 H2 인메모리 DB), 로그는 `logback-test.xml`(경고 이상만)이다.

이 소스 세트는 기본 `./gradlew test`에 들어가지 않는다. 일부러 실패하는 테스트(6 · 7절)가 있어서다. 웹 테스트는 `RANDOM_PORT`(빈 포트)만 쓴다. 자세한 것은 [runbook](../../../../../../../../docs/notes/test-speed/runbook.md).
