# DNS — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-27에 이 맥에서 얻은 원본 출력이다. 시나리오마다 **세 번** 돌렸다. ①의 (라) · (마), ②의 `slow`, ⑦의 `all`, ⑧은 검토 뒤 같은 날 바꾼 `lab.sh`로 새로 돌린 것이다. 아래는 1회차 출력 그대로이고, 2 · 3회차와 다른 곳은 각 절 끝의 "회차 비교"에 적었다. 시각 · 손님 포트 번호 · 영역 일련번호 · dig의 `id` · 1ms 단위의 조회 시간은 회차마다 달라 비교에서 뺐다. 시각은 모두 UTC다(컨테이너 · Docker 로그가 UTC라서 맞췄다). 출력 중 80칸이 넘는 줄은 공백에서 접어 다음 줄을 4칸 들여 썼고, dig의 탭은 8칸 공백으로 펼쳤다.

## 목차

- [준비](#준비)
- [실험 환경과 명령](#실험-환경과-명령)
- [① ttl — 자바는 바뀐 IP를 언제 보나](#-ttl--자바는-바뀐-ip를-언제-보나)
- [② stale — 리졸버가 죽으면](#-stale--리졸버가-죽으면)
- [③ dig — 층마다 묻기](#-dig--층마다-묻기)
- [④ docker — 컨테이너 안의 resolv.conf](#-docker--컨테이너-안의-resolvconf)
- [⑤ pool — 연결은 IP에 붙는다](#-pool--연결은-ip에-붙는다)
- [⑥ neg — 없는 이름의 캐시](#-neg--없는-이름의-캐시)
- [⑦ search — search와 ndots](#-search--search와-ndots)
- [⑧ hosts — /etc/hosts와 host.docker.internal](#-hosts--etchosts와-hostdockerinternal)
- [단서 — 소스 · 문서로 확인한 것](#단서--소스--문서로-확인한-것)
- [치우기](#치우기)

## 준비

- **새로 받은 것: `coredns/coredns:1.15.0`** (Docker Hub의 CoreDNS 공식 이미지, 풀린 크기 80.4MB, linux/amd64, digest `sha256:0a9d8c8d…a26`). 왜: 레코드를 바꾸고 TTL · SOA를 정할 수 있는 권한 서버와, TTL을 지키며 캐시하는 리졸버가 필요했고, 질의 로그(`log` 플러그인)로 "몇 번 물었나"를 세야 했다. CoreDNS는 쿠버네티스의 기본 DNS 서버라 5절의 장면과도 맞는다. 처음에 `latest`로 받아 `CoreDNS-1.15.0`인 것을 확인하고, 같은 이미지를 `1.15.0` 태그로 다시 받은 뒤 `latest` 태그는 지웠다.
- 그 밖의 이미지 `eclipse-temurin:21-jdk`(Temurin 21.0.13.1) · `python:3-alpine`(Python 3.14.7)은 이 맥에 있던 것이다. Gradle · 새 의존성은 쓰지 않는다. 자바는 컨테이너 안에서 `java X.java`(단일 파일 실행)로 돈다.
- 맥 쪽에 필요한 것: Docker(이 맥은 OrbStack 2.2.5 · Docker 29.8.2), `dig`(macOS에 들어 있다, 9.10.6), `python3`(⑧에서 작은 HTTP 서버 하나).
- 명령은 레포 루트에서 친다. fish · zsh 모두 `bash 스크립트` 형태로 부른다.

```bash
bash docs/notes/dns/lab/lab.sh up        # 올리기 (남은 dns-lab-* 먼저 지움)
bash docs/notes/dns/lab/lab.sh status    # 무엇이 떠 있나
bash docs/notes/dns/lab/lab.sh down      # 다 내리기 (컨테이너 · 망 · run/)
```

포트와 이름이다. 맥의 8080은 쓰지 않는다.

| 이름           | 주소(네트워크 `dns-lab-net`)  | 맥에서         | 하는 일                                                   |
| -------------- | ----------------------------- | -------------- | --------------------------------------------------------- |
| `dns-lab-auth` | `172.29.53.53`                | `127.0.0.1:18420` (UDP · TCP) | 권한 서버. `lab.test` · `example.test` 영역  |
| `dns-lab-res`  | `172.29.53.54`                | `127.0.0.1:18421` (UDP · TCP) | 리졸버. 권한 서버로 `forward` + `cache`      |
| `dns-lab-a`    | `172.29.53.10`                | —              | 백엔드 A (`backend.py`, 8000번)                           |
| `dns-lab-b`    | `172.29.53.11` · 별칭 `pay.internal` | —       | 백엔드 B                                                  |
| `dns-lab-app`  | (자동)                        | —              | 시나리오마다 뜨는 자바 컨테이너. `--dns 172.29.53.54`     |
| (맥 프로세스)  | —                             | `127.0.0.1:18425` | ⑧에서 몇 초 뜨는 `python3 -m http.server`             |

## 실험 환경과 명령

`lab/` 안의 파일이다.

| 파일                | 내용                                                                                                   |
| ------------------- | ------------------------------------------------------------------------------------------------------ |
| `lab.sh`            | 실험 환경 올리기 · 내리기 · 영역 바꾸기 · 시나리오. 맨 위 주석이 사용법                                |
| `Corefile.auth`     | 권한 서버 설정. `file` 플러그인이 `lab/run/zones/`의 영역 파일을 1초마다 확인해 일련번호가 바뀌면 다시 읽는다 |
| `Corefile.res`      | 리졸버 설정. `forward . 172.29.53.53` + `cache`(기본값) + `log`                                        |
| `Lookup.java`       | 1초마다 `InetAddress.getByName` 하고 찍는다. `--security-ttl=` 등으로 보안 속성을 첫 조회 전에, `--late-security-ttl=`로 첫 조회 뒤에 바꾼다 |
| `ttl5.security`     | `networkaddress.cache.ttl=5` 한 줄. `-Djava.security.properties=/lab/ttl5.security`로 덧붙인다           |
| `HttpPool.java`     | `java.net.http.HttpClient` 하나로 0.2초마다 GET                                                        |
| `DbPool.java`       | 연결 2개짜리 DB 풀 흉내. 깨지거나 수명이 다 될 때만 새로 연다                                           |
| `backend.py`        | HTTP/1.1 keep-alive 서버. 본문은 "자기 이름 + 손님 IP:포트"                                            |

영역 파일은 `lab.sh`가 `lab/run/zones/`에 만든다(`.gitignore`에 들어 있다). 처음 값은 이렇다(`up` 직후의 `lab.test.db`).

```text
$ORIGIN lab.test.
@    3600 IN SOA ns.lab.test. admin.lab.test. 1 60 60 3600 30
@    3600 IN NS  ns.lab.test.
ns   3600 IN A   172.29.53.53
db   5 IN A   172.29.53.10
api  5 IN CNAME db.lab.test.
```

`example.test` 영역에는 `api 300 IN A 172.29.53.20` 하나가 있다. 손으로 바꿀 때는 `set`을 쓴다. 일련번호를 올리고, 권한 서버가 새 일련번호를 낼 때까지(최대 5초) 기다린 뒤 돌아온다.

```bash
bash docs/notes/dns/lab/lab.sh set db=172.29.53.11 ttl=5
bash docs/notes/dns/lab/lab.sh set new=172.29.53.12      # new.lab.test 만들기
bash docs/notes/dns/lab/lab.sh set new=없음               # 지우기
bash docs/notes/dns/lab/lab.sh set soattl=30 min=30       # SOA의 TTL · MINIMUM
dig @127.0.0.1 -p 18420 db.lab.test                      # 권한 서버
dig @127.0.0.1 -p 18421 db.lab.test                      # 리졸버
docker logs dns-lab-res                                  # 리졸버가 받은 질의
```

시나리오는 시작할 때 리졸버를 다시 띄워(`docker restart`) 캐시를 비운다. 리졸버 · 권한 서버 로그는 시나리오가 시작한 초 이후 것만 센다.

## ① ttl — 자바는 바뀐 IP를 언제 보나

concept 1 · 1-1 · 2-1절. `Lookup.java`가 0초부터 45초까지 1초마다 조회하고, 10.0초 줄이 찍히면 `db`를 .10 → .11로 바꾼다. 첫 인자는 레코드 TTL(기본 5), `-D…`는 JVM에, `--…`는 프로그램에 간다.

### 기본값

```bash
bash docs/notes/dns/lab/lab.sh ttl
```

```text
$ bash docs/notes/dns/lab/lab.sh ttl   (회차 1, 2026-12-27T08:15:37Z)
[08:15:40] 자바 시작: 1초마다 db.lab.test 조회, 45초. 레코드 TTL 5초. JVM
    프로그램 
[08:15:52] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=5 soattl=3600 min=30
    new=없음 (일련번호 6)
JVM 캐시 정책: 성공 30초 · 실패 10초 · stale 0초 (-1은 영원히)
08:15:42   0.0s  172.29.53.10         (15 ms)
08:15:42   1.0s  172.29.53.10         (0 ms)
08:15:43   2.0s  172.29.53.10         (0 ms)
08:15:44   3.0s  172.29.53.10         (0 ms)
08:15:45   4.0s  172.29.53.10         (0 ms)
08:15:46   5.0s  172.29.53.10         (0 ms)
08:15:47   6.0s  172.29.53.10         (0 ms)
08:15:48   7.0s  172.29.53.10         (0 ms)
08:15:50   8.0s  172.29.53.10         (0 ms)
08:15:50   9.0s  172.29.53.10         (0 ms)
08:15:51  10.0s  172.29.53.10         (0 ms)
08:15:52  11.0s  172.29.53.10         (0 ms)
08:15:53  12.0s  172.29.53.10         (0 ms)
08:15:54  13.0s  172.29.53.10         (0 ms)
08:15:55  14.0s  172.29.53.10         (0 ms)
08:15:56  15.0s  172.29.53.10         (0 ms)
08:15:57  16.0s  172.29.53.10         (0 ms)
08:15:58  17.0s  172.29.53.10         (0 ms)
08:15:59  18.0s  172.29.53.10         (0 ms)
08:16:01  19.0s  172.29.53.10         (0 ms)
08:16:02  20.0s  172.29.53.10         (0 ms)
08:16:03  21.0s  172.29.53.10         (0 ms)
08:16:03  22.0s  172.29.53.10         (0 ms)
08:16:05  23.0s  172.29.53.10         (0 ms)
08:16:05  24.0s  172.29.53.10         (0 ms)
08:16:06  25.0s  172.29.53.10         (0 ms)
08:16:07  26.0s  172.29.53.10         (0 ms)
08:16:09  27.0s  172.29.53.10         (0 ms)
08:16:10  28.0s  172.29.53.10         (0 ms)
08:16:10  29.0s  172.29.53.10         (0 ms)
08:16:11  30.0s  172.29.53.10         (0 ms)
08:16:13  31.0s  172.29.53.11         (1 ms)
08:16:13  32.0s  172.29.53.11         (0 ms)
08:16:15  33.0s  172.29.53.11         (0 ms)
08:16:15  34.0s  172.29.53.11         (0 ms)
08:16:16  35.0s  172.29.53.11         (0 ms)
08:16:17  36.0s  172.29.53.11         (0 ms)
08:16:18  37.0s  172.29.53.11         (0 ms)
08:16:19  38.0s  172.29.53.11         (0 ms)
08:16:20  39.0s  172.29.53.11         (0 ms)
08:16:21  40.0s  172.29.53.11         (0 ms)
08:16:22  41.0s  172.29.53.11         (0 ms)
08:16:23  42.0s  172.29.53.11         (0 ms)
08:16:24  43.0s  172.29.53.11         (0 ms)
08:16:25  44.0s  172.29.53.11         (0 ms)
08:16:26  45.0s  172.29.53.11         (0 ms)
--- 리졸버(dns-lab-res)가 받은 질의 수: db.lab.test
  2 A NOERROR
  2 AAAA NOERROR
--- 권한 서버(dns-lab-auth)가 받은 질의 (시각 · 종류 · 결과)
  08:15:42.007 A db.lab.test. NOERROR
  08:15:42.007 AAAA db.lab.test. NOERROR
  08:16:13.000 A db.lab.test. NOERROR
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`). 3회차는 줄 순서만 바뀌었다(질의 로그에서 거의 같은 시각에 찍힌 A · AAAA).

### (가) `-Dnetworkaddress.cache.ttl=5`

```bash
bash docs/notes/dns/lab/lab.sh ttl 5 -Dnetworkaddress.cache.ttl=5
```

```text
$ bash docs/notes/dns/lab/lab.sh ttl 5 -Dnetworkaddress.cache.ttl=5
  (회차 1, 2026-12-27T08:18:07Z)
[08:18:10] 자바 시작: 1초마다 db.lab.test 조회, 45초. 레코드 TTL 5초. JVM
    -Dnetworkaddress.cache.ttl=5 프로그램 
[08:18:21] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=5 soattl=3600 min=30
    new=없음 (일련번호 12)
JVM 캐시 정책: 성공 30초 · 실패 10초 · stale 0초 (-1은 영원히)
08:18:11   0.0s  172.29.53.10         (9 ms)
08:18:12   1.0s  172.29.53.10         (0 ms)
08:18:13   2.0s  172.29.53.10         (0 ms)
08:18:14   3.0s  172.29.53.10         (0 ms)
08:18:15   4.0s  172.29.53.10         (0 ms)
08:18:16   5.0s  172.29.53.10         (0 ms)
08:18:17   6.0s  172.29.53.10         (0 ms)
08:18:18   7.0s  172.29.53.10         (0 ms)
08:18:19   8.0s  172.29.53.10         (0 ms)
08:18:20   9.0s  172.29.53.10         (0 ms)
08:18:21  10.0s  172.29.53.10         (0 ms)
08:18:22  11.0s  172.29.53.10         (0 ms)
08:18:23  12.0s  172.29.53.10         (0 ms)
08:18:24  13.0s  172.29.53.10         (0 ms)
08:18:25  14.0s  172.29.53.10         (0 ms)
08:18:26  15.0s  172.29.53.10         (0 ms)
08:18:27  16.0s  172.29.53.10         (0 ms)
08:18:28  17.0s  172.29.53.10         (0 ms)
08:18:29  18.0s  172.29.53.10         (0 ms)
08:18:30  19.0s  172.29.53.10         (0 ms)
08:18:31  20.0s  172.29.53.10         (0 ms)
08:18:32  21.0s  172.29.53.10         (0 ms)
08:18:33  22.0s  172.29.53.10         (0 ms)
08:18:34  23.0s  172.29.53.10         (0 ms)
08:18:35  24.0s  172.29.53.10         (0 ms)
08:18:36  25.0s  172.29.53.10         (0 ms)
08:18:37  26.0s  172.29.53.10         (0 ms)
08:18:38  27.0s  172.29.53.10         (0 ms)
08:18:39  28.0s  172.29.53.10         (0 ms)
08:18:40  29.0s  172.29.53.10         (0 ms)
08:18:41  30.0s  172.29.53.10         (0 ms)
08:18:42  31.0s  172.29.53.11         (1 ms)
08:18:43  32.0s  172.29.53.11         (0 ms)
08:18:44  33.0s  172.29.53.11         (0 ms)
08:18:45  34.0s  172.29.53.11         (0 ms)
08:18:46  35.0s  172.29.53.11         (0 ms)
08:18:47  36.0s  172.29.53.11         (0 ms)
08:18:48  37.0s  172.29.53.11         (0 ms)
08:18:49  38.0s  172.29.53.11         (0 ms)
08:18:50  39.0s  172.29.53.11         (0 ms)
08:18:51  40.0s  172.29.53.11         (0 ms)
08:18:52  41.0s  172.29.53.11         (0 ms)
08:18:53  42.0s  172.29.53.11         (0 ms)
08:18:54  43.0s  172.29.53.11         (0 ms)
08:18:55  44.0s  172.29.53.11         (0 ms)
08:18:56  45.0s  172.29.53.11         (0 ms)
--- 리졸버(dns-lab-res)가 받은 질의 수: db.lab.test
  2 A NOERROR
  2 AAAA NOERROR
--- 권한 서버(dns-lab-auth)가 받은 질의 (시각 · 종류 · 결과)
  08:18:11.428 A db.lab.test. NOERROR
  08:18:11.430 AAAA db.lab.test. NOERROR
  08:18:42.425 A db.lab.test. NOERROR
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`).

### (나) `-Dsun.net.inetaddr.ttl=5`

```bash
bash docs/notes/dns/lab/lab.sh ttl 5 -Dsun.net.inetaddr.ttl=5
```

```text
$ bash docs/notes/dns/lab/lab.sh ttl 5 -Dsun.net.inetaddr.ttl=5
  (회차 1, 2026-12-27T08:20:35Z)
[08:20:39] 자바 시작: 1초마다 db.lab.test 조회, 45초. 레코드 TTL 5초. JVM
    -Dsun.net.inetaddr.ttl=5 프로그램 
[08:20:50] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=5 soattl=3600 min=30
    new=없음 (일련번호 18)
JVM 캐시 정책: 성공 5초 · 실패 10초 · stale 0초 (-1은 영원히)
08:20:40   0.0s  172.29.53.10         (6 ms)
08:20:41   1.0s  172.29.53.10         (0 ms)
08:20:42   2.0s  172.29.53.10         (0 ms)
08:20:43   3.0s  172.29.53.10         (0 ms)
08:20:44   4.0s  172.29.53.10         (0 ms)
08:20:45   5.0s  172.29.53.10         (0 ms)
08:20:46   6.0s  172.29.53.10         (2 ms)
08:20:47   7.0s  172.29.53.10         (0 ms)
08:20:48   8.0s  172.29.53.10         (0 ms)
08:20:49   9.0s  172.29.53.10         (0 ms)
08:20:50  10.0s  172.29.53.10         (0 ms)
08:20:51  11.0s  172.29.53.10         (0 ms)
08:20:52  12.0s  172.29.53.11         (1 ms)
08:20:53  13.0s  172.29.53.11         (0 ms)
08:20:54  14.0s  172.29.53.11         (0 ms)
08:20:55  15.0s  172.29.53.11         (0 ms)
08:20:56  16.0s  172.29.53.11         (0 ms)
08:20:57  17.0s  172.29.53.11         (0 ms)
08:20:58  18.0s  172.29.53.11         (1 ms)
08:20:59  19.0s  172.29.53.11         (0 ms)
08:21:00  20.0s  172.29.53.11         (0 ms)
08:21:01  21.0s  172.29.53.11         (0 ms)
08:21:02  22.0s  172.29.53.11         (0 ms)
08:21:03  23.0s  172.29.53.11         (1 ms)
08:21:04  24.0s  172.29.53.11         (0 ms)
08:21:05  25.0s  172.29.53.11         (0 ms)
08:21:06  26.0s  172.29.53.11         (0 ms)
08:21:07  27.0s  172.29.53.11         (0 ms)
08:21:08  28.0s  172.29.53.11         (0 ms)
08:21:09  29.0s  172.29.53.11         (3 ms)
08:21:10  30.0s  172.29.53.11         (0 ms)
08:21:11  31.0s  172.29.53.11         (0 ms)
08:21:12  32.0s  172.29.53.11         (0 ms)
08:21:13  33.0s  172.29.53.11         (0 ms)
08:21:14  34.0s  172.29.53.11         (0 ms)
08:21:15  35.0s  172.29.53.11         (3 ms)
08:21:16  36.0s  172.29.53.11         (0 ms)
08:21:17  37.0s  172.29.53.11         (0 ms)
08:21:18  38.0s  172.29.53.11         (0 ms)
08:21:19  39.0s  172.29.53.11         (0 ms)
08:21:20  40.0s  172.29.53.11         (0 ms)
08:21:21  41.0s  172.29.53.11         (1 ms)
08:21:22  42.0s  172.29.53.11         (0 ms)
08:21:23  43.0s  172.29.53.11         (0 ms)
08:21:24  44.0s  172.29.53.11         (0 ms)
08:21:25  45.0s  172.29.53.11         (0 ms)
--- 리졸버(dns-lab-res)가 받은 질의 수: db.lab.test
  8 A NOERROR
  8 AAAA NOERROR
--- 권한 서버(dns-lab-auth)가 받은 질의 (시각 · 종류 · 결과)
  08:20:40.406 A db.lab.test. NOERROR
  08:20:40.406 AAAA db.lab.test. NOERROR
  08:20:46.405 A db.lab.test. NOERROR
  08:20:52.405 A db.lab.test. NOERROR
  08:20:58.403 A db.lab.test. NOERROR
  08:21:03.405 A db.lab.test. NOERROR
  08:21:09.406 A db.lab.test. NOERROR
  08:21:15.405 A db.lab.test. NOERROR
  08:21:21.404 A db.lab.test. NOERROR
```

회차 비교(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 1회차와 `diff`, `-`는 1회차 · `+`는 그 회차):

```text
# 2회차
-HH:MM:SS  23.0s  172.29.53.11         (n ms)
-HH:MM:SS  24.0s  172.29.53.11         (0 ms)
+HH:MM:SS  23.0s  172.29.53.11         (0 ms)
+HH:MM:SS  24.0s  172.29.53.11         (n ms)
-HH:MM:SS  29.0s  172.29.53.11         (n ms)
-HH:MM:SS  30.0s  172.29.53.11         (0 ms)
+HH:MM:SS  29.0s  172.29.53.11         (0 ms)
+HH:MM:SS  30.0s  172.29.53.11         (n ms)
-HH:MM:SS  35.0s  172.29.53.11         (n ms)
-HH:MM:SS  36.0s  172.29.53.11         (0 ms)
+HH:MM:SS  35.0s  172.29.53.11         (0 ms)
+HH:MM:SS  36.0s  172.29.53.11         (n ms)
-HH:MM:SS  41.0s  172.29.53.11         (n ms)
-HH:MM:SS  42.0s  172.29.53.11         (0 ms)
+HH:MM:SS  41.0s  172.29.53.11         (0 ms)
+HH:MM:SS  42.0s  172.29.53.11         (n ms)
```

```text
# 3회차
-HH:MM:SS  23.0s  172.29.53.11         (n ms)
-HH:MM:SS  24.0s  172.29.53.11         (0 ms)
+HH:MM:SS  23.0s  172.29.53.11         (0 ms)
+HH:MM:SS  24.0s  172.29.53.11         (n ms)
-HH:MM:SS  29.0s  172.29.53.11         (n ms)
-HH:MM:SS  30.0s  172.29.53.11         (0 ms)
+HH:MM:SS  29.0s  172.29.53.11         (0 ms)
+HH:MM:SS  30.0s  172.29.53.11         (n ms)
-HH:MM:SS  35.0s  172.29.53.11         (n ms)
-HH:MM:SS  36.0s  172.29.53.11         (0 ms)
+HH:MM:SS  35.0s  172.29.53.11         (0 ms)
+HH:MM:SS  36.0s  172.29.53.11         (n ms)
-HH:MM:SS  41.0s  172.29.53.11         (n ms)
-HH:MM:SS  42.0s  172.29.53.11         (0 ms)
+HH:MM:SS  41.0s  172.29.53.11         (0 ms)
+HH:MM:SS  42.0s  172.29.53.11         (n ms)
```

### (다) `Security.setProperty`

```bash
bash docs/notes/dns/lab/lab.sh ttl 5 --security-ttl=5
```

```text
$ bash docs/notes/dns/lab/lab.sh ttl 5 --security-ttl=5
  (회차 1, 2026-12-27T08:23:05Z)
[08:23:08] 자바 시작: 1초마다 db.lab.test 조회, 45초. 레코드 TTL 5초. JVM
    프로그램 --security-ttl=5
[08:23:19] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=5 soattl=3600 min=30
    new=없음 (일련번호 24)
JVM 캐시 정책: 성공 5초 · 실패 10초 · stale 0초 (-1은 영원히)
08:23:09   0.0s  172.29.53.10         (4 ms)
08:23:10   1.0s  172.29.53.10         (0 ms)
08:23:11   2.0s  172.29.53.10         (0 ms)
08:23:12   3.0s  172.29.53.10         (0 ms)
08:23:13   4.0s  172.29.53.10         (0 ms)
08:23:14   5.0s  172.29.53.10         (0 ms)
08:23:15   6.0s  172.29.53.10         (1 ms)
08:23:16   7.0s  172.29.53.10         (0 ms)
08:23:17   8.0s  172.29.53.10         (0 ms)
08:23:18   9.0s  172.29.53.10         (0 ms)
08:23:19  10.0s  172.29.53.10         (0 ms)
08:23:20  11.0s  172.29.53.10         (0 ms)
08:23:21  12.0s  172.29.53.11         (3 ms)
08:23:22  13.0s  172.29.53.11         (0 ms)
08:23:23  14.0s  172.29.53.11         (0 ms)
08:23:24  15.0s  172.29.53.11         (0 ms)
08:23:25  16.0s  172.29.53.11         (0 ms)
08:23:26  17.0s  172.29.53.11         (0 ms)
08:23:27  18.0s  172.29.53.11         (1 ms)
08:23:28  19.0s  172.29.53.11         (0 ms)
08:23:29  20.0s  172.29.53.11         (0 ms)
08:23:30  21.0s  172.29.53.11         (0 ms)
08:23:31  22.0s  172.29.53.11         (0 ms)
08:23:32  23.0s  172.29.53.11         (0 ms)
08:23:33  24.0s  172.29.53.11         (3 ms)
08:23:34  25.0s  172.29.53.11         (0 ms)
08:23:35  26.0s  172.29.53.11         (0 ms)
08:23:36  27.0s  172.29.53.11         (0 ms)
08:23:37  28.0s  172.29.53.11         (0 ms)
08:23:38  29.0s  172.29.53.11         (0 ms)
08:23:39  30.0s  172.29.53.11         (2 ms)
08:23:40  31.0s  172.29.53.11         (0 ms)
08:23:41  32.0s  172.29.53.11         (0 ms)
08:23:42  33.0s  172.29.53.11         (0 ms)
08:23:43  34.0s  172.29.53.11         (0 ms)
08:23:44  35.0s  172.29.53.11         (0 ms)
08:23:45  36.0s  172.29.53.11         (3 ms)
08:23:46  37.0s  172.29.53.11         (0 ms)
08:23:47  38.0s  172.29.53.11         (0 ms)
08:23:48  39.0s  172.29.53.11         (0 ms)
08:23:49  40.0s  172.29.53.11         (0 ms)
08:23:50  41.0s  172.29.53.11         (0 ms)
08:23:51  42.0s  172.29.53.11         (3 ms)
08:23:52  43.0s  172.29.53.11         (0 ms)
08:23:53  44.0s  172.29.53.11         (0 ms)
08:23:54  45.0s  172.29.53.11         (0 ms)
--- 리졸버(dns-lab-res)가 받은 질의 수: db.lab.test
  8 A NOERROR
  8 AAAA NOERROR
--- 권한 서버(dns-lab-auth)가 받은 질의 (시각 · 종류 · 결과)
  08:23:09.348 AAAA db.lab.test. NOERROR
  08:23:09.348 A db.lab.test. NOERROR
  08:23:15.347 A db.lab.test. NOERROR
  08:23:21.350 A db.lab.test. NOERROR
  08:23:27.346 A db.lab.test. NOERROR
  08:23:33.348 A db.lab.test. NOERROR
  08:23:39.349 A db.lab.test. NOERROR
  08:23:45.349 A db.lab.test. NOERROR
  08:23:51.348 A db.lab.test. NOERROR
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`). 2회차는 줄 순서만 바뀌었다(질의 로그에서 거의 같은 시각에 찍힌 A · AAAA).

### (라) `-Djava.security.properties=/lab/ttl5.security`

```bash
bash docs/notes/dns/lab/lab.sh ttl 5 \
    -Djava.security.properties=/lab/ttl5.security
```

```text
$ bash docs/notes/dns/lab/lab.sh ttl 5 \
    -Djava.security.properties=/lab/ttl5.security
  (회차 1, 2026-12-27T10:09:27Z)
[10:09:30] 자바 시작: 1초마다 db.lab.test 조회, 45초. 레코드 TTL 5초. JVM
    -Djava.security.properties=/lab/ttl5.security 프로그램 
[10:09:41] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=5 soattl=3600 min=30
    new=없음 (일련번호 8)
JVM 캐시 정책: 성공 5초 · 실패 10초 · stale 0초 (-1은 영원히)
10:09:31   0.0s  172.29.53.10         (6 ms)
10:09:32   1.0s  172.29.53.10         (0 ms)
10:09:33   2.0s  172.29.53.10         (0 ms)
10:09:34   3.0s  172.29.53.10         (0 ms)
10:09:35   4.0s  172.29.53.10         (0 ms)
10:09:36   5.0s  172.29.53.10         (0 ms)
10:09:37   6.0s  172.29.53.10         (1 ms)
10:09:38   7.0s  172.29.53.10         (0 ms)
10:09:39   8.0s  172.29.53.10         (0 ms)
10:09:40   9.0s  172.29.53.10         (0 ms)
10:09:41  10.0s  172.29.53.10         (0 ms)
10:09:42  11.0s  172.29.53.10         (0 ms)
10:09:43  12.0s  172.29.53.11         (2 ms)
10:09:44  13.0s  172.29.53.11         (0 ms)
10:09:45  14.0s  172.29.53.11         (0 ms)
10:09:46  15.0s  172.29.53.11         (0 ms)
10:09:47  16.0s  172.29.53.11         (0 ms)
10:09:48  17.0s  172.29.53.11         (0 ms)
10:09:49  18.0s  172.29.53.11         (2 ms)
10:09:50  19.0s  172.29.53.11         (0 ms)
10:09:51  20.0s  172.29.53.11         (0 ms)
10:09:52  21.0s  172.29.53.11         (0 ms)
10:09:53  22.0s  172.29.53.11         (0 ms)
10:09:54  23.0s  172.29.53.11         (0 ms)
10:09:55  24.0s  172.29.53.11         (3 ms)
10:09:56  25.0s  172.29.53.11         (0 ms)
10:09:57  26.0s  172.29.53.11         (0 ms)
10:09:58  27.0s  172.29.53.11         (0 ms)
10:09:59  28.0s  172.29.53.11         (0 ms)
10:10:00  29.0s  172.29.53.11         (0 ms)
10:10:01  30.0s  172.29.53.11         (3 ms)
10:10:02  31.0s  172.29.53.11         (0 ms)
10:10:03  32.0s  172.29.53.11         (0 ms)
10:10:04  33.0s  172.29.53.11         (0 ms)
10:10:05  34.0s  172.29.53.11         (0 ms)
10:10:06  35.0s  172.29.53.11         (0 ms)
10:10:07  36.0s  172.29.53.11         (3 ms)
10:10:08  37.0s  172.29.53.11         (0 ms)
10:10:09  38.0s  172.29.53.11         (0 ms)
10:10:10  39.0s  172.29.53.11         (0 ms)
10:10:11  40.0s  172.29.53.11         (0 ms)
10:10:12  41.0s  172.29.53.11         (0 ms)
10:10:13  42.0s  172.29.53.11         (2 ms)
10:10:14  43.0s  172.29.53.11         (0 ms)
10:10:15  44.0s  172.29.53.11         (0 ms)
10:10:16  45.0s  172.29.53.11         (0 ms)
--- 리졸버(dns-lab-res)가 받은 질의 수: db.lab.test
  8 A NOERROR
  8 AAAA NOERROR
--- 권한 서버(dns-lab-auth)가 받은 질의 (시각 · 종류 · 결과)
  10:09:31.172 A db.lab.test. NOERROR
  10:09:31.173 AAAA db.lab.test. NOERROR
  10:09:37.172 A db.lab.test. NOERROR
  10:09:43.172 A db.lab.test. NOERROR
  10:09:49.172 A db.lab.test. NOERROR
  10:09:55.173 A db.lab.test. NOERROR
  10:10:01.174 A db.lab.test. NOERROR
  10:10:07.173 A db.lab.test. NOERROR
  10:10:13.173 A db.lab.test. NOERROR
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`).

### (마) 첫 조회 뒤 `Security.setProperty`

```bash
bash docs/notes/dns/lab/lab.sh ttl 5 --late-security-ttl=5
```

```text
$ bash docs/notes/dns/lab/lab.sh ttl 5 --late-security-ttl=5
  (회차 1, 2026-12-27T10:11:56Z)
[10:11:59] 자바 시작: 1초마다 db.lab.test 조회, 45초. 레코드 TTL 5초. JVM
    프로그램 --late-security-ttl=5
[10:12:10] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=5 soattl=3600 min=30
    new=없음 (일련번호 14)
JVM 캐시 정책: 성공 30초 · 실패 10초 · stale 0초 (-1은 영원히)
10:12:00   0.0s  172.29.53.10         (5 ms)
첫 조회 뒤 Security.setProperty(ttl=5) → 보안 속성 5 · 정책 성공 30초
10:12:01   1.0s  172.29.53.10         (0 ms)
10:12:02   2.0s  172.29.53.10         (0 ms)
10:12:03   3.0s  172.29.53.10         (0 ms)
10:12:04   4.0s  172.29.53.10         (0 ms)
10:12:05   5.0s  172.29.53.10         (0 ms)
10:12:06   6.0s  172.29.53.10         (0 ms)
10:12:07   7.0s  172.29.53.10         (0 ms)
10:12:08   8.0s  172.29.53.10         (0 ms)
10:12:09   9.0s  172.29.53.10         (0 ms)
10:12:10  10.0s  172.29.53.10         (0 ms)
10:12:11  11.0s  172.29.53.10         (0 ms)
10:12:12  12.0s  172.29.53.10         (0 ms)
10:12:13  13.0s  172.29.53.10         (0 ms)
10:12:14  14.0s  172.29.53.10         (0 ms)
10:12:15  15.0s  172.29.53.10         (0 ms)
10:12:16  16.0s  172.29.53.10         (0 ms)
10:12:17  17.0s  172.29.53.10         (0 ms)
10:12:18  18.0s  172.29.53.10         (0 ms)
10:12:19  19.0s  172.29.53.10         (0 ms)
10:12:20  20.0s  172.29.53.10         (0 ms)
10:12:21  21.0s  172.29.53.10         (0 ms)
10:12:22  22.0s  172.29.53.10         (0 ms)
10:12:23  23.0s  172.29.53.10         (0 ms)
10:12:24  24.0s  172.29.53.10         (0 ms)
10:12:25  25.0s  172.29.53.10         (0 ms)
10:12:26  26.0s  172.29.53.10         (0 ms)
10:12:27  27.0s  172.29.53.10         (0 ms)
10:12:28  28.0s  172.29.53.10         (0 ms)
10:12:29  29.0s  172.29.53.10         (0 ms)
10:12:30  30.0s  172.29.53.10         (0 ms)
10:12:31  31.0s  172.29.53.11         (4 ms)
10:12:32  32.0s  172.29.53.11         (0 ms)
10:12:33  33.0s  172.29.53.11         (0 ms)
10:12:34  34.0s  172.29.53.11         (0 ms)
10:12:35  35.0s  172.29.53.11         (0 ms)
10:12:36  36.0s  172.29.53.11         (0 ms)
10:12:37  37.0s  172.29.53.11         (0 ms)
10:12:38  38.0s  172.29.53.11         (0 ms)
10:12:39  39.0s  172.29.53.11         (0 ms)
10:12:40  40.0s  172.29.53.11         (0 ms)
10:12:41  41.0s  172.29.53.11         (0 ms)
10:12:42  42.0s  172.29.53.11         (0 ms)
10:12:43  43.0s  172.29.53.11         (0 ms)
10:12:44  44.0s  172.29.53.11         (0 ms)
10:12:45  45.0s  172.29.53.11         (0 ms)
--- 리졸버(dns-lab-res)가 받은 질의 수: db.lab.test
  2 A NOERROR
  2 AAAA NOERROR
--- 권한 서버(dns-lab-auth)가 받은 질의 (시각 · 종류 · 결과)
  10:12:00.236 AAAA db.lab.test. NOERROR
  10:12:00.236 A db.lab.test. NOERROR
  10:12:31.237 A db.lab.test. NOERROR
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`). 3회차는 줄 순서만 바뀌었다(질의 로그에서 거의 같은 시각에 찍힌 A · AAAA).

### JVM 캐시 0 · 레코드 TTL 30초 (2-1절)

```bash
bash docs/notes/dns/lab/lab.sh ttl 30 --security-ttl=0
```

```text
$ bash docs/notes/dns/lab/lab.sh ttl 30 --security-ttl=0
  (회차 1, 2026-12-27T08:25:32Z)
[08:25:35] 자바 시작: 1초마다 db.lab.test 조회, 45초. 레코드 TTL 30초. JVM
    프로그램 --security-ttl=0
[08:25:46] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=30 soattl=3600 min=30
    new=없음 (일련번호 30)
JVM 캐시 정책: 성공 0초 · 실패 10초 · stale 0초 (-1은 영원히)
08:25:36   0.0s  172.29.53.10         (5 ms)
08:25:37   1.0s  172.29.53.10         (2 ms)
08:25:38   2.0s  172.29.53.10         (1 ms)
08:25:39   3.0s  172.29.53.10         (1 ms)
08:25:40   4.0s  172.29.53.10         (1 ms)
08:25:41   5.0s  172.29.53.10         (1 ms)
08:25:42   6.0s  172.29.53.10         (3 ms)
08:25:43   7.0s  172.29.53.10         (2 ms)
08:25:44   8.0s  172.29.53.10         (2 ms)
08:25:45   9.0s  172.29.53.10         (1 ms)
08:25:46  10.0s  172.29.53.10         (1 ms)
08:25:47  11.0s  172.29.53.10         (1 ms)
08:25:48  12.0s  172.29.53.10         (1 ms)
08:25:49  13.0s  172.29.53.10         (1 ms)
08:25:50  14.0s  172.29.53.10         (1 ms)
08:25:51  15.0s  172.29.53.10         (1 ms)
08:25:52  16.0s  172.29.53.10         (1 ms)
08:25:53  17.0s  172.29.53.10         (2 ms)
08:25:54  18.0s  172.29.53.10         (1 ms)
08:25:55  19.0s  172.29.53.10         (1 ms)
08:25:56  20.0s  172.29.53.10         (1 ms)
08:25:57  21.0s  172.29.53.10         (1 ms)
08:25:58  22.0s  172.29.53.10         (1 ms)
08:25:59  23.0s  172.29.53.10         (1 ms)
08:26:00  24.0s  172.29.53.10         (1 ms)
08:26:01  25.0s  172.29.53.10         (1 ms)
08:26:02  26.0s  172.29.53.10         (2 ms)
08:26:03  27.0s  172.29.53.10         (2 ms)
08:26:04  28.0s  172.29.53.10         (1 ms)
08:26:05  29.0s  172.29.53.10         (1 ms)
08:26:06  30.0s  172.29.53.10         (1 ms)
08:26:07  31.0s  172.29.53.11         (2 ms)
08:26:08  32.0s  172.29.53.11         (2 ms)
08:26:09  33.0s  172.29.53.11         (2 ms)
08:26:10  34.0s  172.29.53.11         (1 ms)
08:26:11  35.0s  172.29.53.11         (3 ms)
08:26:12  36.0s  172.29.53.11         (3 ms)
08:26:13  37.0s  172.29.53.11         (2 ms)
08:26:14  38.0s  172.29.53.11         (5 ms)
08:26:15  39.0s  172.29.53.11         (1 ms)
08:26:16  40.0s  172.29.53.11         (3 ms)
08:26:17  41.0s  172.29.53.11         (2 ms)
08:26:18  42.0s  172.29.53.11         (1 ms)
08:26:19  43.0s  172.29.53.11         (1 ms)
08:26:20  44.0s  172.29.53.11         (1 ms)
08:26:21  45.0s  172.29.53.11         (1 ms)
--- 리졸버(dns-lab-res)가 받은 질의 수: db.lab.test
  46 A NOERROR
  46 AAAA NOERROR
--- 권한 서버(dns-lab-auth)가 받은 질의 (시각 · 종류 · 결과)
  08:25:36.530 AAAA db.lab.test. NOERROR
  08:25:36.530 A db.lab.test. NOERROR
  08:26:07.529 A db.lab.test. NOERROR
```

회차 비교(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 1회차와 `diff`, `-`는 1회차 · `+`는 그 회차):

```text
# 2회차
-HH:MM:SS  10.0s  172.29.53.10         (n ms)
+HH:MM:SS  10.0s  172.29.53.10         (0 ms)
```

3회차: 줄 순서만 바뀌었다(질의 로그에서 거의 같은 시각에 찍힌 A · AAAA).

## ② stale — 리졸버가 죽으면

concept 1-2절. JVM 캐시 2초. 5.0초 줄이 찍히면 리졸버 컨테이너를 `docker stop`하고, 끝나면 다시 띄운다. 조회 하나가 오래 걸리면 다음 조회가 밀려서, 둘째 열(예정 시각)과 첫째 열(실제로 끝난 시각)이 벌어진다.

### stale 없음

```bash
bash docs/notes/dns/lab/lab.sh stale --security-ttl=2
```

```text
$ bash docs/notes/dns/lab/lab.sh stale --security-ttl=2
  (회차 1, 2026-12-27T08:59:25Z)
[08:59:29] 자바 시작: 1초마다 db.lab.test 조회, 30초. JVM  프로그램
    --security-ttl=2
[08:59:35] 리졸버(dns-lab-res)를 멈췄다
JVM 캐시 정책: 성공 2초 · 실패 10초 · stale 0초 (-1은 영원히)
08:59:30   0.0s  172.29.53.10         (7 ms)
08:59:31   1.0s  172.29.53.10         (0 ms)
08:59:32   2.0s  172.29.53.10         (0 ms)
08:59:33   3.0s  172.29.53.10         (3 ms)
08:59:34   4.0s  172.29.53.10         (0 ms)
08:59:35   5.0s  172.29.53.10         (0 ms)
08:59:44   6.0s  UnknownHostException (8005 ms)
08:59:44   7.0s  UnknownHostException (0 ms)
08:59:44   8.0s  UnknownHostException (0 ms)
08:59:44   9.0s  UnknownHostException (0 ms)
08:59:44  10.0s  UnknownHostException (0 ms)
08:59:44  11.0s  UnknownHostException (0 ms)
08:59:44  12.0s  UnknownHostException (0 ms)
08:59:44  13.0s  UnknownHostException (0 ms)
08:59:44  14.0s  UnknownHostException (0 ms)
08:59:45  15.0s  UnknownHostException (0 ms)
08:59:46  16.0s  UnknownHostException (0 ms)
08:59:47  17.0s  UnknownHostException (0 ms)
08:59:48  18.0s  UnknownHostException (0 ms)
08:59:49  19.0s  UnknownHostException (0 ms)
08:59:50  20.0s  UnknownHostException (0 ms)
08:59:51  21.0s  UnknownHostException (0 ms)
08:59:52  22.0s  UnknownHostException (0 ms)
08:59:53  23.0s  UnknownHostException (0 ms)
08:59:54  24.0s  UnknownHostException (0 ms)
09:00:03  25.0s  UnknownHostException (8006 ms)
09:00:03  26.0s  UnknownHostException (0 ms)
09:00:03  27.0s  UnknownHostException (0 ms)
09:00:03  28.0s  UnknownHostException (0 ms)
09:00:03  29.0s  UnknownHostException (0 ms)
09:00:03  30.0s  UnknownHostException (0 ms)
[09:00:03] 리졸버를 다시 띄웠다
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`).

### stale 60초

```bash
bash docs/notes/dns/lab/lab.sh stale --security-ttl=2 --security-stale=60
```

```text
$ bash docs/notes/dns/lab/lab.sh stale --security-ttl=2 --security-stale=60
  (회차 1, 2026-12-27T09:01:19Z)
[09:01:22] 자바 시작: 1초마다 db.lab.test 조회, 30초. JVM  프로그램
    --security-ttl=2 --security-stale=60
[09:01:28] 리졸버(dns-lab-res)를 멈췄다
JVM 캐시 정책: 성공 2초 · 실패 10초 · stale 60초 (-1은 영원히)
09:01:23   0.0s  172.29.53.10         (5 ms)
09:01:24   1.0s  172.29.53.10         (0 ms)
09:01:25   2.0s  172.29.53.10         (0 ms)
09:01:26   3.0s  172.29.53.10         (3 ms)
09:01:27   4.0s  172.29.53.10         (0 ms)
09:01:28   5.0s  172.29.53.10         (1 ms)
09:01:29   6.0s  172.29.53.10         (0 ms)
09:01:30   7.0s  172.29.53.10         (0 ms)
09:01:39   8.0s  172.29.53.10         (8005 ms)
09:01:47   9.0s  172.29.53.10         (8004 ms)
09:01:55  10.0s  172.29.53.10         (8003 ms)
09:02:03  11.0s  172.29.53.10         (8005 ms)
09:02:11  12.0s  172.29.53.10         (8004 ms)
09:02:19  13.0s  172.29.53.10         (8006 ms)
09:02:27  14.0s  172.29.53.10         (8004 ms)
09:02:35  15.0s  172.29.53.10         (8004 ms)
09:02:43  16.0s  UnknownHostException (8006 ms)
09:02:43  17.0s  UnknownHostException (0 ms)
09:02:43  18.0s  UnknownHostException (0 ms)
09:02:43  19.0s  UnknownHostException (0 ms)
09:02:43  20.0s  UnknownHostException (0 ms)
09:02:43  21.0s  UnknownHostException (0 ms)
09:02:43  22.0s  UnknownHostException (0 ms)
09:02:43  23.0s  UnknownHostException (0 ms)
09:02:43  24.0s  UnknownHostException (0 ms)
09:02:43  25.0s  UnknownHostException (0 ms)
09:02:43  26.0s  UnknownHostException (0 ms)
09:02:43  27.0s  UnknownHostException (0 ms)
09:02:43  28.0s  UnknownHostException (0 ms)
09:02:43  29.0s  UnknownHostException (0 ms)
09:02:43  30.0s  UnknownHostException (0 ms)
[09:02:43] 리졸버를 다시 띄웠다
```

회차 비교(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 1회차와 `diff`, `-`는 1회차 · `+`는 그 회차):

```text
# 2회차
-HH:MM:SS   5.0s  172.29.53.10         (n ms)
-HH:MM:SS   6.0s  172.29.53.10         (0 ms)
-HH:MM:SS   7.0s  172.29.53.10         (0 ms)
+HH:MM:SS   5.0s  172.29.53.10         (0 ms)
+HH:MM:SS   6.0s  172.29.53.10         (8000대 ms)
+HH:MM:SS   7.0s  172.29.53.10         (8000대 ms)
-HH:MM:SS  14.0s  172.29.53.10         (8000대 ms)
-HH:MM:SS  15.0s  172.29.53.10         (8000대 ms)
-HH:MM:SS  16.0s  UnknownHostException (8000대 ms)
+HH:MM:SS  14.0s  UnknownHostException (8000대 ms)
+HH:MM:SS  15.0s  UnknownHostException (0 ms)
+HH:MM:SS  16.0s  UnknownHostException (0 ms)
```

```text
# 3회차
-HH:MM:SS   5.0s  172.29.53.10         (n ms)
-HH:MM:SS   6.0s  172.29.53.10         (0 ms)
-HH:MM:SS   7.0s  172.29.53.10         (0 ms)
+HH:MM:SS   5.0s  172.29.53.10         (0 ms)
+HH:MM:SS   6.0s  172.29.53.10         (8000대 ms)
+HH:MM:SS   7.0s  172.29.53.10         (8000대 ms)
-HH:MM:SS  14.0s  172.29.53.10         (8000대 ms)
-HH:MM:SS  15.0s  172.29.53.10         (8000대 ms)
-HH:MM:SS  16.0s  UnknownHostException (8000대 ms)
+HH:MM:SS  14.0s  UnknownHostException (8000대 ms)
+HH:MM:SS  15.0s  UnknownHostException (0 ms)
+HH:MM:SS  16.0s  UnknownHostException (0 ms)
```

### slow — 8초는 어디서 오나

리졸버를 멈추고, 앱과 같은 네트워크의 컨테이너에서 `getent ahosts db.lab.test`를 두 번씩 잰다. 둘째 컨테이너는 `--dns-opt attempts:1`로 glibc의 재시도를 끈다.

```bash
bash docs/notes/dns/lab/lab.sh slow
```

```text
$ bash docs/notes/dns/lab/lab.sh slow   (회차 1, 2026-12-27T10:08:02Z)
[10:08:03] 리졸버(dns-lab-res)를 멈췄다
===== --dns 172.29.53.54 (옵션 없음)
nameserver 127.0.0.11
options ndots:0
getent ahosts db.lab.test  rc=2  8011 ms
getent ahosts db.lab.test  rc=2  8011 ms
===== --dns 172.29.53.54 --dns-opt attempts:1
nameserver 127.0.0.11
options attempts:1 ndots:0
getent ahosts db.lab.test  rc=2  4013 ms
getent ahosts db.lab.test  rc=2  4012 ms
[10:08:28] 리졸버를 다시 띄웠다
```

회차 비교(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 1회차와 `diff`, `-`는 1회차 · `+`는 그 회차):

```text
# 2회차
-getent ahosts db.lab.test  rc=2  8011 ms
-getent ahosts db.lab.test  rc=2  8011 ms
+getent ahosts db.lab.test  rc=2  8013 ms
+getent ahosts db.lab.test  rc=2  8015 ms
-getent ahosts db.lab.test  rc=2  4013 ms
-getent ahosts db.lab.test  rc=2  4012 ms
+getent ahosts db.lab.test  rc=2  4010 ms
+getent ahosts db.lab.test  rc=2  4010 ms
```

```text
# 3회차
-getent ahosts db.lab.test  rc=2  8011 ms
-getent ahosts db.lab.test  rc=2  8011 ms
+getent ahosts db.lab.test  rc=2  8014 ms
+getent ahosts db.lab.test  rc=2  8019 ms
-getent ahosts db.lab.test  rc=2  4013 ms
+getent ahosts db.lab.test  rc=2  4011 ms
```

## ③ dig — 층마다 묻기

concept 2-2절. 리졸버를 다시 띄운 뒤 권한 서버 → 리졸버 → (2초 뒤) 리졸버 → CNAME → AAAA → 없는 이름 순서로 묻는다. 빈 줄과 `WHEN` · `MSG SIZE` 줄은 스크립트가 지웠다.

```bash
bash docs/notes/dns/lab/lab.sh dig
```

```text
$ bash docs/notes/dns/lab/lab.sh dig   (회차 1, 2026-12-27T08:38:43Z)
===== dig @127.0.0.1 -p 18420 db.lab.test
; <<>> DiG 9.10.6 <<>> @127.0.0.1 -p 18420 db.lab.test
; (1 server found)
;; global options: +cmd
;; Got answer:
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 27329
;; flags: qr aa rd; QUERY: 1, ANSWER: 1, AUTHORITY: 1, ADDITIONAL: 1
;; WARNING: recursion requested but not available
;; OPT PSEUDOSECTION:
; EDNS: version: 0, flags:; udp: 4096
;; QUESTION SECTION:
;db.lab.test.                   IN      A
;; ANSWER SECTION:
db.lab.test.            5       IN      A       172.29.53.10
;; AUTHORITY SECTION:
lab.test.               3600    IN      NS      ns.lab.test.
;; Query time: 1 msec
;; SERVER: 127.0.0.1#18420(127.0.0.1)
===== dig @127.0.0.1 -p 18421 db.lab.test
; <<>> DiG 9.10.6 <<>> @127.0.0.1 -p 18421 db.lab.test
; (1 server found)
;; global options: +cmd
;; Got answer:
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 8957
;; flags: qr aa rd; QUERY: 1, ANSWER: 1, AUTHORITY: 1, ADDITIONAL: 1
;; WARNING: recursion requested but not available
;; OPT PSEUDOSECTION:
; EDNS: version: 0, flags:; udp: 4096
;; QUESTION SECTION:
;db.lab.test.                   IN      A
;; ANSWER SECTION:
db.lab.test.            5       IN      A       172.29.53.10
;; AUTHORITY SECTION:
lab.test.               5       IN      NS      ns.lab.test.
;; Query time: 1 msec
;; SERVER: 127.0.0.1#18421(127.0.0.1)
===== dig @127.0.0.1 -p 18421 db.lab.test
; <<>> DiG 9.10.6 <<>> @127.0.0.1 -p 18421 db.lab.test
; (1 server found)
;; global options: +cmd
;; Got answer:
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 40569
;; flags: qr aa rd; QUERY: 1, ANSWER: 1, AUTHORITY: 1, ADDITIONAL: 1
;; WARNING: recursion requested but not available
;; OPT PSEUDOSECTION:
; EDNS: version: 0, flags:; udp: 4096
;; QUESTION SECTION:
;db.lab.test.                   IN      A
;; ANSWER SECTION:
db.lab.test.            3       IN      A       172.29.53.10
;; AUTHORITY SECTION:
lab.test.               3       IN      NS      ns.lab.test.
;; Query time: 1 msec
;; SERVER: 127.0.0.1#18421(127.0.0.1)
===== dig @127.0.0.1 -p 18420 api.lab.test
; <<>> DiG 9.10.6 <<>> @127.0.0.1 -p 18420 api.lab.test
; (1 server found)
;; global options: +cmd
;; Got answer:
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 9145
;; flags: qr aa rd; QUERY: 1, ANSWER: 2, AUTHORITY: 1, ADDITIONAL: 1
;; WARNING: recursion requested but not available
;; OPT PSEUDOSECTION:
; EDNS: version: 0, flags:; udp: 4096
;; QUESTION SECTION:
;api.lab.test.                  IN      A
;; ANSWER SECTION:
api.lab.test.           5       IN      CNAME   db.lab.test.
db.lab.test.            5       IN      A       172.29.53.10
;; AUTHORITY SECTION:
lab.test.               3600    IN      NS      ns.lab.test.
;; Query time: 0 msec
;; SERVER: 127.0.0.1#18420(127.0.0.1)
===== dig @127.0.0.1 -p 18420 AAAA db.lab.test
; <<>> DiG 9.10.6 <<>> @127.0.0.1 -p 18420 AAAA db.lab.test
; (1 server found)
;; global options: +cmd
;; Got answer:
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 5736
;; flags: qr aa rd; QUERY: 1, ANSWER: 0, AUTHORITY: 1, ADDITIONAL: 1
;; WARNING: recursion requested but not available
;; OPT PSEUDOSECTION:
; EDNS: version: 0, flags:; udp: 4096
;; QUESTION SECTION:
;db.lab.test.                   IN      AAAA
;; AUTHORITY SECTION:
lab.test.               3600    IN      SOA     ns.lab.test. admin.lab.test.
    52 60 60 3600 30
;; Query time: 1 msec
;; SERVER: 127.0.0.1#18420(127.0.0.1)
===== dig @127.0.0.1 -p 18420 nope.lab.test
; <<>> DiG 9.10.6 <<>> @127.0.0.1 -p 18420 nope.lab.test
; (1 server found)
;; global options: +cmd
;; Got answer:
;; ->>HEADER<<- opcode: QUERY, status: NXDOMAIN, id: 42057
;; flags: qr aa rd; QUERY: 1, ANSWER: 0, AUTHORITY: 1, ADDITIONAL: 1
;; WARNING: recursion requested but not available
;; OPT PSEUDOSECTION:
; EDNS: version: 0, flags:; udp: 4096
;; QUESTION SECTION:
;nope.lab.test.                 IN      A
;; AUTHORITY SECTION:
lab.test.               3600    IN      SOA     ns.lab.test. admin.lab.test.
    52 60 60 3600 30
;; Query time: 0 msec
;; SERVER: 127.0.0.1#18420(127.0.0.1)
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`).

## ④ docker — 컨테이너 안의 resolv.conf

concept 2-3절. 기본 bridge에서는 이름을 묻지 않는다(바깥 DNS로 나가지 않게).

```bash
bash docs/notes/dns/lab/lab.sh docker
```

```text
$ bash docs/notes/dns/lab/lab.sh docker   (회차 1, 2026-12-27T08:39:04Z)
===== 사용자 정의 네트워크(dns-lab-net) + --dns 172.29.53.54
--- /etc/resolv.conf
# Generated by Docker Engine.
# This file can be edited; Docker Engine will not make further changes once it
# has been modified.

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
===== 기본 bridge 네트워크(--network 없음) — 이름은 묻지 않는다(바깥 DNS로
    간다)
--- /etc/resolv.conf
nameserver 0.250.250.200
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`).

## ⑤ pool — 연결은 IP에 붙는다

concept 3 · 3-1절. 백엔드 A · B를 새로 띄우고, 4초 칸이 찍히면 `db`를 .11로 바꾼다. `kill` · `cut`은 19초 칸이 찍히면 A를 죽이거나 뗀다. 끝나면 A를 다시 띄운다. 줄의 첫 시각은 그 칸이 끝난 뒤 첫 요청 때 찍은 것이라 1초 간격이 고르지 않다.

### http — JDK HttpClient

```bash
bash docs/notes/dns/lab/lab.sh pool http
```

```text
$ bash docs/notes/dns/lab/lab.sh pool http   (회차 1, 2026-12-27T08:40:20Z)
[08:40:24] 자바 시작: 0.2초마다 db.lab.test:8000에 GET (http, HttpPool.java
    --interval=200 --seconds=40)
[08:40:31] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=5 soattl=3600 min=30
    new=없음 (일련번호 59)
HttpClient 하나 · 간격 200ms · 40초 · JVM DNS 캐시 1초
08:40:27   0s  A×6 (손님 포트 43366)
08:40:28   1s  A×4 (손님 포트 43366)
08:40:29   2s  A×5 (손님 포트 43366)
08:40:30   3s  A×5 (손님 포트 43366)
08:40:31   4s  A×5 (손님 포트 43366)
08:40:32   5s  A×5 B×1 (손님 포트 34004,43366)
08:40:33   6s  B×4 (손님 포트 34004)
08:40:34   7s  B×5 (손님 포트 34004)
08:40:35   8s  B×5 (손님 포트 34004)
08:40:36   9s  B×5 (손님 포트 34004)
08:40:37  10s  B×5 (손님 포트 34004)
08:40:38  11s  B×6 (손님 포트 34004)
08:40:39  12s  B×4 (손님 포트 34004)
08:40:40  13s  B×5 (손님 포트 34004)
08:40:41  14s  B×5 (손님 포트 34004)
08:40:42  15s  B×5 (손님 포트 34004)
08:40:43  16s  B×5 (손님 포트 34004)
08:40:44  17s  B×6 (손님 포트 34004)
08:40:45  18s  B×4 (손님 포트 34004)
08:40:46  19s  B×5 (손님 포트 34004)
08:40:47  20s  B×5 (손님 포트 34004)
08:40:48  21s  B×5 (손님 포트 34004)
08:40:49  22s  B×5 (손님 포트 34004)
08:40:50  23s  B×6 (손님 포트 34004)
08:40:51  24s  B×4 (손님 포트 34004)
08:40:52  25s  B×5 (손님 포트 34004)
08:40:53  26s  B×6 (손님 포트 34004)
08:40:54  27s  B×4 (손님 포트 34004)
08:40:55  28s  B×5 (손님 포트 34004)
08:40:56  29s  B×5 (손님 포트 34004)
08:40:57  30s  B×5 (손님 포트 34004)
08:40:58  31s  B×5 (손님 포트 34004)
08:40:59  32s  B×5 (손님 포트 34004)
08:41:00  33s  B×5 (손님 포트 34004)
08:41:01  34s  B×5 (손님 포트 34004)
08:41:02  35s  B×5 (손님 포트 34004)
08:41:03  36s  B×5 (손님 포트 34004)
08:41:04  37s  B×6 (손님 포트 34004)
08:41:05  38s  B×4 (손님 포트 34004)
08:41:06  39s  B×5 (손님 포트 34004)
```

회차 비교(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 1회차와 `diff`, `-`는 1회차 · `+`는 그 회차):

```text
# 3회차
-HH:MM:SS   5s  A×n B×n (손님 포트 P)
-HH:MM:SS   6s  B×n (손님 포트 P)
-HH:MM:SS   7s  B×n (손님 포트 P)
-HH:MM:SS   8s  B×n (손님 포트 P)
-HH:MM:SS   9s  B×n (손님 포트 P)
-HH:MM:SS  10s  B×n (손님 포트 P)
-HH:MM:SS  11s  B×n (손님 포트 P)
+HH:MM:SS   5s  A×n (손님 포트 P)
+HH:MM:SS   6s  A×n (손님 포트 P)
+HH:MM:SS   7s  A×n (손님 포트 P)
+HH:MM:SS   8s  A×n (손님 포트 P)
+HH:MM:SS   9s  A×n (손님 포트 P)
+HH:MM:SS  10s  A×n (손님 포트 P)
+HH:MM:SS  11s  A×n B×n (손님 포트 P)
```

### keep — DB 풀 흉내, 아무 일 없음

```bash
bash docs/notes/dns/lab/lab.sh pool keep
```

```text
$ bash docs/notes/dns/lab/lab.sh pool keep   (회차 1, 2026-12-27T08:42:40Z)
[08:42:44] 자바 시작: 0.2초마다 db.lab.test:8000에 GET (keep, DbPool.java
    --interval=200 --seconds=40)
[08:42:51] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=5 soattl=3600 min=30
    new=없음 (일련번호 65)
연결 2개 · 간격 200ms · 40초 · 타임아웃 없음 · 수명 없음 · JVM DNS 캐시 1초
08:42:46   0s  A×5 (손님 포트 50042,50054)
08:42:48   1s  A×6 (손님 포트 50042,50054)
08:42:49   2s  A×5 (손님 포트 50042,50054)
08:42:49   3s  A×4 (손님 포트 50042,50054)
08:42:50   4s  A×5 (손님 포트 50042,50054)
08:42:52   5s  A×6 (손님 포트 50042,50054)
08:42:52   6s  A×4 (손님 포트 50042,50054)
08:42:54   7s  A×6 (손님 포트 50042,50054)
08:42:54   8s  A×4 (손님 포트 50042,50054)
08:42:56   9s  A×6 (손님 포트 50042,50054)
08:42:56  10s  A×4 (손님 포트 50042,50054)
08:42:57  11s  A×5 (손님 포트 50042,50054)
08:42:58  12s  A×5 (손님 포트 50042,50054)
08:42:59  13s  A×5 (손님 포트 50042,50054)
08:43:01  14s  A×6 (손님 포트 50042,50054)
08:43:01  15s  A×4 (손님 포트 50042,50054)
08:43:02  16s  A×5 (손님 포트 50042,50054)
08:43:03  17s  A×5 (손님 포트 50042,50054)
08:43:04  18s  A×5 (손님 포트 50042,50054)
08:43:05  19s  A×5 (손님 포트 50042,50054)
08:43:07  20s  A×6 (손님 포트 50042,50054)
08:43:07  21s  A×4 (손님 포트 50042,50054)
08:43:08  22s  A×5 (손님 포트 50042,50054)
08:43:10  23s  A×6 (손님 포트 50042,50054)
08:43:11  24s  A×5 (손님 포트 50042,50054)
08:43:11  25s  A×4 (손님 포트 50042,50054)
08:43:12  26s  A×5 (손님 포트 50042,50054)
08:43:13  27s  A×5 (손님 포트 50042,50054)
08:43:14  28s  A×5 (손님 포트 50042,50054)
08:43:15  29s  A×5 (손님 포트 50042,50054)
08:43:16  30s  A×5 (손님 포트 50042,50054)
08:43:17  31s  A×5 (손님 포트 50042,50054)
08:43:18  32s  A×5 (손님 포트 50042,50054)
08:43:19  33s  A×5 (손님 포트 50042,50054)
08:43:20  34s  A×5 (손님 포트 50042,50054)
08:43:21  35s  A×5 (손님 포트 50042,50054)
08:43:22  36s  A×5 (손님 포트 50042,50054)
08:43:23  37s  A×5 (손님 포트 50042,50054)
08:43:24  38s  A×5 (손님 포트 50042,50054)
08:43:25  39s  A×5 (손님 포트 50042,50054)
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`).

### life — 연결 수명 10초

```bash
bash docs/notes/dns/lab/lab.sh pool life
```

```text
$ bash docs/notes/dns/lab/lab.sh pool life   (회차 1, 2026-12-27T08:44:58Z)
[08:45:02] 자바 시작: 0.2초마다 db.lab.test:8000에 GET (life, DbPool.java
    --interval=200 --seconds=40 --max-life=10)
[08:45:09] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=5 soattl=3600 min=30
    new=없음 (일련번호 71)
연결 2개 · 간격 200ms · 40초 · 타임아웃 없음 · 수명 10초 · JVM DNS 캐시 1초
08:45:04   0s  A×6 (손님 포트 43202,43214)
08:45:05   1s  A×4 (손님 포트 43202,43214)
08:45:06   2s  A×5 (손님 포트 43202,43214)
08:45:07   3s  A×5 (손님 포트 43202,43214)
08:45:08   4s  A×6 (손님 포트 43202,43214)
08:45:09   5s  A×4 (손님 포트 43202,43214)
08:45:10   6s  A×5 (손님 포트 43202,43214)
08:45:11   7s  A×6 (손님 포트 43202,43214)
08:45:12   8s  A×4 (손님 포트 43202,43214)
08:45:13   9s  A×5 (손님 포트 43202,43214)
08:45:14  10s  A×2 B×3 (손님 포트 32926,32942,43202,43214)
08:45:15  11s  B×6 (손님 포트 32926,32942)
08:45:16  12s  B×5 (손님 포트 32926,32942)
08:45:17  13s  B×5 (손님 포트 32926,32942)
08:45:18  14s  B×5 (손님 포트 32926,32942)
08:45:19  15s  B×4 (손님 포트 32926,32942)
08:45:20  16s  B×6 (손님 포트 32926,32942)
08:45:21  17s  B×4 (손님 포트 32926,32942)
08:45:22  18s  B×5 (손님 포트 32926,32942)
08:45:23  19s  B×6 (손님 포트 32926,32942)
08:45:24  20s  B×5 (손님 포트 32926,32942,36354,36368)
08:45:25  21s  B×4 (손님 포트 36354,36368)
08:45:26  22s  B×5 (손님 포트 36354,36368)
08:45:27  23s  B×6 (손님 포트 36354,36368)
08:45:28  24s  B×4 (손님 포트 36354,36368)
08:45:29  25s  B×5 (손님 포트 36354,36368)
08:45:30  26s  B×6 (손님 포트 36354,36368)
08:45:31  27s  B×4 (손님 포트 36354,36368)
08:45:32  28s  B×5 (손님 포트 36354,36368)
08:45:33  29s  B×5 (손님 포트 36354,36368)
08:45:34  30s  B×5 (손님 포트 36354,36368)
08:45:35  31s  B×6 (손님 포트 55130,55142)
08:45:36  32s  B×4 (손님 포트 55130,55142)
08:45:37  33s  B×6 (손님 포트 55130,55142)
08:45:38  34s  B×4 (손님 포트 55130,55142)
08:45:39  35s  B×5 (손님 포트 55130,55142)
08:45:40  36s  B×5 (손님 포트 55130,55142)
08:45:41  37s  B×6 (손님 포트 55130,55142)
08:45:42  38s  B×4 (손님 포트 55130,55142)
08:45:43  39s  B×5 (손님 포트 55130,55142)
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`).

### kill — A를 docker kill

```bash
bash docs/notes/dns/lab/lab.sh pool kill
```

```text
$ bash docs/notes/dns/lab/lab.sh pool kill   (회차 1, 2026-12-27T08:47:16Z)
[08:47:20] 자바 시작: 0.2초마다 db.lab.test:8000에 GET (kill, DbPool.java
    --interval=200 --seconds=40)
[08:47:26] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=5 soattl=3600 min=30
    new=없음 (일련번호 77)
[08:47:41] A(dns-lab-a)를 docker kill로 죽였다
연결 2개 · 간격 200ms · 40초 · 타임아웃 없음 · 수명 없음 · JVM DNS 캐시 1초
08:47:22   0s  A×5 (손님 포트 36284,36294)
08:47:23   1s  A×5 (손님 포트 36284,36294)
08:47:24   2s  A×5 (손님 포트 36284,36294)
08:47:25   3s  A×6 (손님 포트 36284,36294)
08:47:26   4s  A×5 (손님 포트 36284,36294)
08:47:27   5s  A×4 (손님 포트 36284,36294)
08:47:28   6s  A×5 (손님 포트 36284,36294)
08:47:29   7s  A×5 (손님 포트 36284,36294)
08:47:30   8s  A×6 (손님 포트 36284,36294)
08:47:31   9s  A×5 (손님 포트 36284,36294)
08:47:32  10s  A×4 (손님 포트 36284,36294)
08:47:33  11s  A×6 (손님 포트 36284,36294)
08:47:34  12s  A×4 (손님 포트 36284,36294)
08:47:35  13s  A×5 (손님 포트 36284,36294)
08:47:36  14s  A×5 (손님 포트 36284,36294)
08:47:37  15s  A×5 (손님 포트 36284,36294)
08:47:38  16s  A×5 (손님 포트 36284,36294)
08:47:39  17s  A×5 (손님 포트 36284,36294)
08:47:40  18s  A×5 (손님 포트 36284,36294)
08:47:41  19s  A×5 (손님 포트 36284,36294)
08:47:42  20s  A×1 B×2 (손님 포트 36284,37824,37840) 오류
    [IOException(연결이 닫혔다) 0ms, IOException(연결이 닫혔다) 0ms]
08:47:43  21s  B×5 (손님 포트 37824,37840)
08:47:44  22s  B×5 (손님 포트 37824,37840)
08:47:45  23s  B×5 (손님 포트 37824,37840)
08:47:46  24s  B×5 (손님 포트 37824,37840)
08:47:47  25s  B×5 (손님 포트 37824,37840)
08:47:48  26s  B×5 (손님 포트 37824,37840)
08:47:49  27s  B×5 (손님 포트 37824,37840)
08:47:50  28s  B×5 (손님 포트 37824,37840)
08:47:51  29s  B×5 (손님 포트 37824,37840)
08:47:52  30s  B×5 (손님 포트 37824,37840)
08:47:53  31s  B×6 (손님 포트 37824,37840)
08:47:54  32s  B×4 (손님 포트 37824,37840)
08:47:55  33s  B×5 (손님 포트 37824,37840)
08:47:56  34s  B×5 (손님 포트 37824,37840)
08:47:57  35s  B×5 (손님 포트 37824,37840)
08:47:58  36s  B×5 (손님 포트 37824,37840)
08:47:59  37s  B×5 (손님 포트 37824,37840)
08:48:00  38s  B×5 (손님 포트 37824,37840)
08:48:01  39s  B×5 (손님 포트 37824,37840)
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`).

### cut — A를 네트워크에서 뗌, 읽기 타임아웃 2초

```bash
bash docs/notes/dns/lab/lab.sh pool cut
```

```text
$ bash docs/notes/dns/lab/lab.sh pool cut   (회차 1, 2026-12-27T08:49:33Z)
[08:49:37] 자바 시작: 0.2초마다 db.lab.test:8000에 GET (cut, DbPool.java
    --interval=200 --seconds=40 --timeout=2000)
[08:49:43] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=5 soattl=3600 min=30
    new=없음 (일련번호 83)
[08:49:58] A(dns-lab-a)를 네트워크에서 뗐다(패킷이 답 없이 사라진다)
연결 2개 · 간격 200ms · 40초 · 타임아웃 2000ms · 수명 없음 · JVM DNS 캐시
    1초
08:49:39   0s  A×5 (손님 포트 44922,44938)
08:49:40   1s  A×5 (손님 포트 44922,44938)
08:49:41   2s  A×5 (손님 포트 44922,44938)
08:49:42   3s  A×6 (손님 포트 44922,44938)
08:49:43   4s  A×5 (손님 포트 44922,44938)
08:49:44   5s  A×4 (손님 포트 44922,44938)
08:49:45   6s  A×6 (손님 포트 44922,44938)
08:49:46   7s  A×5 (손님 포트 44922,44938)
08:49:47   8s  A×5 (손님 포트 44922,44938)
08:49:48   9s  A×4 (손님 포트 44922,44938)
08:49:49  10s  A×6 (손님 포트 44922,44938)
08:49:50  11s  A×4 (손님 포트 44922,44938)
08:49:51  12s  A×5 (손님 포트 44922,44938)
08:49:52  13s  A×5 (손님 포트 44922,44938)
08:49:53  14s  A×6 (손님 포트 44922,44938)
08:49:54  15s  A×4 (손님 포트 44922,44938)
08:49:55  16s  A×6 (손님 포트 44922,44938)
08:49:56  17s  A×4 (손님 포트 44922,44938)
08:49:57  18s  A×5 (손님 포트 44922,44938)
08:49:58  19s  A×5 (손님 포트 44922,44938)
08:50:01  20s  A×2 (손님 포트 44922,44938) 오류 [SocketTimeoutException(Read
    timed out) 2005ms]
08:50:01  21s  
08:50:03  22s  오류 [SocketTimeoutException(Read timed out) 2003ms]
08:50:03  23s  
08:50:03  24s  B×1 (손님 포트 34240)
08:50:04  25s  B×5 (손님 포트 34240,34250)
08:50:05  26s  B×5 (손님 포트 34240,34250)
08:50:06  27s  B×5 (손님 포트 34240,34250)
08:50:07  28s  B×5 (손님 포트 34240,34250)
08:50:08  29s  B×5 (손님 포트 34240,34250)
08:50:09  30s  B×5 (손님 포트 34240,34250)
08:50:10  31s  B×5 (손님 포트 34240,34250)
08:50:11  32s  B×6 (손님 포트 34240,34250)
08:50:12  33s  B×4 (손님 포트 34240,34250)
08:50:13  34s  B×5 (손님 포트 34240,34250)
08:50:14  35s  B×5 (손님 포트 34240,34250)
08:50:15  36s  B×5 (손님 포트 34240,34250)
08:50:16  37s  B×5 (손님 포트 34240,34250)
08:50:17  38s  B×5 (손님 포트 34240,34250)
08:50:18  39s  B×5 (손님 포트 34240,34250)
```

회차 비교(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 1회차와 `diff`, `-`는 1회차 · `+`는 그 회차):

```text
# 2회차
-HH:MM:SS  20s  A×n (손님 포트 P) 오류 [SocketTimeoutException(Read timed
    out) 2005ms]
+HH:MM:SS  20s  A×n (손님 포트 P) 오류 [SocketTimeoutException(Read timed
    out) 2003ms]
-HH:MM:SS  22s  오류 [SocketTimeoutException(Read timed out) 2003ms]
+HH:MM:SS  22s  오류 [SocketTimeoutException(Read timed out) 2004ms]
```

```text
# 3회차
-HH:MM:SS  22s  오류 [SocketTimeoutException(Read timed out) 2003ms]
+HH:MM:SS  22s  오류 [SocketTimeoutException(Read timed out) 2004ms]
```

## ⑥ neg — 없는 이름의 캐시

concept 4절. `new.lab.test`를 지우고 리졸버를 다시 띄운 뒤 조회를 시작한다. 3.0초 줄이 찍히면 `new.lab.test`를 만든다. 첫 인자는 SOA 레코드 자신의 TTL(기본 3600), MINIMUM은 30으로 둔다. 끝나면 `new`를 지우고 SOA TTL을 3600으로 돌린다. `(0 ms)` 줄은 JVM 캐시에서 나온 답이다.

### SOA TTL 3600 (기본)

```bash
bash docs/notes/dns/lab/lab.sh neg
```

```text
$ bash docs/notes/dns/lab/lab.sh neg   (회차 1, 2026-12-27T08:51:51Z)
[08:51:54] 자바 시작: 1초마다 new.lab.test 조회, 45초. SOA TTL 3600초 · SOA
    최소 30초. JVM  프로그램 
[08:51:58] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=5 soattl=3600 min=30
    new=172.29.53.12 (일련번호 89)
JVM 캐시 정책: 성공 30초 · 실패 10초 · stale 0초 (-1은 영원히)
08:51:55   0.0s  UnknownHostException (4 ms)
08:51:56   1.0s  UnknownHostException (0 ms)
08:51:57   2.0s  UnknownHostException (0 ms)
08:51:58   3.0s  UnknownHostException (0 ms)
08:51:59   4.0s  UnknownHostException (0 ms)
08:52:00   5.0s  UnknownHostException (0 ms)
08:52:01   6.0s  UnknownHostException (0 ms)
08:52:02   7.0s  UnknownHostException (0 ms)
08:52:03   8.0s  UnknownHostException (0 ms)
08:52:04   9.0s  UnknownHostException (0 ms)
08:52:05  10.0s  UnknownHostException (0 ms)
08:52:06  11.0s  UnknownHostException (2 ms)
08:52:07  12.0s  UnknownHostException (0 ms)
08:52:08  13.0s  UnknownHostException (0 ms)
08:52:09  14.0s  UnknownHostException (0 ms)
08:52:10  15.0s  UnknownHostException (0 ms)
08:52:11  16.0s  UnknownHostException (0 ms)
08:52:12  17.0s  UnknownHostException (0 ms)
08:52:13  18.0s  UnknownHostException (0 ms)
08:52:14  19.0s  UnknownHostException (0 ms)
08:52:15  20.0s  UnknownHostException (0 ms)
08:52:16  21.0s  UnknownHostException (0 ms)
08:52:17  22.0s  UnknownHostException (1 ms)
08:52:18  23.0s  UnknownHostException (0 ms)
08:52:19  24.0s  UnknownHostException (0 ms)
08:52:20  25.0s  UnknownHostException (0 ms)
08:52:21  26.0s  UnknownHostException (0 ms)
08:52:22  27.0s  UnknownHostException (0 ms)
08:52:23  28.0s  UnknownHostException (0 ms)
08:52:24  29.0s  UnknownHostException (0 ms)
08:52:25  30.0s  UnknownHostException (0 ms)
08:52:26  31.0s  UnknownHostException (0 ms)
08:52:27  32.0s  UnknownHostException (0 ms)
08:52:28  33.0s  UnknownHostException (1 ms)
08:52:29  34.0s  UnknownHostException (0 ms)
08:52:30  35.0s  UnknownHostException (0 ms)
08:52:31  36.0s  UnknownHostException (0 ms)
08:52:32  37.0s  UnknownHostException (0 ms)
08:52:33  38.0s  UnknownHostException (0 ms)
08:52:34  39.0s  UnknownHostException (0 ms)
08:52:35  40.0s  UnknownHostException (0 ms)
08:52:36  41.0s  UnknownHostException (0 ms)
08:52:37  42.0s  UnknownHostException (0 ms)
08:52:38  43.0s  UnknownHostException (0 ms)
08:52:39  44.0s  UnknownHostException (1 ms)
08:52:40  45.0s  UnknownHostException (0 ms)
--- 리졸버가 받은 질의 수: new.lab.test
  5 A NXDOMAIN
  5 AAAA NXDOMAIN
--- 권한 서버가 받은 질의 (시각 · 종류 · 결과)
  08:51:55.435 AAAA new.lab.test. NXDOMAIN
  08:51:55.435 A new.lab.test. NXDOMAIN
--- 끝난 뒤 리졸버에 dig (ANSWER가 있나, 없으면 AUTHORITY의 SOA TTL)
;; ->>HEADER<<- opcode: QUERY, status: NXDOMAIN, id: 3267
lab.test.               1755    IN      SOA     ns.lab.test. admin.lab.test.
    88 60 60 3600 30
```

회차 비교(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 1회차와 `diff`, `-`는 1회차 · `+`는 그 회차):

```text
# 3회차
-HH:MM:SS  32.0s  UnknownHostException (0 ms)
-HH:MM:SS  33.0s  UnknownHostException (n ms)
+HH:MM:SS  32.0s  UnknownHostException (n ms)
+HH:MM:SS  33.0s  UnknownHostException (0 ms)
-HH:MM:SS  43.0s  UnknownHostException (0 ms)
-HH:MM:SS  44.0s  UnknownHostException (n ms)
+HH:MM:SS  43.0s  UnknownHostException (n ms)
+HH:MM:SS  44.0s  UnknownHostException (0 ms)
+  HH:MM:SS A new.lab.test. NXDOMAIN
-  HH:MM:SS A new.lab.test. NXDOMAIN
```

### SOA TTL 30

```bash
bash docs/notes/dns/lab/lab.sh neg 30
```

```text
$ bash docs/notes/dns/lab/lab.sh neg 30   (회차 1, 2026-12-27T08:54:21Z)
[08:54:25] 자바 시작: 1초마다 new.lab.test 조회, 45초. SOA TTL 30초 · SOA
    최소 30초. JVM  프로그램 
[08:54:29] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=5 soattl=30 min=30
    new=172.29.53.12 (일련번호 98)
JVM 캐시 정책: 성공 30초 · 실패 10초 · stale 0초 (-1은 영원히)
08:54:26   0.0s  UnknownHostException (6 ms)
08:54:27   1.0s  UnknownHostException (0 ms)
08:54:28   2.0s  UnknownHostException (0 ms)
08:54:29   3.0s  UnknownHostException (0 ms)
08:54:30   4.0s  UnknownHostException (0 ms)
08:54:31   5.0s  UnknownHostException (0 ms)
08:54:32   6.0s  UnknownHostException (0 ms)
08:54:33   7.0s  UnknownHostException (0 ms)
08:54:34   8.0s  UnknownHostException (0 ms)
08:54:35   9.0s  UnknownHostException (0 ms)
08:54:36  10.0s  UnknownHostException (0 ms)
08:54:37  11.0s  UnknownHostException (2 ms)
08:54:38  12.0s  UnknownHostException (0 ms)
08:54:39  13.0s  UnknownHostException (0 ms)
08:54:40  14.0s  UnknownHostException (0 ms)
08:54:41  15.0s  UnknownHostException (0 ms)
08:54:42  16.0s  UnknownHostException (0 ms)
08:54:43  17.0s  UnknownHostException (0 ms)
08:54:44  18.0s  UnknownHostException (0 ms)
08:54:45  19.0s  UnknownHostException (0 ms)
08:54:46  20.0s  UnknownHostException (0 ms)
08:54:47  21.0s  UnknownHostException (0 ms)
08:54:48  22.0s  UnknownHostException (2 ms)
08:54:49  23.0s  UnknownHostException (0 ms)
08:54:50  24.0s  UnknownHostException (0 ms)
08:54:51  25.0s  UnknownHostException (0 ms)
08:54:52  26.0s  UnknownHostException (0 ms)
08:54:53  27.0s  UnknownHostException (0 ms)
08:54:54  28.0s  UnknownHostException (0 ms)
08:54:55  29.0s  UnknownHostException (0 ms)
08:54:56  30.0s  UnknownHostException (0 ms)
08:54:57  31.0s  UnknownHostException (0 ms)
08:54:58  32.0s  UnknownHostException (0 ms)
08:54:59  33.0s  172.29.53.12         (24 ms)
08:55:00  34.0s  172.29.53.12         (0 ms)
08:55:01  35.0s  172.29.53.12         (0 ms)
08:55:02  36.0s  172.29.53.12         (0 ms)
08:55:03  37.0s  172.29.53.12         (0 ms)
08:55:04  38.0s  172.29.53.12         (0 ms)
08:55:05  39.0s  172.29.53.12         (0 ms)
08:55:06  40.0s  172.29.53.12         (0 ms)
08:55:07  41.0s  172.29.53.12         (0 ms)
08:55:08  42.0s  172.29.53.12         (0 ms)
08:55:09  43.0s  172.29.53.12         (0 ms)
08:55:10  44.0s  172.29.53.12         (0 ms)
08:55:11  45.0s  172.29.53.12         (0 ms)
--- 리졸버가 받은 질의 수: new.lab.test
  1 A NOERROR
  3 A NXDOMAIN
  1 AAAA NOERROR
  3 AAAA NXDOMAIN
--- 권한 서버가 받은 질의 (시각 · 종류 · 결과)
  08:54:26.427 AAAA new.lab.test. NXDOMAIN
  08:54:26.428 A new.lab.test. NXDOMAIN
  08:54:59.438 A new.lab.test. NOERROR
  08:54:59.438 AAAA new.lab.test. NOERROR
--- 끝난 뒤 리졸버에 dig (ANSWER가 있나, 없으면 AUTHORITY의 SOA TTL)
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 12324
new.lab.test.           5       IN      A       172.29.53.12
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`). 3회차는 줄 순서만 바뀌었다(질의 로그에서 거의 같은 시각에 찍힌 A · AAAA).

