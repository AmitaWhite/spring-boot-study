# obrc 패키지 — 10억 행 집계(1BRC) 학습용

관측소 기온 파일을 읽어 관측소별 최저 · 평균 · 최고를 내는 프로그램을 **한 번에 하나씩만 바꿔 가며** 빠르게 만든 버전들이다.
Spring과 무관한 순수 자바 `main` 예제라 앱(`bootRun`)에 영향이 없고, 패키지째 지워도 나머지는 동작한다.

| 클래스               | 바꾼 것 하나                                                      | 1억 행 real |
| -------------------- | ----------------------------------------------------------------- | ----------- |
| `CreateMeasurements` | 데이터 생성기 — 관측소 159곳, 시드 고정이라 항상 같은 파일        | —           |
| `V0Baseline`         | `Files.lines` · `split` · `Double.parseDouble` · `groupingBy`     | 30.15s      |
| `V1Bytes`            | 바이트로 읽고 정수(0.1도 단위)로 파싱, 1스레드                    | 8.3s        |
| `V2Parallel`         | 파일을 8조각 → 스레드 8개                                         | 2.5s        |
| `V3OwnHashTable`     | `HashMap<String,…>` → 열린 주소 해시 테이블, 할당 0               | 1.5s        |
| `V4Mmap`             | `read()` → `mmap`, 32MB 조각 나눠 갖기                            | 1.5s        |
| `V5Swar`             | `Unsafe.getLong` + SWAR(8바이트씩, 분기 없는 기온 파싱)           | 0.85s       |
| `V6ReadSwar`         | V5 파서 + `read()`로 direct 버퍼에 (파일 > RAM일 때 mmap보다 3배) | 0.85s       |

뒤 버전은 앞 버전의 일부를 재사용한다: `V1Bytes.Agg` · `print`, `V2Parallel.chunkBounds`, `V5Swar.Table` · `fastLine`.

```bash
./gradlew -q compileJava
```

```bash
docs/notes/one-billion-rows/run.sh CreateMeasurements 1000000 build/obrc/m1m.txt
```

```bash
docs/notes/one-billion-rows/bench.sh V5Swar build/obrc/m1m.txt 3
```

개념은 [concept.md](../../../../../../../../docs/notes/one-billion-rows/concept.md),
실습 절차와 실측 출력은 [runbook.md](../../../../../../../../docs/notes/one-billion-rows/runbook.md),
그림은 [visual.html](../../../../../../../../docs/notes/one-billion-rows/visual.html).

## 주의

- `V5Swar` · `V6ReadSwar`는 `sun.misc.Unsafe`로 메모리를 직접 읽는다. 범위 검사가 없어 주소 계산이 틀리면 예외가 아니라 JVM이 죽는다. 학습용이다.
- 입력 형식(기온은 소수 한 자리, 이름 128바이트 이하)을 믿고 짠 코드다. 형식이 다른 파일에는 쓰지 않는다.
- 원래 과제: [gunnarmorling/1brc](https://github.com/gunnarmorling/1brc). 기온 파싱 기법은 그 대회 merykitty 제출(Apache-2.0)에서 알려진 방식이다.
