# lifecycle 패키지 — 학습 전용

이 패키지는 Spring Bean 생명주기와 스코프를 **눈으로 확인**하기 위한 실습용 코드다.
애플리케이션의 기능과는 무관하며, 학습이 끝나면 패키지째 삭제해도 나머지 코드는 그대로 동작한다.

| 파일                                              | 무엇을 보여주는가                                                                                        |
| ------------------------------------------------- | -------------------------------------------------------------------------------------------------------- |
| `LifecycleDemoBean.java`                          | 생성자 → `BeanNameAware` → `@PostConstruct` → `afterPropertiesSet` → `@PreDestroy` → `destroy` 실행 순서 |
| `LifecycleConfig.java`                            | `@Bean`으로 빈을 등록하는 방식, `initMethod`/`destroyMethod` 지정                                        |
| `InitMethodDemoBean.java`                         | Spring 어노테이션이 전혀 없는 클래스를 빈으로 올리는 경우                                                |
| `StartupOrderRunner.java`                         | `@PostConstruct` vs `ApplicationRunner` vs `ApplicationReadyEvent` 실행 시점                             |
| `SingletonCounter.java` / `PrototypeCounter.java` | 스코프에 따른 인스턴스 생성 차이                                                                         |
| `LifecycleController.java`                        | 위 내용을 브라우저에서 JSON으로 확인하는 엔드포인트                                                      |

실습 절차는 [docs/notes/spring-fundamentals/runbook.md](../../../../../../../../docs/notes/spring-fundamentals/runbook.md) 참고.

## 주의

`LifecycleDemoBean`처럼 초기화 훅을 여러 개 동시에 구현한 것은 순서를 보기 위한 것이다.
실제 코드에서는 `@PostConstruct` 하나만 쓰면 된다.