### SOA TTL 5

```bash
bash docs/notes/dns/lab/lab.sh neg 5
```

```text
$ bash docs/notes/dns/lab/lab.sh neg 5   (회차 1, 2026-12-27T08:56:52Z)
[08:56:56] 자바 시작: 1초마다 new.lab.test 조회, 45초. SOA TTL 5초 · SOA 최소
    30초. JVM  프로그램 
[08:57:00] 권한 서버 영역 바뀜: db=172.29.53.11 ttl=5 soattl=5 min=30
    new=172.29.53.12 (일련번호 107)
JVM 캐시 정책: 성공 30초 · 실패 10초 · stale 0초 (-1은 영원히)
08:56:57   0.0s  UnknownHostException (5 ms)
08:56:58   1.0s  UnknownHostException (0 ms)
08:56:59   2.0s  UnknownHostException (0 ms)
08:57:00   3.0s  UnknownHostException (0 ms)
08:57:01   4.0s  UnknownHostException (0 ms)
08:57:02   5.0s  UnknownHostException (0 ms)
08:57:03   6.0s  UnknownHostException (0 ms)
08:57:04   7.0s  UnknownHostException (0 ms)
08:57:05   8.0s  UnknownHostException (0 ms)
08:57:06   9.0s  UnknownHostException (0 ms)
08:57:07  10.0s  UnknownHostException (0 ms)
08:57:08  11.0s  172.29.53.12         (4 ms)
08:57:09  12.0s  172.29.53.12         (0 ms)
08:57:10  13.0s  172.29.53.12         (0 ms)
08:57:11  14.0s  172.29.53.12         (0 ms)
08:57:12  15.0s  172.29.53.12         (0 ms)
08:57:13  16.0s  172.29.53.12         (0 ms)
08:57:14  17.0s  172.29.53.12         (0 ms)
08:57:15  18.0s  172.29.53.12         (0 ms)
08:57:16  19.0s  172.29.53.12         (0 ms)
08:57:17  20.0s  172.29.53.12         (0 ms)
08:57:18  21.0s  172.29.53.12         (0 ms)
08:57:19  22.0s  172.29.53.12         (0 ms)
08:57:20  23.0s  172.29.53.12         (0 ms)
08:57:21  24.0s  172.29.53.12         (0 ms)
08:57:22  25.0s  172.29.53.12         (0 ms)
08:57:23  26.0s  172.29.53.12         (0 ms)
08:57:24  27.0s  172.29.53.12         (0 ms)
08:57:25  28.0s  172.29.53.12         (0 ms)
08:57:26  29.0s  172.29.53.12         (0 ms)
08:57:27  30.0s  172.29.53.12         (0 ms)
08:57:28  31.0s  172.29.53.12         (0 ms)
08:57:29  32.0s  172.29.53.12         (0 ms)
08:57:30  33.0s  172.29.53.12         (0 ms)
08:57:31  34.0s  172.29.53.12         (0 ms)
08:57:32  35.0s  172.29.53.12         (0 ms)
08:57:33  36.0s  172.29.53.12         (0 ms)
08:57:34  37.0s  172.29.53.12         (0 ms)
08:57:35  38.0s  172.29.53.12         (0 ms)
08:57:36  39.0s  172.29.53.12         (0 ms)
08:57:37  40.0s  172.29.53.12         (0 ms)
08:57:38  41.0s  172.29.53.12         (0 ms)
08:57:39  42.0s  172.29.53.12         (4 ms)
08:57:40  43.0s  172.29.53.12         (0 ms)
08:57:41  44.0s  172.29.53.12         (0 ms)
08:57:42  45.0s  172.29.53.12         (0 ms)
--- 리졸버가 받은 질의 수: new.lab.test
  2 A NOERROR
  1 A NXDOMAIN
  2 AAAA NOERROR
  1 AAAA NXDOMAIN
--- 권한 서버가 받은 질의 (시각 · 종류 · 결과)
  08:56:57.535 A new.lab.test. NXDOMAIN
  08:56:57.535 AAAA new.lab.test. NXDOMAIN
  08:57:08.533 A new.lab.test. NOERROR
  08:57:08.535 AAAA new.lab.test. NOERROR
  08:57:39.536 A new.lab.test. NOERROR
  08:57:39.536 AAAA new.lab.test. NOERROR
--- 끝난 뒤 리졸버에 dig (ANSWER가 있나, 없으면 AUTHORITY의 SOA TTL)
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 36926
new.lab.test.           2       IN      A       172.29.53.12
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`). 2회차 · 3회차는 줄 순서만 바뀌었다(질의 로그에서 거의 같은 시각에 찍힌 A · AAAA).

