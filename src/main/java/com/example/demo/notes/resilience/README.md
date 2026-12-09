# notes/resilience — 외부 호출과 장애 전파 실험

[외부 호출과 장애 전파 노트](../../../../../../../../docs/notes/resilience/concept.md)의 실험 코드다.
가짜 외부 서버를 `127.0.0.1`의 빈 포트에 띄우고, 거기에 요청을 보내 시간 · 연결 수 · 성공률을 잰다. 외부 네트워크로는 아무것도 나가지 않고, 추가 의존성도 없다.
다른 코드가 이 패키지를 쓰지 않으므로, 패키지를 지워도(`build.gradle`의 `netLab` 태스크와 함께) 나머지는 동작한다.

```bash
./gradlew -q netLab -Pscenario=defaults
./gradlew -q netLab -Pscenario=timeout,keepalive
./gradlew -q netLab -Pscenario=cascade -Pargs=--virtual
```

| 시나리오    | 클래스               | 무엇을 보나                                                          | 노트 |
| ----------- | -------------------- | -------------------------------------------------------------------- | ---- |
| `defaults`  | `lab/DefaultsLab`    | 설정 없는 HTTP 클라이언트 6종이 고장 난 서버 앞에서 얼마나 기다리나  | 3절  |
| `timeout`   | `lab/TimeoutLab`     | 연결 · 읽기 · 응답 타임아웃이 각각 무엇을 재나, 마감 시간            | 4절  |
| `keepalive` | `lab/KeepAliveLab`   | 새 연결 vs keep-alive (HTTP · HTTPS), TIME_WAIT 30초                 | 5절  |
| `pool`      | `lab/PoolLab`        | 동시 요청 200개에 열리는 연결 수, 상한 있는 풀의 거절 · 대기         | 6절  |
| `cascade`   | `cascade/CascadeLab` | 느린 외부 API가 Tomcat 스레드를 다 먹어 상관없는 API까지 멈추는 과정 | 7절  |
| `retry`     | `lab/RetryLab`       | 잠깐 끊김 · 과부하 · 중복에서 재시도 정책별 결과                     | 8절  |
| `breaker`   | `lab/BreakerLab`     | 서킷 브레이커 유무에 따른 1초 단위 타임라인                          | 9절  |

공용 부품:

| 파일                                                 | 하는 일                                                                                                         |
| ---------------------------------------------------- | --------------------------------------------------------------------------------------------------------------- |
| `NetLab.java`                                        | 진입점. `--scenario=` · `--wait=` · `--virtual` 인자를 읽고 실험을 차례로 돌린다                                |
| `lab/Downstream.java`                                | JDK `HttpServer`로 만든 가짜 외부 서버. 지연 · 503 · 멈춤 · 동시 처리 용량 · 멱등성 키를 실험 중에 바꿀 수 있다 |
| `lab/RawServers.java`                                | 소켓으로 만든 고장 난 서버: 응답 안 함 · 조금씩 흘림 · 백로그 꽉 참                                             |
| `lab/Probe.java`                                     | 호출 하나를 정해진 시간 동안 지켜보고 "언제 · 어떻게 끝났나"를 기록                                             |
| `lab/Stats.java`                                     | p50 · p99 · 평균, 한글 폭을 고려한 표 정렬                                                                      |
| `lab/CircuitBreaker.java`                            | 실습용 서킷 브레이커 (CLOSED · OPEN · HALF_OPEN, 주석 포함 100줄)                                               |
| `cascade/CascadeApp.java` · `CascadeController.java` | 장애 전파 실험용 Spring MVC 앱. `@Profile("net")`이라 `DemoApplication`에는 뜨지 않는다                         |

각 실험의 명령 · 전체 출력 · 소요 시간은 [런북](../../../../../../../../docs/notes/resilience/runbook.md)에 있다.
