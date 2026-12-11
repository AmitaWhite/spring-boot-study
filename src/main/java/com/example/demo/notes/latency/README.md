# notes/latency — 지연 측정 실험

[측정을 믿을 수 있나 노트](../../../../../../../../docs/notes/latency/concept.md)의 실험 코드다.
가짜 서버는 같은 JVM 안의 `127.0.0.1` 빈 포트에 뜨거나, 아예 스레드 풀로 흉내 낸다. 외부 네트워크로는 아무것도 나가지 않는다.
추가 의존성도 없다. Micrometer는 이미 들어 있는 `spring-boot-starter-actuator`가 가져온 것을 쓴다.
다른 코드가 이 패키지를 쓰지 않으므로, 패키지를 지워도(`build.gradle`의 `latencyLab` 태스크와 함께) 나머지는 동작한다.
노트 8-2절의 Spring Boot 지표 설정은 `src/main/resources/application-latency.properties` 프로필(포트 18095)에 있다.

```bash
./gradlew -q latencyLab -Pscenario=percentile
./gradlew -q latencyLab -Pscenario=omission
./gradlew -q latencyLab -Pscenario=queue,hedge,metrics
./gradlew -q latencyLab -Pscenario=all
```

| 시나리오     | 클래스              | 무엇을 보나                                                               | 노트    |
| ------------ | ------------------- | ------------------------------------------------------------------------- | ------- |
| `percentile` | `lab/PercentileLab` | 평균과 백분위수가 얼마나 다른가, 팬아웃에서 드문 지연이 흔해지는 과정     | 3 · 4절 |
| `omission`   | `lab/OmissionLab`   | 닫힌 루프 · 열린 루프 · 보정 — 서버가 1.5초 멈췄을 때 p99가 어떻게 보이나 | 5절     |
| `queue`      | `lab/QueueLab`      | 이용률에 따른 대기 시간 곡선(M/M/1 · M/D/1 · M/M/2)과 이론식 비교         | 6절     |
| `hedge`      | `lab/HedgeLab`      | 헤지 요청이 꼬리를 깎는 경우와 서버를 무너뜨리는 경우, 상한의 효과        | 7절     |
| `metrics`    | `lab/MetricsLab`    | 서버별 p99 평균 vs 히스토그램 합산 vs 정확한 값 (Micrometer)              | 8절     |

공용 부품:

| 파일              | 하는 일                                                                                                |
| ----------------- | ------------------------------------------------------------------------------------------------------ |
| `LatencyLab.java` | 진입점. `--scenario=` 인자를 읽고 실험을 차례로 돌린다                                                 |
| `lab/Lat.java`    | 표본을 모두 담아 정렬하는 정확한 백분위수(가장 가까운 순위), 한글 폭을 고려한 표 정렬, 정밀한 기다리기 |

각 실험의 명령 · 전체 출력 · 소요 시간은 [런북](../../../../../../../../docs/notes/latency/runbook.md)에 있다.
