# 01. 컴퓨터 구조 — CPU, 메모리, 그리고 "왜 어떤 코드는 빠른가"

같은 일을 하는 두 코드가 수십 배씩 속도 차이가 날 때가 있는데, 대부분은 **CPU가 데이터를 얼마나 빨리 받아 오느냐**에서 갈린다.
이 문서는 그걸 이해하는 데 필요한 만큼만 하드웨어를 설명한다.
직접 돌려 보는 예제는 `jshell`에 넣어 보는 식(2절 · 4-5), 터미널 명령 `xxd` · `sysctl`, 레포의 `MemoryLatencyDemo`(4-3), 파일로 저장해 돌리는 `Warm.java`(4-6)다.

> 이 문서가 받쳐 주는 노트: [1BRC](../one-billion-rows/concept.md) (캐시 · SWAR · 엔디언 · 비트 연산), [MySQL 튜닝](../mysql-query-tuning/concept.md) (순차 vs 랜덤 I/O), [쓰기 경로](../write-path/concept.md) (시간순 ID), [내구성](../durability/concept.md) (처리량과 지연), 그리고 숫자를 재는 모든 노트(측정 숫자 읽기).

## 목차

1. [큰 그림 — 컴퓨터는 무엇을 반복하나](#1-큰-그림--컴퓨터는-무엇을-반복하나)
2. [비트 · 바이트 · 16진수](#2-비트--바이트--16진수)
3. [CPU — 클럭, 코어, 레지스터](#3-cpu--클럭-코어-레지스터)
4. [메모리 계층 — 캐시가 왜 있나](#4-메모리-계층--캐시가-왜-있나)
5. [순차 읽기 vs 무작위 읽기 — 이 레포를 관통하는 원리](#5-순차-읽기-vs-무작위-읽기--이-레포를-관통하는-원리)
6. [코어가 여러 개일 때 생기는 문제](#6-코어가-여러-개일-때-생기는-문제)
7. [정리](#7-정리)

---

## 1. 큰 그림 — 컴퓨터는 무엇을 반복하나

컴퓨터가 하는 일은 결국 이것 하나의 반복이다.

```text
① 메모리에서 "다음 명령"을 읽는다        (예: 두 수를 더해라)
② 명령에 필요한 데이터를 읽는다           (예: 변수 a, b 의 값)
③ 계산한다                                (a + b)
④ 결과를 어딘가에 쓴다                    (변수 sum 에)
⑤ ①로 돌아간다
```

이걸 하는 부품이 **CPU**(Central Processing Unit, 중앙 처리 장치)이고, 명령과 데이터를 담아 두는 곳이 **메모리**(RAM)다.
프로그램을 "실행한다"는 건 디스크에 있던 프로그램을 메모리로 올려 놓고 CPU가 ①~⑤를 초당 수십억 번 돌게 하는 것이다.

```text
┌──────────┐   명령 · 데이터    ┌──────────┐   파일 읽기    ┌──────────┐
│   CPU    │ ◀────────────────▶ │ 메모리   │ ◀────────────▶ │ 디스크   │
│ (계산)   │     빠름           │ (RAM)    │    느림        │ (SSD)    │
└──────────┘                    └──────────┘                └──────────┘
  작고 비쌈                       전원 끄면 사라짐              전원 꺼도 남음
```

여기서 중요한 사실 하나: **CPU는 계산보다 기다리는 데 시간을 더 많이 쓴다.**
계산(③) 자체는 1ns 안팎인데, 데이터가 메모리에 있으면 받아 오는 데(②) 100ns가 걸린다([Peter Norvig의 시간 표](https://norvig.com/21-days.html#answers)).
그래서 "빠른 코드"는 대개 계산을 줄인 코드가 아니라 **기다림을 줄인 코드**다. [4-3 실측](#4-3-실측--배열이-캐시를-넘치는-순간)에서 실제로 잰다. 같은 개수를 읽어도 읽는 순서만으로 55배 차이가 난다.

---

## 2. 비트 · 바이트 · 16진수

### 2-1. 비트와 바이트

- **비트(bit)**: 0 또는 1 하나. 전기가 흐르나 안 흐르나.
- **바이트(byte)**: 비트 8개. 2⁸ = 256가지 값(0~255)을 담는다. 메모리 주소는 바이트 단위로 붙는다.

자바 기본 타입이 차지하는 크기([JLS 4.2절](https://docs.oracle.com/javase/specs/jls/se21/html/jls-4.html#jls-4.2)):

| 타입            | 크기           | 담을 수 있는 범위                         |
| --------------- | -------------- | ----------------------------------------- |
| `byte`          | 1바이트        | -128 ~ 127                                |
| `short`         | 2바이트        | -32,768 ~ 32,767                          |
| `char`          | 2바이트        | 0 ~ 65,535 (UTF-16 코드 단위 하나)        |
| `int`           | 4바이트        | 약 ±21억 (-2,147,483,648 ~ 2,147,483,647) |
| `long`          | 8바이트        | 약 ±922경                                 |
| `float`         | 4바이트        | 소수, 유효 숫자 약 7자리                  |
| `double`        | 8바이트        | 소수, 유효 숫자 약 15자리                 |
| 참조(객체 주소) | 4 또는 8바이트 | 힙이 32GB 미만이면 보통 4바이트로 압축([JDK 21 HotSpot 가이드](https://docs.oracle.com/en/java/javase/21/vm/java-hotspot-virtual-machine-performance-enhancements.html#GUID-932AD393-1C8C-4E50-8074-F81AD6FB2444)) |

### 2-2. 16진수 — 바이트를 사람이 읽는 방법

2진수는 너무 길다(255 = `11111111`). 그래서 **4비트를 한 글자**로 묶어 쓰는 16진수를 쓴다.
`0`~`9` 다음에 `A`(10) ~ `F`(15). 한 바이트는 정확히 16진수 두 글자다.

```text
2진수     1111 1111      0100 0001      1110 1010
16진수      F    F         4    1         E    A
10진수       255             65             234
```

자바에서 `0x`로 시작하면 16진수다. `0xFF`는 255.

**직접 해 보기** — 파일 안의 바이트를 16진수로 보는 `xxd`:

```bash
printf 'AB\n' | xxd
```

```text
00000000: 4142 0a                                  AB.
```

줄 맨 앞 `00000000:`은 이 줄이 몇 번째 바이트부터인지(16진수), 가운데는 바이트를 16진수로 두 개씩 묶은 것, 오른쪽은 같은 바이트를 글자로 본 것이다(글자로 못 찍는 바이트는 `.`).
`A`는 0x41(=65), `B`는 0x42, 줄바꿈은 0x0a(=10)다. 이게 **ASCII** 코드다.
한글은 UTF-8로 3바이트가 된다.

```bash
printf '가' | xxd
```

```text
00000000: eab0 80                                  ...
```

1BRC 노트에서 "줄바꿈 바이트(0x0A)를 찾는다", "세미콜론(0x3B)을 찾는다"는 말이 나오는데, 파일은 결국 이런 바이트의 나열이기 때문이다.

### 2-3. 정수는 넘친다 — 오버플로와 2의 보수

`int`는 32비트라 담을 수 있는 수가 정해져 있다. 최댓값에 1을 더하면 **에러 없이** 음수가 된다.
`jshell`(JDK에 들어 있는 자바 대화형 실행기)로 확인해 본다.
`jshell>` 뒤가 입력한 식, `$숫자 ==>` 뒤가 결과다. `$숫자`는 jshell이 입력 한 줄마다 매기는 번호라 `import` · 변수 선언도 번호를 하나씩 쓰고, 여기 옮기지 않은 줄이 있으면 번호가 건너뛴다.

```text
jshell> Integer.MAX_VALUE
$1 ==> 2147483647
jshell> Integer.MAX_VALUE + 1
$2 ==> -2147483648
jshell> Integer.toBinaryString(5)
$4 ==> "101"
jshell> Integer.toBinaryString(-1)
$5 ==> "11111111111111111111111111111111"
jshell> (byte) 200
$6 ==> -56
```

음수는 **2의 보수**라는 규칙으로 저장한다: 맨 앞 비트가 1이면 음수, -1은 비트가 전부 1.
이 규칙 덕분에 CPU는 덧셈 회로 하나로 양수 · 음수를 다 처리한다([Intel SDM 1권](https://cdrdv2-public.intel.com/825744/253665-sdm-vol-1.pdf) 7.3.2.1절).
`(byte) 200`이 -56인 것도 같은 이유다 — 자바의 `byte`는 부호가 있어서 128 이상을 담지 못한다. 그래서 파일 바이트를 다룰 때 `b & 0xFF`로 0~255로 바꾸는 코드가 자주 나온다.

### 2-4. 소수는 정확하지 않다

```text
jshell> 0.1 + 0.2
$7 ==> 0.30000000000000004
```

`double`은 2진수 소수라 0.1을 정확히 못 담는다. **돈 계산에 `double`을 쓰면 안 되는 이유**다(`BigDecimal`이나 "원 단위 정수"를 쓴다).
1BRC에서 기온 `12.3`을 정수 `123`으로 바꿔 계산한 것도 이 때문이다(속도도 빠르다).

### 2-5. 엔디언 — 여러 바이트를 어떤 순서로 놓나

`int` 하나(4바이트) `0x01020304`를 메모리에 놓는 방법은 두 가지다.

```text
주소 →          +0   +1   +2   +3
빅 엔디언       01   02   03   04    큰 자리부터 (사람 순서, 네트워크)
리틀 엔디언     04   03   02   01    작은 자리부터 (x86 · ARM CPU)
```

```text
jshell> import java.nio.*
jshell> ByteOrder.nativeOrder()
$2 ==> LITTLE_ENDIAN
jshell> Arrays.toString(ByteBuffer.allocate(4).putInt(0x01020304).array())
$3 ==> "[1, 2, 3, 4]"
jshell> var le = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
jshell> Arrays.toString(le.putInt(0x01020304).array())
$5 ==> "[4, 3, 2, 1]"
```

`ByteBuffer`는 기본이 빅 엔디언이라 `[1, 2, 3, 4]`, 리틀 엔디언으로 바꾸면 거꾸로 놓인다.
인터넷 프로토콜은 여러 바이트 값을 큰 자리부터 보내고([RFC 791 부록 B](https://www.rfc-editor.org/rfc/rfc791.html#page-39)), x86 CPU는 리틀 엔디언이다([Intel SDM 1권](https://cdrdv2-public.intel.com/825744/253665-sdm-vol-1.pdf) 1.3.1절).

ARM은 아키텍처로는 데이터 엔디언을 고를 수 있지만([Arm AArch64 메모리 속성 가이드](https://documentation-service.arm.com/static/63a43e333f28e5456434e18b) 12.2절), macOS의 Apple silicon([Apple 이식 안내](https://developer.apple.com/documentation/apple-silicon/porting-your-macos-apps-to-apple-silicon))과 리눅스 arm64 배포판([커널 arm64 Kconfig v6.18](https://github.com/torvalds/linux/blob/v6.18/arch/arm64/Kconfig#L1502-L1506))은 리틀 엔디언으로 쓴다.

평소엔 신경 쓸 일이 없다. 하지만 1BRC의 SWAR처럼 **바이트 8개를 `long` 하나로 한꺼번에 읽는** 코드에서는 "파일의 첫 바이트가 `long`의 어느 자리에 들어가나"가 결과를 바꾼다(리틀 엔디언이면 맨 아래 자리).

### 2-6. 비트 연산 — 시프트 · XOR · 마스크

> 이 개념은 [1BRC 7-2 ~ 7-4절](../one-billion-rows/concept.md#7-2-swar로--찾기--분기-없이-8바이트-동시에)(SWAR)에서 쓴다.

비트 연산은 수를 "비트가 한 줄로 늘어선 칸"으로 보고 칸 단위로 다룬다. 먼저 맞혀 보자. **`-16 >> 2`와 `-16 >>> 2`는 같은 값일까?** 적어 두고 `jshell`에서 돌린다.

```text
jshell> 1 << 3
$1 ==> 8
jshell> 40 >> 3
$2 ==> 5
jshell> -16 >> 2
$3 ==> -4
jshell> -16 >>> 2
$4 ==> 1073741820
```

<details>
<summary>답과 이유</summary>

다르다. 셋 다 칸을 미는데, **비는 칸을 무엇으로 채우나**가 다르다([JLS 15.19절](https://docs.oracle.com/javase/specs/jls/se21/html/jls-15.html#jls-15.19)).

- `<< n`: 빈 칸을 0으로 → 2ⁿ을 곱한 것과 같다. `>> n`: 빈 칸을 **맨 앞 비트(부호)로** → 음수는 음수로 남는다(-16 ÷ 4).
- `>>> n`: 빈 칸을 **0으로** → -16은 맨 앞이 1이라(2-3 2의 보수) 큰 양수가 된다. 1BRC 7-4 기온 파싱의 `(~word << 59) >> 63`은 `>>`가 부호 비트를 복제하는 성질로 "0 아니면 -1"을 if 없이 만든다.

</details>

나머지 도구 넷이다. 마지막 줄은 1BRC 7-2(SWAR로 `;` 찾기)의 끝줄로, 8바이트 문자열 `"Busan;12"`에서 `;` 자리 바이트의 최상위 비트만 켜진 값을 넣었다. 결과를 예측하고 돌린다.

```text
jshell> 0x3B ^ 0x3B
$5 ==> 0
jshell> Integer.toHexString(0x1234 & 0xFF)
$6 ==> "34"
jshell> Integer.toHexString((0x1234 >>> 8) & 0xFF)
$8 ==> "12"
jshell> Long.numberOfTrailingZeros(0b1000L)
$9 ==> 3
jshell> Long.numberOfTrailingZeros(0x0000800000000000L) >>> 3
$10 ==> 5
```

| 연산                         | 규칙                                                  | 1BRC에서                                                           |
| ---------------------------- | ----------------------------------------------------- | ------------------------------------------------------------------ |
| XOR `^`                      | 두 비트가 다르면 1. **같은 값끼리 XOR 하면 0**        | `w ^ 0x3B3B…`: 8바이트 중 `;`(0x3B)인 바이트만 0이 된다            |
| AND 마스크 `&`               | 마스크가 1인 칸만 남기고 나머지는 0                   | `& 0x8080…`: 바이트마다 최상위 비트만 남긴다. `b & 0xFF`도 같은 꼴 |
| 시프트 + 마스크              | 원하는 칸을 맨 아래로 옮긴 뒤 잘라 낸다               | `(x >>> 8) & 0xFF` = 아래에서 두 번째 바이트                       |
| [`Long.numberOfTrailingZeros`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Long.html#numberOfTrailingZeros(long)) | 아래에서부터 연속한 0의 개수 = **가장 낮은 1의 위치** | 그 위치를 `>>> 3`(÷ 8) 하면 몇 번째 바이트인지 나온다              |

마지막 줄이 5인 이유: 비트 47은 바이트 5(비트 40 ~ 47)에 있다. 리틀 엔디언(2-5절)이라 바이트 5는 파일의 여섯 번째 바이트, `"Busan;12"`에서 다섯 글자 뒤의 `;`이다.

### 2-7. 예: 시간순 ID의 비트 배치 — Snowflake · UUID

> 이 개념은 [쓰기 경로 노트 2-5절](../write-path/concept.md#2-5-pk-후보-다섯-가지)(PK 후보 다섯 가지)에서 쓴다.

`long` 64칸을 나눠서 앞쪽에 시각, 뒤쪽에 순번을 넣으면 **만든 순서대로 커지는 ID**가 된다. Snowflake 방식이다([Twitter Snowflake README](https://github.com/twitter-archive/snowflake/blob/snowflake-2010/README.mkd)).

```text
비트   63 │ 62 ─────────────── 22 │ 21 ────────── 0
        0 │ 시각(ms) 41비트       │ 같은 ms 안 순번 22비트

id = (시각 << 22) | 순번
```

맞혀 보자. 같은 ms의 순번 0 · 1, 그다음 ms의 순번 0으로 세 ID를 만들면 크기 순서가 만든 순서와 같을까? 그리고 `UUID.randomUUID()`를 두 번 부르면 두 번째가 더 클까?

```text
jshell> UUID.randomUUID()
$1 ==> dcac608d-6339-49d7-91f5-c6d0bbb8dc32
jshell> UUID.randomUUID()
$2 ==> 612c8362-69e6-4a7b-93c0-077c4a5addde
jshell> long ms = System.currentTimeMillis()
ms ==> 1797389659069
jshell> long a = (ms << 22) | 0
jshell> long b = (ms << 22) | 1
jshell> long c = ((ms + 1) << 22) | 0
jshell> a < b && b < c
$8 ==> true
jshell> c >>> 22
$9 ==> 1797389659070
jshell> b & 0x3FFFFF
$10 ==> 1
```

<details>
<summary>답과 이유</summary>

- **시간순 ID는 만든 순서대로 커진다.** 시각이 위쪽 칸에 있어서 크기는 시각이 먼저 정하고, 같은 ms 안에서만 순번이 정한다. 꺼낼 때는 2-6 비트 연산의 시프트 + 마스크 그대로다. `>>> 22`로 시각, `& 0x3FFFFF`(아래 22비트가 1인 마스크)로 순번.
- **UUIDv4는 순서가 없다.** 두 번째(`612c…`)가 첫 번째(`dcac…`)보다 작다. 128비트 중 122비트가 난수다(셋째 묶음의 첫 글자 `4`가 버전 번호, [RFC 9562 5.4절](https://www.rfc-editor.org/rfc/rfc9562.html#section-5.4)).
- UUIDv7은 같은 128비트지만 맨 앞 48비트에 시각(ms)을 넣어 Snowflake처럼 시간순이 된다([RFC 9562 5.7절](https://www.rfc-editor.org/rfc/rfc9562.html#section-5.7)). 실제 Snowflake는 순번 칸 일부를 서버 번호에 쓰고, 시각을 자기가 정한 기준 시각부터 센다(41비트 ms는 약 69년치).

</details>

**왜 DB의 PK에서 이게 중요한가.** InnoDB의 표는 PK 순서로 정렬된 B+트리다([05 5-2 B+Tree](05-database.md#5-2-btree), [MySQL 8.0 InnoDB 물리 구조](https://dev.mysql.com/doc/refman/8.0/en/innodb-physical-structure.html)). 새 ID가 언제나 가장 크면 새 행은 늘 **맨 오른쪽 리프 페이지**에 붙는다. 무작위 ID는 트리 한가운데 아무 페이지에나 끼어들어 꽉 찬 페이지를 반으로 가른다. 쓰기 경로 노트의 실측에서 auto_increment는 페이지가 92% 찼고, UUIDv4는 65%만 차서 PK 인덱스가 148MB 대 254MB였다([쓰기 경로 3절 — 다 메모리에 들어갈 때](../write-path/concept.md#3-다-메모리에-들어갈-때--구조의-차이)).

---

## 3. CPU — 클럭, 코어, 레지스터

### 3-1. 클럭

CPU 안에는 박자를 맞추는 시계가 있다. 2.3GHz면 **초당 23억 번 똑딱**한다. 1번 똑딱 ≈ 0.43ns.
간단한 명령(정수 덧셈 같은)은 한 박자 안팎에 끝난다. 요즘 CPU는 한 박자에 명령 여러 개를 동시에 처리하기도 한다([Agner Fog 마이크로아키텍처 설명서](https://www.agner.org/optimize/microarchitecture.pdf) 11.1절).

### 3-2. 코어와 하이퍼스레딩

**코어**는 독립적으로 명령을 실행하는 계산기 하나다. 코어가 4개면 진짜로 4가지 일을 동시에 한다.
**하이퍼스레딩**(SMT)은 코어 하나가 "작업 두 개를 번갈아 끼워 넣어" 논리적으로 두 개처럼 보이게 하는 기술이다.
한쪽 작업이 메모리를 기다리는 동안 다른 쪽을 실행해서 빈 시간을 메운다. 진짜 코어 두 개만큼 빠르지는 않다([Drepper, What Every Programmer Should Know About Memory](https://lwn.net/Articles/252125/) 3.3.4절).

**직접 해 보기** (macOS):

```bash
sysctl hw.physicalcpu hw.logicalcpu machdep.cpu.brand_string
```

```text
hw.physicalcpu: 4
hw.logicalcpu: 8
machdep.cpu.brand_string: Intel(R) Core(TM) i5-8259U CPU @ 2.30GHz
```

물리 코어 4개, 논리 코어 8개다. 자바의 [`Runtime.getRuntime().availableProcessors()`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Runtime.html#availableProcessors())는 JVM이 쓸 수 있는 프로세서 수를 돌려주는데, 이 기계에서는 논리 코어 수(8)다.
1BRC에서 스레드를 8개 넘게 늘려도 안 빨라진 이유, 4개 → 8개가 2배가 아니었던 이유가 이것이다.

### 3-3. 레지스터

CPU 안에 있는 아주 작은 저장 칸(x86-64 기준 범용 레지스터 16개, 각 8바이트)이다([Intel SDM 1권](https://cdrdv2-public.intel.com/825744/253665-sdm-vol-1.pdf) 3.4.1.1절). 계산은 주로 레지스터에 있는 값으로 한다.
그래서 `a + b`는 실제로 "a를 메모리에서 레지스터로 가져온다 → b도 → 더한다 → 결과를 메모리에 쓴다"가 된다.
이 "가져온다 · 쓴다" 단계가 [06. 동시성](06-concurrency.md)의 경쟁 조건(`count++`가 안전하지 않은 이유)과 직결된다.

### 3-4. 파이프라인과 분기 예측

CPU는 명령 하나를 끝내고 다음을 시작하지 않는다. 공장 컨베이어처럼 여러 명령을 단계별로 겹쳐 처리한다(**파이프라인**).
문제는 `if`다. 조건 결과가 나오기 전에 다음 명령을 미리 넣어야 하니, CPU는 **어느 쪽으로 갈지 추측해서**(분기 예측) 먼저 실행해 둔다.
맞히면 공짜, 틀리면 미리 한 일을 버리고 다시 해야 해서 15~20박자쯤 손해를 본다([Agner Fog 마이크로아키텍처 설명서](https://www.agner.org/optimize/microarchitecture.pdf) 3.8절).

- 패턴이 있는 `if`(거의 항상 참)는 거의 다 맞힌다 → 싸다.
- 데이터에 따라 무작위로 갈리는 `if`(기온이 한 자리냐 두 자리냐)는 자주 틀린다 → 비싸다.

1BRC V5에서 기온을 파싱할 때([7-4 기온 파싱](../one-billion-rows/concept.md#7-4-기온-파싱--분기-없이-곱셈-한-번-merykitty-기법)) `if` 없이 곱셈과 비트 연산만으로 처리한 이유가 이것이다.

---

## 4. 메모리 계층 — 캐시가 왜 있나

### 4-1. 빠른 저장소는 작고 비싸다

CPU는 1ns 안에 데이터가 필요한데 RAM은 100ns쯤 걸린다. 그래서 CPU와 RAM 사이에 작고 빠른 **캐시**를 여러 층 둔다.
최근에 쓴 데이터를 캐시에 남겨 두고, 다시 필요하면 RAM까지 가지 않는다.

```text
          크기         한 번 읽는 데 (아래 실측)
레지스터  수백 바이트   ~0.4 ns (1박자)
L1 캐시   32 KB        ~1.4 ns     코어마다 하나
L2 캐시   256 KB       ~3~4 ns     코어마다 하나
L3 캐시   6 MB         ~10~25 ns   코어 전체가 함께 씀
RAM       8 GB         ~100 ns
SSD       수백 GB      ~수십~100 µs (=수만 ns)  ← 일반적인 크기
```

**직접 해 보기** — 이 기계의 캐시 크기:

```bash
sysctl hw.l1dcachesize hw.l2cachesize hw.l3cachesize hw.cachelinesize
```

```text
hw.l1dcachesize: 32768
hw.l2cachesize: 262144
hw.l3cachesize: 6291456
hw.cachelinesize: 64
```

### 4-2. 캐시 라인 — 1바이트를 원해도 64바이트가 온다

캐시는 바이트 하나씩이 아니라 **64바이트 덩어리(캐시 라인)** 단위로 RAM에서 가져온다([Drepper 메모리 글](https://lwn.net/Articles/252125/) 3.2절).
그래서 `arr[0]`을 읽으면 `arr[1]`~`arr[15]`(int 기준)도 같이 캐시에 들어온다. 바로 다음 칸을 읽는 건 거의 공짜다.
게다가 CPU는 "순서대로 읽고 있구나"를 눈치채면 다음 라인을 **미리 가져온다(prefetch)**([Drepper 메모리 글](https://lwn.net/Articles/255364/) 6.3.1절).

### 4-3. 실측 — 배열이 캐시를 넘치는 순간

`MemoryLatencyDemo`는 배열 크기를 16KB에서 128MB까지 키우며 "원소 하나 읽는 데 평균 몇 ns"를 잰다.

- **무작위**: 배열 안에 "다음에 읽을 칸"을 무작위로 적어 두고 따라간다. 다음 주소를 알려면 지금 값을 읽어야 하므로 미리 가져오기가 불가능하다.
- **순서대로**: 바로 옆 칸으로 간다.

실험 준비(소스 `MemoryLatencyDemo.java` 그대로):

- 배열: `int` 배열, 크기 아홉 단계 — 16 · 32 · 128 · 256KB, 1 · 4 · 8 · 32 · 128MB.
- 순서: 크기마다 두 배열을 각각 500만 번 따라가 워밍업(JIT 컴파일 + 캐시 채우기)한 뒤, 2,000만 번 따라간 시간을 2,000만으로 나눈다. 무작위 순서는 시드 42로 고정한, 모든 칸을 한 번씩 도는 순환이다.
- 맞는 결과: 무작위 열만 배열이 4-1의 캐시 크기(L1 32KB · L2 256KB · L3 6MB)를 넘을 때마다 계단처럼 오르고, 순서대로 열은 거의 그대로다.

출력은 한 줄이 배열 크기 하나이고, 두 숫자는 원소 하나를 읽는 데 걸린 평균 시간(ns)이다.

```bash
# MemoryLatencyDemo.java · main() — 레포 루트에서
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.MemoryLatencyDemo
```

```text
   배열 크기      무작위(ns)       순서대로(ns)
 16 KB           1.44             1.43
 32 KB           1.41             1.44
128 KB           2.96             1.44
256 KB           4.48             1.47
  1 MB          11.19             1.43
  4 MB          24.47             1.68
  8 MB          45.30             1.92
 32 MB          73.02             1.99
128 MB         110.52             1.96
```

읽는 법:

- **32KB까지** 무작위도 1.4ns — 배열 전체가 L1(32KB)에 들어간다.
- **128~256KB** 3~4.5ns — L1은 넘쳤고 L2(256KB)에는 들어간다.
- **1~4MB** 11~24ns — L3(6MB) 영역.
- **8MB부터** 45 → 73 → 110ns — L3도 넘쳐서 RAM까지 간다. L1의 **약 80배**.
- **순서대로**는 128MB에서도 2ns 안팎 — 캐시 라인 + 미리 가져오기 덕분에 RAM 속도를 거의 느끼지 못한다.

같은 개수의 원소를 같은 횟수만큼 읽었는데 **읽는 순서만으로 55배** 차이가 났다.

### 4-4. 시간 감각 — 1ns를 1초로 늘리면

아래는 이 기계 실측(위 표)과 일반적으로 알려진 자릿수([Jeff Dean의 "Numbers Everyone Should Know"](https://www.cs.cornell.edu/projects/ladis2009/talks/dean-keynote-ladis2009.pdf), SSD는 [OSTEP 44장](https://pages.cs.wisc.edu/~remzi/OSTEP/file-ssd.pdf) 그림 44.2)를 섞은 것이다. 정확한 값보다 **자릿수**를 기억하면 된다.

| 일                                                     | 실제 시간 | 1ns = 1초로 늘리면 |
| ------------------------------------------------------ | --------- | ------------------ |
| L1 캐시 읽기                                           | ~1 ns     | 1초                |
| L3 캐시 읽기                                           | ~20 ns    | 20초               |
| RAM 읽기                                               | ~100 ns   | 1분 40초           |
| 같은 기계 안 다른 프로세스와 통신                      | ~10 ~ 수십 µs | 몇 시간 ~ 반나절 |
| SSD에서 4KB 무작위 읽기                                | ~100 µs   | 하루               |
| 같은 데이터센터 안 서버 왕복 (DB 쿼리 1번의 최소 비용) | ~0.5 ms   | 6일                |
| 대륙 간 왕복 (캘리포니아 ↔ 네덜란드)                   | ~150 ms   | 5년                |

웹 서버가 느린 이유가 대부분 **DB · 외부 API 왕복**인 이유가 이 표에 있다. CPU 계산 몇 줄 줄이는 것보다 왕복 한 번 줄이는 게 수천 배 크다.

### 4-5. 처리량과 지연 — 하나씩 하면 TPS ≈ 1/L

> 이 개념은 [내구성 노트 13절 핵심 정리](../durability/concept.md#13-핵심-정리-복습용) · [8-1 WAL — 커밋 = 로그 flush 한 번](../durability/concept.md#8-1-wal--커밋--로그-flush-한-번) · [9-1 왜 스레드를 늘리면 1/L을 넘나](../durability/concept.md#9-1-왜-스레드를-늘리면-1l을-넘나)에서 쓴다.

**지연**(latency, L)은 일 하나가 끝나는 데 걸리는 시간이고, **처리량**(throughput)은 1초에 끝내는 일의 수다. DB에서는 TPS(transactions per second)로 센다.
맞혀 보자. 커밋마다 디스크에 내리는(flush) 데 2ms가 걸린다. 커밋 500개를 **하나씩** 내리면 TPS는 얼마일까? **10개씩 묶어** 한 번에 내리면? 아래를 `jshell`에 붙여 넣는다. `sleep(2)`를 "디스크에 내리기 2ms"로 친다.

```java
// 설명용 예시 (레포에 없음) — jshell에 붙여 넣는다
void flush() throws Exception { Thread.sleep(2); }
long t = System.nanoTime();
for (int i = 0; i < 500; i++) flush();                 // 하나씩
double one = (System.nanoTime() - t) / 1e9;
t = System.nanoTime();
for (int i = 0; i < 500 / 10; i++) flush();            // 10개씩 묶어서
double batch = (System.nanoTime() - t) / 1e9;
System.out.printf("하나씩   %.2f초  %4.0f TPS  flush 1회 %.2fms%n",
        one, 500 / one, one / 500 * 1000);
System.out.printf("10개씩   %.2f초  %4.0f TPS  flush 1회 %.2fms%n",
        batch, 500 / batch, batch / 50 * 1000);
```

<details>
<summary>세 번 돌린 결과와 읽는 법</summary>

```text
하나씩   1.51초   332 TPS  flush 1회 3.01ms      ← 1회차
10개씩   0.18초  2722 TPS  flush 1회 3.67ms
하나씩   1.54초   325 TPS  flush 1회 3.07ms      ← 2회차
10개씩   0.23초  2194 TPS  flush 1회 4.56ms
하나씩   1.48초   337 TPS  flush 1회 2.97ms      ← 3회차
10개씩   0.18초  2722 TPS  flush 1회 3.67ms
```

- **하나씩이면 TPS = 1 / L**이다. 1 / 3.01ms ≈ 332. 2ms를 시켰는데 실제로는 약 3ms가 걸렸다. 그래서 500이 아니라 330 안팎이다. 숫자는 재 봐야 안다.
- **묶으면 처리량이 약 7 ~ 8배** 오른다. flush 횟수가 1/10이기 때문이다.
- **그런데 flush 한 번은 그대로 3 ~ 4.6ms다.** 커밋 하나가 "디스크에 닿았다"는 답을 받기까지의 지연은 줄지 않는다. 실제로는 같이 묶일 동료를 기다리는 시간까지 붙는다.

DB의 **그룹 커밋**이 이 원리다([PostgreSQL 16 문서 30.5절](https://www.postgresql.org/docs/16/wal-configuration.html)). PostgreSQL 실측에서 클라이언트 1개는 539 TPS(= 1 / 1.86ms), 16개는 3,851 TPS였는데 평균 지연은 1.86ms에서 4.16ms로 오히려 늘었다([내구성 9-2 PostgreSQL 실측](../durability/concept.md#9-2-실측--postgresql)). 처리량을 올리는 길은 크게 둘이다. L을 줄이거나, 여러 개를 한꺼번에(묶기 · 병렬) 한다.

</details>

### 4-6. 측정 숫자 읽기 — 한 번 잰 값은 믿지 않는다

> 이 개념은 세 심화 노트 모두에서 쓴다. [1BRC 2-3 시간 재는 법](../one-billion-rows/concept.md#2-3-시간-재는-법) · [내구성 5-3 세 단계의 비용 실측](../durability/concept.md#5-3-실측--이-맥에서-세-단계의-비용) · [쓰기 경로 8-3 결과 읽기](../write-path/concept.md#8-3-결과-읽기--숫자를-옮길-때-주의할-점).

맞혀 보자. 같은 일을 여섯 번 연달아 재면 여섯 번이 비슷할까? 그리고 `time`이 보여 주는 프로그램 전체 시간(real)은 여섯 번의 합과 비슷할까? 아래를 `Warm.java`로 저장하고 `time java Warm.java`를 세 번 돌린다(bash · zsh의 `time`).

```java
// 설명용 예시 (레포에 없음) — Warm.java로 저장한다
public class Warm {
    static long work(int[] a) {
        long sum = 0;
        for (int x : a) sum += x % 7;
        return sum;
    }

    public static void main(String[] args) {
        int[] a = new int[1_000_000];
        for (int i = 0; i < a.length; i++) a[i] = i;
        for (int round = 1; round <= 6; round++) {
            long t = System.nanoTime();
            work(a);
            System.out.printf("%d회차 %6.2f ms%n",
                    round, (System.nanoTime() - t) / 1e6);
        }
    }
}
```

<details>
<summary>세 번 돌린 결과(출력 세 벌을 한 표로 모았다)와 읽는 법</summary>

```text
           1회   2회   3회   4회   5회   6회 (ms)   real     user     sys
1번째 실행 7.71  6.45  4.23  2.02  1.53  1.73      0.585s   1.129s   0.064s
2번째 실행 5.48  4.64  1.50  1.70  2.48  2.49      0.591s   1.124s   0.068s
3번째 실행 5.70  4.68  4.14  3.51  1.57  1.97      0.591s   1.125s   0.069s
```

- **앞 회차가 느리다(워밍업).** 처음엔 인터프리터로 돌다가 자주 불리면 JIT가 기계어로 컴파일한다([1BRC 8-1 계층형 컴파일](../one-billion-rows/concept.md#8-1-계층형-컴파일-tiered-compilation)). 앞 회차는 버리고 잰다.
- **같은 회차도 실행마다 다르다.** 5회차가 1.53 · 2.48 · 1.57ms다. 그래서 여러 번 돌려 **범위**(1.5 ~ 2.5ms)나 **중앙값**으로 적는다. 0.5ms 차이는 잡음일 수 있다.
- **real은 잰 일의 합(약 20ms)의 20배가 넘는다.** 나머지는 JVM 시작과, `java Warm.java`가 소스를 컴파일하는 시간이다. 무엇을 쟀는지가 숫자를 바꾼다.
- `time`의 세 줄: **real**은 벽시계 시간, **user**는 프로그램이 사용자 영역에서 쓴 CPU 시간(모든 스레드 합), **sys**는 커널(파일 · 메모리 요청)이 쓴 시간이다([Bash 설명서 3.2.3절](https://www.gnu.org/software/bash/manual/html_node/Pipelines.html), [man 2 getrusage](https://man7.org/linux/man-pages/man2/getrusage.2.html)). user가 real보다 큰 건 JIT 컴파일러 · GC 같은 스레드가 여러 코어에서 동시에 돌았기 때문이다.
- **단위를 확인한다.** 1초 = 1,000ms = 1,000,000µs. 내구성 노트의 `FileDescriptor.sync()` 32µs와 `FileChannel.force()` 20.9ms는 약 650배 차이다([내구성 13절 핵심 정리](../durability/concept.md#13-핵심-정리-복습용)). µs를 ms로 읽으면 1,000배 틀린다. 표본이 수천 개면 평균 하나보다 **분포**를 본다 → [지연 측정 노트 2-1 분포](../latency/concept.md#2-1-분포--요청마다-걸린-시간을-줄-세우기).

</details>

---

## 5. 순차 읽기 vs 무작위 읽기 — 이 레포를 관통하는 원리

4-3 실측의 결론("순서대로 읽으면 빠르다")은 메모리뿐 아니라 모든 저장 장치에서 똑같이 나타난다.

| 계층           | 순차가 빠른 이유                                                                                          | 이 레포에서                                                            |
| -------------- | --------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------- |
| CPU 캐시 ↔ RAM | 캐시 라인(64B) 단위 전송 + 미리 가져오기                                                                  | 1BRC V3: `HashMap` 대신 배열(SoA)로 바꿔 흩어진 객체를 안 쫓아감       |
| RAM ↔ 디스크   | OS가 파일을 4KB(x86 기준) 페이지 단위로 읽고, 순차면 미리 더 읽어 둠(read-ahead, [커널 문서 Readahead](https://docs.kernel.org/core-api/mm-api.html#readahead))                                    | 1BRC V6: 파일이 RAM보다 크면 순서대로 읽는 방식이 이긴다               |
| DB 페이지      | InnoDB는 16KB 페이지 단위로 읽음([MySQL 8.0 InnoDB 물리 구조](https://dev.mysql.com/doc/refman/8.0/en/innodb-physical-structure.html)). 순차 스캔은 페이지를 연달아, 인덱스로 띄엄띄엄 찾으면 페이지를 여기저기 | MySQL 튜닝: 인덱스를 쓰면 오히려 느린 경우(많은 행을 찾을 때 랜덤 I/O) |

한 줄로: **"얼마나 많이 읽나"만큼 "어떤 순서로 읽나"가 중요하다.**

---

## 6. 코어가 여러 개일 때 생기는 문제

여기서는 어떤 문제가 생기는지만 짧게 본다. 어떻게 막는지, 코어를 늘리면 실제로 얼마나 느려지는지는 [06. 동시성](06-concurrency.md)에서 실험과 함께 다룬다.

L1 · L2 캐시는 **코어마다 따로** 있다. 코어 두 개가 같은 `count`를 동시에 올리면 이런 일이 생길 수 있다. `count++`는 한 줄이지만 CPU 안에서는 읽기 → 더하기 → 쓰기 세 단계다([Java 튜토리얼 Thread Interference](https://docs.oracle.com/javase/tutorial/essential/concurrency/interfere.html)).

```text
코어 0: count 읽음 → 5
                          코어 1: count 읽음 → 5
코어 0: 5 + 1 = 6, 씀
                          코어 1: 5 + 1 = 6, 씀
→ 두 번 더했는데 결과는 6
```

코어 1이 옛값을 본 게 아니다. 코어 1이 읽은 순간에는 5가 맞는 값이었다. 하드웨어가 캐시끼리 맞춰 주는 장치(캐시 일관성 프로토콜, [Drepper 메모리 글](https://lwn.net/Articles/252125/) 3.3.4절)가 있어서 두 캐시가 서로 다른 값을 오래 들고 있지는 않는다. 하지만 **"읽고 → 더하고 → 쓰는" 세 단계 사이에 다른 코어가 끼어드는 것**까지 막아 주지는 않는다.
이것이 경쟁 조건(race condition)이다. 세 단계를 한 덩어리로 묶는 도구가 자바의 `synchronized` · `AtomicInteger`, DB의 락과 트랜잭션이다(`volatile`은 바뀐 값이 다른 스레드에 보이게만 해 주고, 세 단계를 묶지는 못한다. [Java 튜토리얼 Atomic Access](https://docs.oracle.com/javase/tutorial/essential/concurrency/atomic.html)).
→ [06. 동시성](06-concurrency.md)

---

## 7. 정리

| 개념            | 한 줄                                                                              |
| --------------- | ---------------------------------------------------------------------------------- |
| 바이트 · 16진수 | 파일과 메모리는 바이트의 나열. 1바이트 = 16진수 두 글자                            |
| 오버플로        | `int` 최댓값 + 1 = 음수. 에러가 안 난다                                            |
| `double`        | 0.1을 정확히 못 담는다. 돈에는 쓰지 않는다                                         |
| 엔디언          | 여러 바이트의 저장 순서. x86은 리틀 엔디언, ARM도 macOS · 리눅스에서는 리틀 엔디언 |
| 비트 연산       | `>>`는 부호로, `>>>`는 0으로 채운다. 같은 값 XOR = 0, `&`로 원하는 칸만 남긴다     |
| 시간순 ID       | 위쪽 칸에 시각을 두면 만든 순서대로 커진다 → B+트리 오른쪽 끝에 붙는다             |
| 코어            | 동시에 일하는 계산기 수. 논리 코어(하이퍼스레딩)는 물리 코어 두 배만큼 빠르지 않다 |
| 분기 예측       | 예측이 틀리는 `if`는 비싸다                                                        |
| 캐시            | CPU 옆의 작고 빠른 메모리. L1 ~1ns, RAM ~100ns                                     |
| 캐시 라인       | 64바이트 단위로 가져온다. 옆 칸은 공짜                                             |
| 순차 vs 무작위  | 같은 양이라도 순서대로 읽으면 수십 배 빠르다. 메모리 · 디스크 · DB 모두            |
| 처리량 · 지연   | 하나씩이면 TPS ≈ 1/L. 묶으면 처리량은 오르지만 하나의 지연은 줄지 않는다           |
| 측정            | 여러 번 재서 범위 · 중앙값으로. 워밍업은 버리고, real · user · sys와 단위를 본다   |

### 할 수 있다

- [ ] `printf 'AB\n' | xxd`처럼 글자를 바이트로 찍어 보고, `A` · 줄바꿈 · 한글 `가`가 각각 몇 바이트이고 16진수로 무엇인지 말할 수 있다
- [ ] `jshell`에서 `Integer.MAX_VALUE + 1`, `-16 >> 2`, `-16 >>> 2`의 결과를 돌리기 전에 맞히고, `(x >>> 8) & 0xFF`로 원하는 바이트를 꺼낼 수 있다
- [ ] `sysctl`로 이 기계의 물리 · 논리 코어 수와 캐시 크기를 읽고, `MemoryLatencyDemo` 표에서 L1 · L2 · L3 · RAM 경계를 짚을 수 있다
- [ ] 4-5절의 flush 코드를 `jshell`에서 돌려, 묶으면 TPS는 오르지만 flush 한 번의 시간은 그대로인 것을 숫자로 보일 수 있다
- [ ] `Warm.java`를 세 번 돌려 워밍업 회차를 버리고, 결과를 숫자 하나가 아니라 범위나 중앙값으로 적을 수 있다

### 지금은 건너뛰어도 되는 것

| 주제                                                           | 이런 일이 생기면 펼친다                                                          | 어디서                                                                                                                                             |
| -------------------------------------------------------------- | -------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------- |
| 엔디언과 SWAR — 바이트 8개를 `long` 하나로 읽기 (2-5 · 2-6 표) | 바이트 배열을 `long` · `int`로 한꺼번에 읽는 코드를 만나거나, 1BRC 7절을 읽을 때 | [1BRC 7-2 ~ 7-4절](../one-billion-rows/concept.md#7-2-swar로--찾기--분기-없이-8바이트-동시에)                                                      |
| 시간순 ID의 비트 배치 — Snowflake · UUIDv7 (2-7)               | 새 표의 PK를 auto_increment 대신 UUID나 직접 만든 ID로 하자는 말이 나올 때       | [쓰기 경로 2-5절](../write-path/concept.md#2-5-pk-후보-다섯-가지), [05 5-6절](05-database.md#5-6-b트리에-넣을-때--페이지-분할과-채움)              |
| 파이프라인과 분기 예측 (3-4)                                   | 수천만 번 도는 루프의 `if`를 없애 빠르게 만들고 싶을 때                          | [1BRC 7-5절](../one-billion-rows/concept.md#7-5-분기를-없애면-왜-빨라지나)                                                                         |
| 캐시 일관성 — 코어마다 따로 있는 캐시를 맞추는 장치 (6절)      | 스레드마다 자기 변수만 쓰는데도 스레드를 늘릴수록 느려질 때                      | [06 1-1절](06-concurrency.md#1-1-스레드를-늘려도-안-빨라지는-이유), [거짓 공유 2-2절](../false-sharing/concept.md#2-2-캐시-라인에는-주인이-하나다) |

다음: [02. 운영체제](02-os.md) — 프로그램이 CPU와 메모리를 "나눠 쓰는" 방법.
