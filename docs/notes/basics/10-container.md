# 10. 컨테이너 — 앱을 컨테이너에 넣으면 달라지는 세 가지

요즘 앱은 대부분 컨테이너(Docker 이미지, 쿠버네티스 파드) 안에서 돈다. 코드는 그대로인데, 내 컴퓨터에서 `java -jar`로 돌릴 때와 다르게 움직이는 곳이 세 군데 있다.
"재배포했더니 업로드한 파일이 없어졌어요", "컨테이너에서 DB에 연결이 안 돼요", "배포할 때마다 요청이 끊겨요". 장면마다 직접 일으켜 보고, 원인이 어디서 보이는지 확인한다.

> 이 문서가 받쳐 주는 노트: [배포 생명주기](../deploy/concept.md) (SIGTERM · graceful shutdown), [컨테이너 JVM](../container-jvm/concept.md) (메모리 · CPU 제한), [관측 비용](../observability/concept.md) (로그).
>
> 먼저 보면 좋은 것: [02. 운영체제](02-os.md) 3절(프로세스), [04. 네트워크](04-network.md) 2절(IP 주소와 포트, `127.0.0.1`과 `0.0.0.0`), [09. 파일과 디스크](09-files-disk.md).
>
> 읽는 데 30분쯤 걸린다(3절 PID 1 끝의 [직접 고쳐 보기](#직접-고쳐-보기)까지 하면 +20분). **예측 질문이 나오면 답을 펼치기 전에 먼저 적는다.**

## 목차

1. [지우면 사라지는 파일 — 쓰기 계층과 볼륨](#1-지우면-사라지는-파일--쓰기-계층과-볼륨)
2. [컨테이너 안의 localhost](#2-컨테이너-안의-localhost)
3. [PID 1 — 종료 신호가 앱까지 가는가](#3-pid-1--종료-신호가-앱까지-가는가)
4. [다 했다면](#4-다-했다면)

실험은 `src/main/java/com/example/demo/notes/basics/ContainerDemo.java` 하나다. 로그를 쓰거나(`log`), HTTP 서버를 띄우거나(`serve`), 요청을 보내거나(`call`), 종료 신호를 기다린다(`wait`). 1절은 `log`, 2절은 `serve` · `call`, 3절은 `wait`를 쓴다. 모두 Docker 명령으로 컨테이너 안에서 돌린다. 명령에 나오는 `c10` · `c10s` · `c10db` · `c10w` · `c10net` 같은 이름은 이 장(10)에서 컨테이너 · 네트워크에 붙인 이름일 뿐이다. 레포 루트(클론한 폴더, `build.gradle`이 있는 곳)에서 먼저 한 번 컴파일한다.

```bash
./gradlew -q compileJava
```

이미지는 [컨테이너 JVM 노트](../container-jvm/concept.md)와 [09](09-files-disk.md)에서 쓴 `eclipse-temurin:21-jdk`다. 명령마다 나오는 `-v "$PWD/build/classes/java/main:/app:ro"`는 방금 컴파일한 클래스 폴더를 컨테이너 안 `/app`에 읽기 전용(`ro`)으로 빌려주는 옵션이다(콜론 앞에 경로 대신 이름을 쓰면 Docker가 관리하는 볼륨이 된다. [1절 쓰기 계층과 볼륨](#1-지우면-사라지는-파일--쓰기-계층과-볼륨)에서 본다).

> 명령 블록에서 `#` 뒤는 설명이다. fish · bash는 그대로 붙여 넣어도 되고, zsh는 기본 설정에서 줄 끝의 `#`을 명령의 일부로 읽으므로([zsh `INTERACTIVE_COMMENTS` 옵션](https://zsh.sourceforge.io/Doc/Release/Options.html#index-INTERACTIVE_005fCOMMENTS)) 먼저 `setopt interactivecomments`를 한 번 친다(oh-my-zsh는 [이미 켜 둔다](https://github.com/ohmyzsh/ohmyzsh/blob/master/lib/misc.zsh)).

> 측정: MacBook Pro 2018 · macOS 15 · Docker(OrbStack, 엔진 29.8.2) · `eclipse-temurin:21-jdk`(21.0.13.1, Ubuntu 26.04). 2026-12-23. 절마다 세 번 돌려 출력이 같았다(3절 PID 1 실험의 `docker stop` 시간만 ±0.1초). 초안을 검토자 둘(초보 독자, 사실 · 실험)이 읽고 지적한 것을 반영했다 — [review-10.md](review-10.md).

---

## 1. 지우면 사라지는 파일 — 쓰기 계층과 볼륨

**이미지**는 읽기 전용 파일 묶음이고, **컨테이너**는 이미지 위에 자기만의 **쓰기 계층**을 하나 얹고 프로세스를 띄운 것이다([Docker 문서 "Storage drivers"](https://docs.docker.com/engine/storage/drivers/#container-and-layers)). 컨테이너 안에서 만든 파일은 그 쓰기 계층에 들어간다.

실험은 같은 줄을 두 군데에 쓴다. 화면(stdout)에 세 줄, 컨테이너 안의 파일 `/tmp/app.log`에 세 줄.

**출력 읽는 법**: `log`는 줄마다 화면에 `[stdout] 주문 N 처리`를 찍고, 같은 내용을 `[file] 주문 N 처리`로 파일에 쓴다. 파일이 이미 있으면 뒤에 이어 쓴다. 세 줄을 다 쓴 뒤 마지막 줄 `파일 … 크기 = N 바이트`에 그 순간의 파일 크기를 찍는다.

```bash
# ContainerDemo.java · log()
docker run --name c10 -v "$PWD/build/classes/java/main:/app:ro" \
  eclipse-temurin:21-jdk \
  java -cp /app com.example.demo.notes.basics.ContainerDemo log /tmp/app.log
```

(처음부터 다시 하려면 먼저 `docker rm -f c10`. 이름이 남아 있으면 `name … is already in use`가 난다.)

이어서 이 명령들을 차례로 친다.

```bash
# ContainerDemo.java · log() — 같은 컨테이너로 이어서
docker logs c10                # ① 컨테이너가 남긴 로그
docker diff c10 | grep tmp     # 쓰기 계층에 무엇이 생겼나
docker start -a c10            # ② 같은 컨테이너를 한 번 더
docker rm c10                  # 컨테이너를 지우고
docker run --name c10 -v "$PWD/build/classes/java/main:/app:ro" \
  eclipse-temurin:21-jdk \
  java -cp /app com.example.demo.notes.basics.ContainerDemo log /tmp/app.log
docker rm c10
```

뒤에서 둘째 명령(같은 `docker run`으로 새로 띄우기)이 ③이다.

**예측**:

1. ①에 `[file]` 줄도 보일까, `[stdout]` 줄만 보일까?
2. ②에서 찍히는 파일 크기는 69바이트(세 줄)일까, 138바이트(여섯 줄)일까?
3. ③에서는?

<details>
<summary>답 펼치기</summary>

`$`로 시작하는 줄은 친 명령(`...`은 줄임)이고, `← ①`은 위 명령 블록에서 ①로 표시한 명령이라는 뜻이다.

```text
$ docker run --name c10 ... log /tmp/app.log
[stdout] 주문 1 처리
[stdout] 주문 2 처리
[stdout] 주문 3 처리
파일 /tmp/app.log 크기 = 69 바이트

$ docker logs c10                         ← ①
[stdout] 주문 1 처리
[stdout] 주문 2 처리
[stdout] 주문 3 처리
파일 /tmp/app.log 크기 = 69 바이트

$ docker diff c10 | grep tmp
C /tmp
A /tmp/app.log

$ docker start -a c10                     ← ②
[stdout] 주문 1 처리
[stdout] 주문 2 처리
[stdout] 주문 3 처리
파일 /tmp/app.log 크기 = 138 바이트

$ docker rm c10
$ docker run --name c10 ... log /tmp/app.log   ← ③
[stdout] 주문 1 처리
[stdout] 주문 2 처리
[stdout] 주문 3 처리
파일 /tmp/app.log 크기 = 69 바이트
```

([`docker diff`](https://docs.docker.com/reference/cli/docker/container/diff/)의 `A`는 새로 생긴 것, `C`는 바뀐 것이다. `grep` 없이 보면 마운트 지점 `/app`과, 이 이미지의 시작 스크립트가 OrbStack 인증서를 등록하며 생긴 줄도 나온다.)

</details>

- **①: `docker logs`에는 stdout · stderr만 있다.** 파일에 쓴 줄은 컨테이너 안에만 있다. [쿠버네티스의 `kubectl logs`](https://kubernetes.io/docs/concepts/cluster-administration/logging/)도, 대부분의 로그 수집기도 같은 곳(stdout · stderr)을 읽는다.
- **②: 같은 컨테이너를 다시 시작하면 파일이 남아 있다.** 쓰기 계층이 그대로라서 이어 썼다.
- **③: 지우고 새로 띄우면 처음부터다.** `docker rm`이 쓰기 계층을 지웠다. 새 컨테이너는 이미지에 있던 그대로의 `/tmp`(`app.log`가 없는)에서 시작한다.

실무에서 배포는 거의 늘 ③이다. 새 이미지로 **새 컨테이너**를 띄우고 옛 컨테이너를 지운다([배포 생명주기 2-1절 "배포 한 번에 일어나는 일"](../deploy/concept.md#2-1-배포-한-번에-일어나는-일)). 그래서 컨테이너 안에 저장한 업로드 파일 · 파일 로그 · 임시 결과는 배포할 때마다 사라진다.

**남겨야 하는 파일은 볼륨에 쓴다.** 볼륨은 컨테이너 밖에 따로 있는 저장 공간이고, 컨테이너를 지워도 남는다([Docker 문서 "Volumes"](https://docs.docker.com/engine/storage/volumes/)).

```bash
# ContainerDemo.java · log() — 볼륨에 쓰기
docker run --rm -v "$PWD/build/classes/java/main:/app:ro" \
  -v c10-data:/data eclipse-temurin:21-jdk \
  java -cp /app com.example.demo.notes.basics.ContainerDemo log /data/app.log
```

`--rm`(끝나면 컨테이너를 지운다)을 줬는데도, 같은 명령을 두 번 돌리면 크기가 69 → **138바이트**로 이어졌다. 확인한 뒤 `docker volume rm c10-data`로 지운다.

같은 `-v`인데 콜론 앞이 다르다. `/`로 시작하는 경로(`"$PWD/build/…"`)면 **내 컴퓨터의 폴더를 빌려주는 것**([바인드 마운트](https://docs.docker.com/engine/storage/bind-mounts/))이고, 이름(`c10-data`)이면 **Docker가 관리하는 볼륨**이다. 둘 다 컨테이너를 지워도 남는다. 다만 볼륨은 그 서버 한 대에 있다. 서버가 여러 대면 업로드 파일은 보통 S3 같은 객체 저장소에 둔다([Docker 문서 "Share data between machines"](https://docs.docker.com/engine/storage/volumes/#share-data-between-machines)).

로그는 다르게 푼다. **컨테이너 앱의 로그는 파일 대신 stdout으로 낸다.** 이유는 둘이다.

- 파일 로그는 위처럼 배포 때 사라지고, `docker logs` · `kubectl logs` · 로그 수집기에도 안 잡힌다.
- 컨테이너 안에서 커지는 로그 파일은 쓰기 계층(결국 서버의 디스크)을 채운다. [09 3절 "디스크가 꽉 차면"](09-files-disk.md#3-디스크가-꽉-차면)의 장면이 된다. (stdout 로그도 서버 디스크에 쌓이기는 한다. 쿠버네티스는 [kubelet이 돌려 쓰고](https://kubernetes.io/docs/concepts/cluster-administration/logging/#log-rotation), Docker는 [기본으로 돌려 쓰지 않아서](https://docs.docker.com/engine/logging/drivers/json-file/#options) `--log-opt max-size`로 한도를 준다.)

Spring Boot는 [기본이 stdout(콘솔)만](https://docs.spring.io/spring-boot/3.5/reference/features/logging.html#features.logging.file-output)이다. `logging.file.name` · `logging.file.path`를 설정하거나 logback 설정에 파일 appender를 넣은 적이 없다면 이미 그렇게 하고 있다.

---

## 2. 컨테이너 안의 localhost

컨테이너는 네트워크도 따로 가진다. 세 가지 경우를 본다.

- (가) 맥에서 127.0.0.1:8095로 서버를 띄우고, 컨테이너에서 `localhost:8095`와 `host.docker.internal:8095`를 부른다.
- (나) 컨테이너 안에서 서버를 띄우고 `-p 8095:8000`(맥의 8095번 포트로 온 연결을 컨테이너의 8000번으로 넘긴다)으로 연다. 서버가 귀를 여는 주소를 `127.0.0.1`과 `0.0.0.0`(모든 주소) 두 가지로 바꿔 가며, 맥에서 `curl localhost:8095`를, 컨테이너 안에서(`docker exec`) `localhost:8000`을 부른다.
- (다) 직접 만든 Docker 네트워크에 서버 컨테이너(`c10db`)를 하나 띄우고, 다른 컨테이너에서 `c10db:8000`과 `localhost:8000`을 부른다. 앱 컨테이너가 DB 컨테이너를 부르는 모양이다.

**출력 읽는 법**: `serve`는 뜨면 `듣는 중: 주소:포트`를 찍고, 요청이 오면 `hello — 컨테이너 안에서 답함`을 돌려준다. 서버가 컨테이너 밖(맥)에서 돌면 `밖에서`가 된다(서버 쪽에 `/.dockerenv` 파일이 있는지로 가른다). `call`은 그 주소로 요청을 보내고(연결 대기 2초) `호스트:포트 → 응답: <응답의 마지막 줄, 곧 본문>`을, 실패하면 `호스트:포트 → <예외>`를 한 줄 찍는다. `curl`은 응답 본문만 찍는다.

```bash
# ContainerDemo.java · serve() · call()
# (가) 터미널 하나에서 맥 서버를 띄워 두고 (끝낼 때 Ctrl+C)
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ContainerDemo \
  -Pargs='serve 127.0.0.1 8095'
# 다른 터미널에서
docker run --rm -v "$PWD/build/classes/java/main:/app:ro" \
  eclipse-temurin:21-jdk \
  java -cp /app com.example.demo.notes.basics.ContainerDemo call localhost 8095
# 마지막 줄의 localhost 를 host.docker.internal 로 바꿔 한 번 더
```

(나)는 서버가 뜨기 전에 `curl`을 보내면 `0.0.0.0`이어도 실패한다(블록째 붙여 넣으니 세 번 모두 실패했다). `docker logs c10s`에 `듣는 중:` 줄이 보인 뒤 다음 줄로 간다.

```bash
# ContainerDemo.java · serve() · call()
# (나) 서버 주소를 127.0.0.1 로 (0.0.0.0 으로 바꿔 한 번 더)
docker run -d --rm --name c10s -p 8095:8000 \
  -v "$PWD/build/classes/java/main:/app:ro" eclipse-temurin:21-jdk \
  java -cp /app com.example.demo.notes.basics.ContainerDemo serve 127.0.0.1 8000
docker logs c10s           # "듣는 중: …" 이 보일 때까지 다시 친다
curl -sS http://localhost:8095/
docker exec c10s \
  java -cp /app com.example.demo.notes.basics.ContainerDemo call localhost 8000
docker stop c10s
```

```bash
# ContainerDemo.java · serve() · call()
# (다)
docker network create c10net
docker run -d --rm --name c10db --network c10net \
  -v "$PWD/build/classes/java/main:/app:ro" eclipse-temurin:21-jdk \
  java -cp /app com.example.demo.notes.basics.ContainerDemo serve 0.0.0.0 8000
docker run --rm --network c10net -v "$PWD/build/classes/java/main:/app:ro" \
  eclipse-temurin:21-jdk \
  java -cp /app com.example.demo.notes.basics.ContainerDemo call c10db 8000
# 마지막 줄의 c10db 를 localhost 로 바꿔 한 번 더
docker stop c10db
docker network rm c10net
```

**예측**: `docker exec` 두 번까지 여덟 번의 호출 중 응답이 오는 것은 어느 것일까? 오는 응답은 "컨테이너 안에서 답함"일까, "밖에서 답함"일까?

<details>
<summary>답 펼치기</summary>

`--`로 시작하는 줄과 `서버 주소 …:` 줄은 구분하려고 붙인 머리말이고, 나머지가 출력이다. `← docker exec`는 `docker exec`로 부른 줄이라는 표시다.

```text
-- (가) 맥의 127.0.0.1:8095 서버를 컨테이너에서
localhost:8095 → java.net.ConnectException: Connection refused
    (connect failed)
host.docker.internal:8095 → 응답: hello — 컨테이너 밖에서 답함

-- (나) 컨테이너 안 서버를 맥에서 (-p 8095:8000)
서버 주소 127.0.0.1:
curl: (52) Empty reply from server
localhost:8000 → 응답: hello — 컨테이너 안에서 답함    ← docker exec
서버 주소 0.0.0.0:
hello — 컨테이너 안에서 답함
localhost:8000 → 응답: hello — 컨테이너 안에서 답함    ← docker exec

-- (다) 같은 네트워크의 c10db 컨테이너를
c10db:8000 → 응답: hello — 컨테이너 안에서 답함
localhost:8000 → java.net.ConnectException: Connection refused
    (connect failed)
```

(예외 줄은 한 줄인데 접었다.)

</details>

**컨테이너 안의 `localhost`는 그 컨테이너 자신이다.** 컨테이너마다 자기만의 IP와 자기만의 `localhost`(127.0.0.1)가 있다. (가)에서 맥의 서버를, (다)에서 옆 컨테이너를 `localhost`로 부르자 둘 다 `Connection refused`였다. 그 컨테이너 안에는 그 포트에 귀를 연 프로그램이 없다. (쿠버네티스는 예외가 하나 있다. [같은 파드 안의 컨테이너끼리는 `localhost`를 같이 쓴다](https://kubernetes.io/docs/concepts/workloads/pods/#pod-networking). 다른 파드 · 서비스는 이름으로 부른다.)

- 그래서 내 컴퓨터에서 잘 되던 `spring.datasource.url=jdbc:mysql://localhost:3306/…`가 앱을 컨테이너에 넣으면 실패한다. 로그 맨 위에는 Hikari · Spring의 예외가 보이고, `Caused by:`를 끝까지 내려가면 이 `ConnectException: Connection refused`가 있다([08. 예외 5절 "감쌀 때 cause를 넘긴다"](08-exceptions.md#5-감쌀-때-cause를-넘긴다)).
- 반대로 맥에서 도는 앱(IntelliJ)이 `docker run -p 3306:3306`으로 띄운 MySQL을 `localhost:3306`으로 부르는 건 된다. (나)의 `0.0.0.0` 경우다. 컨테이너 안의 MySQL은 모든 주소에 귀를 연다([MySQL 8.4 `bind_address`](https://dev.mysql.com/doc/refman/8.4/en/server-system-variables.html#sysvar_bind_address), 기본값 `*`).
- **옆 컨테이너는 이름으로 부른다.** (다)처럼 **직접 만든 네트워크**(`docker network create`, Docker Compose가 만드는 네트워크)에 같이 있으면 컨테이너 이름이 주소가 된다. `--network c10net`을 빼고 (다)의 호출을 다시 해 보면 `java.net.UnknownHostException: c10db`가 난다. [기본 네트워크에서는 이름으로 못 찾는다](https://docs.docker.com/engine/network/drivers/bridge/#differences-between-user-defined-bridges-and-the-default-bridge). DB 주소는 `jdbc:mysql://db:3306/…`(Compose의 서비스 이름)처럼 쓰고, 환경마다 다르니 설정(환경 변수)으로 바꾼다.
- **내 컴퓨터는 `host.docker.internal`로 부른다.** 맥 · 윈도우의 Docker(Docker Desktop · OrbStack)가 [만들어 주는 이름](https://docs.docker.com/desktop/features/networking/networking-how-tos/#connect-a-container-to-a-service-on-the-host)이다. (가)의 맥 서버는 `127.0.0.1`에만 귀를 열었는데도 닿았다. Docker Desktop · OrbStack이 맥 안에서 대신 이어 주기 때문이다. 리눅스 서버의 Docker에는 이 이름이 기본으로 없고([Docker 문서](https://docs.docker.com/reference/cli/docker/container/run/#add-host)는 `--add-host=host.docker.internal:host-gateway`를 안내한다), 호스트의 서버가 `127.0.0.1`에만 열려 있으면 닿지 않을 수 있다. 리눅스 쪽은 이 문서에서 확인하지 않았다.

**서버는 `0.0.0.0`에 귀를 연다.** (나)에서 `127.0.0.1`에 연 서버는 컨테이너 안에서는 응답했지만(`docker exec`) 밖에서는 빈 응답이었다. `-p`가 넘겨준 연결은 컨테이너의 **네트워크 주소**로 들어오는데, 서버는 `127.0.0.1`로 오는 것만 받았기 때문이다. 그 주소를 직접 보고 불러 본다.

```bash
# ContainerDemo.java · call()
docker exec c10s hostname -i
docker exec c10s java -cp /app \
  com.example.demo.notes.basics.ContainerDemo call 192.168.215.2 8000
```

(둘째 명령의 주소는 첫째 명령이 보여 준 값으로 바꾼다. (나)의 `docker stop` 전에 친다. 아래 출력의 `[서버 …]`는 서버 주소를 구분하려고 붙인 머리말이고, 그 뒤가 `hostname -i`의 출력이다.)

```text
[서버 127.0.0.1]  192.168.215.2
192.168.215.2:8000 → java.net.ConnectException: Connection refused
    (connect failed)
[서버 0.0.0.0]    192.168.215.2
192.168.215.2:8000 → 응답: hello — 컨테이너 안에서 답함
```

같은 컨테이너 안에서도 `127.0.0.1`이 아닌 주소로 부르면 `127.0.0.1` 서버는 받지 않는다. 맥에서의 실패 메시지는 Docker 구현과 부르는 주소마다 달랐다(이 맥에서 `curl localhost:8095`는 `(52) Empty reply`, `curl 127.0.0.1:8095`는 `(56) Connection reset by peer`). Spring Boot(Tomcat)는 [`server.address`](https://docs.spring.io/spring-boot/3.5/appendix/application-properties/index.html#application-properties.server.server.address)를 설정하지 않으면 [모든 주소에 귀를 연다](https://tomcat.apache.org/tomcat-10.1-doc/config/http.html)(Tomcat 커넥터의 `address` 속성). 개발 서버나 도구 중에는 기본이 `127.0.0.1`인 것이 있다.

---

## 3. PID 1 — 종료 신호가 앱까지 가는가

[배포 생명주기 2-2절 "신호 — SIGTERM과 SIGKILL"](../deploy/concept.md#2-2-신호--sigterm과-sigkill)에서 봤듯, [`docker stop`](https://docs.docker.com/reference/cli/docker/container/stop/)은 먼저 **SIGTERM**("정리하고 끝내 주세요")을 보내고, 기본 10초 안에 안 끝나면 **SIGKILL**("지금 끝")을 보낸다. JVM은 SIGTERM을 받으면 **셧다운 훅**을 돌리고([JDK 21 `java` 명령 문서](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html#extra-options-for-java)의 `-Xrs` 항목), Spring Boot는 거기서 [graceful shutdown](https://docs.spring.io/spring-boot/3.5/reference/web/graceful-shutdown.html)(처리 중인 요청을 마치고 내려가기)을 한다. 종료 코드는 SIGTERM이면 143, SIGKILL이면 137이다.

빠진 조건이 하나 있다. **`docker stop`은 신호를 컨테이너의 PID 1(그 컨테이너에서 처음 뜬 프로세스) 하나에게만 보낸다.** 자바가 PID 1이 아니면 어떻게 될까?

실험의 `wait`는 자기 PID를 찍고 기다리다가, 셧다운 훅이 돌면 한 줄을 찍는다.

**출력 읽는 법**: `docker logs`에 찍히는 줄은 둘이다. 시작하자마자 `시각 자바 PID = N, 부모 PID = M`(부모 프로세스를 찾지 못하면 `-1`), SIGTERM을 받아 셧다운 훅이 돌면 `시각 셧다운 훅 실행 — 정리하고 끝낸다 (N초 살았다)`. 줄 앞의 `13:25:09.731`은 찍은 시각(시:분:초.밀리초)이고, "N초 살았다"는 `wait`가 시작한 뒤 훅이 돌기까지의 시간이다. `ps -o pid,ppid,args`는 프로세스마다 PID · 부모 PID(PPID) · 명령을 한 줄씩 보여 준다.

```bash
# ContainerDemo.java · waitForSignal()
docker run -d --name c10w -v "$PWD/build/classes/java/main:/app:ro" \
  eclipse-temurin:21-jdk \
  java -cp /app com.example.demo.notes.basics.ContainerDemo wait
docker exec c10w ps -o pid,ppid,args          # 누가 PID 1인가
time docker stop c10w                         # 내려가는 데 걸린 시간
docker inspect -f '{{.State.ExitCode}}' c10w  # 종료 코드
docker logs c10w                              # 훅이 돌았나
docker rm c10w
```

같은 여섯 줄을, 첫 명령의 마지막 줄만 바꿔 가며 돌린다. (`ps`가 없는 작은 이미지라면 `docker exec c10w cat /proc/1/cmdline`으로 PID 1의 명령을 본다. 글자가 공백 없이 붙어 보인다.)

| 띄우는 방법           | 첫 명령의 마지막 줄 (또는 옵션)                                               |
| --------------------- | ----------------------------------------------------------------------------- |
| (가) 자바를 바로      | `java -cp /app com.example.demo.notes.basics.ContainerDemo wait`              |
| (나) 셸이 자바를 띄움 | `sh -c "java -cp /app com.example.demo.notes.basics.ContainerDemo wait"`      |
| (다) `exec`를 붙인 셸 | `sh -c "exec java -cp /app com.example.demo.notes.basics.ContainerDemo wait"` |
| (라) `--init` + (가)  | `docker run` 뒤에 `--init`을 붙이고 마지막 줄은 (가)                          |
| (마) `--init` + (나)  | `docker run` 뒤에 `--init`을 붙이고 마지막 줄은 (나)                          |

**예측**: (가) · (나)는 각각 `docker stop`이 몇 초 걸릴까? 종료 코드와 셧다운 훅은? (마)는 (가) · (나) 중 어느 쪽과 같을까?

<details>
<summary>답 펼치기</summary>

(가)의 `docker exec … ps`와 `docker logs`:

```text
    PID    PPID COMMAND
      1       0 java -cp /app com.example.demo.notes.basics.ContainerDemo wait
     24       0 ps -o pid,ppid,args

13:25:09.731 자바 PID = 1, 부모 PID = -1
13:25:12.291 셧다운 훅 실행 — 정리하고 끝낸다 (2.585초 살았다)
```

(나):

```text
    PID    PPID COMMAND
      1       0 sh -c java -cp /app com.example.demo.notes.basics.ContainerDemo
                      wait
      6       1 java -cp /app com.example.demo.notes.basics.ContainerDemo wait
     25       0 ps -o pid,ppid,args

13:25:12.733 자바 PID = 6, 부모 PID = 1
```

(PID 1 줄은 한 줄인데 접었다.) (나)의 로그는 첫 줄에서 끝난다. 셧다운 훅 줄이 없다. 마지막 `ps` 줄은 방금 친 `docker exec`다. "N초 살았다"는 명령을 얼마나 빨리 이어 쳤는지에 따라 달라진다.

다섯 가지를 세 번씩, 그리고 참고로 몇 가지를 더:

| 띄우는 방법                                                     | PID 1       | 자바 PID | `docker stop` | 종료 코드 | 셧다운 훅 |
| --------------------------------------------------------------- | ----------- | -------- | ------------- | --------- | --------- |
| (가) 자바를 바로                                                | java        | 1        | 0.2 ~ 0.3초   | 143       | 돌았다    |
| (나) `sh -c "java …"`                                           | sh          | 6        | 10.2 ~ 10.3초 | 137       | **없다**  |
| (다) `sh -c "exec java …"`                                      | java        | 1        | 0.2초         | 143       | 돌았다    |
| (라) `--init` + 자바를 바로                                     | docker-init | 6        | 0.2초         | 143       | 돌았다    |
| (마) `--init` + `sh -c "java …"`                                | docker-init | 7        | 0.2초         | 143       | **없다**  |
| 참고: Dockerfile `CMD java …` (셸 형식)                         | sh          | 6        | 10.2 ~ 10.3초 | 137       | **없다**  |
| 참고: Dockerfile `ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS …"]` | sh          | 6        | 10.2 ~ 10.3초 | 137       | **없다**  |
| 참고: `bash -c "echo 시작; java …"`                             | java        | 1        | 0.2 ~ 0.3초   | 143       | 돌았다    |
| 참고: `#!/bin/bash` 스크립트 파일 (검토자 1회)                  | bash        | 6        | 10.3초        | 137       | **없다**  |

</details>

**(나): 셸이 PID 1이면 자바는 SIGTERM을 못 받는다.** `docker stop`의 SIGTERM은 PID 1인 `sh`에게 갔다. `sh`는 그 신호를 자식(자바)에게 넘겨주지 않는다. 게다가 리눅스는 PID 1에게 "처리하겠다고 등록하지 않은 신호"를 그냥 버린다([man 7 pid_namespaces](https://man7.org/linux/man-pages/man7/pid_namespaces.7.html)의 "The namespace init process"). `sh`는 등록하지 않았으니 아무 일도 일어나지 않았고, 10초 뒤 SIGKILL이 모두를 죽였다. ((가)에서 PID 1인 자바가 신호를 받은 건, JVM이 SIGTERM을 처리하겠다고 등록해 두기 때문이다.) 결과는 세 가지다.

- 배포 · 재시작마다 **10초씩**([쿠버네티스는 기본 30초](https://kubernetes.io/docs/concepts/workloads/pods/pod-lifecycle/#pod-termination)) 그냥 기다린다.
- 종료 코드가 137이다. 메모리 초과(OOM kill)와 같은 숫자라 원인을 헷갈리기 쉽다(`docker inspect -f '{{.State.OOMKilled}}' <이름>`이 `true`면 메모리 쪽이다).
- **셧다운 훅이 없다.** Spring Boot의 graceful shutdown도, 커넥션 풀 닫기도, `@PreDestroy`도 돌지 않는다([Spring Boot는 이것들을 셧다운 훅에서 한다](https://docs.spring.io/spring-boot/3.5/reference/features/spring-application.html#features.spring-application.application-exit)). 처리 중이던 요청은 그냥 끊긴다. [배포 생명주기 노트](../deploy/concept.md)의 설정이 전부 소용없어진다.

**Dockerfile의 `CMD java -jar app.jar`가 바로 (나)다.** 대괄호 없이 쓴 명령([셸 형식](https://docs.docker.com/reference/dockerfile/#shell-and-exec-form))은 Docker가 `/bin/sh -c "java -jar app.jar"`로 바꿔 돌린다(`docker inspect`의 `Cmd`가 `["/bin/sh","-c","java …"]`였다). 대괄호로 써도 **맨 앞이 `sh`면 같다.** Spring 프로젝트에서 흔히 보는 `ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]`도 표의 참고 줄처럼 10초 · 137이었다.

**고치는 법은 자바를 PID 1로 만드는 것이다.**

- Dockerfile은 대괄호(exec 형식)로, **맨 앞을 `java`로** 쓴다: `ENTRYPOINT ["java", "-jar", "/app.jar"]`. 셸을 거치지 않고 자바가 바로 PID 1이 된다(가). ([Dockerfile 문서의 `ENTRYPOINT`](https://docs.docker.com/reference/dockerfile/#entrypoint)도 셸 형식이면 PID 1이 아니라 신호를 못 받는다고 적는다.)
- 시작 스크립트가 필요하면 마지막 줄에 **`exec`** 를 붙인다: `exec java -jar /app.jar`. `exec`는 셸이 자기 자리를 그 명령에게 넘겨주는 것이라([POSIX 셸 2.9.1.6절](https://pubs.opengroup.org/onlinepubs/9799919799/utilities/V3_chap02.html#tag_19_09_01_06)), 자바가 셸의 PID(1)를 물려받는다(다). 사실 이 이미지도 그렇게 한다. `eclipse-temurin` 이미지는 시작 스크립트(`/__cacert_entrypoint.sh`)가 먼저 뜨고, 마지막 줄 `exec "$@"`로 우리 명령에 자리를 넘긴다. (가)의 자바가 PID 1인 이유다.
- 쿠버네티스의 `command:` · `args:`도 셸 없이 바로 실행한다. 거기에 `sh -c`를 직접 쓰면 같은 문제가 생긴다([쿠버네티스 문서는 셸이 필요할 때 `/bin/sh -c`로 감싸라고 한다](https://kubernetes.io/docs/tasks/inject-data-application/define-command-argument-container/)).

**`--init`은 만능이 아니다.** [`--init`](https://docs.docker.com/reference/cli/docker/container/run/#init)은 작은 init 프로그램(`docker-init`, tini)을 PID 1로 세우고, 받은 신호를 **바로 아래 자식 하나**에게 넘긴다([tini README](https://github.com/krallin/tini)). (라)는 그 자식이 자바라서 잘 됐다. (마)는 자식이 `sh`라서 `sh`만 SIGTERM으로 죽었다. 그러자 `docker-init`도 끝났고, PID 1이 끝나면 커널이 컨테이너에 남은 프로세스를 SIGKILL로 정리한다. 자바는 신호를 받아 보지도 못했다. 0.2초 만에 143으로 끝나 **정상 종료처럼 보이지만**, 이 143은 `sh`가 SIGTERM으로 죽은 것을 `docker-init`이 셸 관례대로 128 + 15로 계산해 돌려준 값이다([bash 매뉴얼 Exit Status](https://www.gnu.org/software/bash/manual/html_node/Exit-Status.html) · [tini v0.19.0 소스](https://github.com/krallin/tini/blob/v0.19.0/src/tini.c#L572-L577)). 종료 코드만으로 판단하지 말고, 앱 로그에 Spring Boot의 종료 줄(`Commencing graceful shutdown` 등)이 있는지 본다.

**셸이 알아서 `exec`를 해 주길 기대하지 않는다.** 이 이미지의 `sh`인 dash 0.5.12는 명령이 하나뿐이어도 `exec`로 바꾸지 않았다. bash(5.3)는 `bash -c "…"`처럼 **명령 문자열**로 줄 때 마지막 명령을 스스로 `exec`로 바꿔 자바가 PID 1이 됐다. 하지만 `#!/bin/bash` **스크립트 파일**로 띄우면 바꾸지 않았다(검토자 확인). 스크립트를 bash로 바꿔도 고쳐지지 않는다. `exec`를 직접 쓴다.

> 대괄호 형식은 셸을 거치지 않아서 `$JAVA_OPTS` · `$PROFILE` 같은 환경 변수가 펼쳐지지 않는다. 그래서 `sh -c`를 쓰게 되는 일이 많다. 셸 없이 넘기는 길이 있다. JVM 옵션은 JVM이 직접 읽는 환경 변수 [`JAVA_TOOL_OPTIONS`](https://docs.oracle.com/en/java/javase/21/docs/specs/jvmti.html#tooloptions)로(`docker run -e JAVA_TOOL_OPTIONS=-Xmx256m …` → 시작할 때 `Picked up JAVA_TOOL_OPTIONS: -Xmx256m`이 찍히고 최대 힙이 256MB가 됐다), Spring 설정은 [Spring Boot가 직접 읽는 환경 변수](https://docs.spring.io/spring-boot/3.5/reference/features/external-config.html#features.external-config.typesafe-configuration-properties.relaxed-binding.environment-variables)로(`SPRING_PROFILES_ACTIVE=prod` → `spring.profiles.active`) 넘긴다.

### 직접 고쳐 보기

**(1) 직접 만들어 보고 고친다.** 에디터로 `build/c10/Dockerfile`을 만들고 아래를 적는다(첫 줄은 주석이다. `build/`는 git이 무시하는 폴더다).

```dockerfile
# build/c10/Dockerfile — 설명용 예시 (레포에 없음)
FROM eclipse-temurin:21-jdk
COPY . /app
CMD java $JAVA_OPTS -cp /app com.example.demo.notes.basics.ContainerDemo wait
```

이미지를 만들고(마지막 인자가 `COPY .`의 `.`가 될 폴더다), 위 3절 실험의 여섯 줄(`docker run`부터 `docker rm`까지)을 이미지 이름만 바꿔 돌린다.

```bash
# ContainerDemo.java · waitForSignal() — 위 Dockerfile 이미지로
docker build -t c10img -f build/c10/Dockerfile build/classes/java/main
docker run -d --name c10w -e JAVA_OPTS=-Xmx256m c10img
```

그다음 `ps` · `time docker stop` · 종료 코드 · `docker logs` · `docker rm`은 위와 같다. 10초 · 137 · 훅 없음을 확인했으면, `JAVA_OPTS`가 계속 먹히게 하면서 Dockerfile을 고친다. 다시 `docker build` → 같은 확인을 해서 PID 1이 `java`, 0.2초, 143, 훅 줄이 나오면 끝이다. 다 하면 `docker rmi c10img`로 이미지를 지운다.

**(2)** 이 시작 스크립트는 Dockerfile에서 `ENTRYPOINT ["/start.sh"]`(대괄호)로 띄운다. 무엇이 문제이고 어떻게 고칠까?

```sh
#!/bin/sh
# start.sh — 설명용 예시 (레포에 없음)
echo "starting with profile $PROFILE"
java -jar /app.jar --spring.profiles.active=$PROFILE
```

**(3)** 이 줄은 대괄호 형식인데 왜 3절 표의 (나)(셸이 자바를 띄움)와 같을까? 고쳐 본다.

```dockerfile
# Dockerfile 한 줄 — 설명용 예시 (레포에 없음)
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app.jar"]
```

<details>
<summary>답</summary>

(1) 두 가지 답이 있다. 대괄호로 쓰고 옵션은 `JAVA_TOOL_OPTIONS`로 넘기거나,

```dockerfile
# build/c10/Dockerfile의 CMD 줄 고친 것 — 설명용 예시 (레포에 없음)
CMD ["java", "-cp", "/app", \
     "com.example.demo.notes.basics.ContainerDemo", "wait"]
```

```bash
# ContainerDemo.java · waitForSignal() — 고친 이미지로
docker run -d --name c10w -e JAVA_TOOL_OPTIONS=-Xmx256m c10img
```

셸 형식을 두되 `exec`를 붙인다: `CMD exec java $JAVA_OPTS -cp /app …ContainerDemo wait`. 둘 다 세 번씩 돌려 0.2 ~ 0.3초 · 143 · 훅 있음이었고, 최대 힙은 256MB였다(`jcmd 1 VM.flags`). 앞의 것은 `docker logs` 첫 줄에 `Picked up JAVA_TOOL_OPTIONS: -Xmx256m`이, 뒤의 것은 `ps`의 PID 1에 `java -Xmx256m …`이 보였다.

(2) PID 1은 스크립트를 돌리는 `sh`이고 자바는 그 자식이다. 마지막 줄에 `exec`를 붙인다.

```sh
# start.sh 마지막 줄 고친 것 — 설명용 예시 (레포에 없음)
exec java -jar /app.jar --spring.profiles.active=$PROFILE
```

검토자가 `-e PROFILE=prod`로 돌려 `starting with profile prod` 뒤 PID 1이 `java`, 0.2초, 143, 훅 있음을 확인했다. 첫 줄을 `#!/bin/bash`로 바꾸는 것은 답이 아니다(3절 답 펼치기 표의 마지막 줄, `#!/bin/bash` 스크립트 파일).

(3) 대괄호 안의 맨 앞이 `sh`라서 PID 1은 `sh`다. `["sh", "-c", "exec java $JAVA_OPTS -jar /app.jar"]`처럼 `exec`를 넣거나, `["java", "-jar", "/app.jar"]`로 쓰고 옵션은 `JAVA_TOOL_OPTIONS`로 넘긴다.

</details>

---

## 4. 다 했다면

### 할 수 있다

- [ ] 컨테이너를 다시 시작할 때와 지우고 새로 띄울 때 무엇이 남는지 1절 출력으로 설명하고, 남겨야 하는 파일을 볼륨에 둘 수 있다
- [ ] 컨테이너 앱의 로그를 파일 대신 stdout으로 내야 하는 이유 두 가지를 말할 수 있다
- [ ] 컨테이너 안에서 `localhost`가 누구인지 말하고, DB 컨테이너 · 옆 서비스 · 내 컴퓨터를 각각 어떤 주소로 불러야 하는지(그리고 기본 네트워크에서는 이름이 안 된다는 것을) 안다
- [ ] 서버가 `127.0.0.1`에 귀를 열면 `-p`를 줘도 밖에서 안 되는 이유를, 컨테이너 주소로 직접 불러 본 결과로 설명할 수 있다
- [ ] `docker exec <이름> ps -o pid,ppid,args`로 PID 1을 확인하고, 그게 `sh`면 무엇이 잘못되는지(10초 대기, 137, 셧다운 훅 없음) 말할 수 있다
- [ ] 3절 "직접 고쳐 보기" 세 개를 답 없이 고칠 수 있고, (1)은 실제로 빌드해 0.2초 · 143 · 훅 줄을 확인할 수 있다
- [ ] 종료 코드 143만 보고 "정상 종료됐다"고 단정할 수 없는 경우(3절 (마) `--init` + `sh -c`)를 말할 수 있다

### 기억할 것 셋

| 무엇        | 한 줄                                                                                                  |
| ----------- | ------------------------------------------------------------------------------------------------------ |
| 파일        | 컨테이너 안의 파일은 배포 때 사라진다. 남길 것은 볼륨, 로그는 stdout                                   |
| `localhost` | 컨테이너 자신이다. 옆 서비스는 (직접 만든 네트워크에서) 이름으로 부르고, 서버는 `0.0.0.0`에 귀를 연다  |
| PID 1       | `docker stop`의 신호는 PID 1만 받는다. 맨 앞이 `java`인 대괄호 형식이나 `exec`로 자바를 PID 1로 만든다 |

### 지금은 건너뛰어도 되는 것

| 주제                                        | 이런 일이 생기면 펼친다                                                                      | 어디서                                                                                                                                                                                                                        |
| ------------------------------------------- | -------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 이미지 레이어와 빌드 캐시, 멀티 스테이지    | 이미지가 크거나 빌드가 매번 처음부터 돌 때                                                   | [Docker 문서 "Build cache"](https://docs.docker.com/build/cache/), [Spring Boot 문서 "Container Images"](https://docs.spring.io/spring-boot/3.5/reference/packaging/container-images/index.html)(`bootBuildImage` · 계층 jar) |
| 메모리 · CPU 제한과 JVM                     | 컨테이너가 137로 죽거나, 힙 크기 · GC가 예상과 다를 때                                       | [컨테이너 JVM 노트](../container-jvm/concept.md)                                                                                                                                                                              |
| 종료 예산 · `preStop` · 로드밸런서와의 순서 | 자바가 PID 1인데도 배포 때 요청이 끊길 때                                                    | [배포 생명주기 노트](../deploy/concept.md)                                                                                                                                                                                    |
| PID 1의 다른 일 — 좀비 프로세스 거두기      | 앱이 자식 프로세스를 많이 띄우고 `ps`에 `<defunct>`가 쌓일 때                                | [`--init`](https://docs.docker.com/reference/cli/docker/container/run/#init)([tini](https://github.com/krallin/tini)) 문서                                                                                                    |
| 셸 스크립트의 `trap`과 신호                 | 시작 스크립트가 종료 때 정리 작업을 해야 할 때. `trap`이 있으면 143인데 훅 없음이 될 수 있다 | [review-10.md](review-10.md)의 검토자 실험                                                                                                                                                                                    |
| 네트워크 종류(bridge · host)와 DNS          | 리눅스에서 `host.docker.internal`이 없거나, 컨테이너가 호스트 서버에 못 닿을 때              | [Docker 문서 "Networking"](https://docs.docker.com/engine/network/)                                                                                                                                                           |
| 볼륨과 바인드 마운트의 권한                 | 볼륨에 쓰다가 `Permission denied`가 날 때(컨테이너 사용자와 소유자가 다름)                   | [Docker 문서 "Volumes"](https://docs.docker.com/engine/storage/volumes/), [09 4절 "Too many open files"](09-files-disk.md#4-too-many-open-files)의 괄호 표                                                                    |

다음: [배포 생명주기 노트](../deploy/concept.md)를 읽을 때 "자바가 PID 1이다"를 전제로 읽는다. 그 전제가 깨지면 그 노트의 설정이 하나도 돌지 않는다. 기초의 마지막 장은 [11. 보안](11-security.md)이다.

[기초 목차](README.md)
