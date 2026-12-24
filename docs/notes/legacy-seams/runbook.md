# 테스트 없는 코드 바꾸기 — 실습 런북

[concept.md](concept.md)의 실험을 따라 돌리는 절차와 원본 출력이다. 출력은 이 맥에서 받은 그대로다. 계산이 결정적이라 ①~④는 같은 명령이 매번 같은 출력을 낸다(표 전체를 네 번 돌려 확인). ⑤ 병렬 실행만 매번 달라서 10번 돌렸다.

## 목차

0. [준비](#0-준비)
1. [① 고치기 전 코드에 그냥 쓴 테스트](#-고치기-전-코드에-그냥-쓴-테스트)
2. [② 동작 고정 테스트 — 0을 적고 받아 적기](#-동작-고정-테스트--0을-적고-받아-적기)
3. [③ 골든 마스터 기록](#-골든-마스터-기록)
4. [④ 판마다 세 묶음 돌리기](#-판마다-세-묶음-돌리기)
5. [⑤ 병렬 실행 — static 이음매 덮어쓰기](#-병렬-실행--static-이음매-덮어쓰기)
6. [⑥ 검토에서 더 잰 것](#-검토에서-더-잰-것)
7. [정리](#정리)

## 0. 준비

레포 루트에서 돌린다. Gradle은 JAVA_HOME 17로 돌고, 테스트는 toolchain JDK 21로 뜬다. DB · Docker는 필요 없다.

| 무엇                               | 어디                                                                                          |
| ---------------------------------- | --------------------------------------------------------------------------------------------- |
| 계산기 · 이음매                    | `src/legacy/java/com/example/demo/notes/legacy/`                                              |
| 고치기 전 원본                     | 같은 곳의 `before/PriceCalculator.java` (레포에서는 그대로 두고, 연습은 학습용 브랜치에서)    |
| 리팩터링 판 일곱                   | 같은 곳의 `Refactors.java`                                                                    |
| 테스트 · 손잡이 · 골든 마스터 도구 | `src/legacyTest/java/com/example/demo/notes/legacy/` (`Seams` · `GoldenMaster` · `LegacyLab`) |
| 골든 마스터 기록                   | `src/legacyTest/resources/golden/orders.txt` (커밋되어 있다)                                  |

Gradle 옵션:

| 옵션                 | 뜻                                                            |
| -------------------- | ------------------------------------------------------------- |
| `-Pimpl=<판>`        | 테스트가 시험할 계산기. `v0`(기본) · `r0` ~ `r5` · `fix`      |
| `-Pnaive`            | ①의 테스트(`before/NaiveTest`)만 돈다                         |
| `-Pparallel`         | JUnit 병렬 실행을 켠다                                        |
| `-Pargs='record'`    | `legacyLab`: v0로 골든 마스터를 다시 기록                     |
| `-Pargs='diff <판>'` | `legacyLab`: 기록과 견준다                                    |
| `-Pargs=tz`          | `legacyLab`: `Clock` 이음매와 원본의 시간대 차이(concept 3-2) |

`legacyTest`는 실패가 있어도 빌드를 멈추지 않는다(`ignoreFailures`). 몇 개가 깨졌는지가 결과라서다. 테스트별 결과를 보려면 `-q` 대신 `--console=plain`을 쓴다.

> Windows PowerShell에서는 `-P` 인자를 통째로 따옴표로 감싼다. 예: `.\gradlew legacyTest "-Pimpl=r2"`, `.\gradlew legacyLab "-Pargs=diff r2"`.

## ① 고치기 전 코드에 그냥 쓴 테스트

```bash
./gradlew --console=plain legacyTest -Pnaive
```

```text
NaiveTest > 일반_회원_2만원() FAILED
    java.lang.IllegalStateException: 고객 DB 연결 없음 (customerId=1)
1 test completed, 1 failed
```

계산에 들어가기 전, `CustomerDirectory.gradeOf`에서 터진다.

## ② 동작 고정 테스트 — 0을 적고 받아 적기

`CharacterizationTest.java`의 기대값 12개를 모두 `0`으로 바꾸고 돌렸을 때의 출력이다(지금 레포에는 받아 적은 값이 들어 있다. 따라 해 보려면 몇 개만 0으로 바꾼다).

```bash
./gradlew --console=plain legacyTest
```

```text
CharacterizationTest > 골드_할인_경계() FAILED
    org.opentest4j.AssertionFailedError: expected: <0> but was: <47500>
CharacterizationTest > 배송비_경계_아래() FAILED
    org.opentest4j.AssertionFailedError: expected: <0> but was: <32999>
CharacterizationTest > 골드_할인_경계_아래() FAILED
    org.opentest4j.AssertionFailedError: expected: <0> but was: <49999>
CharacterizationTest > 주말_쿠폰_순서() FAILED
    org.opentest4j.AssertionFailedError: expected: <0> but was: <32100>
CharacterizationTest > VIP_주말_쿠폰() FAILED
    org.opentest4j.AssertionFailedError: expected: <0> but was: <38800>
CharacterizationTest > 배송비_경계() FAILED
    org.opentest4j.AssertionFailedError: expected: <0> but was: <30000>
CharacterizationTest > 쿠폰_빼고_배송비() FAILED
    org.opentest4j.AssertionFailedError: expected: <0> but was: <30000>
CharacterizationTest > VIP_할인으로_배송비_경계_밑으로() FAILED
    org.opentest4j.AssertionFailedError: expected: <0> but was: <32700>
CharacterizationTest > 빈_주문() FAILED
    org.opentest4j.AssertionFailedError: expected: <0> but was: <3000>
CharacterizationTest > 쿠폰이_금액보다_크면() FAILED
    org.opentest4j.AssertionFailedError: expected: <0> but was: <-4000>
CharacterizationTest > 주말_할인() FAILED
    org.opentest4j.AssertionFailedError: expected: <0> but was: <38800>
CharacterizationTest > 원_단위_반올림() FAILED
    org.opentest4j.AssertionFailedError: expected: <0> but was: <32100>
ExampleTest > 일반_회원_2만원이면_배송비가_붙는다() PASSED
ExampleTest > VIP는_10퍼센트_할인() PASSED
ExampleTest > 골드는_5만원_넘으면_5퍼센트_할인() PASSED
GoldenMasterTest > 기록과_같다() PASSED
16 tests completed, 12 failed
```

- 순서는 JUnit이 정한다. 소스 순서와 다르다.
- 예제 3개 · 골든 마스터 1개는 처음부터 초록이다(예제는 맞는 값을 알고 썼고, 골든 마스터는 ③에서 기록했다).

받아 적은 뒤:

```bash
./gradlew --console=plain legacyTest
```

모두 초록이면 Gradle은 테스트 이름만 `PASSED`로 찍고 요약 줄은 찍지 않는다. 개수는 `build/test-results/legacyTest/*.xml`의 `tests=` · `failures=`로 본다.

```bash
grep -ho 'tests=.*failures="[0-9]*"' build/test-results/legacyTest/*.xml
```

```text
tests="12" skipped="0" failures="0"
tests="3" skipped="0" failures="0"
tests="1" skipped="0" failures="0"
```

## ③ 골든 마스터 기록

```bash
./gradlew -q legacyLab -Pargs=record
```

```text
기록: 10,000건 → src/legacyTest/resources/golden/orders.txt (109,738바이트)
```

파일은 `번호 금액` 한 줄씩이다.

```bash
head -3 src/legacyTest/resources/golden/orders.txt
```

```text
1 43770
2 -4570
3 22400
```

씨앗(`LegacyLab.SEED`)과 건수(`N`)를 바꾸지 않는 한 다시 기록해도 같은 파일이 나온다. `git diff`가 비어 있으면 그대로다.

## ④ 판마다 세 묶음 돌리기

### 골든 마스터와 견주기

```bash
./gradlew -q legacyLab -Pargs='diff r2'
```

판 여덟 개의 출력(처음 세 건까지 보여 준다). 주문은 `#번호 등급 요일 단가×수량 … 쿠폰 금액`이고, 수량 1은 생략했다:

```text
v0 (원본(이음매만 냄))
  10,000건 중 0건 다름 · 그중 기록이 음수 0건
r0 (메서드 추출 — 맞는 리팩터링)
  10,000건 중 0건 다름 · 그중 기록이 음수 0건
r1 (double → BigDecimal, 마지막에 HALF_UP)
  10,000건 중 9건 다름 · 그중 기록이 음수 9건
  차이(지금 − 기록)별 건수: -1원 9건
  처음 몇 건 — 주문 → 기록 / 지금
  #121 VIP 일 900×2 4900 900 9900 쿠폰 50000 → -30,222 / -30,223
  #2648 VIP 토 1500×3 12000×2 쿠폰 50000 → -20,619 / -20,620
  #3688 VIP 일 1500 쿠폰 50000 → -44,190 / -44,191
r2 (주말 할인을 쿠폰보다 먼저)
  10,000건 중 1,059건 다름 · 그중 기록이 음수 128건
  차이(지금 − 기록) 6가지: -1,500원 ~ +2,850원
  처음 몇 건 — 주문 → 기록 / 지금
  #3 BASIC 토 25000 쿠폰 5000 → 22,400 / 22,250
  #9 BASIC 토 900×2 9900 1500 쿠폰 50000 → -32,696 / -34,196
  #13 BASIC 토 25000×2 쿠폰 10000 → 38,800 / 38,500
r3 (배송비 조건 < 를 <= 로)
  10,000건 중 0건 다름 · 그중 기록이 음수 0건
r4 (할인마다 바로 반올림)
  10,000건 중 134건 다름 · 그중 기록이 음수 0건
  차이(지금 − 기록)별 건수: -3,000원 23건 · -1원 60건 · +1원 51건
  처음 몇 건 — 주문 → 기록 / 지금
  #141 GOLD 토 900×2 33333 9900×3 쿠폰 50000 → 14,244 / 14,243
  #234 GOLD 일 33333×2 25000 900×3 4900×3 쿠폰 50000 → 52,004 / 52,005
  #333 VIP 일 33333×3 1500×3 33333×2 쿠폰 3000 → 146,517 / 146,518
r5 (Math.round 대신 (long) 변환)
  10,000건 중 1,189건 다름 · 그중 기록이 음수 22건
  차이(지금 − 기록)별 건수: -1원 1,167건 · +1원 22건
  처음 몇 건 — 주문 → 기록 / 지금
  #1 VIP 화 900×2 33333 12000 1500 → 43,770 / 43,769
  #10 GOLD 금 33333×3 9900×2 900×3 33333×2 쿠폰 50000 → 129,707 / 129,706
  #19 GOLD 월 9900 33333×2 → 72,738 / 72,737
fix (쿠폰이 더 크면 0원 — 일부러 고친 동작)
  10,000건 중 665건 다름 · 그중 기록이 음수 526건
  차이(지금 − 기록) 314가지: +97원 ~ +49,190원
  처음 몇 건 — 주문 → 기록 / 지금
  #2 VIP 금 900×3 쿠폰 10000 → -4,570 / 3,000
  #8 GOLD 화 25000×2 쿠폰 50000 → 500 / 3,000
  #9 BASIC 토 900×2 9900 1500 쿠폰 50000 → -32,696 / 3,000
```

- "차이(지금 − 기록)"는 판이 기록보다 몇 원 많은지다. 종류가 셋 이하면 건수를, 넘으면 가장 작은 값 ~ 가장 큰 값만 보여 준다.
- `diff`는 기록 줄 수가 `N`과 다르면 멈춘다(생성기를 바꾸고 다시 기록하지 않은 경우).

### 씨앗을 바꾸면 — 골든 마스터가 r3를 놓친 건 운인가

```bash
./gradlew -q legacyLab -Pargs='seeds r3 50'
```

씨앗 1 ~ 50으로 주문을 1만 건씩 새로 만들어, 기록 파일 없이 v0와 r3를 바로 견준다.

```text
r3: 씨앗 50개 중 43개가 잡음 (씨앗마다 다른 건수)
  0 0 3 1 3 2 1 1 1 4 3 2 0 2 3 1 2 1 1 0 1 3 2 1 1
  3 2 4 2 1 0 4 2 0 2 1 3 1 3 3 1 0 2 3 1 2 1 3 4 3
```

숫자는 씨앗 1부터 차례로, 그 씨앗에서 다른 건수다. 이 노트의 씨앗(`20261224`)은 0건 쪽이었다.

### 같은 테스트를 판만 바꿔

```bash
./gradlew --console=plain legacyTest -Pimpl=r2
```

판마다 깨진 테스트(통과한 줄은 뺐다):

```text
== -Pimpl=r1
GoldenMasterTest > 기록과_같다() FAILED
    org.opentest4j.AssertionFailedError: 10,000건 중 9건 다름
        처음: #121 VIP 일 900×2 4900 900 9900 쿠폰 50000 → -30222 / -30223
== -Pimpl=r2
CharacterizationTest > 주말_쿠폰_순서() FAILED
    org.opentest4j.AssertionFailedError: expected: <32100> but was: <31800>
CharacterizationTest > VIP_주말_쿠폰() FAILED
    org.opentest4j.AssertionFailedError: expected: <38800> but was: <38650>
GoldenMasterTest > 기록과_같다() FAILED
    org.opentest4j.AssertionFailedError: 10,000건 중 1,059건 다름
        처음: #3 BASIC 토 25000 쿠폰 5000 → 22400 / 22250
== -Pimpl=r3
CharacterizationTest > 배송비_경계() FAILED
    org.opentest4j.AssertionFailedError: expected: <30000> but was: <33000>
== -Pimpl=r4
GoldenMasterTest > 기록과_같다() FAILED
    org.opentest4j.AssertionFailedError: 10,000건 중 134건 다름
        처음: #141 GOLD 토 900×2 33333 9900×3 쿠폰 50000 → 14244 / 14243
== -Pimpl=r5
CharacterizationTest > 원_단위_반올림() FAILED
    org.opentest4j.AssertionFailedError: expected: <32100> but was: <32099>
GoldenMasterTest > 기록과_같다() FAILED
    org.opentest4j.AssertionFailedError: 10,000건 중 1,189건 다름
        처음: #1 VIP 화 900×2 33333 12000 1500 → 43770 / 43769
== -Pimpl=fix
CharacterizationTest > 쿠폰이_금액보다_크면() FAILED
    org.opentest4j.AssertionFailedError: expected: <-4000> but was: <3000>
GoldenMasterTest > 기록과_같다() FAILED
    org.opentest4j.AssertionFailedError: 10,000건 중 665건 다름
        처음: #2 VIP 금 900×3 쿠폰 10000 → -4570 / 3000
```

v0 · r0은 16개 모두 초록이었다. 이 출력을 묶은 표가 [concept 5절](concept.md#5-일곱-판으로-시험하기--어느-테스트가-무엇을-잡나)이다.

판 여덟 개를 한 번에 돌리는 반복문. 안쪽 두 줄은 셸과 상관없이 같고, 반복문 문법만 다르다.

```bash
for impl in v0 r0 r1 r2 r3 r4 r5 fix          # fish
  ./gradlew -q legacyTest -Pimpl=$impl
  echo $impl
  grep -ho 'failures="[0-9]*"' build/test-results/legacyTest/*.xml
end
```

```bash
for impl in v0 r0 r1 r2 r3 r4 r5 fix; do      # zsh · bash
  ./gradlew -q legacyTest -Pimpl=$impl
  echo $impl
  grep -ho 'failures="[0-9]*"' build/test-results/legacyTest/*.xml
done
```

`v0 r3`만 돌린 출력:

```text
v0
failures="0"
failures="0"
failures="0"

16 tests completed, 1 failed
r3
failures="1"
failures="0"
failures="0"
```

- `failures=`는 파일 이름 순서(Characterization · Example · GoldenMaster)로 나온다.
- `-q`여도 실패가 있으면 Gradle이 `16 tests completed, 1 failed` 한 줄을 찍는다. 테스트가 끝날 때 찍히므로 **그 판의 이름(echo)보다 먼저** 나온다. 위의 줄은 r3의 것이다.
- 이 출력은 fish · zsh에서 같았다.

## ⑤ 병렬 실행 — static 이음매 덮어쓰기

```bash
./gradlew --console=plain legacyTest -Pparallel
```

10번 돌린 깨진 수(16개 중): 7 · 10 · 8 · 7 · 9 · 8 · 7 · 7 · 7 · 8. 한 번의 출력 예:

```text
ExampleTest > 일반_회원_2만원이면_배송비가_붙는다() FAILED
    org.opentest4j.AssertionFailedError: expected: <23000> but was: <22400>
CharacterizationTest > 골드_할인_경계() FAILED
    org.opentest4j.AssertionFailedError: expected: <47500> but was: <46075>
ExampleTest > 골드는_5만원_넘으면_5퍼센트_할인() FAILED
    org.opentest4j.AssertionFailedError: expected: <95000> but was: <92150>
ExampleTest > VIP는_10퍼센트_할인() FAILED
    org.opentest4j.AssertionFailedError: expected: <90000> but was: <87300>
CharacterizationTest > 골드_할인_경계_아래() FAILED
    org.opentest4j.AssertionFailedError: expected: <49999> but was: <48499>
CharacterizationTest > 배송비_경계_아래() FAILED
    org.opentest4j.AssertionFailedError: expected: <32999> but was: <32099>
CharacterizationTest > VIP_할인으로_배송비_경계_밑으로() FAILED
    org.opentest4j.AssertionFailedError: expected: <32700> but was: <31809>
CharacterizationTest > 배송비_경계() FAILED
    org.opentest4j.AssertionFailedError: expected: <30000> but was: <32100>
CharacterizationTest > 쿠폰_빼고_배송비() FAILED
    org.opentest4j.AssertionFailedError: expected: <30000> but was: <29190>
CharacterizationTest > 주말_쿠폰_순서() FAILED
    java.lang.IllegalStateException: 고객 DB 연결 없음 (customerId=1)
```

### 락을 붙이면

세 테스트 클래스 위에 `@ResourceLock("seams")`(import `org.junit.jupiter.api.parallel.ResourceLock`)를 붙이고 같은 명령을 10번: 10번 모두 깨진 것 0개(②의 `grep`으로 12 · 3 · 1개, failures 0 확인).

`ExampleTest` · `CharacterizationTest`에만 붙이고 `GoldenMasterTest`는 빼고 5번: 깨진 수 4 · 2 · 4 · 3 · 3.

확인한 뒤 붙인 줄은 지웠다.

## ⑥ 검토에서 더 잰 것

concept의 "직접 해 보기" · 예측의 답이다. 판 `r6` · `r7` · 추가 테스트는 레포에 넣지 않았다(학습자가 직접 만든다). 잴 때만 넣었다가 지웠다.

| 무엇                                                      | 명령                                     | 결과                                             |
| --------------------------------------------------------- | ---------------------------------------- | ------------------------------------------------ |
| 원본 `before/`에 이음매를 내고 `NaiveTest`를 고치기 (3-2) | `legacyTest -Pnaive` · `git diff --stat` | `PASSED` · 두 파일만 바뀜(9줄 · 15줄)            |
| `Clock.systemDefaultZone()` 이음매 (3-2)                  | `legacyLab -Pargs=tz`                    | 아래 출력                                        |
| 표에 없는 조합: 골드 6만 − 1만 · 토 (4-1)                 | 기대값 0으로 v0 · r2                     | `but was: <45590>` · r2는 `<45290>`              |
| 주말 = 토요일만인 판 r7 (4-2)                             | `-Pimpl=r7` · `diff r7`                  | 동작 고정 0/12 · 예제 0/3 · 골든 1,325건 다름    |
| 등급 `switch` 판 r6 (5절)                                 | `-Pimpl=r6` · `diff r6`                  | 셋 다 초록 · 골든 0건 다름                       |
| r6 + 등급 없음 테스트 (5절)                               | 기대값 0으로 v0 · r6                     | `but was: <23000>` · r6는 `NullPointerException` |

```bash
./gradlew -q legacyLab -Pargs=tz
```

```text
기본 시간대 Asia/Seoul · Clock 이음매의 시간대 UTC
서울 12-26 00:30 — 원본 SATURDAY · Clock 이음매 FRIDAY
```

## 정리

만든 것은 `build/` 아래뿐이다. 골든 마스터를 다시 기록했다면 `git diff src/legacyTest/resources/golden/`이 비어 있는지 본다. 비어 있지 않으면 `git checkout -- src/legacyTest/resources/golden/orders.txt`로 되돌린다.
