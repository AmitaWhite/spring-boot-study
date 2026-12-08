# threads 패키지 — 학습 전용

스레드 모델(Tomcat 풀 · acceptCount · nginx · WebFlux · 가상 스레드 · C10K)을 **직접 돌려 보기** 위한 실습용 코드다.
웹 쪽 코드는 전부 `threads` / `reactive` 프로필에서만 등록되므로 평소 `bootRun`(8080)에는 영향이 없고, 패키지째 지워도 나머지는 동작한다.

| 위치                                  | 무엇을 보여주는가                                                         | 실행                                                |
| ------------------------------------- | ------------------------------------------------------------------------- | --------------------------------------------------- |
| `basics/ThreadCreationDemo`           | Thread 상속 · Runnable · 람다, `start()` vs `run()`                       | `./gradlew -q runMain -Pmain=…`                     |
| `basics/ThreadStateDemo`              | 6가지 스레드 상태를 하나씩 만들어 관찰                                    | 〃                                                  |
| `basics/RaceConditionDemo`            | 보호 없음 vs `synchronized` vs `AtomicInteger`                            | 〃                                                  |
| `c10k/PlatformVsVirtualDemo`          | OS 스레드 한도(2,021개에서 OOM) vs 가상 스레드 100만 개                   | 〃 `-Pargs='platform 10000'`                        |
| `ThreadStats`                         | JVM의 OS 스레드를 이름별로 세기 (MVC · WebFlux 공용)                      | —                                                   |
| `web/SlowController`                  | 블로킹 대기 · pinning · 느린 업로드 엔드포인트                            | `bootRun --args='--spring.profiles.active=threads'` |
| `web/TomcatPoolMonitor`               | `[pool] busy=… queued=… connections=…` 로그 — Tomcat 내부 대기열을 눈으로 | 〃                                                  |
| `web/ProxyEchoController`             | nginx 뒤에서 받은 헤더 (`/threads/whoami`)                                | 〃                                                  |
| `reactive/ReactiveThreadsApplication` | 같은 프로젝트 안의 두 번째 Spring Boot 앱 — WebFlux(Netty), 포트 8082     | `./gradlew bootRunReactive`                         |
| `reactive/ReactiveThreadsController`  | delay(논블로킹) · blocking(이벤트 루프 블로킹) · offload(boundedElastic)  | 〃                                                  |

개념은 [concept.md](../../../../../../../../docs/notes/thread-model/concept.md),
실습 절차와 실측 출력은 [runbook.md](../../../../../../../../docs/notes/thread-model/runbook.md),
그림은 [visual.html](../../../../../../../../docs/notes/thread-model/visual.html).

## 한 프로젝트에 MVC 앱과 WebFlux 앱을 같이 둔 방법

- `spring-boot-starter-web`과 `-webflux`가 둘 다 있으면 Spring은 **서블릿(MVC)** 을 고른다 → `DemoApplication`은 그대로.
- `ReactiveThreadsApplication`은 `WebApplicationType.REACTIVE`로 강제하고, Tomcat이 클래스패스에 있어도 Netty를 쓰도록 `NettyReactiveWebServerFactory`를 직접 등록한다.
- `@Profile("reactive")`를 붙여 `DemoApplication`의 컴포넌트 스캔이 이 클래스를 설정 클래스로 주워 가지 않게 막는다.