## ⑦ search — search와 ndots

concept 5절. `--dns-search shop.svc.lab.test --dns-search svc.lab.test --dns-search lab.test --dns-opt ndots:<둘째 인자>`로 컨테이너를 띄워 한 번 조회하고, 그 뒤 리졸버 로그를 찍는다. 셋째 인자가 `java`면 `getent` 대신 `Lookup.java`로, `all`이면 `getent --no-addrconfig ahosts`로 한 번 조회한다.

### `search api.example.test 5`

```bash
bash docs/notes/dns/lab/lab.sh search api.example.test 5
```

```text
$ bash docs/notes/dns/lab/lab.sh search api.example.test 5
  (회차 1, 2026-12-27T08:39:07Z)

nameserver 127.0.0.11
search shop.svc.lab.test svc.lab.test lab.test
options ndots:5

---
172.29.53.20    STREAM api.example.test
--- 리졸버가 받은 질의 (시각 · 종류 · 이름 · 결과)
  08:39:08.446 A api.example.test.shop.svc.lab.test. NXDOMAIN
  08:39:08.449 A api.example.test.svc.lab.test. NXDOMAIN
  08:39:08.454 A api.example.test.lab.test. NXDOMAIN
  08:39:08.456 A api.example.test. NOERROR
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`).

