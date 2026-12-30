# 리버스 프록시 앞에서 — 502 · 504 · 499 · 진짜 IP · 재시도 · keepalive · 413 · reload

> **실무 노트** — Spring 앱 앞에 nginx(또는 Caddy)를 세웠을 때 **프록시의 기본값이 앱에 무엇을 하는지** 잰다. 부모는 [스레드 모델 노트](../thread-model/concept.md)다. 그 노트 6절이 nginx를 앞에 세우는 이유 넷(정적 파일 · 로드밸런싱 · SSL 종료 · 느린 클라이언트)을 쟀고, 이 노트는 그 뒤에 실제로 만나는 일만 본다. 1년 차 추천 경로에는 없다. 로그에 502 · 504 · 499가 찍혔을 때, `request.getRemoteAddr()`가 이상할 때, "주문이 두 번 들어갔어요"라는 말을 들었을 때 본다.

배포하는 30초 동안 502가 튄다. 504도 본 적이 있다. 둘은 무엇이 다를까?
프록시가 504를 돌려준 요청은 앱에서도 멈췄을까? DB 쿼리는?
앱 로그의 IP가 전부 `127.0.0.1`이다. `X-Forwarded-For`를 읽으면 될까? 손님이 그 헤더를 지어서 보내면?
서버 두 대 중 한 대가 주문(POST)을 처리하다 죽었다. 프록시가 다른 서버로 다시 보내 줄까? 보내 주면 좋은 걸까?
1MB 넘는 파일을 올리면 413이 뜨는데 앱 로그에는 아무것도 없다. 누가 막았을까?

모두 **"프록시는 앱과 따로 판단한다"** 는 한 가지에서 나온다. 프록시는 자기 타임아웃 · 자기 재시도 규칙 · 자기 크기 제한으로 움직이고, 앱은 그 판단을 모른다. 이 노트는 nginx 컨테이너를 Spring 앱 앞에 세우고, 앱을 끄고 · 늦추고 · 중간에 끊고 · 헤더를 위조해 보낸다.

