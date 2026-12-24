# notes.prof — 배치가 느릴 때 (측정 · 프로파일링)

[docs/notes/profiling](../../../../../../../../docs/notes/profiling/concept.md)의 실험 코드다. Spring 없이 순수 Java로 짰다. 프로파일 결과에 프레임워크 코드가 섞이지 않게 하려고서다.

```bash
./gradlew -q profLab -Pscenario=cpu
```

| 시나리오 | 노트 | 클래스      | 느린 판 → 고친 판                                               |
| -------- | ---- | ----------- | --------------------------------------------------------------- |
| `cpu`    | 3절  | `CpuBatch`  | 줄마다 `matches` · `String.format` → 한 번 컴파일 · 직접 붙이기 |
| `db`     | 4절  | `DbBatch`   | 주문마다 `SELECT` (2만 번) → `IN (...)` 1,000개씩 (20번)        |
| `lock`   | 5절  | `LockBatch` | `synchronized` 안에서 `format` → 밖에서 만들고 안에선 더하기만  |

| 파일        | 하는 일                                                             |
| ----------- | ------------------------------------------------------------------- |
| `ProfLab`   | 시나리오 고르기, 벽시계 · 프로세스 CPU 시간 재기, 한글 폭 맞춘 출력 |
| `CpuBatch`  | 주문 줄 20만 개 만들기, 느린 판 · 반쪽 고침 둘 · 고친 판            |
| `DbBatch`   | 고객 5,000명 표 채우기(처음 한 번), N+1 · IN 묶음                   |
| `LockBatch` | 8스레드 풀, `Report`의 `synchronized` 메서드 둘                     |
| `Recorder`  | 예열 라운드가 끝난 뒤부터만 JFR · async-profiler 기록을 켜고 끄기   |

옵션은 `-Pvariant=slow|fast|both`(`lock`은 덤프용 `slow8`도), `-Pjfr=build/prof/x.jfr`(JFR `settings=profile`, `-Psock0` · `-Pmon0`이면 소켓 읽기 · 잠금 대기 문턱 0), `-Pap=cpu|wall -Pout=build/prof/x.html`(async-profiler), `-Pjvm='...'`(JVM 옵션: `-Dprof.rounds=60` · `-Dprof.port=3313` · `-Dprof.nossl=true`).

프로파일은 JVM 시작부터가 아니라 **예열 라운드 뒤부터만** 기록한다. 처음부터 기록하면 아직 느린(해석 · C1) 코드가 그림을 차지해서, 예열 뒤에 잰 시간과 견줄 수 없다. 프로파일러를 처음 켜는 비용도 시간을 재기 전에 미리 치른다(`Recorder.preload`).

**받은 것** — async-profiler 4.6(맥 zip 560KB, Apache 2.0). JDK에 없는 불꽃 그래프 · wall 모드를 보려고 받았다. `build/tools/`에만 두고 커밋하지 않는다. 받는 법은 [runbook 0절](../../../../../../../../docs/notes/profiling/runbook.md#0-준비)에 있다. MySQL 드라이버 · `mysql:8.0` 이미지는 이미 있던 것이다.