### `search api.example.test. 5`

```bash
bash docs/notes/dns/lab/lab.sh search api.example.test. 5
```

```text
$ bash docs/notes/dns/lab/lab.sh search api.example.test. 5
  (회차 1, 2026-12-27T08:39:14Z)

nameserver 127.0.0.11
search shop.svc.lab.test svc.lab.test lab.test
options ndots:5

---
172.29.53.20    STREAM api.example.test
--- 리졸버가 받은 질의 (시각 · 종류 · 이름 · 결과)
  08:39:15.935 A api.example.test. NOERROR
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`).

### `search api.example.test 1`

```bash
bash docs/notes/dns/lab/lab.sh search api.example.test 1
```

```text
$ bash docs/notes/dns/lab/lab.sh search api.example.test 1
  (회차 1, 2026-12-27T08:39:22Z)

nameserver 127.0.0.11
search shop.svc.lab.test svc.lab.test lab.test
options ndots:1

---
172.29.53.20    STREAM api.example.test
--- 리졸버가 받은 질의 (시각 · 종류 · 이름 · 결과)
  08:39:23.454 A api.example.test. NOERROR
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`).

### `search db 5`

```bash
bash docs/notes/dns/lab/lab.sh search db 5
```

```text
$ bash docs/notes/dns/lab/lab.sh search db 5   (회차 1, 2026-12-27T08:39:29Z)

nameserver 127.0.0.11
search shop.svc.lab.test svc.lab.test lab.test
options ndots:5

---
172.29.53.10    STREAM db.lab.test
--- 리졸버가 받은 질의 (시각 · 종류 · 이름 · 결과)
  08:39:30.861 A db.shop.svc.lab.test. NXDOMAIN
  08:39:30.862 A db.svc.lab.test. NXDOMAIN
  08:39:30.862 A db.lab.test. NOERROR
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`).

