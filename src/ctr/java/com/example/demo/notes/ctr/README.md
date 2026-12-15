# notes/ctr — 컨테이너 안의 JVM 실험 (메모리 · GC · CPU 제한)

[컨테이너 JVM 노트](../../../../../../../../docs/notes/container-jvm/concept.md)의 실험 코드다. 실행 절차와 실제 출력은 [런북](../../../../../../../../docs/notes/container-jvm/runbook.md)에 있다.

이 코드는 별도 소스 세트 `src/ctr`에 있다. 컨테이너 안에 넣을 클래스와 라이브러리만 따로 모으기 위해서다(`ctrDist` 작업이 `build/ctr/app/`에 모은다). 새 의존성은 없다. `web` · `actuator`는 레포 앱과 같은 것이다. `src/ctr` 폴더와 `build.gradle`의 "docs/notes/container-jvm" 블록을 지우면 나머지는 그대로 동작한다.

Docker와 이미지 `eclipse-temurin:21-jdk`가 있어야 한다. 실험 컨테이너는 이름이 `ctr-lab-`으로 시작하고, 끝나면 지운다.

```bash
./gradlew -q ctrLab -Pscenario=see
./gradlew -q ctrLab -Pscenario=gc -Pargs='--ct.gb=16'
./gradlew -q ctrLab -Pscenario=touch \
  -Pargs='--ct.reps=3 --ct.arms=480m_+_PreTouch,500m_+_PreTouch'
```

(Gradle은 JDK 17로 띄운다. 런북 0절의 `env JAVA_HOME=…` 형태를 쓴다.)

| 시나리오  | 무엇을 보나                                         | 노트  |
| --------- | --------------------------------------------------- | ----- |
| `see`     | 제한마다 JVM이 정한 CPU 수 · 힙 · GC · 스레드 수    | 3절   |
| `watch`   | 실행 중 `docker update --cpus`를 JVM이 언제 보나    | 3-3절 |
| `oom`     | 힙 비율마다 누수의 결말 (자바 OOM · 137)            | 4절   |
| `native`  | NMT 범주별 메모리 · cgroup 값 · 1GB 파일 쓰기       | 5절   |
| `offheap` | direct 버퍼 · 스레드 2,000개                        | 6절   |
| `touch`   | 커밋 · `AlwaysPreTouch`와 실제 메모리               | 7절   |
| `burst`   | 쿼터 · 주기 10ms · cpuset에서 짧은 폭주의 벽시계    | 8절   |
| `gc`      | `--cpus=1`에서 Serial · G1 · `ActiveProcessorCount` | 9절   |
| `startup` | 쿼터마다 Spring Boot 시작 시간                      | 10절  |

| 파일                                   | 하는 일                                                                                        |
| -------------------------------------- | ---------------------------------------------------------------------------------------------- |
| `CtrLab.java`                          | 지휘자. 이미지를 만들고(`docker create` · `cp` · `commit`), 조건마다 컨테이너를 띄워 표를 출력 |
| `box/Probe.java`                       | JVM이 본 값(CPU 수 · 최대 힙 · GC · 스레드 수)과 cgroup 파일을 한 줄로. `watch` 모드           |
| `box/Hog.java`                         | direct 버퍼를 쌓기 · 스레드 만들기 · 가만히 있기(커밋 확인)                                    |
| `box/Burst.java`                       | 스레드 k개가 CPU w ms씩 계산하는 폭주를 되풀이, 벽시계 백분위수와 `cpu.stat` 증가분            |
| `box/GcWork.java`                      | 살아 있는 데이터를 둔 채 정해진 양을 할당, 벽시계 · CPU · GC 횟수와 멈춤                       |
| `app/CtrApp.java`                      | 대상 Spring Boot 앱. `/leak?mb=8`로 누수 흉내, 뜨면 `READY` 줄                                 |
| `common/Cg.java`                       | `/sys/fs/cgroup` · `/proc/self/status` 읽기                                                    |
| `common/Opt.java` · `common/Text.java` | 인자 읽기 · 표 맞추기 · 중앙값                                                                 |

결과 표는 `build/ctr-runs/<시나리오>.tsv`에도 남는다.
