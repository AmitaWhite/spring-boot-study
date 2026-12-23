# notes/fs — 여러 코어가 한 캐시 라인을 쓸 때

[docs/notes/false-sharing](../../../../../../../../docs/notes/false-sharing/concept.md)의 실험 코드.
이 소스 세트(`src/fs`)에만 JMH 1.37과 JOL 0.17이 들어 있다.

| 파일             | 절  | 무엇을 재나                                             |
| ---------------- | --- | ------------------------------------------------------- |
| `Naive.java`     | 1   | JMH 없이 `nanoTime`으로 — 결과를 버리면 계산이 사라진다 |
| `Sqrt.java`      | 1   | 같은 계산을 JMH로 — 버린 것과 돌려준 것                 |
| `Pad.java`       | 2   | 스레드마다 자기 칸만 `++` — 칸 사이 거리 1 · 8 · 16칸   |
| `PadAtomic.java` | 2   | 같은 실험을 `AtomicLongArray`로                         |
| `Counter.java`   | 3   | 모든 스레드가 카운터 하나 — Atomic · LongAdder · 락     |
| `Fields.java`    | 4   | 한 객체의 필드 둘을 스레드 둘이 — 붙음 · `@Contended`   |
| `Layout.java`    | 4   | 필드가 몇 바이트째에 놓이는지(JOL)                      |

```bash
./gradlew -q fsLab -Pmain=Naive
./gradlew -q fsLab -Pbench=Sqrt
./gradlew -q fsLab -Pbench='Pad\.' -Pargs='-t 4'
./gradlew -q fsLab -Pbench=Counter -Pargs='-t 4'
./gradlew -q fsLab -Pbench=Fields
./gradlew -q fsLab -Pmain=Layout   # -Prestrict 면 @Contended 무시
./gradlew -q fsLab -Pmain=Size
./gradlew -q fsLab -Pbench=PadAlign -Pargs='-t 2'
./gradlew -q fsLab -Pbench=CounterWork -Pargs='-t 4'
```

`-Pbench`는 JMH 벤치마크 이름의 정규식이다. `Pad`만 쓰면 `PadAtomic` · `PadAlign`도 같이 돈다.