### `search api.example.test 5 java`

```bash
bash docs/notes/dns/lab/lab.sh search api.example.test 5 java
```

```text
$ bash docs/notes/dns/lab/lab.sh search api.example.test 5 java
  (회차 1, 2026-12-27T08:39:37Z)
JVM 캐시 정책: 성공 30초 · 실패 10초 · stale 0초 (-1은 영원히)
08:39:39   0.0s  172.29.53.20         (8 ms)
--- 리졸버가 받은 질의 (시각 · 종류 · 이름 · 결과)
  08:39:39.030 A api.example.test.shop.svc.lab.test. NXDOMAIN
  08:39:39.031 AAAA api.example.test.shop.svc.lab.test. NXDOMAIN
  08:39:39.031 A api.example.test.svc.lab.test. NXDOMAIN
  08:39:39.032 AAAA api.example.test.svc.lab.test. NXDOMAIN
  08:39:39.032 A api.example.test.lab.test. NXDOMAIN
  08:39:39.033 AAAA api.example.test.lab.test. NXDOMAIN
  08:39:39.033 A api.example.test. NOERROR
  08:39:39.034 AAAA api.example.test. NOERROR
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`). 2회차 · 3회차는 줄 순서만 바뀌었다(질의 로그에서 거의 같은 시각에 찍힌 A · AAAA).