실무와의 거리: 502 · 504를 읽는 법([3절](#3-502와-504--프록시가-무엇을-못-받았나))과 504 뒤의 앱([4절](#4-타임아웃-사슬--프록시가-포기한-뒤의-앱))은 장애 대응 첫날에 만난다. 진짜 IP([5절](#5-진짜-클라이언트-ip--x-forwarded-for를-누가-믿나))는 로그 · 접속 제한 · 감사 기록을 만들 때, 재시도([6절](#6-다시-보내기--실패한-요청은-다음-서버로-가나))는 결제 · 주문 API를 만들 때 쓴다. [7절](#7-프록시--앱-연결--기본값이-바뀌었다)의 keepalive는 **nginx 1.29.7(2026-03)에서 기본값이 바뀌었다** — 예전 블로그 글과 다르게 나온다.

절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/proxy`](../../../src/proxy/java/com/example/demo/notes/proxy/README.md), 프록시 설정은 [nginx/nginx.conf](nginx/nginx.conf) · [caddy/Caddyfile](caddy/Caddyfile).

실험 환경은 끝까지 하나다. 맥에서 도는 Spring 실험 앱(`ProxyApp`, `18361`) 앞에 nginx 컨테이너(`18360`)를 세우고, 손님은 curl이다. 장면에 따라 두 번째 앱(`18362`)과 일부러 연결을 끊는 작은 백엔드(`RawBackend`, `18366`)가 더해지고, 10절에서는 nginx 대신 Caddy 컨테이너(`18364` · `18365`)를 세운다. 그림은 [2절 실험 환경](#2-실험-환경)에 있다.

> **먼저 읽으면 좋은 것**
>
> - [기초 04 7절 프록시](../basics/04-network.md#7-프록시--중간에-서는-서버) · [8절 타임아웃](../basics/04-network.md#8-타임아웃--언제까지-기다릴-건가) **(가장 중요)** — 리버스 프록시가 무엇이고, 타임아웃이 무엇을 기다리는지
> - [기초 13 3절 앞에 서는 것](../basics/13-scale.md#3-앞에-서는-것--리버스-프록시--로드밸런서--api-게이트웨이) — 리버스 프록시 · 로드밸런서 · L4/L7, 한 대가 일하다 죽으면 다시 보내기(3-3 일하는 도중에 한 대가 죽으면). 이 노트의 [6절 다시 보내기](#6-다시-보내기--실패한-요청은-다음-서버로-가나)가 그 기본값을 더 잰다
> - [기초 04 6-2절 멱등성](../basics/04-network.md#6-2-메서드와-멱등성) — [6절](#6-다시-보내기--실패한-요청은-다음-서버로-가나)의 재시도가 POST에서 갈리는 이유
> - [스레드 모델 6절](../thread-model/concept.md#6-nginx--tomcat-앞에-세우는-이유) — nginx를 앞에 세우는 이유 넷. 이 노트는 다시 재지 않는다

환경: MacBook Pro 2018(Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15.8.3 · OrbStack(Docker 29.8.2) · nginx/1.31.10(`nginx:alpine`) · Caddy v2.11.4(`caddy:2-alpine`) · Spring Boot 3.5.15 · Tomcat 10.1.55 · JDK 21(Corretto 21.0.10) · curl 8.7.1. 두 이미지는 이 맥에 있던 것이고 새로 받은 것은 없다. 앱은 `127.0.0.1:18361`(필요하면 `18362`)에, 프록시는 nginx `18360` · Caddy `18364` · `18365`에 띄웠다. 2026-12-26에 쟀다. 시나리오마다 명령을 **2번** 돌렸다. 두 번이 다른 것은 실행 시각 · 로그 시각 · 원격 포트 번호 · nginx 연결 번호(`*3` 같은 것) · 0.01초 단위의 걸린 시간 · Caddy 로그의 `duration` 끝자리 · nginx 컨테이너의 IP(`192.168.215.2`와 `.3`)였고, 따로 적을 차이가 둘 있었다. `chain`에서 curl 결과 줄과 앱 로그 줄의 순서가 한 번 바뀌었고, `restart`에서 graceful일 때 502를 받은 요청 수가 17번 · 16번으로 달랐다(9-2 앱 재시작). "답 펼치기"의 출력은 runbook의 원본에서 줄여 옮겼고, 줄인 곳은 `…`이나 괄호로 표시했다.

## 목차

1. [먼저 적어 보기](#1-먼저-적어-보기)
2. [실험 환경](#2-실험-환경)
3. [502와 504 — 프록시가 무엇을 못 받았나](#3-502와-504--프록시가-무엇을-못-받았나)
4. [타임아웃 사슬 — 프록시가 포기한 뒤의 앱](#4-타임아웃-사슬--프록시가-포기한-뒤의-앱)
5. [진짜 클라이언트 IP — X-Forwarded-For를 누가 믿나](#5-진짜-클라이언트-ip--x-forwarded-for를-누가-믿나)
6. [다시 보내기 — 실패한 요청은 다음 서버로 가나](#6-다시-보내기--실패한-요청은-다음-서버로-가나)
7. [프록시 → 앱 연결 — 기본값이 바뀌었다](#7-프록시--앱-연결--기본값이-바뀌었다)
8. [413 — 업로드 크기는 누가 막나](#8-413--업로드-크기는-누가-막나)
9. [reload와 앱 재시작](#9-reload와-앱-재시작)
10. [Caddy는 기본값이 다르다](#10-caddy는-기본값이-다르다)
11. [Pingora — 재지 않았다](#11-pingora--재지-않았다)
12. [그래서 설정할 때 확인할 것](#12-그래서-설정할-때-확인할-것)
13. [할 수 있다 · PR에서 물어볼 것](#13-할-수-있다--pr에서-물어볼-것)
14. [핵심 정리 · 지금은 건너뛰어도 되는 것](#14-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 먼저 적어 보기

읽기 전에 아래 질문에 답을 적는다. 단어 하나여도 된다. 답은 각 절의 결과에 있고, [14절 핵심 정리](#14-핵심-정리--지금은-건너뛰어도-되는-것)에서 한 번에 맞춰 본다.

1. 앱이 꺼져 있을 때와, 앱이 4초 걸리는데 프록시가 2초만 기다릴 때. 각각 몇 번 상태 코드일까? 앱이 응답 헤더를 보내고 본문을 쓰다 죽으면? ([3절 502와 504](#3-502와-504--프록시가-무엇을-못-받았나))
2. 프록시가 2초 만에 504를 돌려준 요청. 앱은 그 순간 일을 멈출까? ([4절 타임아웃 사슬](#4-타임아웃-사슬--프록시가-포기한-뒤의-앱))
3. 손님이 `X-Forwarded-For: 1.2.3.4`를 지어서 보냈다. nginx는 기본 예시대로 `$proxy_add_x_forwarded_for`를 쓰고, Spring은 `server.forward-headers-strategy=native`다. `getRemoteAddr()`는 무엇일까? ([5절 진짜 클라이언트 IP](#5-진짜-클라이언트-ip--x-forwarded-for를-누가-믿나))
4. 서버 A가 요청을 처리한 뒤 응답 없이 끊었다. nginx는 GET을 B로 다시 보낼까? POST는? ([6절 다시 보내기](#6-다시-보내기--실패한-요청은-다음-서버로-가나))
5. nginx를 아무 설정 없이 쓰면, 요청 20개를 앱에 넘길 때 TCP 연결을 몇 개 맺을까? 1개 · 8개 · 20개 중에서. ([7절 프록시 → 앱 연결](#7-프록시--앱-연결--기본값이-바뀌었다))
6. 2MiB 파일을 멀티파트로 올렸다. nginx 기본값과 Spring 기본값 중 누가 먼저 막을까? 앱 로그에는 무엇이 남을까? ([8절 413](#8-413--업로드-크기는-누가-막나))
7. `server.shutdown=graceful`(Spring Boot 3.4부터 기본값)로 앱을 끄는 동안, 프록시 뒤의 새 요청은 무엇을 받을까? ([9절 reload와 앱 재시작](#9-reload와-앱-재시작))

---

## 2. 실험 환경

낱말 셋을 먼저 정한다.

- **리버스 프록시(reverse proxy)**: 손님(클라이언트) 대신 요청을 받아 뒤쪽 서버에 넘기고, 받은 응답을 손님에게 돌려주는 서버다. nginx · Caddy · 클라우드 로드밸런서가 모두 이 자리에 선다.
- **upstream(업스트림)**: 프록시 입장에서 "요청을 넘길 뒤쪽 서버"다. nginx 설정의 `upstream { server …; }` 블록이 그 묶음이다. 이 노트에서는 Spring 앱이다.
- **게이트웨이 오류(5xx 중 502 · 504)**: 프록시가 "내 뒤의 서버 때문에 실패했다"고 말하는 코드다. 앱이 직접 낸 500과 다르다. 앱 로그에 아무것도 없어도 나올 수 있다.

```text
curl(맥) ──▶ nginx 컨테이너 ──▶ host.docker.internal ──▶ Spring 앱
            127.0.0.1:18360       (OrbStack이 맥의          127.0.0.1:18361
                                  127.0.0.1로 이어 준다)
```

- **OrbStack**은 맥에서 Docker 컨테이너를 돌리는 프로그램이다(Docker Desktop과 같은 자리). nginx · Caddy는 그 안의 컨테이너로 뜨고, Spring 앱은 맥에서 바로 돈다.
- 앱은 `127.0.0.1`에만 뜬다. 컨테이너 안에서 `host.docker.internal`(OrbStack에서는 `0.250.250.254`)로 부르면 OrbStack이 맥의 `127.0.0.1`로 이어 준다. 그래서 `0.0.0.0`으로 열지 않았다. nginx 로그의 `upstream: "http://0.250.250.254:18361/…"`이 이 주소다.
- 앱 쪽에서 본 nginx의 주소(`getRemoteAddr()`)는 `127.0.0.1`이다. nginx 쪽에서 본 손님의 주소(`$remote_addr`)는 `192.168.215.1`이다. OrbStack 가상 네트워크의 게이트웨이 주소다. **둘 다 사설 대역**이라는 점이 5절에서 중요해진다. Tomcat은 기본으로 사설 대역 주소를 "믿을 프록시"로 보고 건너뛰어서, 손님이 지어 보낸 IP가 남는다([5절 진짜 클라이언트 IP](#5-진짜-클라이언트-ip--x-forwarded-for를-누가-믿나)).
- 처리 중 끊기를 만들려고 소켓으로 짠 작은 백엔드(`RawBackend`, `18366`)를 따로 둔다. Spring으로는 "응답 없이 연결 끊기"를 만들기 어렵다.

---

## 3. 502와 504 — 프록시가 무엇을 못 받았나

nginx의 타임아웃 둘을 먼저 정한다.

- **`proxy_connect_timeout`(기본 60초)**: upstream과 TCP 연결을 맺기까지 기다리는 시간.
- **`proxy_read_timeout`(기본 60초)**: upstream에서 **두 번 읽는 사이의 간격** 한도다(문서). 응답 전체에 걸리는 시간이 아니다. 첫 응답 바이트(헤더)가 이 시간 안에 오지 않거나, 본문을 보내다 이 시간만큼 멈추면 끊는다.

장면 여섯을 nginx로 보낸다. 백엔드가 없는 포트(18368), 4초 걸리는 앱(`proxy_read_timeout`을 2초로 줄인 곳), 끊는 백엔드의 세 가지 끝내기, 그리고 아무 대답도 오지 않는 주소(`10.255.255.1`, `proxy_connect_timeout`을 2초로 줄인 곳).

- **close**: 요청을 다 읽고 아무것도 안 보낸 채 연결을 닫는다(FIN — "보낼 것 다 보냈다"는 정상 종료 신호)
- **reset**: 요청을 다 읽고 RST로 끊는다(RST — "이 연결은 없던 것으로"라는 강제 종료 신호). 프로세스가 죽을 때와 비슷하다
- **half**: `200`과 `Content-Length: 100`을 보내고 본문 10바이트만 쓴 뒤 닫는다

**실험 준비.** `gateway` 시나리오가 앱 둘(`18361` · `18362`)과 끊는 백엔드(`18366`)를 띄우고 nginx를 올린 뒤, 아래 차례로 curl을 한 번씩 보낸다. 주소의 앞부분(`/off/` · `/t2/` 등)은 [nginx/nginx.conf](nginx/nginx.conf)의 location 이름이고, 장면마다 다른 upstream · 타임아웃으로 보낸다. 뒷부분(`/whoami` · `/work?ms=4000`)은 앱의 주소다. 적지 않은 설정은 nginx 기본값이다.

- (1) `/off/whoami` → 아무도 듣지 않는 `18368`
- (2) `/off2/whoami` → 꺼진 `18368` 다음 `18362`
- (3) `/t2/work?ms=4000` → 앱, `proxy_read_timeout 2s`
- (4) `/raw/close` · `/raw/reset` · `/raw/half` → 끊는 백엔드
- (5) `/blackhole/whoami` → `10.255.255.1:18369`, `proxy_connect_timeout 2s`

장면마다 `## (번호)` 제목 아래 curl 결과 한 줄과 nginx 로그 줄이 찍히면 제대로 돈 것이다.

> **예측.** 여섯 장면의 상태 코드는? 특히 **half**에서 손님은 몇 번을 받을까? 프록시가 이미 받은 200을 502로 바꿀 수 있을까? 대답 없는 주소는 502일까 504일까?

```bash
# notes/proxy/ProxyLab.java · gateway()
./gradlew -q proxyLab -Pscenario=gateway
```

**출력 읽는 법.** 이 노트의 실험 출력은 모두 같은 모양이다.

- `## (1) …`: 장면 제목. 괄호 번호는 실험 코드가 붙인 장면 번호다.
- `curl → 502 (0.01s)`: 손님(curl)이 받은 상태 코드와 걸린 시간. `000`은 응답을 못 받았다는 뜻이고, curl이 실패하면 뒤에 종료 코드(`curl exit 18`)와 메시지가 붙는다. `본문:`은 받은 본문의 앞부분이다.
- `access|`: nginx access 로그. `상태 걸린초 "요청" up=간 upstream들 ust=upstream이 준 코드들 urt=upstream 응답 시간들`이다([nginx/nginx.conf](nginx/nginx.conf)의 `log_format lab`). 다시 보낸 요청은 쉼표로 여럿 찍힌다.
- `error |`: nginx error 로그. 기본 수준은 `warn`이다. 앞의 날짜 · 프로세스 번호와 뒤의 `client: …` 부분은 `…`로 줄였다.
- 실제 출력에는 줄 앞에 `[+ 9.25s]`처럼 시나리오를 시작한 뒤 흐른 시간이 붙고, 앱 로그(`app:18361 …`) · 끊는 백엔드 로그(`raw:18366 …`)도 같은 시계로 찍힌다. 3절 답에서는 이 시각과 일부 줄을 뺐고, 4절부터는 남겼다.

runbook ① 502 · 504 — gateway 절에는 장면 (2)(꺼진 A 다음에 살아 있는 B)도 있다. [6절 다시 보내기](#6-다시-보내기--실패한-요청은-다음-서버로-가나)의 재시도 이야기라 여기서는 뺐다.

<details>
<summary>답 펼치기</summary>

```text
## (1) 백엔드가 꺼져 있다 — 18368 에는 아무도 없다
curl → 502 (0.01s) 본문: <html> …
  error | … connect() failed (111: Connection refused) while connecting to upstream, …
## (3) 앱이 4초 걸린다 — proxy_read_timeout 2s
curl → 504 (2.02s) 본문: <html> …
  error | … upstream timed out (110: Operation timed out) while reading response header from upstream, …
## (4) /close
curl → 502 (0.02s) 본문: <html> …
  error | … upstream prematurely closed connection while reading response header from upstream, …
## (4) /reset
curl → 502 (0.03s) 본문: <html> …
  error | … upstream prematurely closed connection while reading response header from upstream, …
## (4) /half
curl → 200 (0.22s) curl exit 18 curl: (18) transfer closed with 90 bytes remaining to read 본문: 0123456789
  access| 200 0.216 "GET /raw/half HTTP/1.1" up=0.250.250.254:18366 ust=200 urt=0.215
  error | … upstream prematurely closed connection while reading upstream, …
## (5) 대답이 오지 않는 주소(10.255.255.1) — proxy_connect_timeout 2s
curl → 504 (2.01s) 본문: <html> …
  error | … upstream timed out (110: Operation timed out) while connecting to upstream, …
```

`본문: <html> …`의 `…`은 실험 코드가 본문을 60자에서 자른 표시다. 걸린 시간은 소수 둘째 자리까지라, 0.01초 언저리는 실행마다 0.00 · 0.01 · 0.02로 바뀐다.

| 장면                       | 손님이 받은 것             | nginx error.log의 주요 구절                                            |
| -------------------------- | -------------------------- | ---------------------------------------------------------------------- |
| 백엔드가 꺼져 있다         | 502, 0.01초                | `connect() failed (111: Connection refused) while connecting`          |
| 대답이 오지 않는 주소      | **504**, 2.01초            | `upstream timed out (110…) while connecting to upstream`               |
| 앱이 늦다(2초 넘김)        | 504, 2.02초                | `upstream timed out (110…) while reading response header`              |
| 응답 없이 닫았다(FIN)      | 502                        | `upstream prematurely closed connection while reading response header` |
| RST로 끊었다               | 502                        | 위와 같았다(아래 주의)                                                 |
| 헤더를 보낸 뒤 끊었다      | **200**, 본문 10/100바이트 | `… while reading upstream` (`response header`가 없다)                  |

</details>

- **502는 "받은 게 없거나 망가졌다", 504는 "기다리다 포기했다"** 다. 꺼진 앱 · 재시작 중인 앱 · 처리 중 죽은 앱은 502, 느린 앱은 504다.
- error.log 구절의 **끝**이 단계를 알려 준다. `while connecting to upstream`(연결 단계), `while reading response header from upstream`(요청은 보냈고 헤더를 기다리던 중), `while reading upstream`(헤더는 받았고 본문을 받던 중).
- **504라도 구절 끝이 `while connecting to upstream`이면 앱 탓이 아니다.** 연결조차 못 맺었다는 뜻이라 주소 · 방화벽 · 네트워크를 본다. 이 맥에서 "꺼진 포트"는 바로 거절(refused)되어 502였지만, 패킷이 버려지는 주소는 거절도 오지 않아 `proxy_connect_timeout` 뒤 504였다. 실제 환경에서 꺼진 서버가 어느 쪽으로 보일지는 그 사이의 방화벽에 달렸다.
- **헤더가 이미 나갔으면 502로 바꿀 수 없다.** half의 손님은 200을 받고 본문이 잘렸다. access 로그만 보면 성공이다. 상태 코드만 세는 모니터링은 이 실패를 못 본다. curl은 `exit 18`로 알려 줬지만, 브라우저나 HTTP 클라이언트 라이브러리가 늘 그렇게 알려 주지는 않는다(재지 않았다).
- 주의: RST를 보냈는데 nginx는 `Connection reset by peer`가 아니라 `prematurely closed`라고 적었다. 이 실험에서는 nginx와 앱 사이에 OrbStack의 포워딩이 끼어 있어 RST가 그대로 전달되지 않은 것으로 보인다(추론). 같은 네트워크에 있는 실제 서버라면 `recv() failed (104: Connection reset by peer)`가 찍힐 수 있다.
- 502의 원인 둘을 더 적어 둔다(문서, 재지 않았다). upstream의 서버 이름(`server backend.example.com;`)은 nginx가 **시작할 때 한 번** IP로 바꿔 둔다. 그 뒤 IP가 바뀌면 옛 주소로 계속 보낸다. 바뀌는 IP를 따라가려면 `server … resolve;`와 `resolver`가 필요하다(1.27.3부터 무료 버전에도 있다). 그리고 upstream의 서버가 모두 "실패" 표시(한 번 실패한 서버를 잠시 빼 두는 `max_fails`, [6-1절](#6-1-느린-서버도-다시-보낸다) 끝에서 본다)되면 고를 서버가 없어 502다. 이때 error.log에는 `no live upstreams`가 찍힌다(이 실험에서는 보지 못했다).

> **해 볼 것.** `docs/notes/reverse-proxy/run-proxy.sh nginx`로 nginx만 띄우고(앱은 안 띄운다) `curl -i localhost:18360/whoami`를 친다. 그다음 `docker logs proxy-nginx 2>&1 | tail -3`으로 마지막 줄을 읽고(error 로그는 표준 오류로 나와서 `2>&1`이 필요하다), 위 표의 어느 칸인지 맞힌다. 끝나면 `run-proxy.sh stop`.

---

## 4. 타임아웃 사슬 — 프록시가 포기한 뒤의 앱

손님 · 프록시 · 앱은 각자 시계를 갖고 있다. 손님(브라우저 · 앱 · 다른 서버)의 타임아웃, 프록시의 `proxy_read_timeout`, 앱 안의 일(DB 쿼리 · 외부 호출)에 걸리는 시간. 이 셋의 순서를 두 가지로 어긋나게 한다.

- (1) 손님 10초 > 프록시 2초, 앱의 일은 5초
- (2) 손님 1초 < 프록시 2초, 앱의 일은 5초

앱은 1초마다 "일하는 중"을 찍고, 끝나면 응답을 쓴 결과를 찍는다.

**실험 준비.** `chain` 시나리오는 앱 하나(`18361`)와 nginx를 띄우고 `/chain/work?ms=5000`을 장면마다 한 번 보낸다. `/chain/`은 `proxy_read_timeout 2s`에 error 로그 수준을 `info`로 낮춘 location이고, 앱의 `/work?ms=5000`은 5초 동안 일한다. 손님 타임아웃은 curl의 `-m 10`(1) · `-m 1`(2)이다. 시계는 장면마다 0부터 다시 재고, 응답을 받은 뒤 (1)은 3.5초, (2)는 5초를 더 기다려 앱이 끝나는 줄까지 찍는다. `일 시작` · `일하는 중 1s` · `일 끝 — 응답을 썼다(예외 없음)`은 앱의 `/work`가 찍는 줄이다.

> **예측.** (1)에서 손님은 2초에 504를 받는다. 그 뒤 앱 로그는 몇 초까지 이어질까? 앱이 응답을 쓸 때 예외가 날까? (2)에서 nginx access 로그의 상태 코드는?

```bash
# notes/proxy/ProxyLab.java · chain()
./gradlew -q proxyLab -Pscenario=chain
```

<details>
<summary>답 펼치기</summary>

```text
## (1) 클라이언트 10s > 프록시 2s < 앱 5s
[+ 0.14s] app:18361 일 시작 (5000ms 걸리는 일)
[+ 1.14s] app:18361 일하는 중 1s
[+ 2.03s] curl → 504 (2.00s) 본문: <html> …
[+ 2.14s] app:18361 일하는 중 2s
[+ 3.20s] app:18361 일하는 중 3s
[+ 4.23s] app:18361 일하는 중 4s
[+ 5.57s] app:18361 일 끝 — 응답을 썼다(예외 없음)
  access| 504 2.003 "GET /chain/work?ms=5000 HTTP/1.1" up=0.250.250.254:18361 ust=504 urt=2.003
## (2) 클라이언트 1s < 프록시 2s < 앱 5s
[+ 1.20s] curl → 000 (1.02s) curl exit 28 curl: (28) Operation timed out after 1016 milliseconds with 0 bytes received
[+ 5.40s] app:18361 일 끝 — 응답을 썼다(예외 없음)
  access| 499 1.021 "GET /chain/work?ms=5000 HTTP/1.1" up=0.250.250.254:18361 ust=- urt=1.021
  error | … [info] … epoll_wait() reported that client prematurely closed connection, so upstream connection is closed too while sending request to upstream, …
```

(1) 손님은 2.00초에 504를 받았고, 앱은 그 뒤로 3초를 더 일해 5.57초에 끝냈다. 응답을 쓸 때도 예외가 없었다. (2) 손님이 1초에 끊자 nginx는 **499**를 적고 앱과의 연결도 닫았다. 앱은 그래도 5초까지 일했다.

</details>

- **프록시의 타임아웃은 앱을 멈추지 않는다.** 프록시는 연결을 닫을 뿐이고, Tomcat 워커 스레드는 컨트롤러가 돌아올 때까지 그 일을 계속한다. DB 쿼리였다면 쿼리도 끝까지 돈다. 그 사이 손님이 "안 되네" 하고 다시 누르면 같은 일이 **하나 더** 돈다.
- 앱이 응답을 쓸 때 예외가 없었던 것은, 작은 응답이 커널의 송신 버퍼에 들어가는 것으로 "쓰기"가 끝나기 때문이다(추론). 앱 로그만 보면 이 요청은 성공이다. **"앱 로그엔 200인데 손님은 504"** 가 이렇게 생긴다.
- **499는 nginx만 쓰는 코드**다. 손님이 응답 전에 끊었다는 뜻이다. 손님에게 간 응답이 아니라 nginx가 기록용으로 적는 값이다. 499가 많으면 손님 쪽 타임아웃이 프록시 · 앱보다 짧다는 신호다.
- 그래서 순서를 맞춘다: **안쪽 타임아웃이 가장 짧다.** DB 쿼리 타임아웃 < 앱 안에서 거는 한도(트랜잭션 · 외부 호출 타임아웃) < 프록시 `proxy_read_timeout` < 손님 타임아웃. 안쪽이 먼저 포기해야 앱이 일을 멈추고, 그 결과(에러 응답)가 바깥까지 전달된다. 반대면 바깥이 먼저 포기하고 안쪽은 아무도 기다리지 않는 일을 계속한다.
- Spring MVC에는 보통의(동기) 요청을 시간으로 끊는 기본 한도가 없다. [10절 Caddy 비교](#10-caddy는-기본값이-다르다)의 65초짜리 요청도 앱에서는 끝까지 돌았다. 앱 안의 한도는 직접 건다 — 쿼리 타임아웃 · `@Transactional(timeout)` · HTTP 클라이언트 타임아웃. [외부 호출과 장애 전파 노트](../resilience/concept.md)가 다룬다.

---

## 5. 진짜 클라이언트 IP — X-Forwarded-For를 누가 믿나

프록시 뒤의 앱이 보는 `getRemoteAddr()`는 프록시의 주소다(이 실험에서 `127.0.0.1`). 진짜 손님 주소는 프록시가 헤더로 알려 준다.

- **`X-Forwarded-For`(XFF)**: 지나온 프록시들이 "내가 받은 연결의 상대 주소"를 쉼표로 쌓아 가는 헤더다. 왼쪽이 가장 먼 쪽(손님), 오른쪽이 가장 가까운 쪽이다.
- nginx에서 이 헤더를 만드는 방법은 둘이다. `$proxy_add_x_forwarded_for`는 **받은 XFF 뒤에 `$remote_addr`를 덧붙인다**(nginx 문서의 예시가 이것이다). `$remote_addr`는 **받은 XFF를 버리고 덮어쓴다**.
- Spring Boot의 `server.forward-headers-strategy`가 이 헤더를 읽을지 정한다. `none`은 안 읽는다. `native`는 Tomcat의 `RemoteIpValve`가, `framework`는 Spring의 `ForwardedHeaderFilter`가 읽는다. **적지 않았을 때의 기본은 none인데, 클라우드 플랫폼(쿠버네티스 · Cloud Foundry 등)이 감지되면 native가 된다** — 아래 "더 잰 것"에서 쟀다.
- **사설 대역(private address)**: 인터넷에서 쓰지 않고 사내망 · 집 공유기 · 클라우드 안쪽 같은 닫힌 망에서만 쓰는 주소 묶음이다. `10.x.x.x` · `172.16.x.x ~ 172.31.x.x` · `192.168.x.x`가 대표다. `127.x.x.x`는 자기 자신(루프백)이다. `10/8`처럼 쓰면 "앞 8비트(`10.`)가 같은 주소 전부"라는 뜻이다.

nginx는 `X-Forwarded-Proto: https`도 붙이게 했다. TLS를 프록시가 풀었다고 치는 흉내다(실제 TLS 종료는 [스레드 모델 runbook 5-4 나머지 역할 3가지](../thread-model/runbook.md#5-4-나머지-역할-3가지)가 쟀다. 실제 설정에서는 `$scheme`을 쓴다). 손님은 `X-Forwarded-For: 1.2.3.4`를 **지어서** 보낸다.

**실험 준비.** `ip` 시나리오는 앱(`18361`)을 전략마다 다시 띄운다. none · native · framework, 그리고 native에 믿을 프록시를 `127.0.0.1`만으로 좁힌 것(`server.tomcat.remoteip.internal-proxies=127\.0\.0\.1`, 아래 "127만")이다. nginx 쪽은 location 둘이다. `/whoami`는 덧붙임(`$proxy_add_x_forwarded_for`), `/xff-remote/whoami`는 덮어씀(`$remote_addr`)이다. "앱에 직접"은 nginx를 건너뛰고 curl이 `127.0.0.1:18361`에 `X-Forwarded-For`와 `X-Forwarded-Proto: https`를 직접 넣은 것이다. 앱의 `/whoami`는 `remoteAddr=… scheme=… server=호스트:포트 xff=[앱이 받은 X-Forwarded-For]` 한 줄을 돌려준다. 끝으로 전략을 적지 않은 앱을 다른 JVM으로 두 번(환경 변수 없이 · 쿠버네티스 변수를 넣고) 띄워 같은 위조를 보낸다.

> **예측.** 전략 셋(none · native · framework)에서, 위조한 손님의 `getRemoteAddr()`는 각각 무엇일까? nginx가 덧붙일 때와 덮어쓸 때로 나눠 적는다.

```bash
# notes/proxy/ProxyLab.java · ip()
./gradlew -q proxyLab -Pscenario=ip
```

<details>
<summary>답 펼치기</summary>

손님은 `X-Forwarded-For: 1.2.3.4`를 지어 보냈다. `getRemoteAddr()`만 모았다. 원본은 runbook ③ 진짜 IP 절이다.

| nginx 설정                          | none        | native        | framework     |
| ----------------------------------- | ----------- | ------------- | ------------- |
| **덧붙임**(`$proxy_add_x_forwarded_for`) | `127.0.0.1` | **`1.2.3.4`** | **`1.2.3.4`** |
| **덮어씀**(`$remote_addr`)          | `127.0.0.1` | `192.168.215.1` | `192.168.215.1` |

none에서 앱이 받은 헤더는 `xff=[1.2.3.4, 192.168.215.1]`(덧붙임) · `xff=[192.168.215.1]`(덮어씀)이었다. native · framework에서는 헤더를 읽어 쓴 뒤 `X-Forwarded-For`가 요청에서 사라졌다(`xff=[null]`).

**더 잰 것**

| 경로 · 손님이 보낸 XFF                                       | none        | native        | framework     | native + 믿을 프록시 127만 |
| ------------------------------------------------------------ | ----------- | ------------- | ------------- | -------------------------- |
| nginx 덧붙임, XFF 없음                                       | `127.0.0.1` | `192.168.215.1` | `192.168.215.1` | `192.168.215.1`          |
| nginx 덧붙임, 위조 `1.2.3.4`                                 | `127.0.0.1` | `1.2.3.4`     | `1.2.3.4`     | `192.168.215.1`            |
| 앱에 직접(프록시를 건너뜀), 위조 `1.2.3.4`                   | `127.0.0.1` | **`1.2.3.4`** | **`1.2.3.4`** | **`1.2.3.4`**              |
| 앱에 직접, `1.2.3.4, 203.0.113.7` (공인 IP 손님 + 덧붙임 흉내) | `127.0.0.1` | `203.0.113.7` | **`1.2.3.4`** | `203.0.113.7`              |

믿을 프록시를 127만으로 좁히자 남은 값 `1.2.3.4`가 헤더에 남았다(`xff=[1.2.3.4]`).

전략을 **적지 않은** 앱을 다른 JVM으로 띄워 nginx 덧붙임 + 위조 `1.2.3.4`를 보냈다.

| 앱의 환경                                                     | `getRemoteAddr()` | 201 Location                     |
| ------------------------------------------------------------- | ----------------- | -------------------------------- |
| 환경 변수 없음                                                | `127.0.0.1`       | `http://127.0.0.1:18360/items/1` |
| `KUBERNETES_SERVICE_HOST=x` · `KUBERNETES_SERVICE_PORT=1`     | **`1.2.3.4`**     | `https://127.0.0.1/items/1`      |

쿠버네티스는 파드마다 이 두 환경 변수를 넣어 준다. Spring Boot는 이 둘이 있으면 쿠버네티스 위라고 보고, 전략을 적지 않았으면 native로 켠다(팀장이 Spring Boot 3.5.15 소스로 확인: `CloudPlatform`이 `NONE`이 아니면 forward 헤더를 쓴다).

Tomcat `RemoteIpValve`가 믿는 프록시(`internal-proxies`)의 기본값은 정규식이다. 줄이면 `10/8 · 192.168/16 · 169.254/16 · 127/8 · 100.64/10 · 172.16/12 · ::1 · fe80::/10 · fc00::/7`이었다(runbook ③ 진짜 IP의 첫 줄에 원문). 사설 대역과 루프백이 전부 들어 있다.

</details>

여기가 이 노트에서 가장 헷갈리는 곳이다. 위조가 통한 이유가 전략마다 다르다.

- **framework**는 XFF의 **맨 왼쪽**을 그대로 믿었다. 프록시가 덧붙이든, 손님이 프록시를 건너뛰어 앱에 바로 보내든 손님이 쓴 값이 이긴다. 공인 IP 손님 흉내(`1.2.3.4, 203.0.113.7`)에서도 `1.2.3.4`였다.
- **native**(`RemoteIpValve`)는 **오른쪽부터** 읽으며 "믿을 프록시" 주소를 건너뛰고, 처음 만난 믿지 않는 주소를 손님으로 본다. 공인 IP 손님 흉내에서는 `203.0.113.7`에서 멈췄다. 위조가 막힌 것이다. 그런데 이 실험의 진짜 손님 주소 `192.168.215.1`은 **사설 대역이라 기본값에서 "믿을 프록시"** 다. 그래서 그것도 건너뛰고 `1.2.3.4`까지 갔다. 사내망 · VPN · 같은 VPC 안의 다른 서버처럼 손님이 사설 주소인 곳에서 똑같이 일어난다.
- **덮어쓰기(`$remote_addr`)** 는 손님이 쓴 값을 nginx에서 버려서 어느 전략에서도 위조가 남지 않았다. 대신 프록시가 둘 이상(클라우드 로드밸런서 → nginx → 앱)이면 앞 프록시가 알려 준 진짜 주소도 버린다. 그때는 nginx의 `real_ip` 모듈(`set_real_ip_from`)로 앞 프록시만 믿게 한다(재지 않았다).
- **앱에 직접 닿으면 끝이다.** 프록시를 건너뛴 요청은 `127.0.0.1`에서 온다. 믿을 프록시를 `127.0.0.1`로 좁혀도, 그 목록에 nginx가 들어오는 주소 `127.0.0.1`이 있어야 하므로 같은 맥에서 직접 보낸 요청도 믿었다. 앱 포트를 프록시만 닿는 곳에 둬야 하는 이유다(이 실험은 앱이 `127.0.0.1`에만 떠서 맥 밖에서는 닿지 않는다).
- **전략을 적지 않아도 native일 수 있다.** 로컬에서는 none이라 위조가 안 통했는데, 쿠버네티스에 올리면 설정 한 줄 바꾸지 않고 native가 된다. 쿠버네티스 안의 손님 주소(다른 파드 · Ingress)는 대개 사설 대역이라 위 native 항목(사설 주소 손님)과 같아진다.

`X-Forwarded-Proto: https`는 native · framework에서 `getScheme()`을 `https`로 바꿨고, 앱이 만드는 절대 주소도 따라 바뀌었다.

| 전략               | `ResponseEntity.created(...)`의 Location | `sendRedirect("/done")`의 Location |
| ------------------ | ---------------------------------------- | ---------------------------------- |
| none               | `http://127.0.0.1:18360/items/1`         | `http://127.0.0.1:18360/done`      |
| native · framework | `https://127.0.0.1/items/1`              | `https://127.0.0.1/done`           |

none에서는 손님이 https로 들어왔어도 앱이 `http://` 주소를 돌려준다(로그인 뒤 리다이렉트가 http로 튀는 증상). native · framework에서 포트가 빠진 것은 `https`의 기본 포트 443으로 본 것이다(`server=127.0.0.1:443`). 이 실험의 nginx는 실제로는 18360의 http라서 이 주소로는 다시 들어갈 수 없다. 실제 TLS 종료라면 손님이 443으로 들어오므로 맞는 주소다.

### 5-1. Location의 호스트도 손님이 바꿀 수 있다

앱이 만드는 절대 주소의 **호스트 이름**은 `Host` 헤더, native · framework에서는 `X-Forwarded-Host`(XFH)에서 온다. 손님이 둘을 지어 보내면?

**실험 준비.** 같은 `ip` 실행에서 전략마다 끝에 보낸 네 요청이다. 앱의 `/created`는 201과 함께 요청 정보로 만든 절대 주소(`…/items/1`)를 Location에 담는다. `X-Forwarded-Host` 위조는 nginx `/`(그대로 넘김)와 `/xfh/`(`X-Forwarded-Host $host`로 덮어씀)로, `Host` 위조는 `/`(`Host $http_host`)와 `/host/`(`Host $host`)로 보냈다.

> **예측.** 손님이 `X-Forwarded-Host: evil.example`을 보냈다. nginx는 이 헤더를 건드리지 않는다. native에서 201 Location은? nginx가 `X-Forwarded-Host $host`로 덮어쓰면? 손님이 `Host: evil.example`을 보내면?

<details>
<summary>답 펼치기</summary>

| 손님이 보낸 것 · nginx 설정                            | none                             | native · framework · native + 127만 |
| ------------------------------------------------------ | -------------------------------- | ----------------------------------- |
| `X-Forwarded-Host: evil.example`, nginx는 그대로 넘김  | `http://127.0.0.1:18360/items/1` | **`https://evil.example/items/1`**  |
| 같은 위조, nginx `X-Forwarded-Host $host`로 덮어씀     | `http://127.0.0.1:18360/items/1` | `https://127.0.0.1/items/1`         |
| `Host: evil.example`, nginx `Host $http_host`          | **`http://evil.example/items/1`** | **`https://evil.example/items/1`** |
| `Host: evil.example`, nginx `Host $host`               | **`http://evil.example/items/1`** | **`https://evil.example/items/1`** |

</details>

- native · framework는 XFH를 믿었다. 믿을 프록시를 127만으로 좁혀도 nginx(127.0.0.1)가 그대로 넘긴 헤더라 믿었다. nginx가 `X-Forwarded-Host`를 덮어쓰자 막혔다.
- **`Host` 위조는 전략과 상관없이 통했다.** `$http_host`(손님이 보낸 `Host` 그대로)든 `$host`(포트를 뗀 이름)든 손님이 고른 값이라서다. 비밀번호 재설정 메일의 링크처럼 앱이 요청에서 주소를 만들어 남에게 보내는 곳이 있으면 피해가 된다(Host header poisoning). 막으려면 nginx가 아는 이름만 받는 `server_name`과, 모르는 이름을 거절하는 기본 서버(`default_server`)를 둔다. 또는 앱이 주소를 요청에서 만들지 않고 설정값으로 둔다(둘 다 재지 않았다).

> **해 볼 것.** [runbook ⑪ 손으로 해 보기](runbook.md#-손으로-해-보기--serve)대로 `-Pscenario=serve -Pargs='--server.forward-headers-strategy=native'`로 앱과 nginx를 띄우고, 다른 터미널에서 `curl -H 'X-Forwarded-For: 1.2.3.4' localhost:18360/whoami`를 친다. 그다음 Enter로 내리고 `-Pargs`에 `--server.tomcat.remoteip.internal-proxies=127\.0\.0\.1`을 더해 다시 띄운 뒤 같은 줄을 친다. `remoteAddr`가 무엇으로 바뀌는지, `xff=[…]`에 무엇이 남는지 본다.

---

## 6. 다시 보내기 — 실패한 요청은 다음 서버로 가나

upstream에 서버 둘을 둔다. A(끊는 백엔드)는 요청을 **처리한 뒤**(카운터 +1) 응답 없이 끊는다. B(Spring 앱)는 정상이다. A가 늘 먼저 받도록 B는 `backup`(A가 실패할 때만 쓰는 서버)으로 두었다. nginx의 `proxy_next_upstream` 기본값은 `error timeout`이다. "연결 · 전송 · 응답 헤더 읽기 중 오류가 나거나 시간이 넘으면 다음 서버로"라는 뜻이다.

- **멱등(idempotent)**: 같은 요청을 여러 번 보내도 한 번 보낸 것과 결과가 같은 성질이다. GET · PUT · DELETE는 HTTP 규칙상 멱등이고, POST · PATCH는 아니다([기초 04 6-2 메서드와 멱등성](../basics/04-network.md#6-2-메서드와-멱등성)).

**실험 준비.** `retry` 시나리오는 A(`RawBackend`, `18366`)와 B(Spring 앱, `18362`)를 upstream `pair`로 묶는다(A에 `max_fails=0`, B는 `backup`). `/retry/`는 `proxy_next_upstream` 기본값, `/retry-ni/`는 `error timeout non_idempotent`인 location이다. GET · POST · PUT을 `/retry/count`(POST 하나는 `/retry-ni/count`)로 한 번씩 보내고, POST · PUT은 본문 `x=1`을 싣는다. 응답 0.2초 뒤 두 서버의 카운터가 몇 올랐는지 찍는다. 출력의 `raw:18366 … — 응답 없이 닫음`은 A가, `app:18362 … 처리`는 B가 찍은 줄이다. access 줄의 `up=A, B ust=502, 200`은 A에서 502, 다음 B에서 200을 받았다는 뜻이다.

> **예측.** GET · POST · PUT을 하나씩 보낸다. 각각 A와 B의 카운터는 몇씩 오를까? 손님은 몇 번을 받을까? `non_idempotent`를 더하면 POST는 어떻게 될까?

```bash
# notes/proxy/ProxyLab.java · retry()
./gradlew -q proxyLab -Pscenario=retry
```

<details>
<summary>답 펼치기</summary>

```text
## GET  /retry/count (기본 proxy_next_upstream)
[+ 0.03s] raw:18366 GET /count 처리 (이 서버 1번째) — 응답 없이 닫음
[+ 0.17s] app:18362 GET /count 처리 (이 서버 1번째)
[+ 0.21s] curl → 200 (0.19s) 본문: app:18362 count=1
[+ 0.42s] 처리 횟수: A(끊는 서버) +1 · B(Spring) +1
  access| 200 0.185 "GET /retry/count HTTP/1.1" up=0.250.250.254:18366, 0.250.250.254:18362 ust=502, 200 urt=0.012, 0.172
## POST /retry/count (기본 proxy_next_upstream)
[+ 0.74s] raw:18366 POST /count 처리 (이 서버 2번째) — 응답 없이 닫음
[+ 0.75s] curl → 502 (0.00s) 본문: <html> …
[+ 0.95s] 처리 횟수: A(끊는 서버) +1 · B(Spring) +0
  access| 502 0.003 "POST /retry/count HTTP/1.1" up=0.250.250.254:18366 ust=502 urt=0.003
## POST /retry-ni/count (non_idempotent 추가)
[+ 1.27s] curl → 200 (0.01s) 본문: app:18362 count=2
[+ 1.48s] 처리 횟수: A(끊는 서버) +1 · B(Spring) +1
## PUT  /retry/count (기본, PUT 은 멱등 메서드)
[+ 1.80s] curl → 200 (0.01s) 본문: app:18362 count=3
[+ 2.01s] 처리 횟수: A(끊는 서버) +1 · B(Spring) +1
```

</details>

- **GET · PUT은 다시 갔다.** 손님은 200을 받았지만 **일은 두 번 됐다**(A +1, B +1). A가 처리를 끝내고 응답만 못 보냈기 때문이다. "GET은 조회라 괜찮다"는 GET이 정말 아무것도 바꾸지 않을 때만 맞다. GET으로 조회수를 올리거나 메일을 보내는 API라면 두 번 일어난다. PUT은 멱등이라 규칙상 괜찮다고 보고 다시 보낸다 — 앱이 정말 멱등하게 만들었을 때만 맞다.
- **POST는 다시 가지 않았다.** 손님은 502를 받았는데 **A에서는 이미 처리됐다**. nginx 1.9.13부터의 규칙이다(문서는 "요청을 이미 보낸 뒤에는 POST · LOCK · PATCH를 다음 서버로 넘기지 않는다"고 적는다). 손님 입장에서는 실패인데 주문은 들어가 있다. 손님이 다시 누르면 두 번째 주문이 된다.
- **`non_idempotent`를 켜자 POST가 B로 갔고 두 번 처리됐다.** 프록시는 A가 처리했는지 모른다. 그러니 켜지 않는다. POST를 안전하게 다시 보내려면 앱이 **멱등 키**(요청마다 손님이 붙이는 고유 번호, 같은 번호는 한 번만 처리)를 받아야 한다. [기초 04 6-2 메서드와 멱등성](../basics/04-network.md#6-2-메서드와-멱등성)에서 말한 것이다.
- 연결 자체가 거절된 경우(runbook ① 502 · 504의 장면 (2))는 요청이 아직 안 갔으므로 다음 서버로 간다. nginx에서는 GET으로만 쟀다. Caddy에서는 POST로도 쟀다([10절 Caddy](#10-caddy는-기본값이-다르다)).

### 6-1. 느린 서버도 다시 보낸다

`timeout`도 다시 보내는 조건이다. 서버 둘(18361 · 18362)이 **둘 다** 3초 걸리고 `proxy_read_timeout`은 2초다.

**실험 준비.** 같은 `retry` 실행의 뒤쪽이라 시계가 이어진다(`[+ 2.50s]`부터). upstream `slow2`는 앱 18361 · 18362(둘 다 `max_fails=0`)이고, `/slow2/`는 `proxy_read_timeout 2s`, `/slow2-t1/`은 거기에 `proxy_next_upstream_tries 1`을 더한 location이다. `GET …/work?ms=3000`을 하나씩 보내고, 결과 뒤 3.5초를 기다려 두 서버의 일이 끝나는 줄까지 찍는다.

> **예측.** 손님은 몇 초에 무엇을 받을까? 두 서버에서 일은 몇 번 돌까? `proxy_next_upstream_tries 1`(한 서버만 시도)을 더하면?

<details>
<summary>답 펼치기</summary>

```text
## GET /slow2/work?ms=3000 — 서버 둘(18361 · 18362) 다 3초, proxy_read_timeout 2s
[+ 2.50s] app:18361 일 시작 (3000ms 걸리는 일)
[+ 4.47s] app:18362 일 시작 (3000ms 걸리는 일)
[+ 5.57s] app:18361 일 끝 — 응답을 썼다(예외 없음)
[+ 6.47s] curl → 504 (4.01s) 본문: <html> …
[+ 7.49s] app:18362 일 끝 — 응답을 썼다(예외 없음)
  access| 504 4.005 "GET /slow2/work?ms=3000 HTTP/1.1" up=0.250.250.254:18361, 0.250.250.254:18362 ust=504, 504 urt=2.002, 2.004
## GET /slow2-t1/work?ms=3000 — …, proxy_next_upstream_tries 1
[+10.27s] app:18362 일 시작 (3000ms 걸리는 일)
[+12.26s] curl → 504 (2.01s) 본문: <html> …
[+13.29s] app:18362 일 끝 — 응답을 썼다(예외 없음)
  access| 504 2.004 "GET /slow2-t1/work?ms=3000 HTTP/1.1" up=0.250.250.254:18362 ust=504 urt=2.004
```

</details>

- 손님은 **2초 × 서버 수**를 기다려 504를 받았고, 두 서버에서 일이 하나씩 돌았다(둘 다 끝까지 돌고 응답을 썼다). 기본 60초에 서버가 셋이면 손님은 최대 180초를 기다리고 일은 세 번 돈다(추론). 4절의 "504 뒤에도 앱은 일한다"가 서버 수만큼 생긴다.
- `proxy_next_upstream_tries 1`이면 2초에 504, 일은 한 번이었다. 시도 횟수(`proxy_next_upstream_tries`, 기본 0 = 제한 없음)나 전체 시간(`proxy_next_upstream_timeout`)으로 묶는다. 느린 것이 원인이면 다른 서버도 느릴 때가 많다.

실험에서 A에 `max_fails=0`을 붙였다. 기본값(`max_fails=1 fail_timeout=10s`)이면 한 번 실패한 A를 10초 동안 빼 두기 때문에, 장면끼리 섞이지 않게 꺼 둔 것이다. 실제로는 이 빼 두기 덕분에 죽은 서버로 가는 요청이 줄어든다.

---

## 7. 프록시 → 앱 연결 — 기본값이 바뀌었다

**keepalive**는 응답을 받은 뒤에도 TCP 연결을 닫지 않고 다음 요청에 다시 쓰는 것이다. 요청마다 연결을 새로 맺으면 3-way handshake와 끊기(`TIME_WAIT`, [기초 04 4-3 연결 끊기와 TIME_WAIT](../basics/04-network.md#4-3-연결-끊기와-time_wait))가 요청 수만큼 생긴다. 앱이 본 **원격 포트 번호**로 연결 수를 센다. 같은 연결이면 같은 포트다.

예전(1.29.7 전) nginx의 기본은 "upstream에 HTTP/1.0으로, `Connection: close`를 붙여 요청마다 새 연결"이었다(문서). 재사용하려면 세 줄(`keepalive N` · `proxy_http_version 1.1` · `proxy_set_header Connection ""`)을 적어야 했다. 셋째 줄은 `Connection` 헤더를 빈 값으로 정한다는 뜻이고, nginx는 빈 값인 헤더를 아예 보내지 않는다. 많은 블로그 글이 이 세 줄을 처방으로 소개한다.

**실험 준비.** `keepalive` 시나리오는 앱(`18361`) 하나 앞에 location 넷을 둔다. 아래 예측의 ①~④가 차례로 `/`(아무것도 안 적음) · `/old/` · `/old-ka/` · `/ka/`다. 장면마다 앱의 `/port`를 curl로 20번 차례로 부르고, 앱의 필터가 본 원격 포트가 몇 가지인지 센다. 출력의 `[…]`는 그 포트를 작은 것부터 다섯 개까지 적은 것이고, 더 있으면 `…`이 붙는다. 끝에 끊는 백엔드의 `/echo`(받은 요청 줄 · 헤더를 그대로 돌려준다)를 `/raw/`(기본값) · `/old-raw/`(`proxy_http_version 1.0`)로 불러 nginx가 보낸 헤더를 본다.

> **예측.** 요청 20개를 보낸다. ① 아무것도 안 적은 nginx 1.31.10, ② `proxy_http_version 1.0`(예전 기본값), ③ ②에 `keepalive 8`만 더한 것, ④ 세 줄을 다 적은 것. 각각 앱이 본 연결은 몇 개일까?

```bash
# notes/proxy/ProxyLab.java · keepalive()
./gradlew -q proxyLab -Pscenario=keepalive
```

<details>
<summary>답 펼치기</summary>

```text
## nginx 1.31.10 기본값 (아무것도 안 적음)
  요청 20개 → 앱이 본 원격 포트(연결) 1개 [57239]
## proxy_http_version 1.0 (1.29.7 전의 기본값)
  요청 20개 → 앱이 본 원격 포트(연결) 20개 [57260, 57262, 57264, 57266, 57268] …
## proxy_http_version 1.0 + upstream keepalive 8
  요청 20개 → 앱이 본 원격 포트(연결) 20개 [57300, 57302, 57304, 57306, 57308] …
## keepalive 8 + proxy_http_version 1.1 + Connection ""
  요청 20개 → 앱이 본 원격 포트(연결) 1개 [57341]
## 끝난 뒤 앱(18361) 쪽에 열려 있는 연결 (lsof ESTABLISHED)
  127.0.0.1:18361->127.0.0.1:57239
  127.0.0.1:18361->127.0.0.1:57341
```

끝난 뒤에도 앱 쪽에 연결 두 개(①과 ④가 쓰던 것, 포트 `57239` · `57341`)가 `ESTABLISHED`로 남아 있었다. 끝에 nginx가 upstream에 보낸 요청을 그대로 받아 적는 백엔드(`/echo`)로 헤더를 봤다.

```text
  -- 기본값(/raw/echo)
    GET /echo HTTP/1.1
    Host: 127.0.0.1:18360
    X-Forwarded-For: 192.168.215.1
    X-Forwarded-Proto: https
    User-Agent: curl/8.7.1
    Accept: */*
  -- proxy_http_version 1.0 (/old-raw/echo)
    GET /echo HTTP/1.0
    (아래 다섯 줄은 위와 같다)
```

</details>

- **예측이 뒤집혔다(작성자 포함).** 아무것도 안 적은 nginx가 연결 하나를 재사용했다. nginx 1.29.7(2026-03-24)의 변경이다. CHANGES에 "upstream 블록의 `keepalive`가 기본으로 켜진다", "`proxy_http_version` 기본값이 1.1이고 `Connection` 헤더를 더는 보내지 않는다"고 적혀 있다. upstream 문서의 기본값은 `keepalive 32 local`(워커 프로세스당 쉬는 연결 32개, location끼리는 나눠 쓰지 않음)이다. 이 실험은 모두 `upstream` 블록을 거쳐 쟀다. `proxy_pass http://주소:포트`처럼 블록 없이 쓸 때는 재지 않았다.
- **`Connection` 헤더는 HTTP/1.0에서도 보내지 않았다.** 그래도 ②③은 연결이 20개였다. HTTP/1.0은 따로 말하지 않으면 응답 하나로 연결을 끝내는 것이 규칙이라, 앱(Tomcat)이 응답 뒤 연결을 닫은 것으로 본다(추론). 그래서 예전 nginx에서는 `keepalive`만 적어서는 소용없었다(③). 예전 버전을 쓰는 서버에서 "keepalive 켰는데 왜 연결이 많지?"의 흔한 원인이다.
- 그래서 nginx 버전을 먼저 본다(`nginx -v`). 1.29.7 이상이면 재사용이 기본이고, 그 전이면 세 줄이 필요하다.
- 연결을 오래 쥐는 쪽으로 기본값이 바뀐 만큼 **규칙 하나**가 따라온다. nginx 쪽 쉬는 연결 한도(upstream `keepalive_timeout`, 기본 60초 — 문서)가 앱 쪽 한도(Tomcat의 keep-alive 타임아웃)보다 짧아야 한다. 반대면 앱이 쉬는 연결을 닫는 순간 nginx가 그 연결로 요청을 보내 `prematurely closed`가 드물게 난다. 이 노트는 재지 않았다. Tomcat 쪽 기본값도 확인하지 않았다(`server.tomcat.keep-alive-timeout`은 설정 메타데이터에 기본값이 비어 있다).
- 원격 포트가 2씩 늘어난 것은 OrbStack 포워딩이 맥 쪽에서 포트를 하나씩 더 쓰는 것으로 보인다(추론). 연결 수 세기에는 영향이 없다.

---

## 8. 413 — 업로드 크기는 누가 막나

nginx의 `client_max_body_size` 기본값은 `1m`(1MiB = 1,048,576바이트)이다. Spring Boot의 멀티파트(파일 업로드 형식, `multipart/form-data`) 한도는 `spring.servlet.multipart.max-file-size=1MB` · `max-request-size=10MB`가 기본이다. Spring의 `1MB`도 1,048,576바이트다(`DataSize.parse("1MB").toBytes()`를 찍어 확인). 앱은 도착한 요청을 필터에서 센다(본문을 읽기 전).

**실험 준비.** `body` 시나리오는 앱(`18361`) 앞에 nginx를 띄우고, 0으로 채운 파일 셋(1,048,576 · 1,048,577 · 2,097,152바이트)을 보낸다. 본문은 `--data-binary`로 앱의 `/upload`에, 멀티파트는 `-F file=@…`로 `/multipart`에 간다. nginx `/big/`은 `client_max_body_size 20m`을 준 location이고, 나머지는 기본 1m이다. "앱에 직접"은 nginx를 건너뛰고 `18361`로 보낸 것이다. 요청마다 0.2초 뒤 필터가 센 도착 수를 찍는다.

> **예측.** 넷을 보낸다. 가. 본문(멀티파트 아님) 정확히 1,048,576바이트, 나. 1바이트 더, 다. 2MiB 파일을 **멀티파트로** nginx 기본값에, 라. 같은 멀티파트를 nginx 한도를 20m로 올린 곳에. 각각 몇 번이고, 앱에 도착한 요청은 몇 개일까?

```bash
# notes/proxy/ProxyLab.java · body()
./gradlew -q proxyLab -Pscenario=body
```

<details>
<summary>답 펼치기</summary>

예측한 넷을 굵게 적었다. 나머지는 더 잰 것이다.

| 장면                                   | 손님이 받은 것 | 앱에 도착 | 누가 막았나 · 로그                                                          |
| -------------------------------------- | -------------- | --------- | --------------------------------------------------------------------------- |
| **가. nginx 기본, 본문 1,048,576B**    | 200            | 1         | 통과. nginx `[warn] a client request body is buffered to a temporary file`  |
| **나. nginx 기본, 본문 1,048,577B**    | 413, 0.00초    | **0**     | nginx `client intended to send too large body: 1048577 bytes`               |
| **다. nginx 기본, 멀티파트 2MiB 파일** | 413, 0.00초    | **0**     | nginx (`2097364 bytes` — 파일보다 멀티파트 경계 · 파트 헤더만큼 크다)       |
| **라. nginx 20m, 멀티파트 2MiB 파일**  | 413            | 1         | Spring `MaxUploadSizeExceededException` → `DefaultHandlerExceptionResolver` |
| nginx 기본, 본문 2MiB                  | 413, 0.00초    | **0**     | nginx (`2097152 bytes`)                                                     |
| nginx 20m, 본문 2MiB                   | 200            | 1         | 통과(멀티파트가 아니면 Spring 멀티파트 한도와 상관없다)                     |
| 앱에 직접, 멀티파트 2MiB 파일          | 413            | 1         | Spring (라와 같다)                                                          |
| 앱에 직접, 멀티파트 1,048,576B 파일    | 200            | 1         | 통과                                                                        |
| 앱에 직접, 멀티파트 1,048,577B 파일    | 413            | 1         | Spring                                                                      |

curl은 1MiB 넘는 본문에 `Expect: 100-continue`를 붙인다("본문을 보내도 되는지 먼저 묻는" 헤더). 2MiB 업로드를 `curl -v`로 보면 `> Expect: 100-continue` 다음 바로 `< HTTP/1.1 413`이었다. 본문을 보내기 전에 거절받은 것이다.

</details>

- **경계는 "넘으면"이다.** 정확히 1MiB는 통과, 1바이트 더는 413이었다. nginx도 Spring도 같았다. nginx는 `Content-Length` 헤더만 보고 본문을 받기 전에 거절했다(0.00초). **앱 로그에는 0줄**이다. 앱 쪽에서 아무리 찾아도 안 나온다. nginx error.log의 `client intended to send too large body`를 찾는다.
- **둘 다 413이라 상태 코드로는 누가 막았는지 모른다.** 구별은 본문 모양(nginx의 HTML `413 Request Entity Too Large` · Spring은 이 실험에서 빈 본문)과 앱 로그(`MaxUploadSizeExceededException`)로 한다.
- 한도는 **바깥에서 안으로 차례로** 걸린다. 파일 업로드를 10MB까지 받으려면 nginx `client_max_body_size`와 Spring의 `max-file-size` · `max-request-size`를 함께 올린다. 하나만 올리면 다른 쪽이 413을 낸다.
- 1MiB 업로드에서 nginx가 `buffered to a temporary file` 경고를 남겼다. nginx가 본문을 다 받아 디스크에 두었다가 앱에 넘긴 것이다([스레드 모델 6절의 느린 클라이언트](../thread-model/concept.md#-느린-클라이언트--숫자-차이가-가장-크다)의 `proxy_request_buffering on`). 큰 업로드가 많으면 nginx 쪽 디스크도 쓴다.
- `Expect`를 쓰지 않는 클라이언트가 큰 본문을 보내는 도중 413을 받으면, 남은 본문을 nginx가 받지 않아 연결이 끊긴 것처럼 보일 수 있다. 이 노트는 재지 않았다.

---

## 9. reload와 앱 재시작

배포에는 두 종류의 "껐다 켜기"가 있다. 프록시 설정을 바꾸는 **nginx reload**, 앱을 새 버전으로 바꾸는 **앱 재시작**.

### 9-1. nginx -s reload

5초 걸리는 요청이 도는 중에 `nginx -s reload`를 보낸다. reload 앞뒤로 nginx 프로세스 목록을 본다.

**실험 준비.** `reload` 시나리오는 앱(`18361`)과 nginx를 띄운다. nginx는 워커를 하나씩 세려고 `worker_processes 1`로 두었다. `/work?ms=5000`을 보내 두고 1초 뒤 프로세스 목록 → `nginx -s reload` → 0.5초 뒤 목록 → 새 요청 `/count` 하나 → 긴 요청이 끝난 뒤 목록 순서다. (2)는 5초 · 15초 요청을 함께 보내고 1초 뒤 `docker restart proxy-nginx`를 친다. 프로세스 목록의 앞 숫자는 컨테이너 안의 PID다.

> **예측.** 5초 요청은 끊길까? reload 직후 nginx 프로세스는 몇 개일까? reload 대신 컨테이너를 `docker restart`하면?

```bash
# notes/proxy/ProxyLab.java · reload()
./gradlew -q proxyLab -Pscenario=reload
```

<details>
<summary>답 펼치기</summary>

```text
## 긴 요청(5초) 도중에 nginx -s reload
reload 전 프로세스:
    1 nginx: master process nginx -g daemon off;
    29 nginx: worker process
reload 직후 프로세스:
    1 nginx: master process nginx -g daemon off;
    29 nginx: worker process is shutting down
    40 nginx: worker process
[+ 2.13s] curl → 200 (0.03s) 본문: app:18361 count=1     ← reload 직후 새 요청
[+ 5.23s] curl → 200 (5.21s) 본문: done 5000ms             ← 긴 요청
긴 요청이 끝난 뒤 프로세스:
    1 nginx: master process nginx -g daemon off;
    40 nginx: worker process
## (2) 긴 요청 5초 · 15초 도중에 docker restart proxy-nginx (stop 한도 기본 10초)
[+ 0.11s] 이미지의 StopSignal: SIGQUIT
[+ 1.12s] docker restart 시작
[+ 5.24s] app:18361 일 끝 — 응답을 썼다(예외 없음)       ← 5초 요청
[+12.17s] docker restart 끝
[+12.18s] curl → 200 (5.09s) 본문: done 5000ms             ← 5초 요청
[+12.21s] curl → 000 (11.35s) curl exit 52 curl: (52) Empty reply from server   ← 15초 요청
[+15.21s] app:18361 일 끝 — 응답을 썼다(예외 없음)       ← 15초 요청
```

</details>

- reload는 새 설정으로 **새 워커**(40번)를 띄우고, 옛 워커(29번)는 새 요청을 받지 않은 채 하던 요청만 마저 처리한 뒤 끝난다(`is shutting down`). 긴 요청은 끊기지 않았다.
- **`docker restart`도 5초 요청은 지켰다.** `nginx:alpine` 이미지의 멈춤 신호(`StopSignal`)가 `SIGQUIT`이라, nginx가 "하던 요청을 마치고 끝내기"로 꺼졌다. 하지만 Docker는 기본 10초만 기다리고 강제로 죽인다. 15초 요청은 11.35초에 `Empty reply`로 끊겼고, 재시작은 약 11초 걸렸다. 그동안 새 요청은 받지 못한다.
- 그래서 설정 변경은 reload로 한다. 이유는 셋이다. 프로세스가 그대로라 새 요청을 받는 공백이 없고, 긴 요청에 10초 같은 한도가 없고, 새 설정이 틀리면 reload가 거절되어 옛 설정으로 계속 돈다. 바꾸기 전에 `nginx -t`(설정 검사)를 먼저 친다. 설정 파일을 못 읽었을 때 reload가 거절되고 옛 설정으로 계속 도는 것은 runbook ⑪ 손으로 해 보기에서 봤다.

### 9-2. 앱 재시작 — graceful shutdown이 막는 것과 못 막는 것

3초 걸리는 요청이 도는 중에 앱을 끄고(1초), 2초 뒤 다시 켠다. 그동안 0.25초마다 짧은 요청을 nginx로 보낸다. Spring Boot의 `server.shutdown`은 3.4부터 `graceful`이 기본값이다(3.5.15의 설정 메타데이터로 확인했다). `graceful`은 새 요청을 그만 받고 도는 요청이 끝날 때까지(`spring.lifecycle.timeout-per-shutdown-phase`, 기본 30초) 기다린다. `immediate`는 기다리지 않는다.

**실험 준비.** `restart` 시나리오는 nginx 뒤에 앱(`18361`)을 `server.shutdown=graceful`, 그다음 `immediate`로 띄운다. 3초 걸리는 `/work?ms=3000`을 보내 두고, 동시에 7초 동안 0.25초마다 `/whoami`를 보낸다(curl `-m 3`). 1초 뒤 앱을 끄고(`context.close`), 다 꺼지면 2초 쉬고 다시 켠다. 출력 끝의 `+0.00s ~ +0.82s  200 ×3`은 짧은 요청을 같은 코드끼리 묶은 줄이다. 보낸 시각(처음 ~ 끝) · 상태 코드 · 개수 순이다. `…`로 시작하는 줄은 Tomcat 로그를 줄인 것이다.

> **예측.** graceful일 때 3초 요청은 200일까? 앱을 끄기 시작한 뒤 짧은 요청들은 무엇을 받을까?

```bash
# notes/proxy/ProxyLab.java · restart()
./gradlew -q proxyLab -Pscenario=restart
```

<details>
<summary>답 펼치기</summary>

```text
## server.shutdown=graceful — 긴 요청 3초 도중 앱을 끄고, 2초 뒤 다시 켠다
[+ 1.01s] 앱 종료 시작 (context.close)
… GracefulShutdown - Commencing graceful shutdown. Waiting for active requests to complete
[+ 3.32s] app:18361 일 끝 — 응답을 썼다(예외 없음)
… GracefulShutdown - Graceful shutdown complete
[+ 3.39s] 앱 종료 끝
[+ 5.40s] 앱 다시 시작
[+ 5.86s] 앱 다시 뜸
curl → 200 (3.28s) 본문: done 3000ms                   ← 긴 요청
    +0.00s ~ +0.82s  200 ×3
    +1.10s ~ +5.74s  502 ×17
    +6.02s ~ +6.87s  200 ×4
## server.shutdown=immediate
… java.lang.InterruptedException: sleep interrupted
[+ 1.09s] 앱 종료 끝
[+ 3.10s] 앱 다시 시작
[+ 3.28s] 앱 다시 뜸
curl → 502 (0.99s)                                      ← 긴 요청
    +0.00s ~ +0.85s  200 ×4
    +1.13s ~ +3.10s  502 ×8
    +3.38s ~ +6.79s  200 ×13
```

</details>

- **graceful은 도는 요청을 지켰다.** 3초 요청은 200이었다. immediate에서는 워커 스레드가 인터럽트되어(`sleep interrupted`) nginx가 502를 받았다.
- **graceful은 새 요청을 지키지 않는다.** 끄기 시작한 순간부터 다시 뜰 때까지 짧은 요청은 모두 502였다(nginx error.log `connect() failed (111: Connection refused)`). Tomcat이 끄기 시작하자 새 연결을 거절했기 때문이다. graceful일 때 502 구간이 더 길었던 것(17번 대 8번)은 도는 요청을 기다린 시간만큼 앱이 늦게 꺼졌기 때문이다. 2번째 실행은 16번 대 8번이었다.
- 그래서 무중단 배포는 **프록시가 먼저 그 서버로 새 요청을 안 보내게 한 뒤**(upstream에서 빼고 reload, 또는 로드밸런서의 헬스 체크가 실패하게 한 뒤) 앱을 graceful로 끈다. 쿠버네티스라면 파드의 `preStop`에 잠깐 `sleep`을 넣어 로드밸런서에서 빠질 시간을 번다(문서로 아는 방법, 재지 않았다). 서버가 둘 이상이면 연결 거절은 다음 서버로 넘어가므로 손님에게 502가 덜 보인다(runbook ① 502 · 504의 장면 (2)는 GET으로 쟀다). 서버가 하나면 피할 수 없다.
- graceful에서 첫 502 줄은 `up=…:18361, …:18361 ust=502, 502`였다(runbook ⑧ 앱 재시작의 access 로그). nginx가 재사용하던 연결([7절 keepalive](#7-프록시--앱-연결--기본값이-바뀌었다))이 닫혀 있어 한 번 더 새로 연결해 봤고 그것도 거절된 것이다.

---

## 10. Caddy는 기본값이 다르다

Caddy는 설정 몇 줄로 HTTPS 인증서까지 알아서 받는 프록시다. 같은 장면 몇 개를 Caddy 기본값으로 다시 돌린다([caddy/Caddyfile](caddy/Caddyfile)). 재시도 장면은 nginx의 `backup` 대신 `lb_policy first`(늘 첫 서버부터)로 A를 먼저 받게 했다.

**실험 준비.** `caddy` 시나리오는 앱 둘(`18361` · `18362`)과 끊는 백엔드(`18366`)를 띄우고 Caddy 컨테이너를 올린다. 맥의 `18364`가 기본값 그대로인 사이트 `:80`, `18365`가 `trusted_proxies private_ranges`만 켠 사이트 `:81`이다. 요청은 3절(꺼짐 · 4초 · 끊기 셋) · 5절(위조 XFF) · 8절(2MiB 본문, 멀티파트 아님) · 6절(재시도)과 같은 것이고, 응답 헤더 타임아웃 장면만 `response_header_timeout 2s`로 줄였다. 재시도 장면은 장면마다 1.5초 쉰다(실패한 서버를 1초 빼 두는 `fail_duration 1s`가 풀리도록). `wait` 시나리오는 앱 하나에 nginx · Caddy를 함께 올려, 65초 걸리는 `/work?ms=65000`을 두 프록시의 기본값으로 동시에 보낸다. 출력의 `caddy |` 줄은 Caddy의 JSON 로그에서 `level` · `msg` · `error` · `status` · `duration` · `upstream`만 뽑은 것이다(답에는 표로 모았다).

> **예측.** nginx와 같을까 다를까? 가. 꺼진 A 다음에 살아 있는 B가 있을 때, 나. 위조한 `X-Forwarded-For`, 다. 2MiB 업로드, 라. 처리 중 끊긴 GET의 재시도, 마. 앱이 65초 걸릴 때(nginx 기본 `proxy_read_timeout`은 60초).

```bash
# notes/proxy/ProxyLab.java · caddy() · waitDefaults()
./gradlew -q proxyLab -Pscenario=caddy
./gradlew -q proxyLab -Pscenario=wait     # 예측 마, 70초쯤 걸린다
```

<details>
<summary>답 펼치기</summary>

먼저 예측한 다섯.

- 가. 꺼진 A 다음 B: **502** — B로 넘기지 않았다(nginx는 B로 넘겨 200).
- 나. 위조 XFF: **버렸다** → 앱이 받은 헤더 `xff=[192.168.215.1]`(nginx 덧붙임 설정은 `1.2.3.4`가 남았다).
- 다. 2MiB 업로드: **200** — 크기 제한이 없다(nginx는 413).
- 라. 처리 중 끊긴 GET: **502**, 다시 안 갔다(nginx는 B로 다시 가서 200, 두 번 처리).
- 마. 65초 요청: **200, 65.23초**(nginx는 504, 60.03초).

더 잰 것까지 모은 표.

| 장면                                                    | nginx 1.31.10 기본               | Caddy 2.11.4                                                   |
| ------------------------------------------------------- | -------------------------------- | -------------------------------------------------------------- |
| 백엔드가 꺼져 있다                                      | 502                              | 502 (`dial tcp …: connect: connection refused`)                |
| 꺼진 A 다음에 살아 있는 B (기본값)                      | B로 넘겨 200                     | **502** — 다음 서버로 안 갔다(`lb_retries` 기본 0)             |
| 같은 것, `lb_retries 1`                                 | —                                | GET · POST 모두 502                                            |
| 같은 것, `lb_retries 1` + `fail_duration 1s`            | —                                | **GET · POST 모두 B로 가서 200**                               |
| 응답 헤더 타임아웃 2초로 줄인 곳                        | 504                              | 504 (`net/http: timeout awaiting response headers`)            |
| 앱이 65초 걸린다(타임아웃 기본값)                       | 504, 60.03초                     | 200, 65.23초 — 응답 헤더를 기다리는 한도가 없다                |
| 응답 없이 닫음 · RST                                    | 502                              | 502 (`EOF`)                                                    |
| 헤더를 보낸 뒤 끊음                                     | 200, 본문 잘림                   | **응답 없음**(curl `(52) Empty reply from server`)             |
| 위조 XFF `1.2.3.4`                                      | 덧붙인 설정이면 남는다           | 버렸다 → `xff=[192.168.215.1]`                                 |
| 위조 XFF, `trusted_proxies private_ranges`              | —                                | 남겼다 → `xff=[1.2.3.4, 192.168.215.1]`                        |
| 2MiB 업로드                                             | 413                              | 200 — 크기 제한이 없다                                         |
| 처리 중 끊긴 GET                                        | B로 다시 가서 200(두 번 처리)    | 502, 다시 안 갔다                                              |
| 같은 GET, `lb_retries 1`                                | —                                | 502, **A로 다시 갔다**(A +2)                                   |
| 같은 GET, `lb_retries 1` + `fail_duration 1s`           | —                                | B로 가서 200(A +1 · B +1)                                      |
| 처리 중 끊긴 POST, `lb_retries 1` (+ `fail_duration`)   | (기본 502)                       | 502, 다시 안 갔다                                              |

</details>

- **Caddy는 기본으로 다시 보내지 않는다.** 꺼진 서버조차 다음 서버로 넘기지 않았다(`lb_retries` · `lb_try_duration` 기본 0).
- **`lb_retries`를 켜면 두 가지로 갈린다(문서와 실측이 같았다).** 연결이 맺어진 뒤 실패한 요청(처리 중 끊김)은 `lb_retry_match` 기본값인 **GET만** 다시 보낸다. POST는 다시 가지 않았다. 연결부터 실패한 요청(꺼진 A)은 아무것도 안 보냈으니 **메서드와 상관없이** 다시 보낸다. 꺼진 A 장면에서 POST도 B로 가서 200이었다.
- 다만 `lb_retries 1`만 켜면 **같은 A로** 다시 갔다(처리 중 끊김 GET에서 A +2, 꺼진 A에서는 GET · POST 모두 502). Caddy는 기본으로 실패한 서버를 빼 두지 않기 때문에(`fail_duration` 기본 0, 수동 헬스 체크 꺼짐) `first` 정책이 다시 A를 골랐다(꺼진 A 쪽은 로그에 한 줄만 남아, 다시 A로 갔다는 것은 추론). `fail_duration`을 켜자 B로 갔다. nginx는 `max_fails=1 fail_timeout=10s`가 기본이라 반대다.
- **Caddy는 기본으로 손님이 보낸 `X-Forwarded-For`를 버린다.** 프록시 자신이 믿을 프록시 목록(`trusted_proxies`)을 갖고, 목록에 없는 곳에서 온 XFF는 덮어쓴다. nginx의 `$proxy_add_x_forwarded_for`보다 안전한 기본값이다. 다만 `trusted_proxies`로 받은 XFF를 남기게 하면(사설 대역을 믿게 한 두 번째 사이트 `:81`, 맥의 `18365`) `1.2.3.4`가 앱까지 갔다. 그 뒤 앱이 native면 5절 "더 잰 것" 표의 둘째 줄(nginx 덧붙임 + 위조 `1.2.3.4`가 native에서 `1.2.3.4`)처럼 사설 주소 손님에서 위조가 통한다(Caddy 뒤의 앱 전략은 바꿔 가며 재지 않았다. 이 장면의 앱은 none이다).
- **Caddy는 기본으로 기다리는 한도와 업로드 한도가 없다.** 65초짜리 요청이 200으로 돌아왔고, 2MiB 업로드도 통과했다. 느린 앱이 프록시에서 끊기지 않는 대신, 손님의 타임아웃이 사슬의 맨 바깥이 된다([4절 타임아웃 사슬](#4-타임아웃-사슬--프록시가-포기한-뒤의-앱)). 필요하면 `transport http { response_header_timeout … }` · `request_body { max_size … }`로 정한다. 연결 한도(`dial_timeout`)는 기본 3초다(문서).
- **헤더 뒤에 끊기면 Caddy는 손님 연결도 끊었다.** 손님은 200도 못 받았다(`Empty reply`). Caddy가 응답을 손님에게 쓰기 전에 끊긴 것으로 보인다(추론). nginx는 200을 이미 보내고 본문이 잘렸다. 어느 쪽이든 손님은 실패를 겪지만 **로그에 남는 모양이 다르다**.

---

## 11. Pingora — 재지 않았다

Pingora는 Cloudflare가 Rust로 만든 프록시 **라이브러리**다. 설정 파일이 아니라 Rust 코드로 프록시를 짠다(공식 quick start). 이 맥에 `cargo`는 있지만 Pingora와 그 의존성 크레이트가 캐시에 없어 새로 받아 빌드해야 했다. 받는 양을 미리 알 수 없어 **재지 않았다**. 14절 "지금은 건너뛰어도 되는 것" 표에도 적었다.

공식 문서([failover](https://github.com/cloudflare/pingora/blob/main/docs/user_guide/failover.md))로 알 수 있는 차이 하나만 적는다. **기본으로 아무것도 다시 보내지 않고**, 개발자가 콜백에서 "이 오류는 다시 보내도 된다"고 표시해야 다시 간다. 연결 실패는 다시 보내도 안전하고, 보낸 뒤의 오류에서는 멱등이 아닌 요청을 다시 보내지 말라고 권한다. [6절 다시 보내기](#6-다시-보내기--실패한-요청은-다음-서버로-가나) · [10절 Caddy](#10-caddy는-기본값이-다르다)의 규칙을 코드로 직접 쓰는 구조다.

---

## 12. 그래서 설정할 때 확인할 것

이 표의 "먼저 볼 줄"은 nginx access 로그에 `$upstream_addr`(간 서버들) · `$upstream_status`(서버가 준 코드들) · `$upstream_response_time` · `$request_time`이 있다는 전제다. 기본 형식(`combined`)에는 없다. [nginx/nginx.conf](nginx/nginx.conf)의 `log_format lab`처럼 넣어 둔다. 보는 순서는 **access 로그(어느 서버로 몇 번 갔고 언제부터인가) → error.log 구절(어느 단계에서) → 앱 로그(앱은 무엇을 했나)** 다.

| 증상                                            | 먼저 볼 줄                                                             | 설정 · 할 일                                                                                                                                                       |
| ----------------------------------------------- | ---------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| 502, 앱 로그에 아무것도 없다                    | error.log `connect() failed (111: Connection refused)`                 | 앱이 떠 있나 · 포트 · 재시작 중인가. 배포라면 upstream에서 먼저 빼고 끈다(9-2 앱 재시작). IP가 바뀌었으면 `resolve`(3절 502와 504)                                 |
| 502, 앱 로그에는 요청이 있다                    | `upstream prematurely closed connection while reading response header` | 앱이 응답 전에 죽었나(OOM · 강제 종료 · immediate shutdown). 처리는 됐을 수 있다(6절 다시 보내기). 드물게만 나면 keepalive 경합(7절 keepalive)                     |
| 504, 구절 끝이 `while reading response header`  | `upstream timed out (110…) while reading response header`              | 첫 응답 바이트(헤더)가 `proxy_read_timeout`(기본 60s) 안에 안 왔다. 앱은 계속 일한다(4절 타임아웃 사슬). 안쪽 타임아웃을 더 짧게                                   |
| 504, 구절 끝이 `while connecting to upstream`   | `upstream timed out (110…) while connecting to upstream`               | 앱이 아니라 주소 · 방화벽 · 네트워크. `proxy_connect_timeout`(기본 60s)(3절 502와 504)                                                                             |
| 504가 `proxy_read_timeout`의 몇 배 걸려서 난다  | access 로그 `up=A, B ust=504, 504`                                     | 느린 GET을 서버마다 다시 보냈다. `proxy_next_upstream_tries` · `_timeout`으로 묶는다(6-1 느린 서버)                                                                |
| 499가 많다                                      | access 로그 `499`, error.log `[info] … client prematurely closed`      | 손님 타임아웃이 프록시 · 앱보다 짧다. 사슬 순서를 맞춘다(4절 타임아웃 사슬)                                                                                        |
| 200인데 손님이 "깨졌다"고 한다                  | `upstream prematurely closed connection while reading upstream`        | 응답 도중 앱이 끊었다. 상태 코드 모니터링으로는 안 보인다(3절 502와 504)                                                                                           |
| 앱의 IP가 전부 프록시 주소                      | 앱이 받은 `X-Forwarded-For`                                            | `server.forward-headers-strategy=native`. 손님이 사설망이면 `internal-proxies`를 프록시 주소로 좁힌다(5절 진짜 IP)                                                 |
| IP 기반 제한이 위조로 뚫린다                    | nginx `proxy_set_header X-Forwarded-For`의 값, 앱이 쿠버네티스 위인가  | 맨 앞 프록시는 `$remote_addr`로 덮어쓴다. `framework`를 IP 판단에 쓰지 않는다. 앱 포트를 밖에 열지 않는다. 전략을 적지 않아도 쿠버네티스에서는 native(5절 진짜 IP) |
| 리다이렉트 · Location이 `http://`               | 앱의 `getScheme()`                                                     | `X-Forwarded-Proto $scheme`를 보내고 `forward-headers-strategy`를 켠다(5절 진짜 IP)                                                                                |
| Location · 메일 링크의 호스트가 엉뚱하다        | 손님이 보낸 `Host` · `X-Forwarded-Host`                                | nginx가 `X-Forwarded-Host`를 덮어쓴다. `server_name` + `default_server`로 모르는 `Host`를 거절한다(5-1 Location의 호스트)                                          |
| 주문 · 결제가 두 번 들어갔다                    | access 로그 `up=A, B ust=502, 200`                                     | `non_idempotent`를 켜지 않는다. GET이 정말 읽기만 하는지 본다. 멱등 키(6절 다시 보내기)                                                                            |
| 프록시 → 앱 연결이 요청 수만큼 생긴다           | `nginx -v`, upstream 블록                                              | 1.29.7 전이면 `keepalive` + `proxy_http_version 1.1` + `Connection ""` 세 줄(7절 keepalive)                                                                        |
| 드문 502 `prematurely closed`, 트래픽이 적을 때 | upstream `keepalive_timeout`, 앱의 keep-alive 타임아웃                 | nginx 쪽이 더 짧아야 한다(7절 keepalive, 재지 않음)                                                                                                                |
| 413, 앱 로그 0줄                                | `client intended to send too large body`                               | nginx `client_max_body_size`(기본 1m). Spring 멀티파트 한도도 함께(8절 413)                                                                                        |
| 413, 앱 로그에 `MaxUploadSizeExceeded`          | 앱 로그                                                                | `spring.servlet.multipart.max-file-size`(1MB) · `max-request-size`(10MB)                                                                                           |
| 설정을 바꿨더니 도는 요청이 끊겼다              | 무엇으로 바꿨나(reload · restart)                                      | `nginx -t` 뒤 `nginx -s reload`. restart는 10초 넘는 요청을 끊는다(9-1 reload)                                                                                     |
| Caddy로 바꿨더니 업로드 · 느린 요청이 그냥 통과 | Caddyfile의 `reverse_proxy` 블록                                       | Caddy는 업로드 · 응답 헤더 대기 한도가 기본으로 없다. 재시도도 기본 0(10절 Caddy)                                                                                  |

---

## 13. 할 수 있다 · PR에서 물어볼 것

**할 수 있다**

- [ ] nginx error.log 한 줄을 보고 **노트를 닫고** 502인지 504인지, 연결 · 헤더 · 본문 중 어느 단계에서 실패했는지 말할 수 있다.
- [ ] 504가 난 요청에 대해 "앱에서는 아직 돌고 있을 수 있다"를 근거([4절 타임아웃 사슬](#4-타임아웃-사슬--프록시가-포기한-뒤의-앱)의 실측)와 함께 설명하고, 타임아웃 넷(손님 · 프록시 · 앱 · DB)을 맞는 순서로 적을 수 있다.
- [ ] `getRemoteAddr()`가 위조된 값을 돌려주는 설정 조합 하나를 **노트를 닫고** 적고, 막는 설정 두 가지를 말할 수 있다.
- [ ] [runbook ⑪ 손으로 해 보기](runbook.md#-손으로-해-보기--serve)대로 `serve`로 앱과 nginx를 띄우고, `nginx.conf`에 `client_max_body_size`를 넣고 reload해서 2MiB 업로드의 413이 200으로 바뀌는 것을 직접 확인할 수 있다. reload 전에 `docker exec proxy-nginx nginx -T | grep client_max`로 컨테이너에 반영됐는지 본다. 편집기가 새 파일로 바꿔 쓰는 방식이면 컨테이너 안에서 `nginx.conf`가 사라져 413 그대로였다(runbook ⑪, 2번 확인). 그때는 `run-proxy.sh nginx`로 다시 띄운다.
- [ ] 배포 순서(upstream에서 빼기 → graceful shutdown → 새 버전 → 다시 넣기)를 9-2 앱 재시작의 502 구간으로 설명할 수 있다.

**PR에서 물어볼 것**

- "이 POST API, 프록시가 다시 보내거나 손님이 다시 누르면 두 번 처리되나요? 멱등 키가 있나요?"
- "이 IP 제한 · 감사 로그는 어떤 값을 손님 IP로 보나요? `forward-headers-strategy`와 nginx의 `X-Forwarded-For` 설정은요? 쿠버네티스에 올리면 바뀌나요?"
- "이 엔드포인트가 60초보다 오래 걸릴 수 있나요? 그러면 프록시가 504를 내고 일은 계속 도는데, 괜찮나요? 서버가 여럿이면 몇 번 도나요?"
- "메일 · 응답에 넣는 이 주소는 요청의 `Host`에서 만드나요?"
- "업로드 한도를 올렸는데 nginx 쪽 `client_max_body_size`도 같이 바꿨나요?"

---

## 14. 핵심 정리 · 지금은 건너뛰어도 되는 것

**핵심 정리** — 프록시는 자기 기본값으로 판단하고, 앱은 그 판단을 모른다.

| 장면            | nginx 1.31.10 기본값에서 잰 것                                                                                         |
| --------------- | ---------------------------------------------------------------------------------------------------------------------- |
| 502 · 504       | 꺼짐 · 처리 중 끊김은 502, 늦음은 504. 연결 단계에서 막히면 504라도 앱 탓이 아니다. 헤더 뒤에 끊기면 **200에 본문이 잘린다** |
| 타임아웃 사슬   | 504 · 499 뒤에도 앱은 끝까지 일하고 예외도 없다. 안쪽 타임아웃을 가장 짧게                                             |
| 진짜 IP         | `native`도 사설 대역을 믿어서 손님이 사설 주소면 위조가 통한다. `framework`는 맨 왼쪽을 믿는다. 쿠버네티스면 적지 않아도 native |
| 호스트          | `X-Forwarded-Host`는 nginx가 덮어쓰면 막히고, `Host` 위조는 전략과 상관없이 Location에 들어간다                         |
| 재시도          | GET · PUT은 다음 서버로 다시 간다(두 번 처리), POST는 안 간다(502인데 처리는 됨). 느린 GET은 서버 수만큼 돈다          |
| keepalive       | **1.29.7부터 기본으로 재사용**(요청 20개에 연결 1개). 그 전에는 세 줄이 필요했다                                       |
| 413             | 1MiB를 **넘으면** nginx가 막고 앱은 0줄. 멀티파트는 그다음 Spring이 1MB(1,048,576B)를 넘으면 막는다                    |
| reload · 재시작 | reload는 도는 요청을 지킨다. `docker restart`는 10초까지만. graceful shutdown은 도는 요청만 지키고 새 요청은 502       |
| Caddy           | 재시도 0 · 업로드 한도 없음 · 응답 대기 한도 없음 · 위조 XFF는 버린다                                                  |

<details>
<summary>1절 답 맞춰 보기</summary>

1. 꺼짐은 502, 늦음은 504(2.02초). 헤더를 보낸 뒤 끊기면 **200**에 본문 10/100바이트였다.
2. 멈추지 않는다. 앱은 5초까지 일하고 응답을 쓸 때 예외도 없었다.
3. `1.2.3.4`. nginx가 덧붙인 `192.168.215.1`이 사설 대역이라 `RemoteIpValve` 기본값이 믿을 프록시로 건너뛰었다. 공인 IP 손님(`203.0.113.7`)이었다면 거기서 멈췄다.
4. GET은 B로 다시 가서 200(A · B 둘 다 처리), POST는 502(A는 처리함).
5. 1개. nginx 1.29.7부터 upstream keepalive가 기본이다. `proxy_http_version 1.0`이면 20개였다.
6. nginx가 먼저 막았다(413). 앱 로그는 0줄. nginx 한도를 올리면 그다음 Spring이 413을 냈다.
7. 502. graceful은 도는 요청만 기다리고 새 연결은 거절했다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                      | 언제 볼까 (계기)                                                                                                                                       |
| -------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------ |
| nginx `real_ip` 모듈(`set_real_ip_from` · `real_ip_recursive`) | 클라우드 로드밸런서 → nginx → 앱처럼 프록시가 둘 이상이라, nginx가 앞 프록시만 믿어야 할 때                                                            |
| `Forwarded` 헤더(RFC 7239)                                     | 프록시가 `X-Forwarded-*` 대신 표준 `Forwarded: for=…;proto=…`를 보낼 때. `framework` 전략은 둘 다 읽는다                                               |
| keepalive 경합 실측                                            | 트래픽이 적은 시간에 드문 502가 `prematurely closed`로 찍힐 때. Tomcat keep-alive 타임아웃과 nginx upstream `keepalive_timeout`을 비교한다             |
| 능동 헬스 체크(nginx Plus · Caddy `health_uri`)                | 죽은 서버를 손님 요청이 실패하기 전에 빼고 싶을 때                                                                                                     |
| WebSocket · SSE 프록시(`Upgrade` 헤더, `proxy_buffering off`)  | 실시간 알림 · 채팅을 프록시 뒤에 둘 때. 연결이 오래 열려 있어 `proxy_read_timeout`(두 읽기 사이 간격)에 끊기는 일이 먼저 생긴다                        |
| 응답 버퍼링과 스트리밍(`proxy_buffering`)                      | 큰 파일 다운로드 · 스트리밍 응답이 프록시에서 늦게 나올 때. 기본 동작은 [스레드 모델 6절](../thread-model/concept.md#6-nginx--tomcat-앞에-세우는-이유) |
| Pingora                                                        | Rust로 프록시 동작을 코드로 짜야 할 때(11절). 재시도 · 헬스 체크를 직접 구현한다                                                                       |
| Kubernetes Ingress · 클라우드 로드밸런서의 기본값              | 같은 질문(타임아웃 · 재시도 · 크기 · XFF)을 그 제품 문서에서 다시 찾아야 할 때. 12절 "설정할 때 확인할 것" 표를 체크리스트로 쓴다                      |

**이 노트가 확인하지 못한 것**

- **Pingora.** 11절. 문서로만 적었다.
- **RST의 로그 모양.** 3절. OrbStack 포워딩 때문에 RST가 FIN처럼 보였다. 같은 네트워크의 서버 둘로는 재지 않았다.
- **nginx에서 POST의 연결 거절 재시도.** 6절. nginx는 GET으로만 쟀다(Caddy는 POST로 쟀다).
- **keepalive 경합 · Tomcat keep-alive 기본값.** 7절.
- **`Host` 위조 막기(`server_name` · `default_server`).** 5-1. 위조가 통하는 것만 쟀다.
- **브라우저 · HTTP 클라이언트 라이브러리.** 손님은 curl이었다. 잘린 본문(3절)을 각 클라이언트가 어떻게 알리는지는 재지 않았다.
- **실제 TLS.** 5절의 https는 `X-Forwarded-Proto` 헤더 흉내다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 손으로 해 보기
- 실험 코드: [`src/proxy/java/com/example/demo/notes/proxy/`](../../../src/proxy/java/com/example/demo/notes/proxy/README.md) · 설정: [nginx/nginx.conf](nginx/nginx.conf) · [caddy/Caddyfile](caddy/Caddyfile) · [run-proxy.sh](run-proxy.sh)
- nginx 문서: [ngx_http_proxy_module](https://nginx.org/en/docs/http/ngx_http_proxy_module.html) · [ngx_http_upstream_module](https://nginx.org/en/docs/http/ngx_http_upstream_module.html) · [CHANGES](https://nginx.org/en/CHANGES)(1.29.7 항목)
- Caddy 문서: [reverse_proxy](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy)

**이전 / 다음**

- 이전(부모로 돌아가기): [스레드 모델](../thread-model/concept.md) — nginx를 앞에 세우는 이유 넷. 이 노트가 갈라져 나온 곳
- 다음: [외부 호출과 장애 전파](../resilience/concept.md) — 앱이 다른 서버를 부를 때의 타임아웃 · 재시도 · 서킷 브레이커. 4절 타임아웃 사슬 · 6절 다시 보내기를 앱 쪽에서 본다
