# notes/sieve — SIEVE 실험 (교체 정책 시뮬레이션 · 처리량)

[SIEVE 노트](../../../../../../../../docs/notes/sieve/concept.md)의 실험 코드다. 실행 절차와 실제 출력은 [런북](../../../../../../../../docs/notes/sieve/runbook.md)에 있다.

이 코드는 별도 소스 세트 `src/sieve`에 있다. Docker도 Spring도 쓰지 않는다. 비교 대상인 Caffeine 3.2.3만 `sieve` 소스 세트에 넣었다(레포 앱 `src/main`에는 안 들어간다). Caffeine은 로컬 Maven 저장소(`~/.m2`)에서 찾고, 없으면 Maven Central에서 받는다(`build.gradle`의 `mavenLocal` 줄).

```bash
./gradlew -q sieveLab -Pscenario=check
./gradlew -q sieveLab -Pscenario=zipf -Pargs='--sv.s=1.0 --sv.seeds=1'
./gradlew -q sieveLab -Pscenario=mix -Pargs='--sv.part=onehit'
```

(Gradle은 JDK 17로 띄운다. 런북 0절의 `env JAVA_HOME=…` 형태를 쓴다.)

| 시나리오 | 무엇을 보나                                                           | 노트 |
| -------- | --------------------------------------------------------------------- | ---- |
| `check`  | 빠른 구현을 뻔한 참조 구현과 요청 하나하나 견주기                     | 2절  |
| `zipf`   | Zipf 요청에서 몰림 · 크기 · 정책마다 미스 비율                        | 4절  |
| `mix`    | 처음 보는 키 섞기 · 한 번 훑기 · 되풀이 고리(크기 · 비율 · 시작 시점) | 5절  |
| `shift`  | 인기 키 집합이 한순간 바뀔 때 창마다의 미스 비율                      | 6절  |
| `hand`   | SIEVE hand의 위치, 끝난 순간 캐시 안의 인기 객체 비율                 | 3절  |
| `speed`  | 여러 스레드가 캐시 하나를 함께 쓸 때 처리량                           | 7절  |

| 파일 · 폴더       | 하는 일                                                                                                                                          |
| ----------------- | ------------------------------------------------------------------------------------------------------------------------------------------------ |
| `SieveLab.java`   | 시나리오 이름으로 실험을 부른다                                                                                                                  |
| `SieveCache.java` | 노트에 싣는 읽기 쉬운 SIEVE(제네릭, 한 스레드용)                                                                                                 |
| `pol/`            | 실험용 정책: `Sieve` · `Lru` · `Fifo` · `Clock` · `S3Fifo` · `CaffeinePol` · `Belady`(OPT)                                                       |
| `work/`           | 요청 줄 만들기: Zipf · 처음 보는 키 · 훑기 · 고리 · 인기 이동                                                                                    |
| `common/`         | 옵션 읽기 · 표 글자 맞추기 · `int → int` 해시 맵                                                                                                 |
| `sc/`             | 시나리오별 실험 (`CheckLab` · `ZipfLab` · `MixLab` · `ShiftLab` · `HandLab` · `SpeedLab`). `SimOpts`는 모든 시나리오에 공통인 옵션(S3-FIFO 문턱) |

검토 뒤 확인 실험에서 넣은 옵션(`scanmode` · `loopstart` · `s3t` · `SIEVE(CHM잠금)` 등)은 런북 0절의 표와 10절에 있다.