### `search api.example.test 5 java -Djava.net.preferIPv4Stack=true`

```bash
bash docs/notes/dns/lab/lab.sh search api.example.test 5 java \
    -Djava.net.preferIPv4Stack=true
```

```text
$ bash docs/notes/dns/lab/lab.sh search api.example.test 5 java \
    -Djava.net.preferIPv4Stack=true
  (회차 1, 2026-12-27T08:39:46Z)
JVM 캐시 정책: 성공 30초 · 실패 10초 · stale 0초 (-1은 영원히)
08:39:48   0.0s  172.29.53.20         (5 ms)
--- 리졸버가 받은 질의 (시각 · 종류 · 이름 · 결과)
  08:39:48.382 A api.example.test.shop.svc.lab.test. NXDOMAIN
  08:39:48.382 A api.example.test.svc.lab.test. NXDOMAIN
  08:39:48.383 A api.example.test.lab.test. NXDOMAIN
  08:39:48.383 A api.example.test. NOERROR
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`).

### `search api.example.test. 5 java`

```bash
bash docs/notes/dns/lab/lab.sh search api.example.test. 5 java
```

```text
$ bash docs/notes/dns/lab/lab.sh search api.example.test. 5 java
  (회차 1, 2026-12-27T08:39:55Z)
JVM 캐시 정책: 성공 30초 · 실패 10초 · stale 0초 (-1은 영원히)
08:39:57   0.0s  172.29.53.20         (4 ms)
--- 리졸버가 받은 질의 (시각 · 종류 · 이름 · 결과)
  08:39:57.740 A api.example.test. NOERROR
  08:39:57.740 AAAA api.example.test. NOERROR
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`).

