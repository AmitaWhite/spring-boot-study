# DNS — 이름이 주소가 되기까지 (JVM 캐시 · 리졸버 · 옛 IP를 쥔 연결 · 없는 이름의 캐시 · search와 ndots)

> **실무 노트** — 부모는 [외부 호출과 장애 전파](../resilience/concept.md)다. 그 노트 5절(keep-alive) · 6절(커넥션 풀)이 "연결은 비싸니 다시 쓴다"를 쟀고, 이 노트는 그 연결이 **어느 주소에 붙어 있는지**를 본다. [기초 04 1절 큰 그림](../basics/04-network.md#1-큰-그림--브라우저에서-db까지) 그림의 "① DNS 조회" 한 줄 뒤에 숨은 것을 꺼낸다. DB 장애 조치 · 블루그린 배포 뒤에도 앱이 옛 기계로 갈 때([1](#1-먼저-찍어-보기--자바는-바뀐-ip를-언제-보나) · [3절](#3-연결은-ip에-붙는다)), 방금 만든 레코드가 안 보일 때([4절](#4-없는-이름도-캐시된다)), 쿠버네티스에서 DNS 질의가 많을 때([5절](#5-search와-ndots--한-번-물으면-몇-번-갈까)), "로컬에선 되는데"([6절](#6-로컬에선-되는데--etchosts와-컨테이너)) 본다.

관리형 DB가 장애 조치(failover)를 했다. 엔드포인트 이름은 그대로고, 그 이름이 가리키는 IP만 새 기계로 바뀌었다. 레코드의 TTL은 5초다. 자바 앱은 몇 초 뒤에 새 기계로 갈까?
JVM의 DNS 캐시를 줄이려고 `-Dnetworkaddress.cache.ttl=5`를 붙여 띄웠다. 효과가 있을까?
JVM이 이름을 새로 물어 새 IP를 받았다. 그러면 커넥션 풀의 연결도 새 기계로 갈까?
레코드를 만들기 전에 누가 그 이름을 한 번 물어봤다. 만든 뒤에는 언제 보일까?
쿠버네티스 파드에서 `api.example.test`를 한 번 조회하면 DNS 질의는 몇 번 나갈까?

모두 **이름 하나가 여러 층에서 따로 기억된다**는 데서 나온다. JVM이 기억하고, 리졸버가 기억한다. 그리고 연결은 이름을 모른다. 다시 묻는지는 풀이 무엇으로 연결을 찾느냐에 달렸다. 이 노트는 Docker 네트워크에 DNS 서버 둘(권한 서버 · 리졸버)과 백엔드 둘을 띄우고, 레코드를 바꾸며 자바가 무엇을 보는지와 서버가 몇 번 질문을 받았는지를 센다.

예제는 거의 이름 하나다. 권한 서버의 `db.lab.test`가 처음에는 A(`172.29.53.10`)를 가리키고, 실험 중에 B(`.11`)로 바꾼다. 1 ~ 3절과 6절이 이 이름을 쓴다. A · B는 1 · 2절에서는 두 IP를 부르는 이름이고, 3절에서는 그 IP에 뜬 백엔드 컨테이너다. 4절은 처음에 없는 `new.lab.test`, 5절은 클러스터 바깥 이름 흉내인 `api.example.test`로 바꾸고, 그 자리에서 밝힌다.

절차와 원본 출력은 [runbook.md](runbook.md), 실험 환경은 [`lab/`](lab/lab.sh)(셸 스크립트 하나 · 단일 파일 자바 셋 · CoreDNS 설정 둘)다. 용어가 막히면 [용어집 DNS](../basics/glossary.md#dns)를 본다.

> **먼저 읽으면 좋은 것**
>
> - [외부 호출 5절](../resilience/concept.md#5-연결은-비싸다--keep-alive--tls--time_wait) **(가장 중요)** — 연결을 다시 쓰는 이유. [3절 연결은 IP에 붙는다](#3-연결은-ip에-붙는다)가 그 뒷면이다
> - [외부 호출 6절](../resilience/concept.md#6-커넥션-풀--상한과-대기열) — 커넥션 풀. [3절](#3-연결은-ip에-붙는다)의 DB 풀 흉내(`DbPool`)가 그 모양이다
> - [기초 13 5-2절](../basics/13-scale.md#5-2-원본이-죽으면--장애-조치와-잃는-쓰기) — 장애 조치
> - [기초 10 2절](../basics/10-container.md#2-컨테이너-안의-localhost) — 컨테이너 안의 localhost · 컨테이너 이름. [6절 로컬에선 되는데](#6-로컬에선-되는데--etchosts와-컨테이너)가 기대고 있다

환경: MacBook Pro 2018(Intel i5-8259U, RAM 8GB) · macOS 15.8.3 · OrbStack 2.2.5(Docker 29.8.2, Linux 커널 7.2.12) · CoreDNS 1.15.0(쿠버네티스가 기본으로 쓰는 DNS 서버, `coredns/coredns:1.15.0`, 이 노트를 위해 받았다) · 앱 컨테이너 `eclipse-temurin:21-jdk`(Temurin 21.0.13.1, Ubuntu 26.04.1, glibc 리졸버) · 백엔드 `python:3-alpine`(Python 3.14.7) · 맥의 dig 9.10.6. 2026-12-27에 쟀다. 시나리오마다 **세 번** 돌렸고, 시각 · 포트 · 1ms 단위 말고 다른 것은 그 자리에 적는다. JDK 소스는 맥에 있던 Corretto 21.0.10의 `lib/src.zip`(같은 OpenJDK 21 줄기)에서 읽었다. 이름은 모두 실험용 `.test` 영역이고 바깥 DNS에는 묻지 않았다. 캐시 만료와 1초 틱이 겹치는 경계값은 다시 돌리면 1초(칸) 앞뒤로 나올 수 있다.

## 목차

1. [먼저 찍어 보기 — 자바는 바뀐 IP를 언제 보나](#1-먼저-찍어-보기--자바는-바뀐-ip를-언제-보나)
2. [이름이 답을 얻는 단계](#2-이름이-답을-얻는-단계)
3. [연결은 IP에 붙는다](#3-연결은-ip에-붙는다)
4. [없는 이름도 캐시된다](#4-없는-이름도-캐시된다)
5. [search와 ndots — 한 번 물으면 몇 번 갈까](#5-search와-ndots--한-번-물으면-몇-번-갈까)
6. [로컬에선 되는데 — /etc/hosts와 컨테이너](#6-로컬에선-되는데--etchosts와-컨테이너)
7. [다 했다면](#7-다-했다면)

---

## 1. 먼저 찍어 보기 — 자바는 바뀐 IP를 언제 보나

실험 환경은 이렇다. 앱 컨테이너는 DNS를 **리졸버**에게 묻고, 리졸버는 답을 가진 **권한 서버**에게 물어 온다(두 말은 [2-1 층과 용어](#2-1-층과-용어)에서 더 푼다).

```text
Docker 네트워크 dns-lab-net (172.29.53.0/24)
  앱 컨테이너 (자바)
    │ 1단계: 127.0.0.11 (Docker 내장 DNS)를 거쳐 묻는다
    ▼
  dns-lab-res  .54  리졸버 (CoreDNS forward + cache)   맥에서 18421
    │ 2단계: 캐시에 없으면 물어 온다
    ▼
  dns-lab-auth .53  권한 서버 (CoreDNS file)            맥에서 18420
                    db.lab.test → .10 (A) 를 .11 (B) 로 바꾼다

  dns-lab-a .10 · dns-lab-b .11   백엔드 (3절)
```

**실험 준비** — `Lookup.java`는 1초마다 `InetAddress.getByName("db.lab.test")`를 불러 IP를 찍는다. 0초부터 45초까지 46번이고, JVM 설정은 기본값 그대로다. 레코드 TTL은 5초다. 10초째(10.0초 줄이 찍히면)에 레코드를 A(.10)에서 B(.11)로 바꾼다. 권한 서버가 새 값을 내기 시작한 것을 확인한 뒤에야 다음으로 간다. 시나리오는 시작할 때 리졸버를 다시 띄워 캐시를 비우고, 리졸버 · 권한 서버의 질의는 시작한 초 이후 것만 센다. 바꾸기가 됐는지는 출력의 `[…] 권한 서버 영역 바뀜: db=172.29.53.11` 줄로 본다.

> **예측.** 자바가 B를 처음 찍는 것은 몇 초째일까? 가. 10 ~ 11초(레코드가 바뀌자마자) 나. 15초 안팎(TTL 5초가 지나면) 다. 30초 안팎 라. 45초 동안 끝내 A. 같은 45초 동안 권한 서버는 `db.lab.test` 질문을 몇 번 받을까? 가. 2 ~ 3번 나. 9번쯤(5초마다) 다. 45번쯤(1초마다)

명령은 레포 루트에서 친다. 처음 `up`은 CoreDNS 이미지(80.4MB)를 받는다. 시나리오 하나는 1분 안팎 걸리고, 출력은 끝날 때 한꺼번에 찍힌다. 무엇이 떠 있는지는 `status`, 다 끝나면 `down`이다. 맥을 재시작했거나 꼬였으면 `down` 뒤 `up`(남은 컨테이너는 `up`이 먼저 지운다). 인자 규칙: 첫 숫자는 레코드 TTL, `-D…`는 JVM에 가고, `--security-ttl=N`은 프로그램이 첫 조회 전에 `Security.setProperty`로 건다. 자세한 것은 [runbook "준비"](runbook.md#준비).

```bash
# dns/lab/lab.sh · up() · sc_ttl() → Lookup.java · main()
bash docs/notes/dns/lab/lab.sh up
bash docs/notes/dns/lab/lab.sh ttl
```

**출력 읽는 법** — `[시각]`으로 시작하는 줄은 `lab.sh`가 그 순간 찍은 것(자바 시작 · 영역 바뀜)이다. 자바 출력은 끝난 뒤 한꺼번에 붙어서, `[…] 권한 서버 영역 바뀜` 줄이 자바 줄들보다 위에 온다. 자바의 첫 줄 `JVM 캐시 정책:`은 조회 전에 읽은 JVM 캐시 시간(성공 · 실패 · stale)이다. 그 뒤로 조회 한 번이 한 줄이다. `08:16:31   0.0s  172.29.53.10         (7 ms)`이면 조회가 끝난 시각, 시작부터 몇 초째 조회인지(예정 시각), 받은 IP(실패면 `UnknownHostException`), 조회에 걸린 시간이다. 끝의 `---` 아래 두 묶음은 서버 로그를 센 것이다. 리졸버 쪽은 `개수 종류 결과`, 권한 서버 쪽은 질문 하나가 한 줄로 `시각 종류 이름 결과`다. 다른 시나리오의 출력 모양은 그 절에서 한 줄로 밝힌다.

<details>
<summary>답 펼치기</summary>

2회차 출력이다.

```text
[08:16:30] 자바 시작: 1초마다 db.lab.test 조회, 45초. 레코드 TTL 5초. …
[08:16:41] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=5 …
JVM 캐시 정책: 성공 30초 · 실패 10초 · stale 0초 (-1은 영원히)
08:16:31   0.0s  172.29.53.10         (7 ms)
08:16:32   1.0s  172.29.53.10         (0 ms)
  …        (11.0s ~ 29.0s 모두 172.29.53.10, 0 ms)
08:17:01  30.0s  172.29.53.10         (0 ms)
08:17:02  31.0s  172.29.53.11         (1 ms)
  …        (45.0s까지 172.29.53.11)
--- 리졸버(dns-lab-res)가 받은 질의 수: db.lab.test
  2 A NOERROR
  2 AAAA NOERROR
--- 권한 서버(dns-lab-auth)가 받은 질의 (시각 · 종류 · 결과)
  08:16:31.635 A db.lab.test. NOERROR
  08:16:31.636 AAAA db.lab.test. NOERROR
  08:17:02.633 A db.lab.test. NOERROR
```

세 번 모두 **31.0초**에 B가 처음 나왔다. 레코드를 바꾼 지 21초 뒤다. 권한 서버가 받은 질문은 세 번 모두 3번(A 둘 · AAAA 하나)이었다.

- 0.0초의 조회만 6 ~ 15ms(세 번)이고 30.0초까지는 0ms다. JVM이 첫 답을 **30초**(첫 줄의 `성공 30초`) 들고 있었다.
- 레코드의 TTL 5초는 영향이 없었다. JVM 캐시는 DNS의 TTL을 읽지 않고 **자기 설정값**만 쓴다([1-1 30초는 어디서 오나](#1-1-30초는-어디서-오나--보안-속성과-시스템-속성)).
- 자바는 A(IPv4)와 AAAA(IPv6)를 함께 묻는다. 두 번째 AAAA가 권한 서버까지 가지 않은 것은 리졸버가 "AAAA 없음"을 기억해서다([4절 없는 이름도 캐시된다](#4-없는-이름도-캐시된다)).

</details>

### 1-1. 30초는 어디서 오나 — 보안 속성과 시스템 속성

30초를 5초로 줄여 본다.

**실험 준비** — 1절과 같은 `ttl` 시나리오(레코드 TTL 5초, 10초째에 A → B, 45초)에 설정을 하나씩 붙인다. (다)는 `--security-ttl=5`로, `Lookup.java`가 첫 조회 전에 `Security.setProperty`를 부른다. (라)의 파일은 실험 환경의 `lab/ttl5.security`(`networkaddress.cache.ttl=5` 한 줄)다. (마)는 `--late-security-ttl=5`로, 0초 조회 바로 뒤에 `Security.setProperty`를 부르고 그 결과를 `첫 조회 뒤 Security.setProperty(ttl=5) → …` 한 줄로 찍는다. 볼 곳은 출력 첫 줄의 `JVM 캐시 정책:`과 B가 처음 나오는 줄이다.

> **예측.** 다섯 가지로 5초를 걸어 본다. 어느 것이 듣고, B는 몇 초째에 처음 나올까? (가) `-Dnetworkaddress.cache.ttl=5` (나) `-Dsun.net.inetaddr.ttl=5` (다) 코드 맨 앞에서 `Security.setProperty("networkaddress.cache.ttl", "5")` (라) `-Djava.security.properties=파일`(파일에 `networkaddress.cache.ttl=5` 한 줄) (마) 첫 조회 **뒤에** (다)를 한다.

```bash
# dns/lab/lab.sh · sc_ttl() → Lookup.java · main()
bash docs/notes/dns/lab/lab.sh ttl 5 -Dnetworkaddress.cache.ttl=5
bash docs/notes/dns/lab/lab.sh ttl 5 -Dsun.net.inetaddr.ttl=5
bash docs/notes/dns/lab/lab.sh ttl 5 --security-ttl=5
bash docs/notes/dns/lab/lab.sh ttl 5 \
    -Djava.security.properties=/lab/ttl5.security
bash docs/notes/dns/lab/lab.sh ttl 5 --late-security-ttl=5
```

<details>
<summary>답 펼치기</summary>

| 설정 | 첫 줄의 정책 | B가 처음 나온 때 | 권한 서버 질의 | 리졸버 질의 (A · AAAA) |
| --- | --- | --- | --- | --- |
| 없음 (기본) | 성공 30초 | 31.0초 (3/3) | 3 | 2 · 2 |
| (가) `-Dnetworkaddress.cache.ttl=5` | **성공 30초** | 31.0초 (3/3) | 3 | 2 · 2 |
| (나) `-Dsun.net.inetaddr.ttl=5` | 성공 5초 | 12.0초 (3/3) | 9 | 8 · 8 |
| (다) `Security.setProperty(…, "5")` | 성공 5초 | 12.0초 (3/3) | 9 | 8 · 8 |
| (라) `-Djava.security.properties=…` | 성공 5초 | 12.0초 (3/3) | 9 | 8 · 8 |
| (마) 첫 조회 뒤 `setProperty` | **성공 30초** | 31.0초 (3/3) | 3 | 2 · 2 |

**(가)는 아무 일도 하지 않았다.** 오류도 경고도 없이 30초 그대로다. `networkaddress.cache.ttl`이라는 시스템 속성은 아무도 읽지 않는다. 그런데 (라)처럼 `-D`로 **보안 속성 파일을 가리키면** 듣는다(실험 환경의 `lab/ttl5.security`, 컨테이너 안 경로는 `/lab/…`). 컨테이너 JDK의 `java.security` 머리 주석이 `-Djava.security.properties=<URL>`로 파일을 덧붙일 수 있다고 적고(같은 키는 덧붙인 파일이 이긴다, `==`면 통째로 바꾼다), 322줄 `security.overridePropertiesFile=true`가 그것을 허락한다.

**(마)는 보안 속성 값은 5로 바뀌었는데** 정책은 30초 그대로였다(`첫 조회 뒤 … 보안 속성 5 · 정책 성공 30초`, 3/3).

30초와 (가) · (마)의 답은 JDK 소스 `sun.net.InetAddressCachePolicy`에 있다.

```java
// JDK sun/net/InetAddressCachePolicy.java · 필드 · static 블록 · 일부(줄임)
// (JDK 소스, 레포에 없음)
public static final int DEFAULT_POSITIVE = 30;
…
Integer tmp = getProperty(cachePolicyProp, cachePolicyPropFallback);
if (tmp != null) { cachePolicy = tmp < 0 ? FOREVER : tmp; … }
else if (System.getSecurityManager() == null) cachePolicy = DEFAULT_POSITIVE;
```

- `cachePolicyProp`은 `networkaddress.cache.ttl`이다. **보안 속성**(security property)이라 `Security.getProperty`로 읽는다. JDK의 `conf/security/java.security` 파일이나 `Security.setProperty`로 정한다.
- 없으면 **시스템 속성**(`-D`로 정하는 것) `sun.net.inetaddr.ttl`을 본다. 둘 다 없고 보안 관리자(SecurityManager, 지금은 거의 안 쓰는 옛 기능)도 없으면 30초다. 컨테이너 JDK의 `java.security`에는 이 줄이 주석으로만 있다.
- 이 코드는 클래스의 static 블록이다. **처음 쓰일 때 한 번만** 읽는다.

[Oracle JDK 21 네트워크 속성 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/net/doc-files/net-properties.html)도 이 속성들이 보안 속성이라 `-D`로는 정해지지 않는다고 적고, 기본값은 "구현에 따름"이라고만 적는다.

(나) · (다) · (라)에서 JVM은 6초마다(5초가 지난 다음 1초 틱) 새로 물었다. 10초째에 바꿨으니 12.0초가 첫 기회였다.

</details>

실무에서 거는 자리는 넷이다.

| 자리 | 모양 |
| --- | --- |
| 코드 맨 앞 (첫 조회 전) | `Security.setProperty("networkaddress.cache.ttl", "5")` |
| JDK의 `conf/security/java.security` | `networkaddress.cache.ttl=5` (그 JDK로 도는 모든 앱) |
| 실행 옵션으로 파일을 가리키기 | `-Djava.security.properties=파일` (파일에 위 한 줄) |
| 시스템 속성 (대체 수단) | `-Dsun.net.inetaddr.ttl=5` |

"코드 맨 앞"은 **이 JVM에서 이름을 처음 조회하기 전**이다(마). Spring Boot라면 `SpringApplication.run` 앞이지만, 자바 에이전트 · static 초기화가 먼저 조회하면 그것도 늦다.

값은 AWS [RDS 장애 조치 문서](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/Concepts.MultiAZ.Failover.html)가 60초 이하를 권하면서, 보안 관리자 없이 기본 TTL이 60초보다 짧은 JVM이면 나머지는 무시해도 된다고 적는다. OpenJDK 21의 30초는 이미 그 안이다. 5초는 [SDK for Java 문서](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/jvm-ttl-dns.html)의 권고다(이 문서는 `sun.net.inetaddr.ttl`을 JDK 내부 속성이라 뒤로 미룬다).

### 1-2. DNS 서버가 죽으면 — stale.ttl

`networkaddress.cache.stale.ttl`은 캐시가 만료된 뒤 다시 묻다가 **실패하면** 이 시간 동안 옛 답을 대신 돌려준다. 기본은 0(쓰지 않음)이고, [JDK 21 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/net/doc-files/net-properties.html)에는 있고 [JDK 17 문서](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/net/doc-files/net-properties.html)에는 없다. JVM 캐시를 2초로 걸고 5초째에 리졸버 컨테이너를 멈춘다.

**실험 준비** — `stale` 시나리오는 `db.lab.test`(A `.10`, 레코드 TTL 5초)를 1초마다 30초 동안 조회하고, 5.0초 줄이 찍히면 리졸버 컨테이너(`dns-lab-res`)를 `docker stop`으로 멈춘다. JVM 캐시 2초(`--security-ttl=2`)와 stale 60초(`--security-stale=60`)는 첫 조회 전에 건다. 끝나면 리졸버를 다시 띄운다. 출력 모양은 1절과 같다.

> **예측.** stale을 60초로 걸면, 리졸버가 죽은 뒤의 조회는 가. 옛 IP를 바로(0ms) 돌려준다 나. 옛 IP를 돌려주지만 매번 기다린다 다. 바로 실패한다.

```bash
# dns/lab/lab.sh · sc_stale() → Lookup.java · main()
bash docs/notes/dns/lab/lab.sh stale --security-ttl=2 --security-stale=60
```

<details>
<summary>답 펼치기</summary>

2회차다(`(0 ms)` 줄은 뺐다). 둘째 열은 예정 시각, 첫째 열은 끝난 시각이다.

```text
09:03:03   6.0s  172.29.53.10         (8003 ms)
09:03:11   7.0s  172.29.53.10         (8002 ms)
  …        (13.0s까지 매번 172.29.53.10, 8002 ~ 8005 ms)
09:04:07  14.0s  UnknownHostException (8004 ms)
```

답은 나, 옛 IP를 주지만 매번 기다리는 쪽이다. **옛 IP를 주지만 조회마다 약 8초 기다렸다**(8002 ~ 8006ms, 세 번 모두. 2 · 3회차는 이 모양, 1회차는 8.0s부터 막혀 16.0s에 실패). 다시 묻는 일을 부른 스레드가 그 자리에서 하고, 실패한 뒤에야 옛 주소를 준다. 리졸버를 멈춘 뒤 73 ~ 75초에 실패로 바뀌었다(마지막 성공 갱신 + ttl 2초 + stale 60초 + 실패 조회의 8초). stale이 없으면(`stale --security-ttl=2`) 첫 조회가 8초 만에 실패하고, 그 뒤 10초는 실패 캐시에서 0ms로 실패했다.

8초는 Docker 내장 DNS가 상류를 4초 기다린 뒤 SERVFAIL을 주고, glibc가 기본 `attempts:2`로 한 번 더 물어서다. `lab.sh slow`가 리졸버를 멈추고 `getent`를 잰다. 리졸버를 멈춘 채 컨테이너를 옵션 없이 하나, `--dns-opt attempts:1`로 하나 띄워 각각 `getent ahosts db.lab.test`를 두 번 재고, 끝나면 리졸버를 다시 띄운다.

| 컨테이너 옵션 | `getent ahosts db.lab.test` (세 번 × 2) |
| --- | --- |
| 없음 | 8011 ~ 8019ms |
| `--dns-opt attempts:1` | 4010 ~ 4013ms |

4초는 Docker 소스(moby `resolver.go`의 `extIOTimeout = 4 * time.Second`)의 값이다. Docker 밖이라면 glibc 기본 timeout 5초 × attempts 2일 것이다(재지 않았다).

</details>

---

## 2. 이름이 답을 얻는 단계

### 2-1. 층과 용어

| 층 | 누가 · 어디 | 이 실험 환경에서 |
| --- | --- | --- |
| (1) JVM 캐시 | `InetAddress`가 이름마다 기억. TTL은 1-1에서 본 설정값 | 성공 30초 · 실패 10초 |
| (2) OS 리졸버 라이브러리 | glibc. `/etc/nsswitch.conf` 순서로 `/etc/hosts` → DNS | 캐시 없음 |
| (3) 리졸버 (재귀 리졸버) | `/etc/resolv.conf`의 `nameserver`. 답을 물어 와 캐시 | Docker 내장 DNS → `dns-lab-res` |
| (4) 권한 서버 | 그 영역(zone)의 답을 직접 가진 서버 | `dns-lab-auth` |

- **레코드**: 이름 하나에 붙은 답. **A**는 IPv4 주소, **AAAA**는 IPv6 주소, **CNAME**은 "이 이름은 저 이름의 별명"이다.
- **TTL**(time to live, 살아 있는 시간): 권한 서버가 "이 답을 몇 초 동안 기억해도 된다"고 레코드마다 붙이는 숫자다. 리졸버는 이것을 지킨다. JVM은 이것을 읽지 않는다(1절).
- **재귀**(recursive)와 **권한**(authoritative): 리졸버는 대신 물어 와 주는 쪽이고, 권한 서버는 "내가 정한 답"을 주는 쪽이다.
- (2) OS 리졸버 라이브러리는 이 컨테이너에서 캐시가 없다(nscd · systemd-resolved 같은 캐시 데몬이 없다). 데스크톱 Linux · 맥은 있을 수 있다.

같은 45초를 층마다 세 보면 캐시가 어디서 질문을 흡수하는지 보인다. 이번에는 JVM 캐시를 끄고(0초) 레코드 TTL을 30초로 둔다.

**실험 준비** — 1절과 같은 `ttl` 시나리오(10초째에 A → B, 45초)다. 첫 인자 `30`이 레코드 TTL, `--security-ttl=0`이 JVM 캐시 0초다. 리졸버(CoreDNS `cache`)는 레코드 TTL을 지켜 캐시한다(`lab/Corefile.res`, 성공 답은 최대 3600초). 볼 곳은 B가 처음 나오는 줄과 끝의 두 질의 수다.

> **예측.** JVM 캐시가 없으니 자바는 1초마다 묻는다. B는 몇 초째에 나올까? 리졸버와 권한 서버는 각각 질문을 몇 번 받을까?

```bash
# dns/lab/lab.sh · sc_ttl() → Lookup.java · main()
bash docs/notes/dns/lab/lab.sh ttl 30 --security-ttl=0
```

<details>
<summary>답 펼치기</summary>

| 설정 | B가 처음 나온 때 | 리졸버가 받은 질의 (A · AAAA) | 권한 서버 질의 |
| --- | --- | --- | --- |
| JVM 30초 · 레코드 TTL 5초 | 31.0초 | 2 · 2 | 3 |
| JVM 5초 · 레코드 TTL 5초 | 12.0초 | 8 · 8 | 9 |
| **JVM 0초 · 레코드 TTL 30초** | **31.0초** (3/3) | **46 · 46** | **3** |

(세 번 모두 같았다.) JVM 캐시를 꺼도 B는 똑같이 31.0초에 나왔다. 이번에는 **리졸버**가 0초에 받은 답을 TTL 30초 동안 들고 있었다. 자바는 1초마다 물었고(리졸버 92번), 리졸버는 권한 서버에 0초와 31초에만 물었다.

"JVM TTL을 줄였는데 아직 옛 곳"의 다음 후보는 리졸버다. 리졸버는 **바꾸기 전** 레코드의 TTL만큼 옛 답을 들고 있다. 바꿀 계획이 있는 레코드는 **미리** TTL을 줄여 둔다.

</details>

### 2-2. dig로 읽기

`dig`는 DNS 질문 하나를 보내고 답을 그대로 보여 주는 도구다(맥에 들어 있다). `@`로 서버를 골라 층마다 따로 묻는다.

**실험 준비** — `dig` 시나리오는 `db.lab.test`를 A(`.10`, TTL 5초)로 되돌리고 리졸버를 다시 띄운 뒤, 맥의 dig로 여섯 번 묻는다. 권한 서버(18420)에 `db.lab.test`, 리졸버(18421)에 `db.lab.test` 두 번(사이 2초), 다시 권한 서버에 `api.lab.test`(영역 파일에 `db.lab.test`의 별명 CNAME으로 만들어 둔 이름) · AAAA `db.lab.test` · `nope.lab.test`(만들지 않은 이름)다. 빈 줄과 `WHEN` · `MSG SIZE` 줄은 스크립트가 지운다.

```bash
# dns/lab/lab.sh · sc_dig()
bash docs/notes/dns/lab/lab.sh dig
```

권한 서버(18420)에 `db.lab.test`를 물은 답이다(줄였다).

```text
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 25430
;; flags: qr aa rd; QUERY: 1, ANSWER: 1, AUTHORITY: 1, ADDITIONAL: 1
;; WARNING: recursion requested but not available
;; QUESTION SECTION:
;db.lab.test.			IN	A
;; ANSWER SECTION:
db.lab.test.		5	IN	A	172.29.53.10
;; AUTHORITY SECTION:
lab.test.		3600	IN	NS	ns.lab.test.
```

| 읽을 곳 | 뜻 |
| --- | --- |
| `status: NOERROR` | 정상 응답. 이름이 없으면 `NXDOMAIN` |
| `flags: qr aa rd` | `qr` 응답이다 · `aa` 답한 서버가 이 이름의 권한 서버다 · `rd` 묻는 쪽이 재귀를 원했다 |
| `recursion … not available` | 응답에 `ra`(재귀 가능)가 없다. 권한 서버는 남 대신 물어 주지 않는다 |
| ANSWER의 `5` | TTL. 이 답을 5초 동안 기억해도 된다 |
| AUTHORITY | 이 영역의 권한 서버가 누구인지(NS). 답이 없을 때는 여기에 SOA가 온다([4절 없는 이름도 캐시된다](#4-없는-이름도-캐시된다)) |

(`aa` · `ra` · `rd` · TTL의 정의는 [RFC 1035](https://www.rfc-editor.org/rfc/rfc1035) 4.1.1 · 4.1.3절.) 나머지 다섯은 주요 줄만 옮긴다. 세 번 모두 같았다.

```text
리졸버(18421) 첫 번째   ;; flags: qr aa rd; …     ← aa가 있고 ra가 없다
                        db.lab.test.  5  IN  A  172.29.53.10
리졸버(18421) 2초 뒤    db.lab.test.  3  IN  A  172.29.53.10   ← 남은 TTL
권한 api.lab.test       api.lab.test. 5  IN  CNAME  db.lab.test.
                        db.lab.test.  5  IN  A      172.29.53.10
권한 AAAA db.lab.test   status: NOERROR, ANSWER: 0   (AUTHORITY에 SOA)
권한 nope.lab.test      status: NXDOMAIN, ANSWER: 0  (AUTHORITY에 SOA)
```

- 리졸버의 두 번째 답은 TTL이 5 → 3으로 줄었다. 캐시에서 나온 답의 **남은 시간**이다. "이 리졸버는 이만큼 더 옛 답을 줄 수 있다"는 뜻이다.
- 이 실험 환경의 리졸버(CoreDNS `forward` + `cache`)는 상류 답의 `aa` · `ra`를 그대로 복사한다([CoreDNS v1.15.0 `plugin/cache/item.go`](https://github.com/coredns/coredns/blob/v1.15.0/plugin/cache/item.go)). 그래서 `aa`가 붙고 `ra`가 없다. 보통의 재귀 리졸버는 `ra`를 켜고 캐시 답에 `aa`를 붙이지 않는다. 여기서는 플래그가 아니라 남은 TTL로 캐시 답을 가른다.
- CNAME은 한 번 물어도 두 줄(별명, 별명이 가리키는 이름의 A)이 오고 TTL도 따로다.
- AAAA가 없다는 답(NODATA)과 이름이 없다는 답(NXDOMAIN)은 `status`가 다르다.

### 2-3. 컨테이너 안의 DNS — 127.0.0.11

**실험 준비** — `docker` 시나리오는 실험 네트워크(`dns-lab-net`)에 `--dns 172.29.53.54`(리졸버)를 준 컨테이너를 하나 띄워 `/etc/resolv.conf`를 찍고, 이름 넷을 `getent hosts`로 찾는다. `dns-lab-a` · `dns-lab-b`는 백엔드 컨테이너 이름, `pay.internal`은 B 컨테이너에 붙인 별칭(`--network-alias`), `db.lab.test`는 DNS 레코드다. 이어서 `--network` 없이(기본 bridge) 하나를 더 띄워 `resolv.conf`만 찍는다.

```bash
# dns/lab/lab.sh · sc_docker()
bash docs/notes/dns/lab/lab.sh docker
```

```text
--- /etc/resolv.conf
nameserver 127.0.0.11
options ndots:0
# Based on host file: '/etc/resolv.conf' (internal resolver)
# ExtServers: [172.29.53.54]
# Overrides: [nameservers]
# Option ndots from: internal
--- getent hosts
172.29.53.10    dns-lab-a
172.29.53.11    dns-lab-b
172.29.53.11    pay.internal
172.29.53.10    db.lab.test
===== 기본 bridge 네트워크(--network 없음) …
nameserver 0.250.250.200
```

(머리 주석 석 줄과 빈 줄은 뺐다. 세 번 모두 같았다.)

- **직접 만든 네트워크**에서는 `--dns`를 줘도 `nameserver`가 `127.0.0.11`, Docker의 **내장 DNS**다. 컨테이너 이름 · 별칭(`--network-alias`)은 직접 답하고, 모르는 이름은 `ExtServers`(리졸버 .54)로 넘긴다. [Docker 문서 "Networking"](https://docs.docker.com/engine/network/)도 같은 내용을 적는다.
- `options ndots:0`은 Docker가 넣었다. [5절 search와 ndots](#5-search와-ndots--한-번-물으면-몇-번-갈까)에서 `--dns-opt ndots:…`로 바꾼다.
- **기본 bridge**에는 내장 DNS가 없다(호스트 `resolv.conf`의 복사본). 그래서 컨테이너 이름으로 못 찾는다([기초 10 2절 컨테이너 안의 localhost](../basics/10-container.md#2-컨테이너-안의-localhost)). 이 실험 환경은 바깥으로 나가지 않게 여기서는 이름을 묻지 않았다.
- [2-1 층과 용어](#2-1-층과-용어)의 JVM 0초 실험에서 리졸버가 받은 질의(46 · 46)가 자바의 조회 수(46번)와 같았으니, 내장 DNS는 캐시하지 않고 그대로 넘겼다.

---

## 3. 연결은 IP에 붙는다

1절의 `Lookup.java`는 **이름을 조회하는** 순간만 봤다. TCP 연결은 (내 IP:포트, 상대 IP:포트)로 정해진다([기초 04 3절 소켓](../basics/04-network.md#3-소켓--연결의-양-끝)). 그 안에 이름은 없다. 연결은 이름을 모르고, 이름을 다시 묻는지는 풀이 무엇으로 연결을 찾느냐에 달렸다.

**실험 준비** — 예제가 이름에서 연결로 바뀐다. 백엔드 A(`dns-lab-a`, `.10`)와 B(`dns-lab-b`, `.11`)는 8000번에서 HTTP/1.1 keep-alive로 답하는 작은 파이썬 서버(`lab/backend.py`)이고, 시나리오마다 새로 띄운다. `db.lab.test`는 A(레코드 TTL 5초)에서 시작하고, 요청은 40초 동안 보낸다. 이번에는 JVM 캐시를 1초로 걸어(DNS 캐시가 원인이 아니게) 0.2초마다 요청을 보내고, 4초 칸을 찍은 직후(5초째)에 레코드를 A → B로 바꾼다. 백엔드는 "자기 이름 + 손님 포트"를 답한다. 손님 포트가 같으면 같은 연결이다. 클라이언트는 둘이다.

| 클라이언트 | 연결을 다루는 법 |
| --- | --- |
| `HttpPool` | `java.net.http.HttpClient` 하나를 계속 쓴다. keep-alive로 연결을 다시 쓴다 |
| `DbPool` | DB 커넥션 풀 흉내. 처음에 연결 2개를 열고 돌아가며 쓴다. 연결이 깨지거나 수명(`--max-life`)이 다 될 때만 새로 연다. 이름은 새로 열 때만 조회한다 (HikariCP의 큰 줄기만 본떴다. 빌려줄 때 살아 있는지 검사하는 것 등 다른 점은 [3-1 무엇이 연결을 옮기나](#3-1-무엇이-연결을-옮기나) 끝) |

> **예측.** 레코드를 바꾼 뒤 40초째까지, 각 클라이언트는 어느 서버로 갈까? 가. 둘 다 B로 옮긴다 나. `HttpPool`만 옮긴다 다. `DbPool`만 옮긴다 라. 둘 다 끝까지 A.

```bash
# dns/lab/lab.sh · sc_pool() → HttpPool.java · DbPool.java main()
bash docs/notes/dns/lab/lab.sh pool http
bash docs/notes/dns/lab/lab.sh pool keep
```

**출력 읽는 법** — `[시각]` 줄은 1절처럼 `lab.sh`가 그때 찍은 것이다. 자바의 첫 줄은 설정(`연결 2개 · 간격 200ms · 40초 · …`)이고, 그 뒤 1초 칸이 한 줄이다. `08:42:50   4s  A×5 (손님 포트 50042,50054)`이면 줄을 찍은 시각, 시작부터 몇 초째 칸인지, 그 칸에 A가 5번 답했다는 것, 그 칸에서 쓴 손님 포트들이다. 실패가 있으면 끝에 `오류 […]`가 붙는다(`DbPool`은 예외 이름 · 메시지 · 걸린 ms, `HttpPool`은 예외 이름만). 줄은 칸이 끝난 뒤 첫 요청 때 찍어서 첫째 열의 간격이 고르지 않다.

<details>
<summary>답 펼치기</summary>

`DbPool`(`pool keep`, 1회차, 1초 칸마다 어느 서버가 몇 번 답했나. 레코드는 4초 칸 직후에 바꿨다):

```text
08:42:50   4s  A×5 (손님 포트 50042,50054)
08:42:52   5s  A×6 (손님 포트 50042,50054)
  …        (6s ~ 38s 모두 A, 같은 두 포트)
08:43:25  39s  A×5 (손님 포트 50042,50054)
```

`HttpPool`(`pool http`, 1회차)의 바꾼 앞뒤 칸이다([runbook ⑤ pool — 연결은 IP에 붙는다](runbook.md#-pool--연결은-ip에-붙는다)에서 옮겼다):

```text
08:40:31   4s  A×5 (손님 포트 43366)
08:40:32   5s  A×5 B×1 (손님 포트 34004,43366)
08:40:33   6s  B×4 (손님 포트 34004)
```

| 클라이언트 | 바꾼 뒤 40초째까지 | 세 번 |
| --- | --- | --- |
| `DbPool` (`keep`) | **끝까지 A.** 연결 2개 그대로 | 3/3 같음 |
| `HttpPool` (`http`) | **B로 옮겼다.** 새 연결 하나 | 5s 칸 2번, 11s 칸 1번(리졸버 캐시와의 경합). 검토 재실행에서는 6s 칸도 나왔다 |

답은 나, `HttpPool`만 옮기는 쪽이다. **`DbPool`은 이름을 다시 묻지 않았다.** 연결이 깨지지 않으니 물을 일이 없었다. 손님 포트 두 개가 40초 내내 같다.

**`HttpPool`이 따라온 이유는 JDK 소스에 있다.** JDK `HttpClient`는 요청마다 이름을 풀어 주소(IP 포함)를 만들고, 쉬는 연결을 그 주소로 찾는다. 이름이 B를 가리키는 순간 A로 맺은 연결은 열쇠가 맞지 않아 쓰이지 않는다(클래스 이름은 [runbook "단서"](runbook.md#단서--소스--문서로-확인한-것)). 옮긴 칸이 회차마다 다른 것은 리졸버 캐시(5초)가 언제 채워졌느냐의 차이다.

그래서 이 결과는 **`InetAddress`로 풀어 IP로 연결을 찾는 클라이언트**(JDK `HttpClient` · 직접 연 소켓 등)의 이야기다. 풀이 **호스트 이름**으로 연결을 찾으면 `DbPool`처럼 남는다. JDBC 드라이버는 확인하지 않았다. Spring WebClient(Reactor Netty)는 자체 비동기 리졸버를 써서 JVM 캐시와 무관하고 레코드 TTL을 따르며, 실패 캐시 0 · 조회 타임아웃 5000ms가 기본이다([Reactor Netty 문서 "Host Name Resolution"](https://docs.spring.io/projectreactor/reactor-netty/docs/1.2.x/reference/html/http-client.html), 재지 않았다).

</details>

### 3-1. 무엇이 연결을 옮기나

`DbPool`이 A를 떠나게 하는 세 가지를 잰다. 모두 5초째에 레코드를 B로 바꾼다.

| 시나리오 | 무엇을 하나 |
| --- | --- |
| `life` | 연결 수명 10초 (HikariCP `maxLifetime`에 해당. 10초는 관찰용) |
| `kill` | 20초째에 A 컨테이너를 `docker kill`로 죽인다 (프로세스가 죽은 서버) |
| `cut` | 20초째에 A를 네트워크에서 뗀다. 패킷이 답 없이 사라진다. 읽기 타임아웃 2초 |

**실험 준비** — 3절 `pool keep`과 같은 실험 환경(연결 2개, 0.2초 간격, 40초, JVM 캐시 1초, 4초 칸 직후 A → B)에 하나씩 더한다. `life`는 `--max-life=10`, `cut`은 `--timeout=2000`을 붙인다. `kill` · `cut`은 19초 칸이 찍히면(20초째) A를 죽이거나 뗀다. 끝나면 A를 다시 띄운다. 출력 모양은 3절과 같다.

> **예측.** `kill`과 `cut`에서 요청은 몇 번 실패하고, 실패 하나는 몇 ms 걸릴까? `cut`에 타임아웃을 걸지 않았다면?

```bash
# dns/lab/lab.sh · sc_pool() → DbPool.java · main()
bash docs/notes/dns/lab/lab.sh pool life
bash docs/notes/dns/lab/lab.sh pool kill
bash docs/notes/dns/lab/lab.sh pool cut
```

<details>
<summary>답 펼치기</summary>

1초 칸마다의 전체 출력은 [runbook ⑤ pool — 연결은 IP에 붙는다](runbook.md#-pool--연결은-ip에-붙는다)에 있다. 아래는 1회차에서 A를 죽이거나 뗀 앞뒤 칸만 그대로 옮겼다. `pool kill`:

```text
08:47:41  19s  A×5 (손님 포트 36284,36294)
08:47:42  20s  A×1 B×2 (손님 포트 36284,37824,37840) 오류
    [IOException(연결이 닫혔다) 0ms, IOException(연결이 닫혔다) 0ms]
08:47:43  21s  B×5 (손님 포트 37824,37840)
```

`pool cut`:

```text
08:49:58  19s  A×5 (손님 포트 44922,44938)
08:50:01  20s  A×2 (손님 포트 44922,44938) 오류 [SocketTimeoutException(Read
    timed out) 2005ms]
08:50:01  21s  
08:50:03  22s  오류 [SocketTimeoutException(Read timed out) 2003ms]
08:50:03  23s  
08:50:03  24s  B×1 (손님 포트 34240)
08:50:04  25s  B×5 (손님 포트 34240,34250)
```

오류는 `kill`이 `IOException(연결이 닫혔다)`, `cut`이 `SocketTimeoutException(Read timed out)`이었다.

| 시나리오 | B로 간 칸 | 실패한 요청 | 실패 하나에 걸린 시간 | 빈 칸(요청을 못 보냄) |
| --- | --- | --- | --- | --- |
| `life` | 10s (3/3) | 0 | — | 없음 |
| `kill` | 20s (3/3) | 2 (3/3) | 0ms | 없음 |
| `cut` | 24s (3/3) | 2 (3/3) | 2003 ~ 2005ms | 21s · 23s (3/3) |

- **life**: 두 연결을 같이 열었으니 10초에 같이 B로 갔다. HikariCP는 한꺼번에 끊기지 않게 연결마다 0 ~ `maxLifetime`/4를 빼서 수명을 흩는다(`HikariPool.createPoolEntry`).
- **kill**: 프로세스가 죽으면 커널이 소켓을 닫는다. 연결마다 다음 요청이 EOF("닫혔다")를 0ms에 받았다. 실패는 **연결 수만큼**이다.
- **cut**: 기계가 사라지면 아무도 "닫혔다"를 알려 주지 않는다. 연결마다 타임아웃 2초를 기다렸고, 스레드 하나로 도는 `DbPool`은 그동안 다른 요청도 못 보냈다(21 · 23초 칸이 비었다). 타임아웃이 없으면 TCP 재전송이 포기할 때까지 기다린다(재지 않았다, [외부 호출 3절 기본값은 영원히 기다린다](../resilience/concept.md#3-기본값은-영원히-기다린다)). JDBC라면 이 자리는 드라이버의 `socketTimeout`이다.

실제 HikariCP와 다른 점([`HikariConfig`](https://github.com/brettwooldridge/HikariCP/blob/dev/src/main/java/com/zaxxer/hikari/HikariConfig.java) · [`HikariPool`](https://github.com/brettwooldridge/HikariCP/blob/dev/src/main/java/com/zaxxer/hikari/pool/HikariPool.java), `dev` 가지): `maxLifetime`은 30000ms보다 짧으면 경고 후 기본 30분이 된다(`validateNumerics`). 빌려줄 때 500ms 넘게 쉰 연결은 살아 있는지 검사한다(`aliveBypassWindowMs`). `keepaliveTime` 기본 2분으로 쉬는 연결을 건드린다. 그래서 kill 장면의 실패는 실제 풀에서 더 적을 수 있다(재지 않았다).

</details>

### 3-2. 장애 조치 · 블루그린에서

- [RDS 장애 조치 문서](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/Concepts.MultiAZ.Failover.html): DNS 레코드를 대기 인스턴스로 바꾼다. 기존 연결은 다시 맺어야 한다. 보통 60 ~ 120초.
- [Aurora 고가용성 문서](https://docs.aws.amazon.com/AmazonRDS/latest/AuroraUserGuide/Concepts.AuroraHighAvailability.html): 클러스터 엔드포인트는 늘 현재 쓰기 인스턴스를 가리킨다. Aurora MySQL은 쓰기 인스턴스와 승격될 읽기 인스턴스를 재시작한다. 보통 60초 안. RDS Proxy는 DNS 캐시를 거치지 않는다.
- [HikariCP README](https://github.com/brettwooldridge/HikariCP): `maxLifetime` 기본 30분.

실측을 겹치면 장면이 갈린다.

- **관리형 DB**(RDS · Aurora): 옛 원본이 재시작되니 연결은 깨진다(kill · cut 장면). 위험은 **다시 붙을 때의 캐시된 옛 IP**다. JVM · 리졸버 캐시가 아직 옛 IP면 새 연결도 옛 기계로 가서 또 실패한다(1절 JVM 캐시 · 2절 리졸버). 이름 대신 클러스터 구성을 따라가는 RDS Proxy · [AWS Advanced JDBC Wrapper](https://github.com/aws/aws-advanced-jdbc-wrapper)도 있다(재지 않았다).
- **직접 운영하는 복제**에서 옛 원본을 `read_only`로 살려 두면 연결은 깨지지 않는다(keep 장면). `maxLifetime`까지 옛 원본에 붙어 쓰기가 실패할 것이다(재지 않았다).
- **블루그린**의 파랑(바꾸기 전의 옛 쪽)도 살아 있는 장면이다. 끄기 전에 기다릴 시간은 리졸버 TTL + JVM 캐시 + 연결 수명이다. 기다리는 대신 앱을 재시작하거나 풀의 연결을 비우면(HikariCP `softEvictConnections`) 바로 옮긴다.

---

## 4. 없는 이름도 캐시된다

없는 이름을 물으면 권한 서버는 **NXDOMAIN**(그런 이름 없음)을 답한다. 이름은 있는데 그 종류의 레코드만 없으면(예: A는 있고 AAAA는 없음) NOERROR에 답이 빈 **NODATA**다. 둘 다 **음성 응답**(negative answer)이고, 둘 다 캐시된다.

- JVM: `networkaddress.cache.negative.ttl`. JDK의 `java.security`에 `=10`으로 **적혀 있다**(주석이 아니다).
- 리졸버: [RFC 2308](https://www.rfc-editor.org/rfc/rfc2308) 3 · 5절은 음성 응답의 AUTHORITY 칸에 SOA 레코드를 싣고, 그 TTL을 "SOA의 TTL과 SOA의 MINIMUM 칸 중 작은 것"으로 정한다. 리졸버는 그 시간 동안 "없다"를 기억한다.

**SOA**(start of authority)는 영역 하나의 머리 레코드다. 마지막 숫자가 MINIMUM이다. 이 실험 환경의 SOA는 이렇다(`lab.sh`의 `write_zones()`가 쓰는 영역 파일 줄).

```text
lab.test.  3600  IN  SOA  ns.lab.test. admin.lab.test. 2 60 60 3600 30
           ^^^^ SOA 자신의 TTL                          MINIMUM ^^
```

**실험 준비** — 예제가 `db.lab.test`에서 `new.lab.test`로 바뀐다. 처음에 없는 이름이 필요해서다. `new.lab.test`는 처음에 없다. 자바가 1초마다 조회하고, 3초째에 레코드를 만든다. `neg` 시나리오는 `new.lab.test`를 지우고 SOA를 TTL 3600 · MINIMUM 30으로 둔 뒤 리졸버를 다시 띄운다. 자바(`Lookup.java`, JVM 기본값)는 45초 동안 조회하고, 만드는 레코드는 `new` A `172.29.53.12`다(3.0초 줄이 찍히면). 끝나면 리졸버에 dig를 한 번 하고 레코드를 다시 지운다. 출력 모양은 1절과 같고, 끝에 그 dig의 `status` 줄과 SOA 줄이 붙는다.

> **예측.** RFC대로라면 리졸버는 "없다"를 min(3600, 30) = 30초 기억한다. 자바가 `new.lab.test`를 처음 찾는 것은 몇 초째일까? 가. 3 ~ 4초 나. 10초 안팎 다. 30초 안팎 라. 45초 동안 못 찾는다.

```bash
# dns/lab/lab.sh · sc_neg() → Lookup.java · main()
bash docs/notes/dns/lab/lab.sh neg
```

<details>
<summary>답 펼치기</summary>

```text
[08:51:58] 권한 서버 영역 바뀜: … new=172.29.53.12 …      ← 3초째에 만들었다
08:51:55   0.0s  UnknownHostException (4 ms)
08:52:06  11.0s  UnknownHostException (2 ms)
08:52:17  22.0s  UnknownHostException (1 ms)
08:52:28  33.0s  UnknownHostException (1 ms)
08:52:39  44.0s  UnknownHostException (1 ms)
--- 리졸버가 받은 질의 수: new.lab.test
  5 A NXDOMAIN
  5 AAAA NXDOMAIN
--- 권한 서버가 받은 질의 (시각 · 종류 · 결과)
  08:51:55.435 AAAA new.lab.test. NXDOMAIN
  08:51:55.435 A new.lab.test. NXDOMAIN
--- 끝난 뒤 리졸버에 dig
;; ->>HEADER<<- opcode: QUERY, status: NXDOMAIN, id: 3267
lab.test.		1755	IN	SOA	ns.lab.test. admin.lab.test.
    88 60 60 3600 30
```

(`(0 ms)` 줄은 뺐고 dig의 긴 줄은 접었다. 1회차. 세 번 모두 45초 동안 못 찾았다.) 답은 라, 45초 동안 못 찾는 쪽이다. 30초가 아니었다.

- **JVM은 11초마다**(실패 캐시 10초가 지난 다음 틱) 다시 물었다(0 · 11 · 22 · 33 · 44초의 조회만 1ms 이상, 3회차는 32 · 43초). 사이의 조회는 JVM의 실패 캐시에서 0ms로 실패했다.
- **리졸버는 한 번도 권한 서버에 다시 묻지 않았다.** 0초의 NXDOMAIN을 끝까지 들고 있었다. 끝난 뒤 dig의 SOA TTL이 **1755**다. 남은 시간이 29분이라는 뜻이다. 일련번호(SOA의 셋째 숫자, 영역을 고칠 때마다 올린다)도 만들기 전의 88이다.
- 왜 1800인가. 권한 서버(CoreDNS `file`)는 SOA를 저장된 그대로(TTL 3600) 실었고([`plugin/file/lookup.go`](https://github.com/coredns/coredns/blob/v1.15.0/plugin/file/lookup.go)), `cache`도 MINIMUM 칸을 읽지 않고 SOA 줄의 TTL을 쓴다([`plugin/pkg/dnsutil/ttl.go`](https://github.com/coredns/coredns/blob/v1.15.0/plugin/pkg/dnsutil/ttl.go)). RFC대로면 min(3600, 30) = 30이다. 그 3600을 `cache`가 "없음"의 기본 상한 1800초에서 잘랐다([cache 플러그인 문서](https://coredns.io/plugins/cache/)). 쿠버네티스 기본 Corefile은 `cache 30`이라 그 층은 30초가 상한이다([쿠버네티스 문서](https://kubernetes.io/docs/tasks/administer-cluster/dns-custom-nameservers/)). 1800은 이 실험 환경의 값이다.

SOA 레코드 자신의 TTL을 바꿔 세 번씩 더 했다(첫 인자가 SOA의 TTL이고, MINIMUM은 30 그대로다).

```bash
# dns/lab/lab.sh · sc_neg() → Lookup.java · main()
bash docs/notes/dns/lab/lab.sh neg 30
bash docs/notes/dns/lab/lab.sh neg 5
```

| SOA의 TTL · MINIMUM | 자바가 처음 찾은 때 | 무엇이 붙잡았나 | 세 번 |
| --- | --- | --- | --- |
| 3600 · 30 | 45초 동안 못 찾음 | 리졸버(1800초로 잘림) | 3/3 |
| 30 · 30 | 33.0초 | 리졸버 30초 → 그 뒤 JVM의 다음 11초 틱 | 3/3 |
| 5 · 30 | 11.0초 | JVM 실패 캐시 10초 | 3/3 |

교훈 셋.

- 없는 이름은 **물어본 순간부터** 캐시된다. 배포 스크립트 · 헬스 체크 · 사람이 dig로 "아직 없네" 하고 확인한 것도 리졸버에 "없다"를 심는다. 이름은 **먼저** 만들고 그다음에 부른다. 만들기 전 확인은 권한 서버에 직접(`dig @권한서버`) 한다.
- 얼마 동안 안 보일지는 dig 한 번으로 안다. NXDOMAIN 응답의 AUTHORITY에 있는 SOA 줄의 TTL이 남은 시간이다. 리졸버에 물으면 그 리졸버의 남은 시간이 나온다.
- MINIMUM만 짧게 두면 이 실험 환경처럼 구현에 따라 훨씬 오래 남을 수 있다. 권한 서버가 실어 보내는 SOA TTL을 dig로 본다.

</details>

---

## 5. search와 ndots — 한 번 물으면 몇 번 갈까

쿠버네티스 파드의 `/etc/resolv.conf`는 이런 모양이다([쿠버네티스 문서 "DNS for Services and Pods"](https://kubernetes.io/docs/concepts/services-networking/dns-pod-service/)의 예).

```text
nameserver 10.32.0.10
search <namespace>.svc.cluster.local svc.cluster.local cluster.local
options ndots:5
```

- **search**: 이름 뒤에 차례로 붙여 볼 꼬리 목록이다. 그래서 같은 네임스페이스의 서비스를 `orders`처럼 짧게 부를 수 있다.
- **ndots**: 이름에 점이 이 수보다 **적으면** search 꼬리를 먼저 붙여 본다. 기본은 1이고 최대 15다([resolv.conf(5)](https://man7.org/linux/man-pages/man5/resolv.conf.5.html)).

`api.example.test`의 점은 2개다. 5보다 적다. 이 실험 환경에서 같은 모양을 Docker의 `--dns-search` · `--dns-opt`로 만든다. 꼬리는 `shop.svc.lab.test svc.lab.test lab.test`다.

**실험 준비** — 예제가 클러스터 바깥 이름으로 바뀐다. `api.example.test`는 권한 서버의 둘째 영역 `example.test`에 만들어 둔 이름이다(A `172.29.53.20`, TTL 300초). `search` 시나리오는 위의 꼬리 셋과 둘째 인자의 `ndots`를 준 컨테이너를 하나 띄워 첫째 인자의 이름을 한 번 조회하고, 그동안 리졸버가 받은 질의를 찍는다. 셋째 인자가 없으면 `getent ahosts`(앞에 `resolv.conf`도 찍는다), `java`면 `Lookup.java`(조회 한 번, 뒤의 `-D…`는 JVM에 간다), `all`이면 `getent --no-addrconfig ahosts`다. 출력의 리졸버 질의는 한 줄이 질의 하나로 `시각 종류 이름 결과`다.

> **예측.** `ndots:5`에서 `api.example.test`를 한 번 조회하면 리졸버에 질의가 몇 번 갈까? `getent ahosts`(glibc로 조회하는 명령)와 자바가 같을까? 끝에 점을 붙인 `api.example.test.`이면? `ndots:1`이면?

```bash
# dns/lab/lab.sh · sc_search() → Lookup.java · main()
bash docs/notes/dns/lab/lab.sh search api.example.test 5
bash docs/notes/dns/lab/lab.sh search api.example.test 5 java
bash docs/notes/dns/lab/lab.sh search api.example.test 5 java \
    -Djava.net.preferIPv4Stack=true
bash docs/notes/dns/lab/lab.sh search api.example.test. 5 java
bash docs/notes/dns/lab/lab.sh search api.example.test. 5
bash docs/notes/dns/lab/lab.sh search api.example.test 5 all
bash docs/notes/dns/lab/lab.sh search api.example.test 1
bash docs/notes/dns/lab/lab.sh search db 5
```

<details>
<summary>답 펼치기</summary>

리졸버가 받은 질의다(`search api.example.test 5 java`의 1회차, 시각은 뺐다).

```text
A    api.example.test.shop.svc.lab.test.  NXDOMAIN
AAAA api.example.test.shop.svc.lab.test.  NXDOMAIN
A    api.example.test.svc.lab.test.       NXDOMAIN
AAAA api.example.test.svc.lab.test.       NXDOMAIN
A    api.example.test.lab.test.           NXDOMAIN
AAAA api.example.test.lab.test.           NXDOMAIN
A    api.example.test.                    NOERROR
AAAA api.example.test.                    NOERROR
```

| 조회 | 리졸버 질의 (세 번 모두) | 그중 헛걸음(NXDOMAIN) |
| --- | --- | --- |
| 자바 `api.example.test` · `ndots:5` | **8** (A 4 · AAAA 4) | 6 |
| 자바 + `-Djava.net.preferIPv4Stack=true` | 4 (A만) | 3 |
| 자바 `api.example.test.` (끝 점) | 2 | 0 |
| `getent ahosts api.example.test` · `ndots:5` | 4 (A만) | 3 |
| 같은 것 + `--no-addrconfig` (`all`) | 8 (A 4 · AAAA 4) | 6 |
| `getent ahosts api.example.test.` | 1 | 0 |
| `getent ahosts api.example.test` · `ndots:1` | 1 | 0 |
| `getent ahosts db` · `ndots:5` (짧은 이름) | 3 (`db.lab.test`에서 찾음) | 2 |

- 점이 2개라 5보다 적으니 꼬리 셋을 먼저 다 붙여 보고, 셋 다 NXDOMAIN이 난 뒤에야 원래 이름을 물었다. 자바는 꼬리마다 A와 AAAA를 같이 물어 **8번**이다.
- `getent ahosts`는 A만 물어 4번이었다. glibc의 `AI_ADDRCONFIG`(그 기계에 IPv6 주소가 없으면 AAAA를 묻지 않는다) 때문이고, `--no-addrconfig`로 끄자 8번이 됐다. 자바는 IPv4만 있는 이 컨테이너에서도 AAAA를 물었다. **질의가 두 배**다. `preferIPv4Stack=true`로 IPv6를 끄자 4번이 됐다.
- **끝에 점**을 찍은 이름(FQDN, fully qualified domain name)은 꼬리를 붙이지 않는다. 8번이 2번이 됐다.
- 짧은 이름 `db`는 꼬리 덕분에 찾지만 앞 꼬리 둘이 헛걸음이다. 쿠버네티스에서 서비스를 짧게 부르게 해 주는 것이 search다.

이 실험 환경의 헛걸음은 같은 기계 안이라 1ms 안쪽이었다(자바 조회 전체 4 ~ 8ms). 실제 클러스터에서는 질의마다 왕복이 붙고 DNS 서버의 부하가 몇 배가 된다. 줄이는 순서는 첫째, 파드 `dnsConfig.options`로 `ndots`를 낮춘다(쿠버네티스 문서의 예는 `"2"`). 둘째, 연결을 다시 써서 조회 자체를 줄인다. 셋째, 바깥 이름에 **끝 점**을 찍는다(TLS · `Host` 헤더를 서버 쪽이 어떻게 다루는지 확인한 뒤). `ndots:1`까지 낮추면 `orders.shop`처럼 점이 있는 클러스터 안 이름이 바깥으로 먼저 나갈 것이다(추론, 재지 않았다).

</details>

---

## 6. 로컬에선 되는데 — /etc/hosts와 컨테이너

glibc는 `/etc/nsswitch.conf`의 `hosts:` 줄 순서대로 찾는다. 이 이미지는 `files dns`다. `files`가 `/etc/hosts`다.

**실험 준비** — 예제는 다시 `db.lab.test`(A `.10`, TTL 5초)다. `hosts` 시나리오는 `--add-host db.lab.test:172.29.53.99`를 준 컨테이너에서 `getent hosts` · `getent ahosts` · 자바(`Lookup.java`, 조회 한 번)를 하나씩 따로 띄워 돌리고, 명령마다 그동안 리졸버가 받은 `db.lab.test` 질의를 센다. 마지막에 맥의 `127.0.0.1:18425`에 작은 HTTP 서버를 띄우고 컨테이너에서 `localhost` · `host.docker.internal`로 붙어 본다.

> **예측.** `--add-host db.lab.test:172.29.53.99`로 띄운 컨테이너에서 `db.lab.test`를 조회한다. DNS에는 `.10`이 있다. 자바는 무엇을 찍을까? `getent hosts` · `getent ahosts` · 자바 각각에서 리졸버는 이 이름의 질문을 받을까?

```bash
# dns/lab/lab.sh · sc_hosts() → Lookup.java · main()
bash docs/notes/dns/lab/lab.sh hosts
```

<details>
<summary>답 펼치기</summary>

```text
--- getent hosts db.lab.test
172.29.53.99    db.lab.test
  리졸버가 받은 db.lab.test 질의:
    10:06:42.400 AAAA db.lab.test. NOERROR
--- getent ahosts db.lab.test
172.29.53.99    STREAM db.lab.test
  리졸버가 받은 db.lab.test 질의: (없음)
--- 자바 (Lookup.java)
10:06:48   0.0s  172.29.53.99         (6 ms)
  리졸버가 받은 db.lab.test 질의: (없음)
```

(1회차를 줄였다. 세 번 모두 같았다.) 셋 다 DNS의 `.10`이 아니라 `/etc/hosts`의 **`.99`**를 돌려줬다. **자바는 리졸버에 한 번도 묻지 않았다.** DNS의 레코드를 아무리 바꿔도 이 컨테이너는 `.99`로 간다. AAAA 질의 하나는 `getent hosts`의 몫이다. 이 명령은 IPv6 답을 먼저 찾는데 `/etc/hosts`에는 IPv4 줄만 있어 DNS까지 갔다.

`/etc/hosts`가 끼어드는 자리는 내 맥의 `/etc/hosts`, `docker run --add-host` · Compose `extra_hosts`, 쿠버네티스 `hostAliases`다. "이 서버만 옛 곳"이면 먼저 본다. 맥의 `/etc/hosts`는 컨테이너에 물려주지 않는다(Docker 문서).

</details>

나머지 "로컬에선 되는데"는 이름의 문제가 아니라 **주소가 가리키는 곳**의 문제다. [기초 10 2절 컨테이너 안의 localhost](../basics/10-container.md#2-컨테이너-안의-localhost)가 쟀다.

- 컨테이너 안의 `localhost`는 그 컨테이너 자신이다. `hosts` 시나리오 끝에서도 맥의 `127.0.0.1:18425`에 `localhost`로는 연결 실패, `host.docker.internal`로는 연결됐다.
- 이 OrbStack에서 `host.docker.internal`은 `/etc/hosts`에 없고 DNS 쪽에서 `0.250.250.254`가 왔다. 다른 Docker에서는 다를 수 있다.

---

## 7. 다 했다면

### 7-1. "DNS를 바꿨는데 아직 옛 곳으로 간다" — 확인 순서

바깥에서 안으로 층마다 하나씩 본다(이 실험 환경의 명령, 실제에서는 서버 주소만 바꾼다).

| 순서 | 무엇을 | 명령 | 보는 곳 |
| --- | --- | --- | --- |
| 1 | 권한 서버가 새 값을 내나 | `dig @127.0.0.1 -p 18420 db.lab.test` | ANSWER의 IP |
| 2 | 리졸버가 아직 옛 값인가 | `dig @127.0.0.1 -p 18421 db.lab.test` | ANSWER의 IP와 남은 TTL |
| 3 | 앱이 도는 곳에서 무엇이 나오나 | `docker run --rm --network dns-lab-net --dns 172.29.53.54 eclipse-temurin:21-jdk getent ahosts db.lab.test` | `/etc/hosts` 줄이 이기지 않았나 |
| 4 | JVM은 무엇을 쥐고 있나 | 시작 로그에 `Security.getProperty("networkaddress.cache.ttl")` 값을 찍어 둔다 | 기본 30초. `-Dnetworkaddress.cache.ttl`은 무효 |
| 5 | 연결은 어디에 붙어 있나 | 이 실험 환경은 `pool` 출력의 손님 포트, 실제는 서버 쪽 접속 목록(MySQL `SHOW PROCESSLIST`) · `ss -tn` | 옛 서버에 남은 연결, 풀의 `maxLifetime` |

2에서 옛 값이면 남은 TTL만큼 기다리는 수밖에 없다(그래서 미리 TTL을 줄여 둔다). 4까지 새 값인데 5가 옛 곳이면 연결 문제다(3절).

### 7-2. 할 수 있다

- [ ] **노트를 닫고** `-Dnetworkaddress.cache.ttl=5`가 듣지 않는 이유를 말하고, 듣는 방법 둘을 `lab.sh ttl`로 확인해 B가 12초째에 나오는 것을 본다(1-1).
- [ ] `lab.sh ttl 30 --security-ttl=0`의 결과로 "JVM 캐시를 꺼도 31초"인 이유를 리졸버 · TTL로 설명하고, dig로 리졸버의 남은 TTL을 찍어 보인다(2).
- [ ] `lab.sh pool http`와 `pool keep`의 차이를 "연결 풀이 무엇을 열쇠로 연결을 찾나"로 설명하고, `DbPool`이 B로 옮기는 세 계기를 말한다(3).
- [ ] `dig @127.0.0.1 -p 18421 new.lab.test`로 NXDOMAIN의 SOA TTL을 읽고(리졸버의 첫 답은 1800), `lab.sh set new=172.29.53.12` 뒤 다시 dig해 언제 보일지 말한다. 끝나면 `lab.sh set new=없음`(4).
- [ ] `ndots:5`에서 `api.example.test` 조회 한 번이 리졸버에 몇 번 가는지 계산하고, `lab.sh search`로 맞혀 본다. 줄이는 방법 둘을 말한다(5).

다 했으면 `bash docs/notes/dns/lab/lab.sh down`으로 실험 환경을 내린다.

### 7-3. PR · 운영 리뷰에서 물어볼 것

| 보이는 것 | 물어볼 것 |
| --- | --- |
| 배포 설정의 `-Dnetworkaddress.cache.ttl=…` | 무시된다. `-Djava.security.properties=파일` · `Security.setProperty`(첫 조회 전) · `java.security` 중 무엇으로?(1-1) |
| 장애 조치 대비가 "JVM TTL을 줄였다"뿐이다 | 풀의 연결은 옛 IP에 남는다. 깨질 때 · `maxLifetime` 때만 옮긴다. 다시 붙을 때 캐시는? 타임아웃은?(3) |
| WebClient(Reactor Netty)에 JVM TTL 설정을 기대한다 | 자체 리졸버라 JVM 캐시와 무관하다. 레코드 TTL을 따른다(3) |
| Aurora 읽기 엔드포인트로 읽기를 나눈다 | 연결 단위로 나뉜다(쿼리 단위가 아니다). 오래 사는 풀이면 한쪽에 몰릴 수 있다([Aurora 문서](https://docs.aws.amazon.com/AmazonRDS/latest/AuroraUserGuide/Aurora.Endpoints.Reader.html)) |
| HikariCP `maxLifetime`을 아주 길게 둔다 | 살아 있는 옛 서버(블루그린의 파랑)에 그만큼 붙어 있는다(3-2) |
| "레코드 바꿨으니 바로 파랑을 끈다" | 리졸버 TTL + JVM 캐시 + 연결 수명을 기다렸나? 아니면 재시작 · 풀 비우기를 하나?(3-2) |
| 레코드를 만들기 전에 헬스 체크 · 모니터링이 먼저 조회한다 | 리졸버가 "없음"을 SOA의 TTL만큼 기억한다. 얼마인가?(4) |
| 쿠버네티스에서 점이 4개 이하인 바깥 이름을 자주 부른다 | JVM 캐시가 만료될 때마다 search 수 × 2번이 더 간다. `ndots`를 볼까?(5) |
| `--add-host` · `extra_hosts` · `hostAliases` | DNS를 바꿔도 이 줄이 이긴다. 누가 언제 지우나?(6) |

### 7-4. 핵심 정리 (복습용)

1. JVM은 이름을 **30초**(OpenJDK 21 기본) 기억하고 레코드 TTL은 읽지 않는다. `networkaddress.cache.ttl`은 **보안 속성**이라 `-D`로 키를 주면 무시되고, 첫 조회 뒤에 바꿔도 안 듣는다.
2. 리졸버는 **바꾸기 전** 레코드의 TTL만큼 옛 답을 들고 있다.
3. 연결은 이름을 모른다. IP로 연결을 찾는 JDK `HttpClient`는 따라왔고, DB 풀 흉내는 깨지거나 수명이 다 될 때까지 옛 서버에 남았다(`InetAddress`를 쓰는 클라이언트의 이야기다).
4. 없는 이름도 캐시된다(JVM 10초, 리졸버는 SOA로 — 이 실험 환경은 1800초). `ndots:5`면 바깥 이름 한 번 조회가 질의 8번이다. `/etc/hosts`는 DNS보다 먼저 이긴다.

### 7-5. 지금은 건너뛰어도 되는 것

| 지금은 건너뛰어도 되는 것 | 언제 볼까 |
| --- | --- |
| DNSSEC (답에 서명해 위조를 막는 것) | 리졸버 설정에서 검증 실패(`SERVFAIL`)가 보일 때 |
| DoH · DoT (DNS를 HTTPS · TLS로 감싸 보내기) | 브라우저 · OS가 네트워크에서 정한 DNS를 거치지 않는다는 말이 나올 때 |
| Anycast · GeoDNS (위치마다 다른 답) | "나만 다른 서버로 간다"는 말이 나올 때 |
| 서비스 디스커버리 (Consul · Eureka 등) | 서버 목록을 DNS가 아니라 레지스트리로 받을 때 |
| 쿠버네티스 NodeLocal DNSCache | 클러스터의 DNS 질의가 많아 CoreDNS가 바빠질 때 |
| conntrack의 UDP 경합 (A · AAAA를 동시에 보낼 때 하나가 버려지는 일) | 쿠버네티스에서 이름 조회가 가끔 5초씩 늦을 때 |
| 리졸버의 prefetch · serve-stale | 리졸버를 직접 운영하거나 CoreDNS 설정을 고칠 때 |
| IPv6가 먼저 나오는 순서 (`java.net.preferIPv6Addresses` 기본 `false`, `/etc/gai.conf`) | "IPv6로 붙으려다 실패"가 보일 때 |
| `InetAddressResolverProvider` (JDK 18+, 이름 풀이 갈아 끼우기) | 테스트에서 DNS를 흉내 내고 싶을 때 |
| RDS Proxy · AWS Advanced JDBC Wrapper | 관리형 DB 장애 조치 시간을 더 줄여야 할 때 |
| A 레코드 여럿 중 하나가 죽을 때 · Redis(Lettuce)의 장애 조치 | 같은 "연결을 오래 쥔다" 문제를 다른 클라이언트에서 만날 때 |

### 이 노트가 확인하지 못한 것

- **다른 권한 서버 · 리졸버의 음성 캐시**(클라우드 DNS · VPC 리졸버 · systemd-resolved). 4절의 1800초는 CoreDNS의 값이다.
- **실제 HikariCP · JDBC 드라이버.** `DbPool`은 흉내다. 읽기 전용이 된 옛 원본에 남은 연결의 실패 모양, 드라이버의 DNS 처리는 재지 않았다.
- **다른 HTTP 클라이언트**(Apache HttpClient · OkHttp)의 풀 열쇠, JDK `HttpClient`가 프록시를 쓸 때(소스상 풀린 IP가 아닌 이름으로 연결을 찾는다).
- **stale을 여러 스레드가 부를 때**(소스상 갱신 락을 못 잡은 스레드는 옛 주소를 바로 받는다), **Docker 밖의 8초**(glibc 기본 5초 × 2일 것).
- **실제 쿠버네티스 · 다른 Docker.** 5절 search · ndots 실험은 Docker 옵션으로 같은 `resolv.conf`를 만든 것이고, OrbStack에서만 쟀다.

### 더 보기

- [runbook.md](runbook.md) — 실험 환경 올리기 · 명령 · 회차별 원본 출력
- 실험 환경: [`lab/lab.sh`](lab/lab.sh) · [`Lookup.java`](lab/Lookup.java) · [`HttpPool.java`](lab/HttpPool.java) · [`DbPool.java`](lab/DbPool.java) · [`Corefile.auth`](lab/Corefile.auth) · [`Corefile.res`](lab/Corefile.res)
- 관련: [기초 13 5-2절](../basics/13-scale.md#5-2-원본이-죽으면--장애-조치와-잃는-쓰기) — 장애 조치 · [복제 지연 노트](../replication/concept.md) — 승격 뒤의 읽기 · [배포 생명주기 노트 4절](../deploy/concept.md#4-sigterm-뒤에-오는-요청--lb-흉내와-드레인-지연) — 끄기 전에 기다리는 시간
- 같은 줄기의 다른 네트워크 노트: [TLS/HTTPS](../tls/concept.md) · [HTTP/2와 HTTP/3](../http2/concept.md) · [패킷 직접 보기](../packets/concept.md)

**이전 / 다음** (줄기 순서)

- 이전(부모로 돌아가기): [외부 호출과 장애 전파 5절](../resilience/concept.md#5-연결은-비싸다--keep-alive--tls--time_wait) — 연결을 다시 쓰는 이유
- 다음: [측정을 믿을 수 있나](../latency/concept.md) — 줄기의 다음 기본 노트
