# 트랜잭션 — 1년 차 학습판 (시범)

[concept.md](concept.md)는 1,200줄짜리 참고서다. 이 문서는 그중 **1년 차가 반년 안에 실무에서 만날 것 여섯 가지만** 골라, 읽는 대신 **맞혀 보고 → 돌려 보고 → 답을 펼치고 → 직접 짜 보는** 순서로 다시 짰다.

| 단계                | 하는 일                                           | 시간               |
| ------------------- | ------------------------------------------------- | ------------------ |
| 0. 자가 진단        | 지금 아는 것 확인                                 | 5분                |
| 1. 장면 여섯 개     | 예측 → 실행 → 답 펼치기                           | 40분               |
| └ 직접 해 보기      | 1 ~ 5단계: 동시성 테스트, 락 셋, 규칙 예측        | 1.5시간            |
| 2. 코드 리뷰 연습   | 버그 숨은 서비스 코드에서 찾기                    | 15분               |
| └ 직접 해 보기      | 6단계: 그 코드를 테스트가 통과하게 고치기         | 40 ~ 60분          |
| 3. 내 말로 설명하기 | 면접식 질문 5개, AI에게 채점 받기                 | 20분               |
| 4. 다 했다면        | 체크리스트 · 지금은 건너뛸 것                     | 5분                |
| **합계**            | 읽기 · 예측 약 1.5시간 + 직접 해 보기 2 ~ 2.5시간 | **약 3.5 ~ 4시간** |

한 번에 다 하지 말고 나눠서 하자. 예: **1일** 0절 · 장면 1 ~ 2 · 1 ~ 4단계 → **2일** 장면 3 ~ 6 · 5단계 → **3일** 코드 리뷰 · 6단계 → **며칠 뒤** 3절, 그리고 Claude와 점검.

**규칙은 하나다. 답을 펼치기 전에 내 예측을 먼저 적는다.** 종이든 메모장이든 상관없다. 틀린 예측이 이 문서에서 가장 값진 부분이다. 맞혔다면 그 장면은 빨리 넘어가도 된다.

### 연습 공간 쓰는 법

"직접 해 보기"는 빈칸(TODO)을 채우면 빨간 테스트가 초록이 되는 연습이다.

- **위치**: `src/practice/java/com/example/demo/practice/tx/`. 파일마다 맨 위에 **(주어진 것)** 인지 **TODO** 인지 적혀 있다. 주어진 것은 고치지 않는다.
- **실행**: 프로젝트 루트에서 단계 하나씩.

  ```bash
  # 실행 명령 — 태스크 정의는 build.gradle · practiceTest
  ./gradlew practiceTest --tests '*tx.Step1*'
  ```

  `Step1`을 `Step2` ~ `Step6`으로 바꿔 가며 돌린다. 처음 상태는 19개 중 16개가 빨갛다. 일부러 실패하는 테스트라서 평소의 `./gradlew test` · `build`에는 들어가지 않는다.
- **내 풀이 보관**: 풀기 전에 브랜치를 만들고 거기에 커밋한다. main의 빈칸은 그대로 남으니, 일주일 뒤 새 브랜치에서 처음부터 다시 풀 수 있다.

  ```bash
  git switch -c practice/tx-1
  ```