### `search api.example.test 5 all`

```bash
bash docs/notes/dns/lab/lab.sh search api.example.test 5 all
```

```text
$ bash docs/notes/dns/lab/lab.sh search api.example.test 5 all
  (회차 1, 2026-12-27T10:09:19Z)
172.29.53.20    STREAM api.example.test
--- 리졸버가 받은 질의 (시각 · 종류 · 이름 · 결과)
  10:09:20.796 AAAA api.example.test.shop.svc.lab.test. NXDOMAIN
  10:09:20.796 A api.example.test.shop.svc.lab.test. NXDOMAIN
  10:09:20.798 AAAA api.example.test.svc.lab.test. NXDOMAIN
  10:09:20.798 A api.example.test.svc.lab.test. NXDOMAIN
  10:09:20.799 AAAA api.example.test.lab.test. NXDOMAIN
  10:09:20.799 A api.example.test.lab.test. NXDOMAIN
  10:09:20.800 AAAA api.example.test. NOERROR
  10:09:20.801 A api.example.test. NOERROR
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`). 2회차 · 3회차는 줄 순서만 바뀌었다(질의 로그에서 거의 같은 시각에 찍힌 A · AAAA).

## ⑧ hosts — /etc/hosts와 host.docker.internal

concept 6절. `getent hosts` · `getent ahosts` · 자바를 컨테이너 하나씩 따로 띄워, 그동안 리졸버가 받은 질의를 따로 센다. 끝에 맥에서 `python3 -m http.server 18425 --bind 127.0.0.1`을 몇 초 띄웠다 끈다.

