# notes/jmm — 두 스레드가 같은 변수를 볼 때

[docs/notes/jmm](../../../../../../../../docs/notes/jmm/concept.md)의 실험 코드. 절차와 원본 출력은 [runbook](../../../../../../../../docs/notes/jmm/runbook.md)에 있다.
이 소스 세트(`src/jmm`)에만 JCStress 0.16이 들어 있다.

| 파일                  | 절    | 무엇을 세나                                                    |
| --------------------- | ----- | -------------------------------------------------------------- |
| `StoreBuffer.java`    | 1 · 2 | 쓰고 상대를 읽기 — 일반 · release/acquire · `volatile`         |
| `MessagePassing.java` | 3     | 데이터를 채우고 깃발 — 일반 · 깃발만 `volatile`                |
|                       | 3     | 확인 실험 — 읽는 쪽 펜스 · 양쪽 펜스                           |
|                       | 3-1   | 해 볼 거리 — 깃발을 먼저 · `volatile`을 데이터에               |
| `LostUpdate.java`     | 4     | 두 스레드가 `++` 한 번씩 — 일반 · `volatile` · `AtomicInteger` |
| `LazyInit.java`       | 4-1   | 없으면 만든다 — 카운터로 셈 · 자기 필드로 셈 · `synchronized`  |
| `Publication.java`    | 5     | 생성자로 채운 객체를 필드에 걸기 — 일반 필드 · `final` 필드    |

```bash
./gradlew -q jmmLab -Pargs='-v'
./gradlew -q jmmLab -Ptest=StoreBuffer -Pargs='-v'
./gradlew -q jmmLab -Ptest=MessagePassing.Plain -Pargs='-v'
./gradlew -q jmmLab -Ptest=LostUpdate -Pargs='-v'
./gradlew -q jmmLab -Ptest=LazyInit -Pargs='-v'
./gradlew -q jmmLab -Ptest=Publication -Pargs='-v'
```

`-Ptest`는 JCStress 테스트 이름의 정규식이다. 없으면 전부 돈다. `-Pargs='-v'`를 붙이면 모든 테스트의 합계표와 컴파일 설정(인터프리터 · C1 · C2)별 결과를 찍는다. 빼면 통과한 테스트는 표 없이 `Failed tests: No matches`만 나온다. HTML 보고서는 `build/jmm/results/index.html`에 생긴다.