- **막히면**: 10분 넘게 막혔을 때만 아래를 연다. 열었다면 닫고 **안 보고** 다시 쳐 본다. 따로 만든 답안 파일은 없다. 단계마다 볼 곳이 다르다(경로는 `src/main/java/com/example/demo/notes/tx/` 아래, 노트의 실험 코드).
  - **1단계**(`Concurrent`): 가장 가까운 것은 `lab/TxLabRunner.java`의 `stockCase()` · `concurrent()`다. 스레드 풀(`Executors.newFixedThreadPool`)과 `CountDownLatch`로 작업을 동시에 출발시킨다. TODO 1-2의 테스트 자체에는 정답 코드가 없다.
  - **2 · 3단계**(원자적 UPDATE · `FOR UPDATE`): `domain/StockRepository.java`의 `decreaseIfAvailable()` · `findByIdForUpdate()`, `lab/StockService.java`의 `atomicUpdate()` · `pessimistic()`. 거의 그대로 정답이다(연습 쪽 메서드 이름은 `atomic`).
  - **4단계**(`@Version` + 재시도): 버전 필드는 `domain/VersionedStock.java`, 재시도 루프는 `lab/StockFacades.java`의 `optimisticWithRetry()`.
  - **5단계**(규칙 예측): 정답 코드는 없다. [장면 3](#장면-3-같은-클래스-안에서-부르면) ~ [장면 5](#장면-5-안쪽-실패를-바깥에서-잡으면)의 "답 펼치기"(자기 호출 · 롤백 규칙 · 전파)가 답이다.
  - **6단계**(`OrderService` 고치기): 정답 코드는 없다. [2절 코드 리뷰 연습](#2-코드-리뷰-연습--버그를-찾아보자)의 "답 펼치기" 버그 표와, `src/practice/.../OrderService.java` 맨 위 주석의 힌트 4개를 본다. 고치는 방법은 하나가 아니다.

> 실행 준비: 프로젝트 루트에서 `./gradlew -q txLab -Pscenario=...`. Docker는 필요 없다(H2 인메모리). `Unable to locate a Java Runtime`이 나오면 [runbook ④ Spring @Transactional](runbook.md#-spring-transactional--프록시-롤백-전파-readonly-이벤트) 참고.
> 예제: 장면 1 · 2는 재고 한 행(테이블 `tx_stock`), 장면 3 ~ 5는 로그 한 줄(테이블 `tx_audit_log`), 장면 6은 0.5초 자는 가짜 외부 호출과 커넥션 풀을 쓴다.
> 결과 숫자는 2026-12-15에 다시 돌려 확인한 값이다. 장면 1 · 2의 숫자는 돌릴 때마다 조금 달라지지만 **모양**은 같다.

---

## 0. 자가 진단 — 먼저 5개만

O / X로 답해 보자. 답은 맨 아래에 있지만, **장면을 다 본 뒤에** 다시 풀어 보는 게 목적이다.

1. `@Transactional`을 붙이면 동시에 여러 요청이 와도 데이터가 안전하다.
2. `@Transactional` 메서드 안에서 예외가 나면 항상 롤백된다.
3. 같은 클래스 안에서 다른 `@Transactional` 메서드를 불러도 트랜잭션은 똑같이 걸린다.
4. 안쪽 메서드의 예외를 바깥에서 `catch`하면 바깥 작업은 커밋된다.
5. DB CPU가 한가하면 커넥션 풀이 모자랄 일은 없다.

---

## 1. 장면 여섯 개

### 장면 1. 재고 100개에 주문 100건이 동시에

```java
// notes/tx/lab/StockService.java · naive()
@Transactional
public boolean naive(long id) {
    Stock stock = stocks.findById(id).orElseThrow();   // 재고 읽기
    return stock.decrease();   // 1 빼기 (변경 감지로 UPDATE)
}
```

`Stock`은 재고 한 행(테이블 `tx_stock`)이고 `stocks`는 그 리포지토리다. 실험은 id 1인 행을 재고 100개로 넣고 시작한다. 스레드 32개가 이 메서드를 동시에 100번 부른다. 100건 모두 "판매 성공"을 받았다.

**예측**: 끝난 뒤 DB의 재고는? (a) 0 (b) 0보다 크다 (c) 음수

```bash
# 실행 명령 — 태스크 정의는 build.gradle · txLab
./gradlew -q txLab -Pscenario=stock
```

**출력 읽는 법**: 표가 두 개 찍힌다. 제목 줄에 적힌 대로 위는 재고 100개, 아래는 재고 50개 판이다. 표의 줄 하나가 전략 하나이고, 줄 앞의 ① ~ ⑥은 실험 코드가 붙인 전략 번호다. 열은 판매(성공한 주문 수) · 남음(끝난 뒤 DB의 재고) · 실패(예외로 끝난 주문 수) · ms(걸린 시간)다. 판매 + 남음이 처음 재고와 다르면 줄 끝에 `← 안 맞음`이 붙는다.

위쪽 표에서 **① 잠금 없음** 줄만 보면 된다(나머지 줄은 장면 2(`synchronized`)와 2 ~ 4단계 연습에서 쓴다). "잠금 없음"은 실험 코드가 찍는 라벨 그대로이고, 아무 락도 걸지 않은 판(= 락 없음)이다.

<details>
<summary>답 펼치기</summary>

**(b)**. 100건을 팔았는데 재고가 **87 ~ 89개 남았다**. 재고가 50개일 때는 **100건이 다 팔렸다**(초과 판매).

```text
  전략                        판매  남음  실패     ms
  ① 잠금 없음                  100    89     0     47  ← 안 맞음
```

**왜**: 여러 스레드가 동시에 100을 읽고, 각자 99를 계산해서 `UPDATE ... SET quantity = 99`를 보낸다. 99를 쓴 사람이 열 명이어도 결과는 99다. 이것이 **갱신 분실(lost update)** 이다. JPA 변경 감지는 "읽고 → 자바에서 계산하고 → 결과값을 쓰는" 모양이라 이 버그가 기본으로 들어 있다.

**실무 규칙**: 단순 증감은 읽지 말고 DB에게 시킨다.

```java
// notes/tx/domain/StockRepository.java · decreaseIfAvailable()
@Modifying(clearAutomatically = true)
@Query("update Stock s set s.quantity = s.quantity - 1 " +
       "where s.id = :id and s.quantity > 0")
int decreaseIfAvailable(@Param("id") Long id);   // 1이면 성공, 0이면 품절
```

같은 실험의 ⑥ 원자적 UPDATE 줄이 정확하고 가장 빠르다. 로직이 복잡하면 ④ `FOR UPDATE`, 충돌이 드물면 ⑤ `@Version`.

**더 깊이**: [concept 13절 재고 100개 주문 100건](concept.md#13-재고-100개-주문-100건--여섯-가지-전략) — 여섯 전략을 고르는 흐름도.

</details>

#### 직접 해 보기 — 1단계: 이 버그를 내 테스트로 재현하기 (30분)

방금 본 결과는 남이 짠 실험이었다. 이번에는 **동시 요청 테스트를 직접 짠다.** 실무에서 "이거 동시에 오면 괜찮아?"에 답하는 도구다.

| 할 일    | 파일                                        | 내용                                                                              |
| -------- | ------------------------------------------- | --------------------------------------------------------------------------------- |
| TODO 1-1 | `Concurrent.java`                           | 스레드 N개로 작업을 동시에 출발시키는 도구 (`ExecutorService` + `CountDownLatch`) |
| TODO 1-2 | `Step1_ConcurrencyTest.java` 두 번째 테스트 | 그 도구로 `naive`를 100번 동시에 → 초과 판매를 assert                             |

```bash
# 실행 명령 — 태스크 정의는 build.gradle · practiceTest
./gradlew practiceTest --tests '*tx.Step1*'
```

**통과 조건**: 두 테스트 모두 초록. 첫 번째(한 명씩 100번)는 처음부터 초록이다. 같은 코드인데 하나는 맞고 하나는 틀린다. **요청 1건짜리 테스트는 동시성에 대해 아무것도 증명하지 않는다**는 걸 직접 본 것이다.

여기서 만든 `Concurrent`를 2 ~ 6단계가 계속 쓴다.

---

### 장면 2. 그럼 `synchronized`를 붙이면?

```java
// notes/tx/lab/StockService.java · synchronizedInsideTx()
@Transactional
public synchronized boolean synchronizedInsideTx(long id) {
    Stock stock = stocks.findById(id).orElseThrow();
    return stock.decrease();
}
```

한 번에 한 스레드만 들어온다. 재고 **50개**에 주문 100건.

**예측**: 팔린 건수는? (a) 정확히 50 (b) 50보다 조금 많다 (c) 100

같은 실행 결과의 아래쪽 표(재고 50개)에서 **② synchronized (tx 안)** 줄을 본다.

<details>
<summary>답 펼치기</summary>

**(c)에 가까운 (b)**. **98 ~ 99건**이 팔렸다. 거의 다 뚫린다.

```text
  ② synchronized (tx 안)        99     0     0     49  ← 안 맞음
```

**왜**: 커밋은 메서드 안이 아니라 **메서드가 끝난 뒤** 바깥에서 일어난다(트랜잭션을 여닫는 대리 객체, [장면 3](#장면-3-같은-클래스-안에서-부르면)에서 볼 프록시가 한다).

```text
스레드 1: [BEGIN][synchronized: 50 읽고 49로][COMMIT]
스레드 2:                                  ↑ 락이 풀린 순간
                                            (스레드 1은 아직 커밋 전)
                                            → 옛 값 50을 읽는다
```

락이 풀리는 시점과 커밋 시점 사이에 틈이 있다. 게다가 `synchronized`는 서버 한 대 안에서만 통하는 락이다.

**실무 규칙**: `@Transactional`과 `synchronized`는 같이 쓰지 않는다. 동시성은 DB 쪽(원자적 UPDATE · `FOR UPDATE` · `@Version` · 유니크 제약)에서 막는다.

**더 깊이**: [concept 13-3 `synchronized` 문제](concept.md#13-3--synchronized를-transactional-메서드에--문제)

</details>

#### 직접 해 보기 — 2 ~ 4단계: DB에서 막는 세 가지 방법 (50분)

장면 1(재고 100개 동시 주문) 답의 "실무 규칙"에 나온 세 방법을 직접 친다. 테스트는 이미 있고 모두 같은 걸 요구한다. **재고 50개에 동시 주문 100건 → 정확히 50건 판매, 재고 0.**

| 단계 | 방법                | 할 일                                                                                  | 실행                   |
| ---- | ------------------- | -------------------------------------------------------------------------------------- | ---------------------- |
| 2    | 원자적 UPDATE       | `StockRepository.decreaseIfAvailable`에 `@Modifying` · `@Query`, `StockService.atomic` | `--tests '*tx.Step2*'` |
| 3    | `FOR UPDATE`        | `StockRepository.findByIdForUpdate`에 `@Lock` · `@Query`, `StockService.pessimistic`   | `--tests '*tx.Step3*'` |
| 4    | `@Version` + 재시도 | `OptimisticStock`에 버전 필드, `OptimisticRetry.sell`에 재시도 루프                    | `--tests '*tx.Step4*'` |

4단계는 `Step4_OptimisticLockTest` 맨 위에 적힌 순서(재시도 없이 → 버전 추가 → 재시도 추가)대로 세 번 돌려 보자. 버전만 있고 재시도가 없으면 **50건보다 훨씬 적게 팔리는데도 판매 + 남은 재고는 50으로 맞는다.** 낙관적 락이 무엇을 막고 무엇을 앱에게 떠넘기는지 거기서 보인다.

다 끝나면 세 테스트가 찍은 줄을 나란히 놓고 보자. 셋 다 맞는데 무엇이 다른가? 재시도 횟수는 왜 저만큼 나오나? 답은 [concept 13-8 무엇을 고르나](concept.md#13-8-무엇을-고르나)의 흐름도와 비교한다.

---

### 장면 3. 같은 클래스 안에서 부르면

여기서부터 장면 5까지는 재고 대신 **로그 한 줄**을 저장한다. `logs`는 로그 테이블(`tx_audit_log`)의 리포지토리이고 `AuditLog`는 그 한 행이다. 저장한 행이 DB에 남는지로 커밋인지 롤백인지를 가른다.

```java
// TxRules.java · outer() · inner() (txLab은 SelfInvocationLab.java)
public void outer(String message) {
    inner(message); // 같은 객체 안에서 부른다: this.inner(...) 와 같다
}

@Transactional
public void inner(String message) {
    logs.save(new AuditLog(message));
    throw new IllegalStateException("inner 실패");
}
```

밖에서 `outer()`를 부른다. `inner()`는 로그를 저장하고 예외를 던진다.

**예측**: 저장한 로그는 DB에 남을까?

```bash
# 실행 명령 — 태스크 정의는 build.gradle · txLab
./gradlew -q txLab -Pscenario=proxy
```

출력 앞부분은 주입받은 객체의 클래스 이름이다. 그 아래에 판이 두 개 찍힌다. ① 바깥에서 `inner()`를 바로 부른 판, ② `outer()`를 불러 그 안에서 `inner()`를 부른 판. 판마다 로그 테이블을 비우고 시작하고, 마지막 `남은 로그 = [...]` 줄이 끝난 뒤 DB에 남은 로그다. ② 판을 본다.

<details>
<summary>답 펼치기</summary>

**남는다.** 예외가 났는데 롤백이 안 됐다. 트랜잭션 자체가 없었다.

```text
  ① 바깥에서 프록시를 거쳐 inner() 호출
    inner 안: 트랜잭션 활성=true
    남은 로그 = []
  ② outer() 안에서 this.inner() 호출 (자기 호출)
    inner 안: 트랜잭션 활성=false
    남은 로그 = [자기 호출]
```

**왜**: 주입받은 객체는 진짜 클래스가 아니라 `StockService$$SpringCGLIB$$0` 같은 **대리 객체(프록시)** 다. 트랜잭션을 시작하고 커밋 · 롤백하는 건 이 프록시다. `this.inner()`는 프록시를 거치지 않고 진짜 객체를 바로 부르니, `@Transactional`은 **없는 것과 같다.**

```text
컨트롤러 → [프록시: BEGIN] → 진짜 객체.outer() → this.inner()
                                                      ↑ 프록시를 안 거침
```

**실무 규칙**: `@Transactional`은 **다른 빈에서 들어오는 호출**에만 걸린다. 같은 클래스 안에서 트랜잭션 경계를 나누고 싶으면 메서드를 다른 빈으로 옮긴다. `private` 메서드에 붙여도 마찬가지로 안 걸린다.

**더 깊이**: [concept 8절 프록시](concept.md#8-spring-transactional은-어떻게-동작하나--프록시) · 프록시 자체는 [Spring 기초 노트](../spring-fundamentals/concept.md)

</details>

---

### 장면 4. 예외가 났는데 커밋된다?

```java
// RollbackLab.java · checkedException()
@Transactional
public void checkedException() throws IOException {
    logs.save(new AuditLog("IOException(체크 예외)"));
    throw new IOException("체크 예외");
}
```

**예측**: 저장한 로그는 남을까? 그리고 예외를 `try-catch`로 잡아서 삼키면?

```bash
# 실행 명령 — 태스크 정의는 build.gradle · txLab
./gradlew -q txLab -Pscenario=rollback
```

출력은 표 하나다. 줄 하나가 메서드 하나이고, 메서드마다 로그 테이블을 비우고 한 줄 저장한 뒤 예외를 던진다. `던진 예외` 열은 부른 쪽이 받은 예외, `저장한 행` 열은 끝난 뒤 그 행이 남았는지다. `checkedException` 줄과, 예외를 삼키는 `exceptionSwallowed` 줄을 본다.

<details>
<summary>답 펼치기</summary>

**남는다(커밋).** 삼켜도 남는다.

```text
  메서드                 던진 예외              저장한 행
  uncheckedException     IllegalStateException  없음 (롤백)
  checkedException       IOException            남음 (커밋)
  checked + rollbackFor  IOException            없음 (롤백)
  exceptionSwallowed     (없음)                 남음 (커밋)
```

**왜**: Spring은 기본으로 **언체크 예외(`RuntimeException` 계열)에서만** 롤백한다. 체크 예외는 "예상한 결과일 수도 있다"고 보고 커밋한다. 예외를 삼키면 프록시는 예외를 본 적이 없으니 당연히 커밋한다.

**실무 규칙**: 비즈니스 예외는 `RuntimeException`을 상속해 만든다. 체크 예외를 던져야 한다면 `@Transactional(rollbackFor = Exception.class)`. 트랜잭션 안에서 `catch`할 때는 "여기까지 한 변경이 커밋돼도 되나?"를 묻는다.

**더 깊이**: [concept 9절 롤백 규칙](concept.md#9-롤백-규칙--체크-예외가-나도-롤백될까)

</details>

---

### 장면 5. 안쪽 실패를 바깥에서 잡으면

```java
// 설명용 예시 (레포에 없음)
// — 실제 코드는 PropagationLab.java · requiredInnerFailsOuterCatches()
@Transactional
public void placeOrder() {
    logs.save(new AuditLog("바깥: 주문 저장"));
    try {
        // 다른 빈, @Transactional(기본값), 예외를 던짐
        pointService.earn("안쪽: 포인트 적립");
    } catch (IllegalStateException e) {
        // 포인트 적립은 실패해도 주문은 살리자
    }
}
```

**예측**: "주문 저장" 로그는 남을까? `placeOrder()`를 부른 쪽은 정상 반환을 받을까?

```bash
# 실행 명령 — 태스크 정의는 build.gradle · txLab
./gradlew -q txLab -Pscenario=propagation
```

출력은 판 네 개(① ~ ④)이고, 판마다 로그 테이블을 비우고 시작한다. 위 코드와 같은 판은 **① REQUIRED 안쪽 실패, 바깥이 catch** 다. 그 판의 마지막 `남은 로그 = [...]` 줄이 끝난 뒤 DB에 남은 로그다.

<details>
<summary>답 펼치기</summary>

**둘 다 아니다.** 주문까지 롤백됐고, 부른 쪽은 `UnexpectedRollbackException`을 받았다.

```text
  ① REQUIRED 안쪽 실패, 바깥이 catch
    현재 트랜잭션 rollback-only = true
    바깥 메서드 정상 종료 → 프록시가 커밋 시도
    호출자가 받은 예외: UnexpectedRollbackException
        Transaction silently rolled back because it has been marked as
        rollback-only
    남은 로그 = []
```

**왜**: 기본 전파(`REQUIRED`)에서 안쪽은 바깥 트랜잭션에 **참여**한다. 둘은 같은 트랜잭션이다. 안쪽 프록시가 예외를 보고 "이 트랜잭션은 롤백해야 함" 표시를 붙였고, 바깥이 예외를 잡아도 표시는 지워지지 않는다. **같은 트랜잭션은 같이 산다.**

**실무 규칙**: 안쪽 실패를 정말 독립시키려면 안쪽을 `REQUIRES_NEW`로(같은 출력의 ② REQUIRES_NEW 안쪽 실패 판: 주문이 남는다). 다만 `REQUIRES_NEW`는 **커넥션을 하나 더** 쓴다(③ REQUIRES_NEW 로 감사 로그 커밋 판의 "사용 중 커넥션=2"). 커넥션을 쥔 채 기다리는 문제는 [장면 6 외부 API](#장면-6-트랜잭션-안에서-외부-api를-부르면)와 이어진다.

**더 깊이**: [concept 10절 전파](concept.md#10-전파--트랜잭션-안에서-트랜잭션을-부르면)

</details>

#### 직접 해 보기 — 5단계: 장면 3 ~ 5를 코드로 다시 예측하기 (15분)

`Step5_TxRulesTest.java`에는 테스트 8개에 빈칸 9개가 있다(`-1L`, `예측_필요.class`, `"?"`). 대상 코드는 `TxRules` · `PointService` · `OrderLab`이고 장면 3 ~ 5와 같은 모양이다. 예외 클래스를 적을 때는 **import도 직접** 한다.

```bash
# 실행 명령 — 태스크 정의는 build.gradle · practiceTest
./gradlew practiceTest --tests '*tx.Step5*'
```

**주의 — 빈칸 9개를 전부 적은 다음에 돌린다.** 빈칸인 채로 돌리면 실패 메시지에 실제 값(`but was: 1L`)이 찍혀서 답을 보게 된다. 틀린 것이 나오면 그 메시지가 곧 해설이다. 왜 그 값인지 한 줄로 설명할 수 있을 때 고친다.

장면에서 이미 본 것과 조금 다른 문제도 섞여 있다(바깥에서 `inner()`를 직접 부르면? `rollbackFor`를 주면?). 장면의 답을 외웠는지, 원리를 이해했는지가 거기서 갈린다.

---

### 장면 6. 트랜잭션 안에서 외부 API를 부르면

결제 API가 0.5초 걸린다. 커넥션 풀은 10개. 요청 60개가 동시에 온다. 외부 호출을 트랜잭션 **안**에서 하는 버전과 **밖**에서 하는 버전을 비교한다. DB 작업 자체는 몇 ms다.

**예측**: 60개를 다 처리하는 데 걸리는 시간은? 안: ___초, 밖: ___초.
요청을 80개로 늘리면 어떻게 될까?

```bash
# 실행 명령 — 태스크 정의는 build.gradle · txLab
./gradlew -q txLab -Pscenario=longtx
./gradlew -q txLab -Pscenario=longtx -Pthreads=80
```

이 장면은 저장하는 데이터 대신 **커넥션 풀**을 본다. 외부 API는 0.5초 자는 가짜 호출이고, DB 작업은 재고 테이블 `count` 조회뿐이다. 출력은 명령마다 표 하나, 줄은 외부 호출 위치(트랜잭션 안 · 밖)다. 열은 성공 · 실패 건수, ms(전부 끝나기까지 걸린 시간), 최대 사용(동시에 쓰인 커넥션 수의 최댓값), 최대 대기(커넥션을 기다린 스레드 수의 최댓값)다. ms 열로 예측을 맞춰 본다.

<details>
<summary>답 펼치기</summary>

**안 3.0초, 밖 0.5초.** 80개면 안쪽 버전은 **20건이 실패**한다.

```text
  외부 호출 위치   성공  실패     ms  최대 사용  최대 대기
  트랜잭션 안       60     0   3066         10         50     (60개)
  트랜잭션 밖       60     0    521          0          0

  트랜잭션 안       60    20   3188         10         70     (80개)
      SQLTransientConnectionException: HikariPool-1 - Connection is
      not available, request timed out after 3008ms
  트랜잭션 밖       80     0    524          6         13
```

**왜**: `@Transactional`이 시작되면 **커넥션을 잡고, 커밋할 때까지 놓지 않는다.** 외부 호출 0.5초 동안 커넥션은 아무 일도 안 하면서 묶여 있다. 10개씩 6번 → 3초. 80개면 기다리다 타임아웃(3초)에 걸린다.
운영에서 **"DB CPU는 10%인데 커넥션 풀 타임아웃이 난다"** 의 전형적인 원인이다.

**실무 규칙**: 트랜잭션 안에는 **DB 작업만** 둔다. 외부 API · 파일 · 메일은 트랜잭션 앞이나 뒤로 뺀다. 메일처럼 "커밋된 뒤에만" 해야 하는 일은 `@TransactionalEventListener(phase = AFTER_COMMIT)`.

**더 해 보기 (선택)**: `-Pscenario=pool` — 장면 5의 `REQUIRES_NEW`를 동시에 10개 부르면 풀 10개가 전부 바깥 트랜잭션에 묶여 **전원이 3초 기다렸다 전원 실패**한다(9개면 0.3초에 전원 성공). 

**더 깊이**: [concept 14절 커넥션 풀과 트랜잭션](concept.md#14-커넥션-풀과-트랜잭션)

</details>

---

## 2. 코드 리뷰 연습 — 버그를 찾아보자

동료가 올린 PR이다. 장면 1 ~ 6에서 본 문제가 **여섯 개 이상** 숨어 있다. 줄 번호와 이유를 적어 보자.
(이 코드는 6단계에서 고칠 `src/practice/.../OrderService.java`와 같다. 지금은 **찾기만** 한다.)

```java
// practice/tx/OrderService.java · 클래스 · 일부 (import · 생성자 생략)
 1  @Service
 2  public class OrderService {
 3
 4      private final StockRepository stocks;
 5      private final PaymentClient paymentClient;   // 외부 결제 API, 0.3 ~ 1초
 6      private final MailSender mailSender;
 7      private final OrderHistoryRepository histories;
 8
 9      // (생성자 생략)
10
11      @Transactional
12      public synchronized void order(Long productId, int quantity)
                throws PaymentException {
13          saveHistory(productId, quantity);
            // ↑ 실패해도 남아야 하는 "주문 시도" 기록
14
15          Stock stock = stocks.findById(productId).orElseThrow();
16          if (stock.getQuantity() < quantity) {
17              throw new SoldOutException(productId);
18          }
19          stock.setQuantity(stock.getQuantity() - quantity);
20
21          paymentClient.pay(productId, quantity);
            // ↑ 외부 결제 API. 실패하면 PaymentException 을 던진다
            //   (PaymentException extends Exception)
22          mailSender.send(productId, "주문 완료");
23      }
24
25      @Transactional(propagation = Propagation.REQUIRES_NEW)
26      public void saveHistory(Long productId, int quantity) {
27          histories.save(new OrderHistory(productId, quantity));
28      }
29  }
```

<details>
<summary>답 펼치기</summary>

| 줄      | 문제                                                                                                                        | 장면 |
| ------- | --------------------------------------------------------------------------------------------------------------------------- | ---- |
| 15 ~ 19 | 읽고 → 계산하고 → 쓰기. 동시 주문에서 **갱신 분실 · 초과 판매**                                                             | 1    |
| 12      | `synchronized` + `@Transactional`. 락이 커밋 전에 풀린다. 서버 두 대면 의미도 없고, 모든 상품의 주문이 **한 줄**로 선다     | 2    |
| 13 · 25 | `saveHistory`는 **자기 호출**이라 `REQUIRES_NEW`가 무시된다. 기록이 바깥 트랜잭션에 섞여서, 주문이 롤백되면 기록도 사라진다 | 3    |
| 21      | `PaymentException`은 **체크 예외**라서 결제가 실패해도 재고 차감이 **커밋된다**                                             | 4    |
| 21      | 외부 호출을 트랜잭션 안에서 한다. 결제 1초 동안 커넥션을 쥐고 있어서, 몰리면 풀이 바닥난다                                  | 6    |
| 22      | 메일이 커밋 **전**에 나간다. 그 뒤 커밋이 실패하면 "주문 완료" 메일만 간다                                                  | 6    |

**덤**: 13줄 문제를 고치려고 `saveHistory`를 다른 빈으로 옮기면 `REQUIRES_NEW`가 제대로 걸린다. 그러면 이번에는 요청 하나가 커넥션을 **2개** 쥔다. 동시 요청이 풀 크기에 닿으면 장면 6 "더 해 보기"의 풀 데드락이 난다. 고친 코드가 새 문제를 만들지 않는지도 리뷰 대상이다.

몇 개 찾았나? 4개 이상이면 장면들을 제대로 본 것이다. 덤까지 찾았다면 충분하다.

</details>

### 직접 해 보기 — 6단계: 이 코드를 고치기 (40 ~ 60분)

찾은 것을 이제 고친다. `Step6_OrderServiceTest`의 테스트 6개가 고칠 목표를 하나씩 말해 준다.

```bash
# 실행 명령 — 태스크 정의는 build.gradle · practiceTest
./gradlew practiceTest --tests '*tx.Step6*'
```

| 테스트                                               | 무엇을 확인하나                                    |
| ---------------------------------------------------- | -------------------------------------------------- |
| 동시에 100건이 와도 재고 50개면 정확히 50건만 팔린다 | 갱신 분실 · 초과 판매                              |
| 결제가 실패하면 재고는 그대로다                      | 체크 예외 커밋                                     |
| 결제가 실패해도 주문 시도 기록은 남는다              | 자기 호출로 무시된 `REQUIRES_NEW`                  |
| 결제하는 동안에는 DB 트랜잭션 밖이다                 | 트랜잭션 안의 외부 호출 (커넥션 점유)              |
| 메일은 재고 차감이 커밋된 뒤에 나간다                | 커밋 전 메일 (메일이 나가는 순간 DB의 재고를 본다) |
| 결제가 실패하면 메일은 나가지 않는다                 | 고치다가 이게 깨지지 않게                          |

- **처음 상태**(1단계를 끝낸 뒤): 4개가 빨갛고 2개는 **우연히** 초록이다.
- **하나씩** 고치고 매번 돌린다. 고쳤더니 초록이던 게 빨개질 수 있다. 예를 들어 `rollbackFor`만 붙이면 "결제가 실패하면 재고는 그대로다"는 초록이 되지만 "주문 시도 기록은 남는다"가 빨개진다. 왜 그런지 설명할 수 있으면 이 노트의 요점을 잡은 것이다.
- `order()`의 시그니처(`throws PaymentException` 포함)와 `PaymentClient` · `MailSender` · 엔티티는 고치지 않는다. 새 클래스와 `StockRepository` 메서드는 더해도 된다.
- 막히면 `OrderService.java` 맨 위 주석의 힌트 4개를 **하나씩** 읽는다.
- 정답은 하나가 아니다. 6개가 다 초록이 되면, 내 설계를 Claude에게 보여 주고 "이 설계에서 생길 수 있는 문제"를 물어보자. 결제는 됐는데 재고 되돌리기가 실패하면 어떻게 되나?

---

## 3. 내 말로 설명하기 — 면접식 질문 5개

**코드나 문서를 보지 않고** 각 질문에 3 ~ 5문장으로 답을 적는다. 설명이 막히는 지점이 아직 모르는 지점이다.

1. `@Transactional`은 내부적으로 어떻게 동작하나요? 같은 클래스 안에서 호출하면 왜 안 걸리나요?
2. 재고 차감에서 동시성 문제가 왜 생기고, 어떤 방법들로 막을 수 있나요? 각각 언제 고르나요?
3. `@Transactional` 메서드에서 예외가 났는데 데이터가 저장되는 경우는 어떤 경우인가요?
4. 안쪽 서비스의 실패가 바깥 트랜잭션에 영향을 주지 않게 하려면 어떻게 하나요? 그 방법의 비용은 무엇인가요?
5. DB는 한가한데 커넥션 풀 타임아웃이 난다면 무엇부터 의심하나요?

**AI에게 채점 받기** — 적은 답을 아래 문장과 함께 Claude에게 보낸다.

```text
아래는 docs/notes/transactions/study.md 3절 질문에 대한 내 답이다.
docs/notes/transactions/concept.md를 기준으로 채점해 줘.
- 질문마다 "맞음 / 부분 / 틀림"과 빠진 핵심 한 가지만.
- 정답을 바로 알려 주지 말고, 빠진 부분은 되묻는 질문으로 짚어 줘.
- 내가 다시 답하면 그때 정리해 줘.

(내 답)
```

검토 받을 대상은 문서가 아니라 **내 이해**다.

---

## 4. 다 했다면

### 이제 할 수 있어야 하는 것

- [ ] `ExecutorService` + `CountDownLatch`로 동시 요청 테스트를 안 보고 짤 수 있다.
- [ ] 원자적 UPDATE(`@Modifying` · `@Query`), `@Lock(PESSIMISTIC_WRITE)`, `@Version` + 재시도를 안 보고 쓸 수 있다.
- [ ] 코드에서 "읽고 → 계산하고 → 쓰는" 곳을 보면 동시성 문제를 의심하고, 원자적 UPDATE · `FOR UPDATE` · `@Version` 중 하나를 고를 수 있다.
- [ ] `@Transactional`이 안 걸리는 세 경우(자기 호출 · `private` · 다른 스레드)를 말할 수 있다.
- [ ] 체크 예외 · 삼킨 예외가 커밋된다는 걸 알고, PR에서 지적할 수 있다.
- [ ] `UnexpectedRollbackException`을 보면 원인을 짐작할 수 있다.
- [ ] 트랜잭션 안의 외부 호출을 보면 커넥션 점유를 떠올린다.

### 기억할 숫자 셋

| 숫자                     | 뜻                                                          |
| ------------------------ | ----------------------------------------------------------- |
| 100건 팔고 **87개** 남음 | 락 없는 "읽고 · 계산하고 · 쓰기"는 대부분의 갱신을 잃는다   |
| 50개에 **98건**          | `synchronized` + `@Transactional`은 거의 막지 못한다        |
| **3.0초 → 0.5초**        | 외부 호출 0.5초를 트랜잭션 밖으로 빼기만 해도 6배 빨라진다  |

### 지금은 건너뛰어도 되는 것

concept.md에는 있지만 1년 차에게 급하지 않은 것들이다. **이런 일이 생기면** 그때 펼친다.

| 내용                                         | 펼칠 때                                           | 어디                                                               |
| -------------------------------------------- | ------------------------------------------------- | ------------------------------------------------------------------ |
| 이상 현상 다섯 가지 · 격리 수준 표           | 면접 준비, 격리 수준을 바꾸자는 논의가 나올 때    | [3 · 4절](concept.md#3-동시에-돌면-생기는-이상-현상-다섯-가지)     |
| MVCC · 스냅숏 읽기 vs 현재 읽기              | "분명 RR인데 왜 값이 바뀌지?"                     | [5절](concept.md#5-db는-어떻게-떼어-놓나--mvcc와-락)               |
| MySQL vs PostgreSQL 차이                     | DB를 바꾸거나 둘 다 쓸 때                         | [6절](concept.md#6-mysql과-postgresql--같은-이름-다른-동작)        |
| 갭 락 · 데드락 · 1205                        | 운영 로그에 `Deadlock found`, `Lock wait timeout` | [7절](concept.md#7-락-깊게-보기--for-update-갭-락-타임아웃-데드락) |
| 커넥션 획득 지연 · MySQL 숨은 세 번째 커넥션 | 풀 크기를 정해야 할 때                            | [14-1 · 14-2절](concept.md#14-커넥션-풀과-트랜잭션)                |
| Redis 분산 락                                | 서버 여러 대에서 DB 밖 자원을 잠가야 할 때        | [15절](concept.md#15-서버가-여러-대일-때--redis-분산-락)           |
| 커밋이 디스크에 닿기까지(심화 노트)          | 커밋이 이유 없이 느릴 때, "정전 때 무엇을 잃나"   | [내구성 · fsync](../durability/concept.md)                         |

---

<details>
<summary>0절 자가 진단 답</summary>

1. **X** — 장면 1 · 2(동시 주문 · `synchronized`). 트랜잭션은 동시 요청 사이의 갱신 분실을 막아 주지 않는다.
2. **X** — 장면 4(롤백 규칙). 체크 예외 · 삼킨 예외는 커밋된다.
3. **X** — 장면 3(자기 호출). 자기 호출은 프록시를 거치지 않는다.
4. **X** — 장면 5(전파). 기본 전파(REQUIRED)면 전부 롤백되고 `UnexpectedRollbackException`.
   단, 이건 안쪽 메서드에 `@Transactional`이 있어 예외가 그 프록시를 지날 때 얘기다. 안쪽에 `@Transactional`이 없으면 아무도 rollback-only를 찍지 않아 바깥이 잡고 커밋한다([실패 신호 5절 바깥에서 catch하면](../failure-signals/concept.md#5-바깥에서-catch하면--안쪽의-transactional이-가른다)의 (a)).
5. **X** — 장면 6(트랜잭션 안의 외부 API). 커넥션을 쥔 채 다른 일을 기다리면 DB가 한가해도 풀이 바닥난다.

</details>

다 했다면 이어서: [실패 신호](../failure-signals/concept.md) — 장면 4 · 5(롤백 규칙 · 전파)를 MyBatis 통합 저장 코드로. 서비스마다 `false` · 0 · `throws Exception`으로 실패를 알리면 무엇이 남는가.

[← 트랜잭션 개념 노트](concept.md) · [목차](../../README.md)
