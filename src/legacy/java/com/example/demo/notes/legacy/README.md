# notes.legacy — 테스트 없는 코드 바꾸기

노트: [docs/notes/legacy-seams](../../../../../../../../docs/notes/legacy-seams/concept.md)

순수 Java + JUnit. Spring · DB · Docker가 필요 없다. 별도 소스 세트 `legacy`(본 코드)와 `legacyTest`(테스트)다.

| 파일                                       | 무엇                                                                                 |
| ------------------------------------------ | ------------------------------------------------------------------------------------ |
| `before/PriceCalculator`                   | 고치기 전 계산기. DB(`CustomerDirectory`)와 `LocalDate.now()`를 직접 부른다          |
| `PriceCalculator`                          | 이음매(static 필드 `clock` · `grades`)를 낸 판. 계산 로직은 같다                     |
| `Seams` (테스트 소스)                      | 테스트가 이음매를 바꾸고 되돌리는 손잡이                                             |
| `callers/`                                 | 부르는 곳의 예. 이음매를 내도 한 줄도 안 바뀐다                                      |
| `Refactors`                                | 리팩터링 판 일곱(r0 맞음 · r1 ~ r5 실수 · fix 일부러 바꾼 동작)                      |
| `GoldenMaster` · `LegacyLab` (테스트 소스) | 씨앗 고정 무작위 주문 1만 건 · 기록(`record`)과 견주기(`diff <판>`) · `seeds` · `tz` |

```bash
./gradlew -q legacyTest                      # 예제 · 동작 고정 · 골든 마스터 (v0)
./gradlew -q legacyTest -Pimpl=r2            # 같은 테스트로 다른 판을 시험
./gradlew -q legacyLab -Pargs='diff r2'      # 골든 마스터와 견주기
```