```bash
bash docs/notes/dns/lab/lab.sh hosts
```

```text
$ bash docs/notes/dns/lab/lab.sh hosts   (회차 1, 2026-12-27T10:07:30Z)
===== --add-host db.lab.test:172.29.53.99
--- /etc/nsswitch.conf
hosts:          files dns
--- /etc/hosts의 db.lab.test 줄
172.29.53.99    db.lab.test
--- getent hosts db.lab.test
172.29.53.99    db.lab.test
  리졸버가 받은 db.lab.test 질의:
    10:07:32.382 AAAA db.lab.test. NOERROR
    (끝)
--- getent ahosts db.lab.test
172.29.53.99    STREAM db.lab.test
172.29.53.99    DGRAM  
172.29.53.99    RAW    
  리졸버가 받은 db.lab.test 질의:
    (끝)
--- 자바 (Lookup.java)
JVM 캐시 정책: 성공 30초 · 실패 10초 · stale 0초 (-1은 영원히)
10:07:38   0.0s  172.29.53.99         (6 ms)
  리졸버가 받은 db.lab.test 질의:
    (끝)
===== 맥 127.0.0.1:18425에 작은 서버를 띄우고 컨테이너에서 부르기
--- /etc/hosts에 host.docker.internal이 있나
(없다)
--- localhost
127.0.0.1 
연결 실패
--- host.docker.internal
0.250.250.254 
연결됨
```

회차 비교: 2 · 3회차는 1회차와 같았다(시각 · 포트 · 일련번호 · id · ms(0 · 1 ~ 999 · 천 단위로만 가름) · 칸마다 요청 수를 가린 뒤 `diff`).

## 단서 — 소스 · 문서로 확인한 것

실행으로 확인하지 않고 읽어서 확인한 것이다. JDK 소스는 맥에 있던 Corretto 21.0.10의 `lib/src.zip`에서 풀어 읽었다(컨테이너의 Temurin 21.0.13.1에는 `src.zip`이 없었다).

| 무엇                                   | 어디서                                                                                     | 내용                                                                                                                                              |
| -------------------------------------- | ------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------- |
| JVM 성공 캐시 기본 30초                 | `sun/net/InetAddressCachePolicy.java`                                                      | `DEFAULT_POSITIVE = 30`. 속성이 없고 보안 관리자가 없을 때 쓴다                                                                                    |
| 보안 속성 → 시스템 속성 순서           | 같은 파일 `getProperty`                                                                    | `Security.getProperty("networkaddress.cache.ttl")` → 없으면 `System.getProperty("sun.net.inetaddr.ttl")`. stale · negative도 같은 짝              |
| stale은 성공 캐시가 양수일 때만        | 같은 파일 static 블록                                                                      | `if (cachePolicy > 0) { … cacheStalePolicyProp … }`                                                                                               |
| 정책은 한 번만 읽는다 | 같은 파일 static 블록 | 클래스가 처음 쓰일 때 읽고 다시 읽지 않는다. 첫 조회 뒤 `Security.setProperty`는 듣지 않는다(①의 `--late-security-ttl`로 실측) |
| 보안 속성 파일 덧붙이기 | 컨테이너 JDK `java.security` 4 · 7 · 16 · 322줄 | `-Djava.security.properties=<URL>`로 덧붙인다(같은 키는 덧붙인 파일이 이긴다, `==`면 통째로 대체). `security.overridePropertiesFile=true` |
| stale 갱신은 부른 스레드가 한다        | `java/net/InetAddress.java` `ValidCachedLookup.get`                                        | 갱신 시각이 지났고 `lookupLock.tryLock()`을 잡으면 그 자리에서 `getAddressesFromNameService`. 실패하면 옛 주소를 그대로 돌려준다. 락을 못 잡은 스레드는 기다리지 않고 옛 주소를 받는다(이 부분은 실행으로 확인하지 않았다) |
| 컨테이너 JDK의 기본값 줄               | `/opt/java/openjdk/conf/security/java.security` (Temurin 21.0.13.1)                       | `#networkaddress.cache.ttl=-1`(주석) · `#networkaddress.cache.stale.ttl=0`(주석) · `networkaddress.cache.negative.ttl=10`(설정). 주석 설명에 "보안 관리자가 없으면 30초" |
| `HttpClient`가 요청마다 이름을 푼다    | `java.net.http/jdk/internal/net/http/HttpRequestImpl.java` `getAddress`                    | 프록시가 없으면 `new InetSocketAddress(host, port)`, 있으면 `InetSocketAddress.createUnresolved(host, port)`(이름이 열쇠, 재지 않았다) |
| `HttpClient` 연결 풀의 열쇠            | `java.net.http/jdk/internal/net/http/ConnectionPool.java` `CacheKey.equals`                | `destination`(`InetSocketAddress`)의 `Objects.equals` — 풀린 주소끼리는 IP · 포트로 비교된다                                                       |
| 보안 속성이라 `-D`로 안 된다           | [Oracle JDK 21 Networking Properties](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/net/doc-files/net-properties.html) | 세 캐시 속성은 보안 속성이라 `-D` · `System.setProperty()`로 정해지지 않는다. negative 기본 10 |
| stale.ttl은 JDK 21부터 문서에 | [JDK 17 Networking Properties](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/net/doc-files/net-properties.html) | 17 문서는 `networkaddress.cache.ttl` · `.negative.ttl`만 적는다 |
| `HttpClient` 쉬는 연결 30초            | [java.net.http 모듈 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.net.http/module-summary.html) | `jdk.httpclient.keepalive.timeout` 기본 30초                                                                                  |
| JVM TTL 권고                           | [RDS 장애 조치](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/Concepts.MultiAZ.Failover.html) · [SDK for Java](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/jvm-ttl-dns.html) | 60초 이하(기본이 60초보다 짧은 JVM이면 무시해도 된다고 적는다) · 5초. 장애 조치가 DNS 레코드를 대기 인스턴스로 바꾼다 |
| Aurora 장애 조치 · 읽기 엔드포인트 | [Aurora 고가용성](https://docs.aws.amazon.com/AmazonRDS/latest/AuroraUserGuide/Concepts.AuroraHighAvailability.html) · [읽기 엔드포인트](https://docs.aws.amazon.com/AmazonRDS/latest/AuroraUserGuide/Aurora.Endpoints.Reader.html) | Aurora MySQL은 쓰기 인스턴스와 승격될 읽기 인스턴스를 재시작한다. RDS Proxy는 DNS 캐시를 거치지 않는다. 읽기 엔드포인트는 연결 단위로 나눈다 |
| AWS Advanced JDBC Wrapper | [README](https://github.com/aws/aws-advanced-jdbc-wrapper) | 클러스터 구성을 캐시해 DNS 조회 지연을 건너뛴다고 적는다 |
| Reactor Netty 리졸버 | [Host Name Resolution](https://docs.spring.io/projectreactor/reactor-netty/docs/1.2.x/reference/html/http-client.html) | JVM 리졸버 대신 Netty 비동기 리졸버. `cacheNegativeTimeToLive` 0 · `queryTimeout` 5000ms 기본 |
| 음성 캐시 시간                         | [RFC 2308 3 · 5절](https://www.rfc-editor.org/rfc/rfc2308)                                     | 권한 서버가 싣는 SOA의 TTL = min(SOA의 TTL, SOA.MINIMUM)                                                                                          |
| CoreDNS `file`의 음성 응답 | [`plugin/file/lookup.go` (v1.15.0)](https://github.com/coredns/coredns/blob/v1.15.0/plugin/file/lookup.go) | NXDOMAIN · NODATA에 `ap.soa(do)` — 저장된 SOA를 그대로 싣는다(TTL을 줄이지 않는다) |
| CoreDNS `cache`의 음성 TTL | [`plugin/cache/cache.go`](https://github.com/coredns/coredns/blob/v1.15.0/plugin/cache/cache.go) · [`plugin/pkg/dnsutil/ttl.go`](https://github.com/coredns/coredns/blob/v1.15.0/plugin/pkg/dnsutil/ttl.go) | AUTHORITY 줄들의 헤더 TTL 중 최솟값을 쓰고 MINIMUM 칸은 읽지 않는다. 음성 상한 1800 = 3600/2 |
| CoreDNS `cache`의 플래그 | [`plugin/cache/item.go` (v1.15.0)](https://github.com/coredns/coredns/blob/v1.15.0/plugin/cache/item.go) | 상류 답의 `Authoritative` · `RecursionAvailable`을 그대로 저장하고 돌려준다 |
| 쿠버네티스 기본 Corefile | [DNS 사용자 정의 문서](https://kubernetes.io/docs/tasks/administer-cluster/dns-custom-nameservers/) | `cache 30` |
| Docker 내장 DNS의 4초 | [moby `daemon/libnetwork/resolver.go`](https://github.com/moby/moby/blob/master/daemon/libnetwork/resolver.go) | `extIOTimeout = 4 * time.Second`. 상류가 답하지 않으면 SERVFAIL |
| CoreDNS cache 기본값                   | [CoreDNS cache 플러그인](https://coredns.io/plugins/cache/)                                | 성공 최대 3600초 · 없음 최대 1800초 · 최소 5초. TTL은 상한일 뿐 늘리지 않는다                                                                       |
| ndots · search                         | [resolv.conf(5)](https://man7.org/linux/man-pages/man5/resolv.conf.5.html) · [쿠버네티스 DNS 문서](https://kubernetes.io/docs/concepts/services-networking/dns-pod-service/) | ndots 기본 1 · 최대 15. 파드 예시는 `search <ns>.svc.cluster.local svc.cluster.local cluster.local` + `ndots:5` |
| Docker 내장 DNS                        | [Docker 문서 Networking](https://docs.docker.com/engine/network/)                          | 사용자 정의 네트워크는 127.0.0.11, 바깥 이름은 설정된 DNS로 넘김, 기본 bridge는 호스트 `resolv.conf` 복사본, 호스트의 `/etc/hosts`는 물려주지 않음 |
| HikariCP 수명                          | [README](https://github.com/brettwooldridge/HikariCP) · [HikariPool.java (`dev`)](https://github.com/brettwooldridge/HikariCP/blob/dev/src/main/java/com/zaxxer/hikari/pool/HikariPool.java) | `maxLifetime` 기본 1800000ms. `createPoolEntry`가 0 ~ `maxLifetime`/4를 빼서 연결마다 수명을 흩는다. 500ms 넘게 쉰 연결은 빌려줄 때 검사(`aliveBypassWindowMs`) |
| HikariCP 설정 검사 | [HikariConfig.java (`dev`)](https://github.com/brettwooldridge/HikariCP/blob/dev/src/main/java/com/zaxxer/hikari/HikariConfig.java) | `maxLifetime` < 30000ms(0 제외)면 경고 후 30분. `keepaliveTime` 기본 2분 |

실측으로 원인을 가른 것이다(출력은 위의 각 절).

- **리졸버가 죽었을 때 조회 하나가 약 8초**(② · `slow`). Docker 내장 DNS가 상류를 4초 기다린 뒤 SERVFAIL을 주고, glibc가 기본 `attempts:2`로 한 번 더 묻는다. `--dns-opt attempts:1`이면 4초였다. Docker 밖의 glibc 기본(timeout 5초 × 2)은 재지 않았다.
- **`/etc/hosts`에 있는 이름의 AAAA 질의 한 번**(⑧). 명령마다 따로 세니 `getent hosts`의 몫이었다. `getent ahosts`와 자바는 리졸버에 묻지 않았다.
- **`getent ahosts`는 A만, 자바는 A · AAAA**(⑦). `getent --no-addrconfig`(`search … all`)면 8번이 됐다. glibc의 `AI_ADDRCONFIG`가 IPv6 주소 없는 컨테이너에서 AAAA를 거른 것이다. 자바는 이 컨테이너에서도 AAAA를 물었다.

## 치우기

```bash
bash docs/notes/dns/lab/lab.sh down
docker ps -a --filter name=dns-lab-      # 아무것도 없어야 한다
docker rmi coredns/coredns:1.15.0        # 이미지까지 지우려면 (80.4MB)
```

`down`은 `dns-lab-`로 시작하는 컨테이너 · `dns-lab-net` 네트워크 · `lab/run/`만 지운다. 다른 이미지와 컨테이너는 건드리지 않는다.
