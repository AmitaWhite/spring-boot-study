# 두 스레드가 같은 변수를 볼 때 — 재배치 · happens-before · 안전한 공개 (JCStress)

> **심화 노트** — [기초 06의 8절](../basics/06-concurrency.md#8-가시성--바꾼-값이-다른-스레드에-보일까)(가시성)에서 갈라졌다. 8-2절의 "CPU도 비슷한 일을 한다"는 한 줄과 8-3절의 장치 표를 한 번 더 판다. 1년 차 추천 경로에는 없다. 그 절을 읽고, 궁금할 때 펼친다.

설정 파일을 다시 읽어 새 `Config` 객체로 바꿔 끼우는 스레드가 있다. 요청 스레드가 새 객체를 받았는데, 안의 값이 비어 보일 수 있을까?
작업 스레드가 데이터를 다 채운 뒤 "준비됐다" 플래그를 켠다. 다른 스레드가 플래그를 보고 데이터를 읽으면, 다 채워진 값을 볼까?
싱글톤 빈 안에 `if (cache == null) cache = load();`로 만든 지연 초기화 캐시가 있다. 요청 두 개가 동시에 처음 들어오면 몇 번 만들까?
요청 수를 `volatile int count`에 `count++`로 센다. `volatile`이니 값이 새지 않을까?

모두 "한 스레드가 쓴 것이 다른 스레드에게 **언제, 어떤 순서로** 보이나"라는 질문이다. 기초 06의 8절은 JIT가 `stop`을 한 번만 읽어서 반복문이 안 멈추는 장면을 봤다. 이 노트는 OpenJDK의 동시성 테스트 도구 **JCStress**([OpenJDK jcstress 프로젝트](https://openjdk.org/projects/code-tools/jcstress/))로 두 스레드를 수억 번 겨루게 해서, 어떤 결과 조합이 **몇 번** 나오는지 센다.

실무와의 거리: JCStress를 실무 코드에 쓸 일은 드물다. 가져갈 것은 공유 필드에 `volatile` · `final` · `Atomic` · 락 중 무엇을 붙일지 고르는 눈이다([6절 PR에서 물어볼 것](#6-할-수-있다--pr에서-물어볼-것)). 그보다 먼저인 **0번은 공유하지 않는 것**이다. 싱글톤 빈에 요청마다 다른 값을 필드로 두지 말고, 지역 변수나 메서드 파라미터로 넘긴다([기초 07의 8절](../basics/07-web.md#8-직접-해-보기--세션-값-덮어쓰기)). 이 노트는 그래도 공유해야 하는 필드를 다룬다.

예제는 절마다 JCStress 테스트 클래스 하나다. 1 · 2절은 `StoreBuffer`(각자 쓰고 상대 읽기), 3절은 `MessagePassing`(채우고 깃발), 4절은 `LostUpdate`(`++`)와 `LazyInit`(없으면 만든다), 5절은 `Publication`(객체 공개)이다. 클래스 안에는 장치만 바꾼 변형이 여럿 있다(`Plain` · `Volatile` 등). 3-2 · 4-1 · 4-2에서 실무 모양을 보여 주는 `Config` · `Rule` 코드는 레포에 없는 설명용 예시다.

절차와 원본 출력은 [runbook.md](runbook.md).

> **먼저 읽으면 좋은 것**
>
> - [기초 06. 동시성](../basics/06-concurrency.md) **(가장 중요)** — 2절 경쟁 조건, 3절 원자성, 8절 가시성(특히 8-3 장치 표와 happens-before 한 줄)
> - [기초 03. JVM 3절](../basics/03-jvm.md#3-인터프리터와-jit--첫-요청이-느린-이유) — 인터프리터 · C1 · C2
> - [거짓 공유 노트 2-2절](../false-sharing/concept.md#2-2-캐시-라인에는-주인이-하나다) — 쓰기 대기열(store buffer). 안 읽었어도 2절에서 필요한 만큼 풀어 둔다

환경: JDK 21.0.10(Amazon Corretto), macOS · Intel i5-8259U(x86, 물리 코어 4개 · 논리 8개). JCStress 0.16(이 실험 때문에 새로 받았다, 실험 소스 세트 `src/jmm`에만 넣었다). 모든 테스트를 **두 번** 돌렸다(아래 "1회차 · 2회차"). 몇몇은 확인하려고 더 돌렸다. 이 노트의 주된 결과는 건수가 아니라 **0이냐 아니냐**다. 돌리는 방식(quick 모드, 컴파일 설정 14가지 = 보통 9 + stress 5)은 [runbook "컴파일 설정 14가지"](runbook.md#컴파일-설정-14가지)에 있다.

## 목차

1. [JCStress는 무엇을 세나](#1-jcstress는-무엇을-세나)
2. [`(0, 0)`은 누가 만들었나 — 쓰고 나서 읽기](#2-0-0은-누가-만들었나--쓰고-나서-읽기)
3. [채우고 깃발 — 순서가 뒤집혀 보일까](#3-채우고-깃발--순서가-뒤집혀-보일까)
4. [순서가 아니라 덩어리 — `++`와 "없으면 만든다"](#4-순서가-아니라-덩어리--와-없으면-만든다)
5. [만들어 건 객체가 비어 보일까 — 객체 공개](#5-만들어-건-객체가-비어-보일까--객체-공개)
6. [할 수 있다 · PR에서 물어볼 것](#6-할-수-있다--pr에서-물어볼-것)
7. [핵심 정리 · 지금은 건너뛰어도 되는 것](#7-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. JCStress는 무엇을 세나

두 스레드가 각자 자기 변수에 1을 쓰고, **상대** 변수를 읽는다. 이것이 JCStress 테스트 하나다(`StoreBuffer.java`, 이 절에서는 `desc`와 `Expect.`를 줄였다. 실제 코드는 `Expect.ACCEPTABLE`처럼 쓴다).

```java
// StoreBuffer.java · Plain — desc · Expect. 줄임
@JCStressTest
@Outcome(id = {"0, 1", "1, 0", "1, 1"}, expect = ACCEPTABLE)
@Outcome(id = "0, 0", expect = ACCEPTABLE_INTERESTING)
@State
public static class Plain {
    int x, y;

    @Actor public void a(II_Result r) { x = 1; r.r1 = y; }
    @Actor public void b(II_Result r) { y = 1; r.r2 = x; }
}
```

| 표시        | 뜻                                                                                                    |
| ----------- | ----------------------------------------------------------------------------------------------------- |
| `@State`    | 두 스레드가 같이 만지는 객체. 한 판마다 새로 만든다                                                   |
| `@Actor`    | 스레드 하나가 한 판에 한 번 돈다. JCStress가 actor들을 동시에 출발시키려 애쓴다                       |
| `II_Result` | 결과를 담는 칸. `II`는 int 두 칸(`r1`, `r2`)                                                          |
| `@Outcome`  | 결과 조합마다 붙이는 표                                                                               |
| `@Arbiter`  | 두 actor가 다 끝난 뒤 한 번 돈다([4절 `++` 실험](#4-순서가-아니라-덩어리--와-없으면-만든다)에서 쓴다) |

`@Outcome`의 표는 셋이다. `ACCEPTABLE`(정상), `ACCEPTABLE_INTERESTING`(나와도 되지만 눈여겨볼 결과), `FORBIDDEN`(나오면 테스트 실패)([JCStress 0.16 `Expect.java`](https://github.com/openjdk/jcstress/blob/0.16/jcstress-core/src/main/java/org/openjdk/jcstress/annotations/Expect.java)). JCStress는 이 판을 수억 번 되풀이하고, 결과 조합마다 몇 번 나왔는지 센다.

명령에는 `-Pargs='-v'`를 붙인다. 그래야 모든 테스트의 합계표가 찍힌다. 빼면 관심 결과가 안 나온 테스트는 표 없이 `Failed tests: No matches`(실패 없음 = 통과)만 남는다.

**실험 준비** — `x` · `y`는 판마다 0에서 시작한다(`@State` 객체를 판마다 새로 만든다). 한 판에서 `a`와 `b`가 한 번씩 돌고, 둘이 읽은 값이 결과 조합 `r1, r2` 하나가 된다. quick 모드에서는 컴파일 설정마다 JVM을 하나 띄워 200ms씩 5번 되풀이한다([runbook "컴파일 설정 14가지"](runbook.md#컴파일-설정-14가지)). 볼 것은 `(0, 0)` 줄의 `SAMPLES`가 0인지다.

> **예측.** 두 스레드가 코드에 적힌 순서대로만 돈다고 치자. 어느 쪽이 먼저든 한쪽은 이미 1을 썼으니, 나중에 읽는 쪽은 1을 본다. 그러면 `(0, 0)`은 나올 수 없다. 정말 한 번도 안 나올까?

```bash
# StoreBuffer.java · Plain — 태스크는 build.gradle · jmmLab
./gradlew -q jmmLab -Ptest=StoreBuffer.Plain -Pargs='-v'
```

**출력 읽는 법** — 맨 앞의 `[N/A]` 줄과 자바 예외 몇 개는 JCStress가 환경을 살피는 단계의 실패다. 바로 위에 `all failures are non-fatal`이라고 적혀 있는 대로 결과와 상관없다. 테스트 하나의 결과는 `[OK] 테스트 이름` 줄로 시작하고, 그 아래 `Results across all configurations` 표가 합계다. 맨 끝의 `RUN RESULTS:`는 `Interesting tests`(관심 결과가 나온 테스트) · `Failed tests`(`Forbidden`이 나온 테스트) · `All remaining tests`(나머지) 순서의 요약이다. 표의 열 뜻은 답 안에 있다.

<details>
<summary>답 펼치기</summary>

1회차의 끝부분이다.

```text
.......... [OK] com.example.demo.notes.jmm.StoreBuffer.Plain

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0    5,778,165    1.00%  Interesting  둘 다 상대의 쓰기를 못 봤다
    0, 1  285,880,137   49.61%   Acceptable  순서대로 돈 결과
    1, 0  284,544,913   49.38%   Acceptable  순서대로 돈 결과
    1, 1       22,209   <0.01%   Acceptable  순서대로 돈 결과
```

"불가능한" `(0, 0)`이 **1.00%** 나왔다. 2회차는 0.96%다. 100판에 한 번꼴로 두 스레드가 **둘 다** 상대의 쓰기를 못 봤다.

| 열            | 뜻                                                  |
| ------------- | --------------------------------------------------- |
| `RESULT`      | 결과 조합. 여기서는 `r1, r2`                        |
| `SAMPLES`     | 그 조합이 나온 판 수                                |
| `FREQ`        | 전체 판 중 비율                                     |
| `EXPECT`      | `@Outcome`에 붙인 표. `Forbidden`이 0이 아니면 실패 |
| `DESCRIPTION` | `@Outcome`의 `desc`                                 |

`(1, 1)`이 아주 드문 것도 눈여겨 둔다. 결론만 먼저 말하면, 두 스레드가 겹쳐 돈 판이 여기서는 `(1, 1)` 대신 `(0, 0)`으로 나왔기 때문으로 본다. [2-2 volatile로 바꾸면](#2-2-volatile로-바꾸면)의 해 볼 거리에서 다시 본다.

맨 위의 `Results across all configurations`는 **컴파일 설정 14가지를 합친** 값이다. JCStress는 actor 메서드마다 **인터프리터**(바이트코드를 한 줄씩 해석해 실행) · **C1**(빨리 번역하고 최적화는 적당히 하는 JIT) · **C2**(오래 걸려도 공격적으로 최적화하는 JIT) 중 무엇으로 돌릴지 정해서, 조합마다 따로 돌린다. `-v`를 붙이면 설정마다 결과가 찍힌다.

비율에 대한 단서 하나. JCStress는 두 스레드를 **딱 붙여 출발시킨다.** 이 노트의 비율은 그 조건의 값이지, 실제 서비스에서 나오는 빈도가 아니다. 가져갈 것은 **0이냐 아니냐**다. 이 단서는 이 노트의 모든 비율에 붙는다.

</details>

---

## 2. `(0, 0)`은 누가 만들었나 — 쓰고 나서 읽기

1절 `StoreBuffer.Plain`의 `(0, 0)`은 누가 만들었을까. JIT가 `x = 1`과 `y 읽기`의 순서를 바꿨을 수도 있고, CPU가 바꿨을 수도 있다.

**실험 준비** — 1절과 같은 명령이다. `-v`를 붙였으니 합계표 말고도 설정마다 덩어리가 하나씩 찍힌다. 덩어리의 `Compilation:` 아래 두 줄이 actor 이름(`a`, `b`)과 그 actor가 돈 방식이다. 이 노트는 설정을 `첫째 actor/둘째 actor`로 적는다(여기서는 `a/b`). 볼 것은 `a: Interpreter`, `b: Interpreter`인 덩어리의 `(0, 0)` 줄이다.

> **예측.** 두 actor를 **모두 인터프리터**로 돌린 설정(Interpreter/Interpreter)이 있다. JIT가 손대지 않은 코드다. 여기서도 `(0, 0)`이 나올까?

```bash
# StoreBuffer.java · Plain
./gradlew -q jmmLab -Ptest=StoreBuffer.Plain -Pargs='-v'
```

<details>
<summary>답 펼치기</summary>

2회차의 그 덩어리다(`JVM args:` 줄은 80열을 넘어서 runbook에서도 뺐다).

```text
.......... [OK] com.example.demo.notes.jmm.StoreBuffer.Plain

  Scheduling class:
    a: package group free, core group free
    b: package group free, core group free

  CPU allocation: unspecified

  Compilation: split
    a: Interpreter
    b: Interpreter

  Fork: #1

  RESULT    SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0    246,323    1.44%  Interesting  둘 다 상대의 쓰기를 못 봤다
    0, 1  9,728,984   56.87%   Acceptable  순서대로 돈 결과
    1, 0  7,124,559   41.65%   Acceptable  순서대로 돈 결과
    1, 1      6,297    0.04%   Acceptable  순서대로 돈 결과
```

두 회차를 모으면 이렇다.

| 설정                    | 1회차             | 2회차             |
| ----------------------- | ----------------- | ----------------- |
| Interpreter/Interpreter | 229,443건 (1.32%) | 246,323건 (1.44%) |

나온다. 14가지 설정 **모두**에서 나왔다(runbook ② 2절 — 설정별 `(0, 0)`). JIT가 없어도 생기니, 순서를 바꾼 것은 **CPU**다.

</details>

[거짓 공유 노트 2-2절](../false-sharing/concept.md#2-2-캐시-라인에는-주인이-하나다)에서 본 **쓰기 대기열**(store buffer)이 범인이다. 코어는 쓸 값을 대기열에 넣고 **바로 다음 명령으로** 간다. 대기열에 있는 값은 아직 캐시에 안 갔으니 다른 코어에게 안 보인다([인텔 SDM 3A권](https://cdrdv2-public.intel.com/929359/253668-093-sdm-vol-3a.pdf) 14.10절 · 11.2.3.5절, 아래 `(0, 0)`과 같은 예는 [x86-TSO 논문](https://www.cl.cam.ac.uk/~pes20/weakmemory/cacm.pdf)의 SB).

```text
코어 A: x = 1 → A의 대기열에 넣음
코어 B: y = 1 → B의 대기열에 넣음
코어 A: y 읽기 → 0  (B의 1은 아직 B의 대기열에)
코어 B: x 읽기 → 0  (A의 1은 아직 A의 대기열에)
→ (0, 0). 나중에 둘 다 캐시로 나가지만, 이미 읽은 뒤다
```

코드에 적은 순서와 다른 코어가 **보는** 순서가 다른 것을 **재배치**(reordering)라고 부른다. 코어 A는 "x 쓰기 → y 읽기"로 돌았지만, 코어 B의 눈에는 "y 읽기 → x 쓰기"로 보인 셈이다.

CPU마다 어떤 재배치를 허락하는지 규칙이 정해져 있다. 이 맥의 x86 CPU는 **TSO**(Total Store Order, x86의 메모리 순서를 정리한 모델 이름. 인텔 설명서는 "processor ordering"이라고 부른다)를 따른다. TSO가 바꾸는 순서는 하나뿐이다([인텔 SDM 3A권](https://cdrdv2-public.intel.com/929359/253668-093-sdm-vol-3a.pdf) 11.2.2절).

| 코드의 순서 (앞 → 뒤) | x86(TSO)이 바꾸나  |
| --------------------- | ------------------ |
| 쓰기 → 읽기           | **바꾼다** (이 절) |
| 쓰기 → 쓰기           | 안 바꾼다          |
| 읽기 → 읽기           | 안 바꾼다          |
| 읽기 → 쓰기           | 안 바꾼다          |

ARM(애플 실리콘 맥, AWS Graviton 등)은 넷 다 바꿀 수 있다([JSR-133 Cookbook](https://gee.cs.oswego.edu/dl/jmm/cookbook.html)의 프로세서 표에서 ARM은 네 순서 모두 `dmb`가 필요하다). 이 노트는 x86에서만 쟀다.

### 2-1. release · acquire로 바꾸면

실무 코드의 "깃발"은 대부분 `volatile`보다 약한 약속으로도 규칙상 충분하다([3절 채우고 깃발](#3-채우고-깃발--순서가-뒤집혀-보일까) 모양, 이 노트에서 재지는 않았다). 그럼 "쓰고 나서 읽기"에도 충분할까?

그 약한 약속이 `VarHandle`의 release · acquire다. **`VarHandle`**은 필드 하나를 가리키는 손잡이 객체로, 읽기 · 쓰기마다 약속의 세기를 골라 쓸 수 있다(JDK 9부터, [JDK 21 `VarHandle` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/invoke/VarHandle.html)). 아래 `X` · `Y`는 필드 `x` · `y`를 가리키는 `VarHandle`이다(만드는 코드는 `StoreBuffer.java`).

- **release 쓰기**(`setRelease`): 이 쓰기보다 **앞에서** 한 일은 이 쓰기 뒤로 못 간다.
- **acquire 읽기**(`getAcquire`): 이 읽기보다 **뒤에서** 할 일은 이 읽기 앞으로 못 온다.

```java
// StoreBuffer.java · AcquireRelease · a() · b()
@Actor public void a(II_Result r) {
    X.setRelease(this, 1); r.r1 = (int) Y.getAcquire(this);
}
@Actor public void b(II_Result r) {
    Y.setRelease(this, 1); r.r2 = (int) X.getAcquire(this);
}
```

**실험 준비** — 필드 · 결과 조합은 `StoreBuffer.Plain`과 같고, 쓰기 · 읽기만 `VarHandle`로 바꿨다. 볼 것은 합계표의 `(0, 0)` 줄이다.

> **예측.** 쓰기는 release, 읽기는 acquire로 바꿨다. `(0, 0)`은 어떻게 될까?

```bash
# StoreBuffer.java · AcquireRelease
./gradlew -q jmmLab -Ptest=StoreBuffer.AcquireRelease -Pargs='-v'
```

<details>
<summary>답 펼치기</summary>

| `StoreBuffer`    | 1회차 `(0, 0)` | 2회차 `(0, 0)` |
| ---------------- | -------------- | -------------- |
| `Plain`          | 1.00%          | 0.96%          |
| `AcquireRelease` | **0.56%**      | **0.59%**      |

사라지지 않았다. 규칙을 다시 보면 이유가 보인다.

```text
X.setRelease(1)   ← 앞의 일은 이 아래로 못 내려온다
Y.getAcquire()    ← 뒤의 일은 이 위로 못 올라간다
→ "release 쓰기 다음 acquire 읽기" 사이는 아무도 묶지 않는다
```

release는 **앞쪽**만, acquire는 **뒤쪽**만 묶는다. 둘 사이의 "쓰기 → 읽기"는 약속 밖이라, 쓰기 대기열이 그대로 일한다.

절반쯤으로 줄어든 건 약속이 세져서가 아니다. 설정별로 보면(2회차) 이렇다.

| 설정                    | `Plain` | `AcquireRelease` |
| ----------------------- | ------- | ---------------- |
| C2/C2                   | 2.25%   | 1.59%            |
| C1/C1                   | 0.43%   | 0건              |
| Interpreter/Interpreter | 1.44%   | 0.03%            |

C2끼리는 `Plain`과 비슷하다. C2가 아닌 칸에서 거의 0이다. JDK 21의 `Unsafe.java`를 열어 보면 [`putIntRelease`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/jdk/internal/misc/Unsafe.java#L2244-L2248)는 `putIntVolatile`을, [`getIntAcquire`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/jdk/internal/misc/Unsafe.java#L2180-L2184)는 `getIntVolatile`을 부른다. C2가 아닌 경로에서는 사실상 `volatile`로 돈 것으로 본다. 실제 서버의 뜨거운 코드는 C2로 돈다. 그러니 기준은 C2 칸이다.

</details>

### 2-2. volatile로 바꾸면

> **예측.** 이번에는 `x`, `y`를 `volatile int`로 바꿨다(`StoreBuffer.Volatile`). `(0, 0)`은 몇 건일까?

```bash
# StoreBuffer.java · Volatile
./gradlew -q jmmLab -Ptest=StoreBuffer.Volatile -Pargs='-v'
```

<details>
<summary>답 펼치기</summary>

```text
  RESULT      SAMPLES     FREQ      EXPECT  DESCRIPTION
    0, 0            0    0.00%   Forbidden  volatile이면 나오면 안 된다
    0, 1  133,582,120   46.79%  Acceptable  순서대로 돈 결과
    1, 0  148,625,489   52.06%  Acceptable  순서대로 돈 결과
    1, 1    3,298,519    1.16%  Acceptable  순서대로 돈 결과
```

(2회차. 1회차는 `-v` 없이 돌려 표는 없고 `Failed tests: No matches`로 통과했다)

0이다. 자바 메모리 모델(JMM, 여러 스레드가 메모리를 어떻게 보는지 정한 자바의 규칙)은 `volatile` 읽기 · 쓰기끼리는 **모든 스레드가 하나의 같은 순서**로 보게 약속한다([JLS 17.4.4](https://docs.oracle.com/javase/specs/jls/se21/html/jls-17.html#jls-17.4.4)). 그 약속을 지키려고 JVM은 `volatile` 쓰기 뒤에 쓰기 대기열을 **비운다**(x86에서는 [JDK 21 `x86_64.ad`의 `membar_volatile`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/cpu/x86/x86_64.ad#L6878-L6890)이 내는 `lock addl`, LOCK 연산은 대기열을 비운다는 [인텔 SDM 3A권](https://cdrdv2-public.intel.com/929359/253668-093-sdm-vol-3a.pdf) 14.10절). JIT만 하는 일이 아니다. 인터프리터끼리 설정에서도 1,438만 판 중 0건이었다. 거짓 공유 노트에서 `volatile` 쓰기가 원자 연산만큼 비쌌던 이유가 이것이다([2-2절 표](../false-sharing/concept.md#2-2-캐시-라인에는-주인이-하나다)).

</details>

> **해 볼 거리.** 위 표의 `(1, 1)`을 1절 `Plain` 결과표와 비교한다. `Plain`에서는 0.01%도 안 됐는데, `Volatile`에서는 1.16%다. 왜 늘었을까?

<details>
<summary>답 펼치기</summary>

`(1, 1)`은 두 판이 **겹쳐서** 둘 다 쓰기를 마친 뒤 읽은 경우다. `Plain`에서는 그렇게 겹친 판에서 두 쓰기가 아직 대기열에 있어, `(1, 1)` 대신 `(0, 0)`이 됐다. `Volatile`은 쓰기 대기열을 비운 뒤 읽으니 겹친 판이 그대로 `(1, 1)`로 나온다. `Plain`의 `(0, 0)`(약 1%)과 `Volatile`의 `(1, 1)`(1.16%)이 비슷한 크기인 것도 그래서로 본다. 인터프리터끼리 설정에서는 `Plain`의 `(0, 0)`이 1.32% · 1.44%, `Volatile`의 `(1, 1)`이 1.29%다. 1절의 "동시 출발"과 "`(1, 1)`이 드물다"는 이렇게 이어진다.

</details>

"각자 깃발을 세우고 상대 깃발을 본다"는 이 모양은 애플리케이션 코드에서 드물다. 이런 코드를 직접 짜야 할 것 같으면, 먼저 락을 쓴다.

---

## 3. 채우고 깃발 — 순서가 뒤집혀 보일까

실무에서 훨씬 자주 보는 모양이다. 한 스레드가 데이터를 채우고 깃발을 켠다. 다른 스레드는 깃발을 보고 데이터를 읽는다(`MessagePassing.java`).

```java
// MessagePassing.java · Plain — 애너테이션은 줄였다
int data;
int ready;

@Actor public void writer() { data = 42; ready = 1; }
@Actor public void reader(II_Result r) { r.r1 = ready; r.r2 = data; }
```

`(1, 0)` — 깃발은 켜졌는데 데이터는 비어 있다 — 이면 순서가 뒤집혀 보인 것이다.

**실험 준비** — `data` · `ready`는 판마다 0에서 시작한다. writer는 `data`를 채운 뒤 `ready`를 켜고, reader는 `ready` → `data` 순서로 읽어 `r1, r2`에 담는다. 결과 조합은 `(0, 0)` · `(0, 42)` · `(1, 42)` · `(1, 0)` 넷이고, 볼 것은 `(1, 0)` 줄이다. 설정별로 볼 때는 `Compilation:` 아래의 `writer` · `reader` 줄을 본다.

> **예측.** 2절의 x86(TSO) 표를 다시 본다. x86은 쓰기끼리(`data` → `ready`)도, 읽기끼리(`ready` → `data`)도 순서를 안 바꾼다. 그러면 이 맥에서 `(1, 0)`은 몇 건일까?

```bash
# MessagePassing.java · Plain
./gradlew -q jmmLab -Ptest=MessagePassing.Plain -Pargs='-v'
```

<details>
<summary>답 펼치기</summary>

나온다. 다섯 번 돌려 `(1, 0)`이 69,817 · 56,604 · 64,236 · 34,336 · 61,529건이었다. 전체의 약 0.01%다. 그런데 설정별로 나눠 보면 모양이 뚜렷하다. 설정은 `writer/reader`로 읽는다.

| 읽는 쪽(reader) | 설정 수 | `(1, 0)`이 나온 칸      |
| --------------- | ------- | ----------------------- |
| 인터프리터      | 4       | 다섯 번 모두 0칸        |
| C1              | 4       | 다섯 번 모두 0칸        |
| C2              | 6       | 회차마다 6칸 중 4 ~ 6칸 |

(1회차는 `-v` 없이 돌려 `(1, 0)`이 나온 설정만 찍혔다. 칸별 숫자는 runbook ③ 3절 — 채우고 깃발)

다섯 번 모두 **읽는 쪽이 C2로 컴파일된 설정에서만** 나왔다. reader가 C2인데 0인 칸은 모두 stress 칸이었다. stress는 C2가 명령을 놓는 순서를 일부러 무작위로 흔드는 설정이라, 칸마다 건수가 크게 흔들린다.

</details>

누가 뒤집었나를 하나씩 지운다.

1. **쓰는 쪽이 아니다.** writer가 인터프리터여도 reader가 C2면 나왔다(Interpreter/C2 칸 1,514 · 991 · 1,238건, 앞 세 회차).
2. **CPU가 아니다.** x86은 두 읽기의 순서를 안 바꾼다(TSO). reader가 인터프리터 · C1이면 0이다.
3. **확인 실험.** reader의 두 읽기 사이에 `VarHandle.loadLoadFence()`를 넣었다(`ReaderLoadLoadFence`). 이 펜스는 JIT(C1 · C2)가 컴파일한 x86 코드에서는 기계어를 하나도 내지 않고([JDK 21 `x86_64.ad`의 `membar_acquire`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/cpu/x86/x86_64.ad#L6832-L6842)), **컴파일러만** 두 읽기의 순서를 못 바꾸게 묶는다.

```java
// MessagePassing.java · ReaderLoadLoadFence · reader()
@Actor public void reader(II_Result r) {
    int rd = ready;
    VarHandle.loadLoadFence();
    r.r1 = rd; r.r2 = data;
}
```

writer는 `Plain` 그대로다. 돌리는 명령은 `./gradlew -q jmmLab -Ptest='MessagePassing.(Reader|Both)' -Pargs='-v'`이고, 아래 `BothFences`까지 같이 돈다(runbook ④ 3절 — 확인 실험).

네 번 돌려 `(1, 0)`이 11 · 13 · 2 · 0건이었다. **reader가 C2인 칸은 네 번 모두 0**이다. 컴파일러만 묶었는데 사라졌으니, 읽는 쪽 재배치의 원인은 **JIT(C2)** 다. `ready`와 `data`는 다른 변수라서, 혼자 도는 프로그램이라면 어느 쪽을 먼저 읽어도 결과가 같다. C2는 그 자유를 썼다([JLS 17.4](https://docs.oracle.com/javase/specs/jls/se21/html/jls-17.html#jls-17.4)는 혼자 도는 결과가 같으면 순서를 바꿔도 된다고 한다).

남은 몇 건은 모두 writer가 C2인 stress 칸(C2/C1 · C2/C2 stress)이었다. 쓰는 쪽에서도 C2가 드물게 두 쓰기를 바꾼다는 뜻이다. 쓰는 쪽에 `storeStoreFence()`까지 넣은 `BothFences`는 두 번 모두 0이었다(원본은 runbook ④ 3절 — 확인 실험).

[기초 06의 8-2절](../basics/06-concurrency.md#8-2-왜)에서 JIT가 `stop`을 한 번만 읽은 것과 뿌리가 같다. **한 스레드만 본다면 맞는 최적화**이고, 다른 스레드가 끼면 틀린다.

### 3-1. 깃발을 volatile로

`ready` 하나만 `volatile int`로 바꾼다. `data`는 그대로 일반 필드다(`MessagePassing.VolatileReady`). writer · reader 코드와 결과 조합은 3절 `Plain` 그대로다.

> **예측.** `data`에는 아무것도 안 붙였다. `(1, 0)`은 몇 건일까?

```bash
# MessagePassing.java · VolatileReady
./gradlew -q jmmLab -Ptest=MessagePassing.VolatileReady -Pargs='-v'
```

<details>
<summary>답 펼치기</summary>

```text
  RESULT      SAMPLES     FREQ      EXPECT  DESCRIPTION
    0, 0  290,730,922   76.10%  Acceptable  순서대로 본 결과
   0, 42      415,085    0.11%  Acceptable  순서대로 본 결과
    1, 0            0    0.00%   Forbidden  ready가 volatile이면 나오면 안 된다
   1, 42   90,900,129   23.79%  Acceptable  순서대로 본 결과
```

(2회차. 1회차는 통과)

0이다. 깃발 하나에만 붙여도 데이터까지 지켜진다.

</details>

기초 06의 8-3절은 "A가 한 일이 B에게 보인다"는 순서 보장을 **happens-before**라고 불렀다. `volatile`에 대해서는 이렇게 읽는다([JLS 17.4.5](https://docs.oracle.com/javase/specs/jls/se21/html/jls-17.html#jls-17.4.5)의 "volatile 쓰기 → 그 필드의 뒤 읽기"에 프로그램 순서를 이은 것).

> **`volatile` 쓰기 전에 한 일은, 그 값을 읽은 `volatile` 읽기 뒤에 모두 보인다.**

```text
writer:  data = 42
         ready = 1   (volatile 쓰기) ─┐
                                      │ reader가 1을 읽으면
reader:  ready 읽기  (volatile 읽기) ◀┘ 이어진다
         data 읽기 → 반드시 42
```

규칙으로 쓰면 이렇다.

- 깃발은 **`volatile`로, 마지막에 쓰고, 처음에 읽는다.**
- 약속은 깃발을 **봤을 때만** 선다. 깃발이 0이면 데이터에 대해서는 아무 약속이 없다. 위 결과의 `(0, 42)`가 그 예다.
- `synchronized`(락을 풀기 전 → 같은 락을 다음에 잡은 뒤)와 스레드 `start()` · `join()`도 같은 모양의 다리다(기초 06 8-3 보이게 하는 장치 표).

첫 규칙을 손으로 확인한다.

> **해 볼 거리 (a).** `ready`는 그대로 `volatile`인데, writer가 **깃발을 먼저** 쓴다(`FlagFirst`: `ready = 1; data = 42;`). `(1, 0)`은 어떻게 될까? 어느 설정에서 나올까?

```bash
# MessagePassing.java · FlagFirst
./gradlew -q jmmLab -Ptest=MessagePassing.FlagFirst -Pargs='-v'
```

<details>
<summary>답 펼치기</summary>

두 번 돌려 `(1, 0)`이 1,861,862건(0.44%) · 1,802,813건(0.44%)이었다. `Plain`보다 수십 배 많다. 14가지 설정 **전부**에서 나왔고, 인터프리터끼리 설정에서도 52,279 · 53,743건이다.

재배치가 아니다. 코드에 쓴 순서 자체가 거꾸로라서, reader가 두 쓰기 **사이에** 끼면 그대로 `(1, 0)`이다. `volatile`은 "깃발 쓰기 **전에** 한 일"만 지킨다.

</details>

> **해 볼 거리 (b).** 이번에는 `volatile`을 깃발이 아니라 **데이터에** 붙였다(`VolatileData`: `volatile int data; int ready;`). 순서는 원래대로 `data = 42; ready = 1;`이다. `(1, 0)`은?

```bash
# MessagePassing.java · VolatileData
./gradlew -q jmmLab -Ptest=MessagePassing.VolatileData -Pargs='-v'
```

<details>
<summary>답 펼치기</summary>

두 번 돌려 `(1, 0)`이 6,821 · 6,674건이었다. `Plain`처럼 reader가 C2인 칸(6칸)에서만 나왔다.

reader는 일반 `ready`를 읽고 나서 `volatile` `data`를 읽는다. `volatile` 읽기는 acquire처럼 **뒤의 일**만 묶는다(2-1 release · acquire, [JSR-133 Cookbook](https://gee.cs.oswego.edu/dl/jmm/cookbook.html)의 "Can Reorder" 표). 앞의 일반 읽기 `ready`는 그 뒤로 갈 수 있다. 다리는 "**깃발**을 `volatile`로 쓰고 읽을 때" 생긴다.

</details>

### 3-2. 실무에서 — "준비됐나" 깃발과 설정 새로고침

설정을 주기적으로 다시 읽는 코드는 필드를 하나씩 고치지 말고, **새 객체를 다 만든 뒤 `volatile` 참조 하나로 바꿔 끼운다.** 3-1 깃발 실험의 `data` · `ready`가 그대로 `Config` 안의 값 · 참조가 된다.

```java
// 설명용 예시 (레포에 없음)
private volatile Config current = Config.load();

void reload() {                    // 스케줄러 스레드
    Config next = Config.load();   // 다 채운 다음
    current = next;                // 마지막에 한 번 바꿔 끼운다
}

Duration timeout() {               // 요청 스레드
    return current.timeout();
}
```

- 요청 하나에서 여러 값을 쓴다면 `Config c = current;`로 한 번만 읽어 지역 변수로 쓴다. 두 번 읽으면 그사이에 바뀌어 옛 값과 새 값이 섞일 수 있다.
- **공개한 뒤에는 고치지 않는다.** `current.setTimeout(...)`처럼 걸어 둔 객체를 고치면 다리가 없는 쓰기가 된다. `Config`는 `record`나 `final` 필드로 만든다([5절 객체 공개](#5-만들어-건-객체가-비어-보일까--객체-공개)).
- 바꿔 끼우기만 하면 `volatile`로 충분하다. **옛 값을 보고 새 값을 만든다면**(옛 설정에 항목 하나 더하기) 두 스레드가 동시에 하면 하나가 사라진다([4절 덩어리 문제](#4-순서가-아니라-덩어리--와-없으면-만든다)). 그때는 `AtomicReference`의 `updateAndGet`을 쓴다([JDK 21 `AtomicReference.updateAndGet` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/atomic/AtomicReference.html#updateAndGet(java.util.function.UnaryOperator)): 경합하면 함수를 다시 부르니 부작용 없게 둔다).
- 직접 짜기 전에 `@RefreshScope`([Spring Cloud Commons 문서](https://docs.spring.io/spring-cloud-commons/reference/spring-cloud-commons/application-context-services.html#refresh-scope))처럼 설정 새로고침을 해 주는 라이브러리가 있는지 먼저 본다.

"준비됐나" 깃발도 같다. 데이터를 다 채우고 **마지막에** `volatile boolean ready = true`. 다른 스레드가 깃발이 켜질 때까지 **기다려야** 한다면, 반복문으로 깃발을 들여다보지 말고 `CountDownLatch`([JDK 21 `CountDownLatch` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/CountDownLatch.html))나 `CompletableFuture`를 쓴다. 앱 전체가 요청을 받을 준비가 됐는지라면 깃발을 직접 만들지 말고 Spring Boot의 readiness를 쓴다([배포 노트 2-5절](../deploy/concept.md#2-5-올라오는-순서--포트-열림--started--ready)).

---

## 4. 순서가 아니라 덩어리 — `++`와 "없으면 만든다"

`volatile`로 순서와 가시성은 해결했다. 그런데 기초 06의 8-3 장치 표에는 "**원자성은 보장 안 함**"이라는 단서가 있었다. 직접 본다.

```java
// LostUpdate.java · Volatile — 애너테이션은 줄였다
volatile int x;

@Actor public void a() { x++; }
@Actor public void b() { x++; }
@Arbiter public void end(I_Result r) { r.r1 = x; }
```

두 스레드가 `++`를 한 번씩 하고, 둘 다 끝난 뒤 `@Arbiter`가 값을 본다. 2가 정답, 1이면 하나를 잃었다(`LostUpdate.java`).

**실험 준비** — `x`는 판마다 0에서 시작한다. 세 변형은 `x`의 선언만 다르다(`Atomic`은 `AtomicInteger`의 `incrementAndGet()`). 결과표는 `2` · `1` 두 줄이고, 볼 것은 `1` 줄의 `FREQ`다.

> **예측.** 일반 `int`(`Plain`), `volatile int`(`Volatile`), `AtomicInteger`(`Atomic`). 1이 나오는 비율은 각각 어떨까? `volatile`은 일반 필드보다 크게 줄어들까?

```bash
# LostUpdate.java · Plain · Volatile · Atomic
./gradlew -q jmmLab -Ptest=LostUpdate -Pargs='-v'
```

<details>
<summary>답 펼치기</summary>

| `LostUpdate` | 1회차 `1` | 2회차 `1` |
| ------------ | --------- | --------- |
| `Plain`      | 1.44%     | 1.14%     |
| `Volatile`   | **1.20%** | **1.21%** |
| `Atomic`     | 0         | 0         |

`volatile`이어도 1.2%가 샌다. 일반 필드와 같은 숫자대다.

</details>

```text
스레드 A: x 읽기(0) ─ 더하기 ─ x 쓰기(1)
스레드 B:      x 읽기(0) ─ 더하기 ─ x 쓰기(1)
→ 둘 다 1을 썼다. 하나가 사라졌다
```

`volatile`은 읽기 하나, 쓰기 하나를 각각 제때 보이게 한다. 그 **사이에 남이 끼어드는 것**은 막지 않는다. 기초 06의 [2절](../basics/06-concurrency.md#2-경쟁-조건--400만-번-더하면-몇이-나올까)(400만 번 더하기)과 [3절](../basics/06-concurrency.md#3-원자성--쪼개지지-않는-한-덩어리)(원자성)이 스레드 둘, 한 번씩으로 줄어든 모양이다. 재배치가 아니라 **덩어리**의 문제다.

1절에서 비율은 실제 빈도가 아니라고 했다. 다만 카운터 유실은 반대쪽도 보인다. 부하가 걸리면 실제로 크게 샌다. 기초 06 2절에서 스레드 4개가 100만 번씩 더했더니 400만이 아니라 111만이었다.

### 4-1. "없으면 만든다"

싱글톤 빈 안의 지연 초기화도 같은 덩어리 문제다. 실무 코드는 이런 모양이다.

```java
// 설명용 예시 (레포에 없음) — 실제 코드는 LazyInit.java · Plain.get()
Config cache;

Config get() {
    if (cache == null) {           // 확인
        cache = new Config();      // 행동
    }
    return cache;
}
```

이 코드에 "몇 번 만들었나"를 세는 장치를 달아 두 스레드로 돌린다(`LazyInit.java`). 세는 방법은 둘이다.

- `PlainFlag`: 만든 스레드가 **자기 필드**에 1을 적는다(`madeA = 1`, `madeB = 1`). 원래 코드에 가장 가깝다.
- `Plain`: 만들 때마다 공유 `AtomicInteger` 카운터를 올린다.

`@Arbiter`가 `r1` = 만든 횟수, `r2` = 두 스레드가 **같은 객체**를 받았으면 1을 적는다.

**실험 준비** — `cache`는 판마다 `null`에서 시작하고, actor 둘이 `get()`을 한 번씩 부른다(`PlainFlag`는 `getA()` · `getB()`). 결과 조합은 `1, 1`(한 번 만들고 같이 썼다) · `2, 0` · `2, 1`(두 번 만들었다) 셋이고, 볼 것은 `2, 0`과 `2, 1`을 더한 비율이다. `LazyInit.Synchronized`는 `get()`에 `synchronized`를 붙인 변형이다.

> **예측.** 두 요청이 동시에 처음 `get()`을 부르면, 두 번 만드는 일은 얼마나 자주 있을까? 1% 안팎일까, 그보다 훨씬 많을까?

```bash
# LazyInit.java · Plain · PlainFlag · Synchronized
./gradlew -q jmmLab -Ptest=LazyInit -Pargs='-v'
```

<details>
<summary>답 펼치기</summary>

`PlainFlag`를 두 번 돌려 "두 번 만들었다"(`2, 0` + `2, 1`)가 **8.42% · 8.30%**였다. 열두 판에 한 번꼴이다. 그중 대부분은 두 요청이 **서로 다른 객체**를 받은 경우다(`2, 0`).

카운터를 쓴 `Plain`은 16.60% · 17.15% · 16.33% · 15.30%(네 번)로 두 배쯤 높다. 틈 안에서 카운터를 올리는 일이 틈을 넓힌 것으로 본다. 세는 장치가 결과를 부풀렸지만, 빼도 생긴다.

`synchronized`를 붙인 `LazyInit.Synchronized`는 두 회차 모두 0이다.

</details>

`LostUpdate`(1.2%)보다 훨씬 잦은 건, 확인과 행동 사이에 `new Config()`가 있어 틈이 `++`보다 넓기 때문으로 보인다(따로 재지는 않았다). 설정별 편차도 크다(runbook ⑦ 4-1 — 없으면 만든다).

두 번 만들어도 값이 같고 싸면 넘어갈 수 있다. 만들기가 비싸거나(외부 API 토큰 받기, SDK 클라이언트 만들기), **하나여야만** 하는 것(커넥션 풀, 스케줄러)이면 버그다.

### 4-2. 고치는 법

| 모양                  | 고치는 법                                    | 이 노트에서 |
| --------------------- | -------------------------------------------- | ----------- |
| 카운터 `++`           | `AtomicInteger` · `AtomicLong` · `LongAdder` | 쟀다 (0)    |
| 필드 하나 지연 초기화 | `synchronized` 메서드                        | 쟀다 (0)    |
| 키마다 만드는 캐시    | `ConcurrentHashMap.computeIfAbsent`          | 재지 않음   |
| `static` 싱글톤       | 홀더 클래스 관용구                           | 재지 않음   |

그전에 먼저 물어본다. **시작할 때 만들 수 있나?** 싱글톤 빈이면 생성자에서 만들어 `final` 필드에 두는 것이 가장 단순하다. 지연 초기화 자체가 필요 없어진다. 시작이 느려져서 미루고 싶다면 그 객체를 따로 빈으로 빼고 `@Lazy`를 붙인다. 만드는 일은 컨테이너가 맡는다. 다만 `@Lazy`가 아닌 싱글톤이 그 빈을 주입받으면 시작 때 만들어진다. 주입받는 자리에도 `@Lazy`를 붙여야 처음 쓸 때 만든다([Spring Framework 6.2 `@Lazy` 문서](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/context/annotation/Lazy.html)).

키마다 만드는 캐시가 `HashMap`이면 두 번 만드는 것보다 큰 문제가 있다. 여러 스레드가 동시에 `put`하면 맵 자체가 깨질 수 있다(항목이 사라지는 등, [JDK 21 `HashMap` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/HashMap.html): 구조를 바꾸는 스레드가 있으면 밖에서 동기화해야 한다). `ConcurrentHashMap`부터 쓴다. `ConcurrentHashMap`이어도 `containsKey` → `put`은 덩어리가 아니다. `computeIfAbsent`는 같은 키에 대해 만드는 함수를 한 번만 부른다([JDK 21 `ConcurrentHashMap.computeIfAbsent` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html#computeIfAbsent(K,java.util.function.Function)), 아래 문단의 예외 · 기다림도 같은 곳).

```java
// 설명용 예시 (레포에 없음)
private final Map<String, Rule> rules = new ConcurrentHashMap<>();

Rule rule(String key) {
    return rules.computeIfAbsent(key, k -> Rule.load(k));
}
```

함수는 가볍게 둔다. 함수 안에서 같은 맵을 다시 고치면 `IllegalStateException`(재귀 갱신)이 날 수 있고, 만드는 동안 같은 맵의 다른 갱신 일부가 기다린다. 로딩이 느리면 Caffeine 같은 캐시 라이브러리를 쓴다.

`static` 싱글톤(스프링 빈이 아닌 정적 유틸)은 홀더 클래스 관용구를 쓴다. JVM은 클래스 초기화를 한 번만, 락을 잡고 한다([JLS 12.4.2](https://docs.oracle.com/javase/specs/jls/se21/html/jls-12.html#jls-12.4.2)). `Holder`는 `get()`이 처음 불릴 때 초기화된다([JLS 12.4.1](https://docs.oracle.com/javase/specs/jls/se21/html/jls-12.html#jls-12.4.1)). 스프링 빈이라면 위의 생성자나 `@Lazy`가 먼저다.

```java
// 설명용 예시 (레포에 없음)
class Configs {
    private static class Holder {
        static final Config INSTANCE = Config.load();
    }
    static Config get() { return Holder.INSTANCE; }
}
```

---

## 5. 만들어 건 객체가 비어 보일까 — 객체 공개

마지막은 3-2의 "새 객체를 만들어 바꿔 끼우기"를 **`volatile` 없이** 했을 때다. 객체를 만들어 다른 스레드가 볼 수 있는 필드에 거는 일을 **공개**(publication)라고 부른다(`Publication.java`).

```java
// Publication.java · PlainConfig · Plain — 애너테이션은 줄였다
static final class PlainConfig {
    int timeout;
    PlainConfig() { timeout = 42; }
}
PlainConfig config;

@Actor public void publish() { config = new PlainConfig(); }
@Actor public void read(I_Result r) {
    PlainConfig c = config;
    r.r1 = (c == null) ? -1 : c.timeout;
}
```

`-1`은 아직 안 걸림, `42`는 다 보임, **`0`은 객체는 보이는데 안의 값이 비어 보인** 경우다. `Final`은 `timeout`을 `final int`로 바꾼 판이다.

**실험 준비** — `config`는 판마다 `null`에서 시작한다. `publish`가 객체를 만들어 걸고, `read`가 그 필드를 한 번 읽어 `r1`에 담는다. 볼 것은 `0` 줄이다.

> **예측.** 생성자 안의 `timeout = 42`와 `config = ...`는 둘 다 쓰기다. 2절 TSO 표에서 x86은 쓰기끼리 순서를 안 바꿨다. 이 맥에서 `Plain`의 `0`은 몇 건일까? 자바 메모리 모델은 `0`을 허락할까?

```bash
# Publication.java · Plain · Final
./gradlew -q jmmLab -Ptest=Publication -Pargs='-v'
```

<details>
<summary>답 펼치기</summary>

```text
.......... [OK] com.example.demo.notes.jmm.Publication.Plain

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
      -1  268,748,871   57.95%   Acceptable  안 걸렸거나 다 보였다
       0            0    0.00%  Interesting  객체는 보이는데 값이 비었다
      42  195,039,021   42.05%   Acceptable  안 걸렸거나 다 보였다
```

두 번 돌려 `Plain` · `Final` 모두 `0`이 **0건**이다.

그런데 자바 메모리 모델은 `Plain`에서 `0`을 **허락한다.** 쓰는 스레드 안에서는 `timeout = 42`가 `config = ...`보다 앞이다. 하지만 그 순서를 **읽는 스레드까지 잇는 다리**(`volatile` · 락 · `final`)가 없다. 컴파일러나 CPU가 참조 쓰기를 먼저 내보내면, 읽는 쪽은 객체를 보고도 필드는 기본값 `0`을 본다. `final` 필드는 다르다. 생성자가 끝난 뒤 그 객체를 본 스레드는 `final` 필드의 값을 반드시 본다([JLS 17.5](https://docs.oracle.com/javase/specs/jls/se21/html/jls-17.html#jls-17.5), JLS는 자바 언어 명세 Java Language Specification. 같은 절의 예 17.5-1이 일반 필드는 `0`을 볼 수 있다고 적는다). 그래서 `Final`의 `0`은 `FORBIDDEN`이다.

</details>

이 실험은 **음성 대조군**이다. x86 HotSpot에서는 이 모양이 구조적으로 0이 나오는 것으로 본다(사실 검토). x86은 쓰기끼리 순서를 안 바꾸고(TSO), 이 실험에서 JIT도 두 쓰기를 바꾸지 않았다.

**"이 맥에서 안 보인다"는 "보장된다"가 아니다.** 이 모양에서는 안 잡혔을 뿐이다. 3절에서 본 것처럼 JIT가 순서를 바꾸면 x86에서도 나올 수 있다. 다른 CPU · JVM에서는 어떨지도 모른다. JMM이 허락하므로 **어떤 JVM · CPU에서든 나올 수 있다고 가정한다.** ARM에서 실제로 나오는지는 재지 않았다.

그래서 테스트가 아니라 **규칙**으로 막는다. 기초 06의 [8-3절 장치 표](../basics/06-concurrency.md#8-3-보이게-하는-장치)가 그 규칙이다. 객체 공개에 쓰면 이렇다(컬렉션 줄은 [JDK 21 `java.util.concurrent` 문서 "Memory Consistency Properties"](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility)).

| 안전하게 공개하는 법              | 예                                             |
| --------------------------------- | ---------------------------------------------- |
| 필드를 모두 `final`로 (불변 객체) | `final int timeout;`, `record`                 |
| 거는 참조를 `volatile`로          | `volatile Config current;` (3-2 설정 새로고침) |
| 같은 락 안에서 걸고, 읽는다       | `synchronized` 메서드                          |
| 스레드 안전한 컬렉션에 넣는다     | `ConcurrentHashMap.put`, `BlockingQueue.put`   |

`final`과 `volatile` 중에서는 이렇게 고른다.

| 언제                      | 무엇을                           |
| ------------------------- | -------------------------------- |
| 한 번 만들어 계속 쓴다    | `final` 필드                     |
| 참조를 나중에 바꿔 끼운다 | `volatile` 참조 + 필드는 `final` |

Spring 컨테이너가 시작할 때 주입한 의존성(생성자 주입의 `final` 필드 등)은 안전하게 공개된다. 필드 주입이라서 가시성 버그가 생기지는 않는다. 문제는 **실행 중에 바뀌는** 필드다.

`final`에는 단서가 둘 있다.

- 생성자 **안에서** `this`를 밖으로 내보내면(리스너 등록, 정적 필드에 걸기) `final`도 보장하지 않는다.
- **`final`은 불변이 아니다.** `final`은 참조만 고정한다. 가리키는 객체가 바뀌면 소용없다.
  - `static final SimpleDateFormat`을 여러 스레드가 쓰면 내부 상태가 깨진다 → `DateTimeFormatter`([JDK 21 `SimpleDateFormat` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/text/SimpleDateFormat.html): "not synchronized")
  - `final List`에 `add`하면 리스트는 바뀐다
  - `record`의 `List` 필드도 리스트 자체는 바뀔 수 있다 → 만들 때 `List.copyOf`([JDK 21 `Record` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Record.html): "shallowly immutable")
  - `volatile List`도 참조만 `volatile`이다. 안의 `add`는 보호하지 않는다

---

## 6. 할 수 있다 · PR에서 물어볼 것

이 노트를 끝내면 손으로 할 수 있는 것. 명령과 출력은 [runbook.md](runbook.md)에 있다.

- [ ] `-Ptest=StoreBuffer -Pargs='-v'`를 돌려 세 클래스의 `(0, 0)` 줄 `SAMPLES`를 읽고, 0인 것과 아닌 것을 가른 뒤, release · acquire가 왜 못 막는지 한 문장으로 말한다(1절 · 2절 쓰고 나서 읽기).
- [ ] `-Ptest=MessagePassing.Plain -Pargs='-v'`를 돌려 `(1, 0)`이 나온 설정의 reader가 무엇인지 찾고, "CPU가 아니라 JIT"라고 보는 근거 셋(TSO, 인터프리터 writer, `loadLoadFence`)을 말한다(3절 채우고 깃발).
- [ ] `LostUpdate.java`의 `Atomic` 클래스를 가리고 **노트를 닫고** 직접 쓴다. `@JCStressTest` · `@State`, `@Actor` 둘 · `@Arbiter`, `@Outcome` 두 줄(`"2"`는 `Expect.ACCEPTABLE`, `"1"`은 `Expect.FORBIDDEN`, 이름을 줄이지 않는다). `-Ptest=LostUpdate -Pargs='-v'`로 돌려 출력에 그 클래스 이름과 표가 보이는지까지 확인한다(4절 `++`).
- [ ] 싱글톤 빈의 `if (cache == null) cache = load();`를 보고, 두 번 만들어지는 순서를 시간 줄로 그리고 고치는 법 둘을 고른다(4-1 없으면 만든다 · 4-2 고치는 법).
- [ ] `Publication.Plain`이 이 맥에서 0건인데도 고쳐야 하는 이유를 말하고, 5절의 고르기 표로 `final`과 `volatile` 중 무엇을 쓸지 코드 모양에 따라 고른다(5절 객체 공개).

PR에서 이런 코드를 보면 물어볼 것.

- **싱글톤 빈에 요청마다 다른 값을 담는 필드**
  → 공유할 필요가 있나? 지역 변수 · 파라미터로 넘기면?(서문의 0번)
- **`@Scheduled` · `@Async`에서 쓰고 컨트롤러에서 읽는 일반 필드**
  → 어떤 장치(`volatile` · `final` · 락)로 보이게 하나?
- **`volatile int count; ... count++`**
  → `volatile`은 원자성이 아니다. `AtomicInteger` · `LongAdder`로. 지표라면 Micrometer `Counter`로.
- **싱글톤 빈의 `if (cache == null) cache = load();`**
  → 두 번 만들어도 되나? 생성자에서 만들면? `@Lazy` 빈은?
- **`HashMap`을 여러 스레드가 고친다**
  → 맵부터 깨진다. `ConcurrentHashMap`으로.
- **`ConcurrentHashMap`의 `if (!map.containsKey(k)) map.put(...)`**
  → 덩어리가 아니다. `computeIfAbsent`로. 함수는 가벼운가?
- **생성자로 채운 객체를 일반 필드에 걸고 다른 스레드가 읽는다**
  → 필드를 `final`로? 거는 참조를 `volatile`로?
- **`static final SimpleDateFormat`, `final List`를 여러 스레드가 고친다**
  → `final`은 불변이 아니다. `DateTimeFormatter`, `List.copyOf`로.
- **설정 새로고침에서 필드를 하나씩 `set`**
  → 새 객체를 다 만들고 `volatile` 참조 하나로 바꿔 끼우면?
- **"테스트 돌려 봤는데 문제없었다"**
  → x86에서 안 보이는 재배치가 있다(5절 객체 공개). 장치 표대로 붙였나?

---

## 7. 핵심 정리 · 지금은 건너뛰어도 되는 것

**핵심** (복습용)

1. 0번은 공유하지 않는 것이다. 그래도 공유하는 필드에는 장치(`volatile` · `final` · `Atomic` · 락)를 붙인다.
2. 코드에 적은 순서와 다른 스레드가 보는 순서는 다를 수 있다(재배치). CPU도, JIT도 바꾼다.
3. x86 CPU는 "쓰기 → 읽기"만 바꾼다(쓰기 대기열). 그래서 `StoreBuffer`의 "불가능한" `(0, 0)`이 인터프리터끼리도 1% 안팎 나왔다. release · acquire는 이 순서를 묶지 않는다(C2끼리 1.59%). `volatile`은 묶는다(0).
4. "채우고 깃발"의 `(1, 0)`은 이 맥에서 **reader가 C2일 때만** 나왔고, 컴파일러만 묶는 펜스로 사라졌다. 원인은 JIT다. 깃발을 `volatile`로, 마지막에 쓰고 처음에 읽으면 0이다. **`volatile` 쓰기 전에 한 일은, 그 값을 읽은 `volatile` 읽기 뒤에 보인다**(happens-before).
5. `volatile`은 덩어리를 못 묶는다. `volatile` `++`도 1.2%가 샜고, "없으면 만든다"는 8% 남짓 두 번 만들었다. `Atomic` · `synchronized`는 0이다.
6. 객체 공개는 이 맥에서 테스트로 안 잡혔다(0 · 0). 그래도 JMM은 허락한다. `final` · `volatile` · 락 · 스레드 안전한 컬렉션으로 공개한다. `final`은 참조만 고정한다.

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                 | 언제 볼까                                                                                                                             |
| ----------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------- |
| Double-checked locking                    | 오래된 코드에서 만났을 때. 새 코드는 4-2 고치는 법 표대로                                                                             |
| `VarHandle`의 opaque · 모드 전부          | 락 없는 자료 구조를 직접 짤 때                                                                                                        |
| JLS 17.4의 형식 정의                      | "이 결과가 허락되나"를 규격으로 따질 때                                                                                               |
| `long` · `double`이 반쪽씩 쓰이는 일      | 규격은 허락한다([JLS 17.7](https://docs.oracle.com/javase/specs/jls/se21/html/jls-17.html#jls-17.7)). 64비트 JVM에서는 보통 안 보인다 |
| ARM에서 다시 재기                         | 운영 서버가 ARM이거나 애플 실리콘 맥으로 실험할 때                                                                                    |
| 펜스 명령(`lock` 접두사, `mfence`, `dmb`) | JIT가 만든 기계어를 직접 읽을 때                                                                                                      |
| 가상 스레드                               | 옮길 때. 락의 비용은 [스레드 모델 노트](../thread-model/concept.md#pinning--가상-스레드가-캐리어에서-못-내리는-경우)                  |
| 컨테이너가 빈을 안전하게 공개하는 방식    | Spring 내부의 싱글톤 등록 코드를 읽을 때                                                                                              |
| Caffeine · `@RefreshScope`의 내부 동작    | 그 라이브러리를 고르거나 문제가 생겼을 때                                                                                             |

**더 보기**

- [기초 06의 8절](../basics/06-concurrency.md#8-가시성--바꾼-값이-다른-스레드에-보일까) — 이 노트가 갈라져 나온 곳
- [거짓 공유 노트](../false-sharing/concept.md) — 쓰기 대기열과 `volatile` 쓰기의 비용
- [review.md](review.md) — 검토와 확인 실험 기록

**이전 / 다음** (줄기 순서)

- 이전(부모로 돌아가기): [스레드 모델](../thread-model/concept.md) — 목차에서 이 노트의 부모. 실제로 갈라진 곳은 [기초 06의 8절](../basics/06-concurrency.md#8-가시성--바꾼-값이-다른-스레드에-보일까)이다
- 다음: [외부 호출과 장애 전파](../resilience/concept.md) — 요청 처리 줄기의 다음 기본 노트
- 이 노트는 심화라 1년 차 추천 경로 밖이다. 추천 경로도 스레드 모델 다음은 외부 호출이다
