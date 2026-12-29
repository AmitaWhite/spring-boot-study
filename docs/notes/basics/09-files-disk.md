# 09. 파일과 디스크 — 운영에서 만나는 다섯 장면

[02. 운영체제](02-os.md)는 파일이 디스크까지 가는 길(페이지 캐시 · `fsync` · 크래시)을 다뤘다. 이 문서는 그 길 위에서 **실제로 장애가 되는 장면**을 다룬다.
"디스크가 꽉 찼어요", "로그를 지웠는데 용량이 그대로예요", "`Too many open files`가 떠요", "재시작했더니 설정 파일이 비어 있어요". 실무에서 한 번은 듣는 말들이다. 장면마다 직접 일으켜 보고, 무엇을 보면 원인이 보이는지 확인한다.

> 이 문서가 받쳐 주는 노트: [배포 생명주기](../deploy/concept.md) (재시작 · 롤링), [관측 비용](../observability/concept.md) (로그 파일), [컨테이너 JVM](../container-jvm/concept.md) (컨테이너 안의 한도).
>
> 먼저 보면 좋은 것: [02. 운영체제](02-os.md) 7절(페이지 캐시) · 8절(파일 디스크립터), [08. 예외](08-exceptions.md) 4절(try-with-resources).
>
> 읽는 데 30분쯤 걸린다. **예측 질문이 나오면 답을 펼치기 전에 먼저 적는다.**

## 목차

1. [파일 크기는 셋이다 — ls · du · df](#1-파일-크기는-셋이다--ls--du--df)
2. [지웠는데 공간이 안 돌아온다](#2-지웠는데-공간이-안-돌아온다)
3. [디스크가 꽉 차면](#3-디스크가-꽉-차면)
4. [Too many open files](#4-too-many-open-files)
5. [반쯤 쓴 파일 — 덮어쓰기 대신 이름 바꾸기](#5-반쯤-쓴-파일--덮어쓰기-대신-이름-바꾸기)
6. [다 했다면](#6-다-했다면)

실험은 파일 하나 `src/main/java/com/example/demo/notes/basics/FileDemo.java`에 절마다 메서드 하나로 들어 있다. 레포 루트(클론한 폴더, `build.gradle`이 있는 곳)에서 절 번호를 넘겨 돌린다. 1 · 5절이 만든 파일은 `build/files-demo/`에 생기고 끝나면 지워진다. 컨테이너에서 도는 2 ~ 4절의 파일은 컨테이너 안에만 생겼다가 컨테이너와 함께 사라진다. 장면마다 다루는 파일이 다르다. 1절은 크기를 비교할 파일 셋, 2 · 3절은 로그 파일 `app.log`(3절에는 설정 파일 `settings.properties`도), 4절은 열기만 하는 작은 파일 `config.txt`, 5절은 2,000줄짜리 설정 파일이다.

```bash
# FileDemo.java · main() — -Pargs=절 번호, runMain은 build.gradle
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.FileDemo -Pargs=1
```

**2 · 3 · 4절은 컨테이너 안에서 돌린다.** 디스크를 진짜로 채우거나 열린 파일 한도를 넘기는 실험이라, 내 컴퓨터 대신 크기와 한도를 작게 준 리눅스 컨테이너에서 한다. 서버(리눅스)에서 보게 될 메시지와도 같다. 이미지는 [컨테이너 JVM 노트](../container-jvm/concept.md)에서 쓴 `eclipse-temurin:21-jdk`이고, Docker가 필요하다. 먼저 한 번 컴파일해 둔다.

```bash
# 컴파일만 한다 (결과는 build/classes/java/main)
./gradlew -q compileJava
```

명령 블록에서 `#` 뒤는 설명이다. zsh는 기본 설정에서 줄 끝의 `#`을 명령의 일부로 읽으므로([zsh 옵션 `INTERACTIVE_COMMENTS`](https://zsh.sourceforge.io/Doc/Release/Options.html#index-INTERACTIVE_005fCOMMENTS)), 그대로 붙여 넣으려면 먼저 `setopt interactivecomments`를 한 번 친다(fish · bash · oh-my-zsh는 그대로 된다. bash는 대화형 셸에서 기본으로 켜져 있다 — [man 1 bash](https://man7.org/linux/man-pages/man1/bash.1.html)의 `interactive_comments`).

컨테이너 명령에 나오는 옵션은 이런 뜻이다([Docker `run` 문서의 `--ulimit`](https://docs.docker.com/reference/cli/docker/container/run/#ulimit) · [Docker tmpfs 문서](https://docs.docker.com/engine/storage/tmpfs/) · soft · hard는 [man 2 getrlimit](https://man7.org/linux/man-pages/man2/getrlimit.2.html)).

| 옵션                                        | 뜻                                                                                                                                                                                                         |
| ------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `-v "$PWD/build/classes/java/main:/app:ro"` | 방금 컴파일한 클래스 폴더를 컨테이너 안 `/app`에 읽기 전용(`ro`)으로 보여 준다                                                                                                                             |
| `--tmpfs /data:size=20m`                    | 컨테이너 안에 크기 20MB짜리 `/data`를 만든다. **메모리 위의 디스크**(tmpfs)라 그만큼 Docker의 메모리를 쓴다                                                                                                |
| `--ulimit nofile=256:256`                   | 열린 파일 한도. 앞이 soft(지금 적용되는 값), 뒤가 hard(올릴 수 있는 최대). 둘을 같게 주는 이유는 JVM이 시작할 때 soft를 hard까지 스스로 올리기 때문이다([4절 Too many open files](#4-too-many-open-files)) |
| `--user 1000:1000 -w /tmp`                  | root가 아닌 사용자로, `/tmp`에서 돈다. root는 권한을 무시해서 [4절](#4-too-many-open-files)의 `Permission denied` 비교가 안 보인다                                                                         |

> 측정: MacBook Pro 2018 · macOS 15(APFS) · JDK 21 (Corretto) / 컨테이너는 OrbStack · `eclipse-temurin:21-jdk`(21.0.13.1). 2026-12-23. 1 ~ 4절은 세 번 돌려 출력이 같았고(4절은 pipe · socket 번호만 달랐다), 5절은 세 번의 숫자를 모두 적었다. 초안을 검토자 둘(초보 독자, 사실 · 실험)이 읽고 지적한 것을 반영했다 — [review-09.md](review-09.md).

---

## 1. 파일 크기는 셋이다 — ls · du · df

- `ls -l`이 보여 주는 크기 — 파일의 **길이**(읽으면 나오는 바이트 수).
- `du` — 그 파일이 디스크에서 **실제로 차지한 공간**([man 1 du](https://man7.org/linux/man-pages/man1/du.1.html)).
- `df` — 디스크 전체에서 **남은 공간**([man 1 df](https://man7.org/linux/man-pages/man1/df.1.html)).

셋은 자주 다르다. 실험은 파일 셋을 만들고 `ls`와 `du` 값을 나란히 찍는다.

**실험 준비**: `build/files-demo/`에 파일 셋을 만든다. `tiny.txt`는 글자 `a` 하나(1바이트), `full.bin`은 0을 100MB 실제로 쓴 파일, `sparse.bin`은 아무것도 쓰지 않고 길이만 100MB로 늘린 파일이다. 크기를 찍고 나면 지운다.

**출력 읽는 법**: 프로그램은 절마다 `## N절 · …` 제목 줄을 먼저 찍고, 결과는 그 아래 두 칸 들여 쓴 줄에 찍는다(이 문서의 모든 실험이 같다). 숫자의 쉼표는 세 자리마다 찍은 것이다. 1절의 `ls 크기`는 자바 `Files.size`(파일 길이, 바이트), `du 차지한 공간`은 `du -k`가 돌려준 값(KB)이다.

```java
// FileDemo.java · section1() · 일부
Files.writeString(tiny, "a");                    // 1바이트
Files.write(full, new byte[100 * 1024 * 1024]);  // 0을 100MB 실제로 쓴다
try (var f = new RandomAccessFile(sparse.toFile(), "rw")) {
    f.setLength(100L * 1024 * 1024);             // 길이만 100MB로 늘린다
}
```

**예측**: 세 파일의 `du`(KB)는 각각 얼마일까? 특히 `tiny.txt`(1바이트)와 `sparse.bin`(길이 100MB)은?

```bash
# FileDemo.java · main() → section1()
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.FileDemo -Pargs=1
```

<details>
<summary>답 펼치기</summary>

```text
## 1절 · 같은 파일, 크기 셋
  파일          ls 크기(바이트)   du 차지한 공간(KB)
  tiny.txt                   1                    4
  full.bin         104,857,600              102,400
  sparse.bin       104,857,600                    0
```

- **1바이트 파일도 4KB를 차지한다.** 디스크는 바이트가 아니라 **블록**(여기서는 4KB) 단위로 나눠 준다([stat(3type)](https://man7.org/linux/man-pages/man3/stat.3type.html)의 `st_blocks`). 작은 파일 수십만 개가 생각보다 큰 공간을 먹는 이유다.
- **길이 100MB인데 0KB.** `setLength`로 길이만 늘린 파일은 쓴 적 없는 곳에 블록을 주지 않는다. 읽으면 0이 나올 뿐이다([man 2 ftruncate](https://man7.org/linux/man-pages/man2/ftruncate.2.html): 늘어난 부분은 0으로 읽힌다). 이런 파일을 **희소 파일**(sparse file)이라 한다. 반대로 `full.bin`은 0을 **실제로 써서** 블록을 다 받았다.
- 그래서 "폴더 크기"를 `ls`로 더하면 틀린다. 어디가 공간을 먹는지는 `du`로 본다.

```bash
# 설명용 명령 (레포에 없음) — 보고 싶은 폴더에서
du -sh * | sort -h      # 이 폴더의 항목별 실제 크기, 큰 것이 아래로
df -h .                 # 이 폴더가 있는 디스크의 남은 공간
```

</details>

---

## 2. 지웠는데 공간이 안 돌아온다

디스크가 찼다는 알림을 받고 큰 로그 파일을 지웠다. 실험은 300MB 파일을 만들고, **읽는 스트림을 연 채로** 그 파일을 지운다.

```java
// FileDemo.java · section2() · 일부 (찍는 줄은 주석으로 줄임)
try (InputStream in = new FileInputStream(log.toFile())) {  // 누군가 읽는 중
    Files.delete(log);
    // 빈 공간 · 목록 · 지워진 채 열린 파일을 찍는다
}
// 닫은 뒤 빈 공간을 다시 찍는다
```

**실험 준비**: `log`는 `/data/app.log`다. 여기에 300MB(글자 `x`)를 쓴 뒤, 읽기 스트림을 연 채로 지운다. 빈 공간은 처음 · 300MB 쓴 뒤 · 지운 뒤 · 닫은 뒤 네 번 MB로 찍는다. 지운 뒤에는 목록에 이름이 보이는지(`Files.exists`)와, 이 프로세스가 열어 둔 파일 중 지워진 것을 찍는다.

**예측**: 300MB는 언제 빈 공간으로 돌아올까? (가) 지운 즉시 (나) 몇 초 뒤 (다) 스트림을 닫을 때 (라) 프로세스가 끝날 때

컨테이너 안의 400MB짜리 디스크(`/data`)에서 돌린다.

```bash
# FileDemo.java · main() → section2() (컨테이너 안에서)
docker run --rm -v "$PWD/build/classes/java/main:/app:ro" \
  --tmpfs /data:size=400m eclipse-temurin:21-jdk \
  java -cp /app com.example.demo.notes.basics.FileDemo 2
```

<details>
<summary>답 펼치기</summary>

```text
## 2절 · 300MB 로그 파일을 누가 열어 둔 채 지운다 (/data)
  처음 빈 공간               =   400 MB
  300MB 쓴 뒤                =   100 MB
  지운 뒤 (아직 열려 있음)   =   100 MB   목록에 보이나? false
  이 프로세스가 열어 둔 파일 중 지워진 것:
    /proc/self/fd/4 -> /data/app.log (deleted)
  닫은 뒤                    =   400 MB
```

- **지워도 공간은 그대로였고, 닫은 순간 돌아왔다.** "지우기"는 폴더에서 **이름**을 떼는 일이다. 파일의 내용(블록)은 그 파일을 가리키는 것이 하나도 없을 때 풀린다([man 2 unlink](https://man7.org/linux/man-pages/man2/unlink.2.html)). 이름이 없어져도 누가 열어 두고 있으면(fd) 내용은 남는다.
- 리눅스에서는 `/proc/<pid>/fd/`에 **`(deleted)`** 가 붙은 채 보인다. `/proc`는 커널이 프로세스마다의 정보를 파일처럼 보여 주는 가상 폴더이고([man 5 proc](https://man7.org/linux/man-pages/man5/proc.5.html)), `<pid>`는 프로세스 번호다. 서버에서는 이렇게 찾는다(`12345` 자리에 찾은 번호를 넣는다).

  ```bash
  # 설명용 명령 (레포에 없음) — 서버에서
  pgrep -f app.jar                        # 앱의 pid 찾기 (jps -l 도 된다)
  ls -l /proc/12345/fd | grep deleted     # 그 프로세스가 붙잡은 지운 파일
  sudo lsof +L1                           # 전체에서 (이름이 0개인 열린 파일)
  ```

  앱이 다른 계정으로 돌면 앞에 `sudo`를 붙인다. [`lsof`](https://man7.org/linux/man-pages/man8/lsof.8.html)는 설치되지 않은 서버도 있어서 `/proc` 쪽이 늘 된다.

- 실무에서 흔한 장면: 앱이 쓰고 있는 로그 파일을 `rm`으로 지운다. 앱은 계속 그 (이름 없는) 파일에 쓰고, 공간은 계속 줄어든다. 고치는 길은 둘이다. 앱을 재시작해 파일을 닫게 하거나, 지우는 대신 **비운다**(`: > app.log`, 같은 파일의 길이를 0으로, [POSIX 셸 2.7.2절](https://pubs.opengroup.org/onlinepubs/9799919799/utilities/V3_chap02.html#tag_19_07_02)). 같은 컨테이너에서 셸로 확인했다. 300MB 파일을 열어 둔 채 비우자 바로 300MB가 돌아왔다. 그다음은 여는 방식에 따라 갈렸다.
  - **이어 쓰기 모드**(`>>`, 자바 `new FileOutputStream(path, true)`, 로그 라이브러리의 보통 설정 — [Logback `FileAppender`](https://logback.qos.ch/manual/appenders-console-file.html#FileAppender)는 `append` 기본값이 true)로 연 쪽이 한 줄을 더 쓰면 파일 앞에 붙었다([man 2 open](https://man7.org/linux/man-pages/man2/open.2.html)의 `O_APPEND`: 쓸 때마다 끝에서). `ls` 3바이트.
  - **이어 쓰기가 아닌 모드**(`>`, 자바 `new FileOutputStream(path)`의 기본)로 연 쪽은 자기가 쓰던 위치(300MB 지점)에 이어 썼다([man 2 write](https://man7.org/linux/man-pages/man2/write.2.html): 지금 위치에서 쓴다). `ls`는 다시 314,572,803바이트인데 `du`는 4KB, 1절의 **희소 파일**이 됐다. 공간은 돌아왔지만 `ls`만 보면 안 비워진 것처럼 보인다. 로그는 처음부터 로그 라이브러리의 롤링(날짜 · 크기별로 새 파일, 개수 제한, [Logback `SizeAndTimeBasedRollingPolicy`](https://logback.qos.ch/manual/appenders-rolling.html#SizeAndTimeBasedRollingPolicy))에 맡긴다.

**맥에서 돌리면** (`-Pargs=2`): 지운 파일은 `lsof +L1`에서 링크 수 0으로 보였다. APFS는 빈 공간 숫자가 조금 늦게 바뀌어서, 닫은 바로 그 순간 읽은 값은 그대로였고 10 ~ 13ms 뒤 300MB가 돌아왔다(세 번). 숫자가 바로 바뀌는 컨테이너 쪽을 본문에 썼다.

</details>

---

## 3. 디스크가 꽉 차면

로그가 디스크를 다 채웠다. 그 순간 앱에서는 무슨 일이 생길까?

실험은 20MB짜리 디스크에 로그를 끝없이 쓴다. 1MB씩 쓰다가 안 들어가면 4KB씩, 그다음 1바이트씩 써서 끝까지 채운다. 꽉 찬 뒤 **다른 파일**(설정 파일)에 한 줄을 써 보고, 로그를 지운 뒤 다시 써 본다.

**실험 준비**: 컨테이너 안 20MB 디스크 `/data`에서 돈다(쓸 수 있는 64MB 이하의 `/data`가 없으면 안내 한 줄만 찍고 끝난다). 로그는 `/data/app.log`이고 덩어리마다 `flush()`한다. 설정 파일에 쓰는 한 줄은 `mode=on\n`(8바이트)이다. 출력의 `남은 공간`은 자바 `getUsableSpace`(이 JVM이 쓸 수 있는 바이트)다.

**예측**: 두 가지.

1. 꽉 찼을 때 자바는 조용히 덜 쓰고 넘어갈까, 예외를 낼까? 예외라면 클래스 이름은?
2. 꽉 찬 상태에서 `Files.writeString(settings, "mode=on\n")`을 부르면, 예외가 난 뒤 `settings.properties`는 어떤 상태일까?

```bash
# FileDemo.java · main() → section3() (컨테이너 안에서)
docker run --rm -v "$PWD/build/classes/java/main:/app:ro" \
  --tmpfs /data:size=20m eclipse-temurin:21-jdk \
  java -cp /app com.example.demo.notes.basics.FileDemo 3
```

<details>
<summary>답 펼치기</summary>

```text
## 3절 · 20MB 디스크에 로그를 계속 쓴다 (1MB씩, 안 들어가면
    4KB씩, 그다음 1바이트씩)
  20,971,520 바이트 쓴 뒤 → java.io.IOException: No space left on device
  app.log 크기 = 20,971,520 바이트, 남은 공간 = 0 바이트
  이제 다른 파일에 한 줄 쓰기:
    java.io.IOException: No space left on device
    settings.properties 는 생겼나? true, 크기 = 0
  app.log 를 지운 뒤 다시 쓰기:
    성공, 크기 = 8
```

1. **예외다.** `IOException: No space left on device`. 운영체제의 오류 이름으로는 `ENOSPC`다([man 3 errno](https://man7.org/linux/man-pages/man3/errno.3.html), [man 2 write](https://man7.org/linux/man-pages/man2/write.2.html#ERRORS)). 메시지가 같으니 로그에서 이 문장으로 찾는다.
2. **파일은 생겼는데 비어 있다(0바이트).** 파일 만들기(이름 달기)는 블록이 거의 필요 없어서 성공하고, 내용 쓰기에서 실패했다. 예외를 잡고 넘어가면 **빈 설정 파일**이 남는다. 다음 재시작에 앱이 이 파일을 읽으면? 설정 파일을 덮어쓰다 도중에 죽어도 반쪽 파일이 남는다. 막는 길은 임시 파일에 다 쓴 뒤 이름을 바꾸는 것이다([5절 반쯤 쓴 파일](#5-반쯤-쓴-파일--덮어쓰기-대신-이름-바꾸기)).

- 끝까지 채워야 이렇게 된다. 검토자가 tmpfs 대신 실제 파일시스템(20MB ext4)에서 1MB씩만 쓰는 첫 버전을 돌리자, 1MB가 안 되는 틈이 남아 설정 파일 쓰기는 **성공**했다. 덩어리를 줄여 끝까지 채우면 ext4에서도 0바이트 파일이 남았다. ext4는 root용 예약 공간(만들 때 기본 5%, [man 8 mke2fs](https://man7.org/linux/man-pages/man8/mke2fs.8.html)의 `-m`)이 있어서, 일반 사용자에게 남은 공간이 0이어도 `df`의 숫자로는 0이 아니게 보일 수 있다.
- 디스크가 차면 실패하는 건 로그만이 아니다. 같은 디스크를 쓰는 모든 것, 즉 업로드 임시 파일, DB(같은 디스크라면), 심지어 로그를 남기려는 다른 프로그램까지 같이 멈춘다. 공간을 비우면 바로 다시 된다(마지막 줄).
- 그래서 디스크는 **꽉 차기 전에** 알림을 건다(예: 80%). 로그 롤링에 개수 · 전체 크기 상한을 둔다([Spring Boot 3.5 로그 파일 롤링](https://docs.spring.io/spring-boot/3.5/reference/features/logging.html#features.logging.file-rotation)의 `max-history` · `total-size-cap`).

서버에서 `No space left on device`를 보면 이 순서로 본다.

```bash
# 설명용 명령 (레포에 없음) — 서버에서
df -h                              # ① 어느 디스크가 찼나
sudo du -xh -d 1 /var | sort -h    # ② 그 디스크의 큰 폴더 (한 단계씩)
```

②에서 찾은 크기의 합이 ①의 사용량보다 **훨씬 작으면** [2절 지웠는데 공간이 안 돌아온다](#2-지웠는데-공간이-안-돌아온다)의 지워진 채 열린 파일을 의심한다. `-x`는 다른 디스크로 넘어가지 않게, `-d 1`은 한 단계 깊이까지만 센다.

</details>

---

## 4. Too many open files

[02. 운영체제 8절 파일 디스크립터](02-os.md#8-파일-디스크립터--열린-것마다-붙는-번호)에서 봤듯 파일 · 소켓을 열 때마다 번호(fd)가 하나씩 붙고, 프로세스마다 한도가 있다. `close()`를 잊으면 어떻게 되는지 본다.

```java
// FileDemo.java · section4() · 일부
List<InputStream> leaked = new ArrayList<>();
while (true) {
    leaked.add(new FileInputStream(f.toFile()));  // close() 를 잊었다
}
```

**실험 준비**: 열린 파일 한도를 soft · hard 모두 256으로 준 컨테이너에서, root가 아닌 사용자(1000)로 돈다(한도가 4096보다 크면 안내 한 줄만 찍고 끝난다). 위 코드의 `f`는 `build/files-demo/config.txt`(글자 `x` 하나)다. 시작 전에 아무도 안 듣는 포트(`127.0.0.1:9`)에 소켓을 한 번 붙여 본다. 실제 앱처럼 소켓을 써 본 상태에서 시작하려는 것이다. 그다음 순서: 처음 열린 fd 목록 → 닫지 않고 계속 열기 → 같은 상태에서 NIO로 열기 · 소켓 열기 → 전부 닫기 → try-with-resources로 만 번 → 비교용으로 없는 파일 · 권한 000 파일 열기.

**예측**: 한도를 256으로 준 컨테이너에서 돌린다. 몇 개까지 열릴까? 256개 전부일까, 그보다 적을까? 그 상태에서 **소켓**(DB 연결, HTTP 호출)을 하나 열면?

```bash
# FileDemo.java · main() → section4() (컨테이너 안에서)
docker run --rm -v "$PWD/build/classes/java/main:/app:ro" \
  --ulimit nofile=256:256 --user 1000:1000 -w /tmp \
  eclipse-temurin:21-jdk \
  java -cp /app com.example.demo.notes.basics.FileDemo 4
```

<details>
<summary>답 펼치기</summary>

```text
## 4절 · 파일을 열기만 하고 닫지 않는다 (한도 256)
  시작할 때 이미 열려 있는 수 = 5 (/proc/self/fd):
    0 -> /dev/null
    1 -> pipe:[…]
    2 -> pipe:[…]
    3 -> /opt/java/openjdk/lib/modules
    4 -> socket:[…]
  251개 열고, 그다음 번 → java.io.FileNotFoundException:
      build/files-demo/config.txt (Too many open files)
  같은 상태에서 NIO(Files.newInputStream)로 열기:
    java.nio.file.FileSystemException:
      build/files-demo/config.txt: Too many open files
  이 상태에서 소켓 하나 열기:
    java.net.SocketException: Too many open files
  전부 닫은 뒤 열린 수 = 5
  try-with-resources 로 10,000번 열고 닫기 = 10000번 성공
  비교 — 같은 FileNotFoundException, 괄호 안이 다르다:
    FileNotFoundException: build/files-demo/no-such.txt
      (No such file or directory)
    FileNotFoundException: build/files-demo/locked.txt
      (Permission denied)
```

(예외 줄은 한 줄인데 접었다. pipe · socket 번호는 실행마다 달라서 줄였다. `0 -> /dev/null`처럼 화살표 왼쪽이 fd 번호, 오른쪽이 그 번호가 가리키는 것이다.)

- **251개가 열리고 252번째에서 실패했다.** 한도 256에서 JVM이 이미 쓰던 5개를 뺀 수다. 출력 맨 위가 그 5개다. stdin(`/dev/null`) · stdout · stderr, JDK 표준 클래스 파일(`lib/modules`), 그리고 소켓을 처음 쓸 때 JDK가 붙잡아 두는 소켓 하나.
- 파일이 있는데도 이름이 **`FileNotFoundException`** 이다. 없을 때만이 아니라 "어떤 이유로든 읽으려고 열 수 없을 때" 나는 예외다([JDK 21 `FileInputStream` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/io/FileInputStream.html#%3Cinit%3E(java.io.File))). 메시지 괄호 안을 봐야 한다. 맨 아래 비교처럼 같은 예외라도 괄호가 원인을 가른다.

  | 괄호 안                     | 뜻                                    |
  | --------------------------- | ------------------------------------- |
  | `No such file or directory` | 경로가 틀렸다                         |
  | `Permission denied`         | 권한이 없다 (root로 돌리면 안 보인다) |
  | `Too many open files`       | fd 한도 — 어딘가에서 닫지 않고 있다   |

  NIO(`Files.newInputStream` · `Files.readString`)로 열면 이름이 `FileSystemException`이고, 괄호 대신 `경로: Too many open files`처럼 콜론 뒤에 붙는다.
- **소켓도 같이 막혔다.** 소켓도 fd라서([man 2 socket](https://man7.org/linux/man-pages/man2/socket.2.html)), 파일을 새게 한 코드 때문에 새 DB 연결 · HTTP 호출이 실패한다. 이미 맺어 둔 커넥션 풀의 연결은 fd를 이미 가지고 있으니, 터지는 건 새 연결을 만들 때다. 로그 맨 위에는 Hikari · Spring 예외가 보이고 원인은 아래에 있다. **`Caused by:`를 끝까지 내려가** `Too many open files`를 찾는다([08. 예외 5절 감쌀 때 cause를 넘긴다](08-exceptions.md#5-감쌀-때-cause를-넘긴다)).
- 닫으면 바로 회복된다. **try-with-resources로 쓰고 바로 닫으면** 만 번을 열어도 문제가 없다([08. 예외 4절 try · catch · finally](08-exceptions.md#4-try--catch--finally--무엇이-언제-도나)). 이것들도 `try (…)`로 연다: `FileInputStream` · `Files.newInputStream` · `Files.lines` · `Files.list` · `Files.walk`(스트림도 파일을 연다, [`Files.list` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/file/Files.html#list(java.nio.file.Path))의 API Note), Spring `Resource.getInputStream()` · `MultipartFile.getInputStream()`, JDBC `Connection` · `Statement` · `ResultSet`.

서버에서는 이렇게 본다.

```bash
# 설명용 명령 (레포에 없음) — <pid>에 앱의 pid를 넣는다
cat /proc/<pid>/limits | grep "open files"   # 한도
ls /proc/<pid>/fd | wc -l                     # 지금 열린 수
```

열린 수가 시간이 갈수록 계속 늘기만 한다면 어딘가에서 새고 있다.

`limits`를 읽을 때 하나 조심한다. 리눅스의 JVM은 시작할 때 soft 한도를 hard 한도까지 스스로 올린다(`-XX:+MaxFDLimit`, 기본으로 켜짐, [JDK 21 `java` 명령 문서](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html#advanced-runtime-options-for-java)). 검토자가 `--ulimit nofile=256:1024`로 띄우자 자바 프로세스의 한도는 1024였다. 셸의 `ulimit -n`(soft)과 자바가 실제로 받은 값이 다를 수 있으니 `/proc/<pid>/limits`([man 5 proc_pid_limits](https://man7.org/linux/man-pages/man5/proc_pid_limits.5.html))로 본다. 실험이 soft · hard를 같게 준 이유다.

**직접 고쳐 보기.** 아래 메서드는 부를 때마다 fd를 하나씩 샌다. 고쳐 본다.

```java
// 설명용 예시 (레포에 없음)
static int countLines(Path p) throws IOException {
    BufferedReader r = Files.newBufferedReader(p);
    return (int) r.lines().count();
}
```

<details>
<summary>답</summary>

```java
// 설명용 예시 (레포에 없음) — 위 메서드를 고친 답
static int countLines(Path p) throws IOException {
    try (BufferedReader r = Files.newBufferedReader(p)) {
        return (int) r.lines().count();
    }
}
```

`return`으로 나가도 `try`가 `close()`를 부른다([08. 예외 4절 try · catch · finally](08-exceptions.md#4-try--catch--finally--무엇이-언제-도나)의 (a) try 안에서 return). `try (Stream<String> s = Files.lines(p)) { return (int) s.count(); }`도 같다.

</details>

</details>

---

## 5. 반쯤 쓴 파일 — 덮어쓰기 대신 이름 바꾸기

설정 파일(2,000줄)을 새 버전으로 바꾼다. 흔한 코드는 그 파일을 그대로 열어 다시 쓴다(`Files.newBufferedWriter(conf)`). 열면 파일이 0바이트로 비워지고([`Files.newBufferedWriter` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/file/Files.html#newBufferedWriter(java.nio.file.Path,java.nio.charset.Charset,java.nio.file.OpenOption...)): 옵션이 없으면 `TRUNCATE_EXISTING`), 그다음 내용이 차례로 들어간다.

다른 길은 **임시 파일에 다 쓴 뒤 이름을 바꾸는 것**이다.

```java
// 설명용 예시 (레포에 없음) — 실제 코드는 FileDemo.java · replaceWhileReading()
Path tmp = Files.createTempFile(conf.getParent(), "app", ".tmp");
Files.writeString(tmp, newContent);  // 같은 폴더의 임시 파일에 다 쓴다
Files.move(tmp, conf, StandardCopyOption.ATOMIC_MOVE);  // 이름을 바꿔 덮는다
```

[`createTempFile`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/file/Files.html#createTempFile(java.nio.file.Path,java.lang.String,java.lang.String,java.nio.file.attribute.FileAttribute...))은 겹치지 않는 이름을 만들어 준다(서버 두 대 · 스레드 둘이 동시에 써도 임시 파일끼리 안 부딪힌다). [`ATOMIC_MOVE`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/file/Files.html#move(java.nio.file.Path,java.nio.file.Path,java.nio.file.CopyOption...))를 주면 다른 옵션은 무시되고, 대상이 있을 때 덮을지 예외를 낼지는 구현에 따라 다르다. 리눅스 · 맥은 덮는다. 실험 코드는 이름이 고정된 `app.properties.tmp`를 쓴다.

실험은 두 상황을 본다. (가) 다른 스레드가 쉬지 않고 읽는 동안 새 버전을 20번 쓴다(두 방법을 한 번씩 미리 돌려 JIT를 데운 뒤 잰다). (나) 다른 JVM이 새 버전을 한 줄씩 천천히 쓰다가, 1,000줄쯤 썼을 때 `kill -9`로 죽는다.

**실험 준비**: 설정 파일은 첫 줄 `version=N`, 가운데 `key1=value1` ~ `key1998=value1998`, 끝 줄 `end=N`인 2,000줄이다(N이 버전). 처음에 `version=1` 파일을 만들어 둔다. (가)의 읽는 쪽은 `Files.readAllLines`로 쉬지 않고 읽어, 2,000줄이고 끝 줄이 `end=`로 시작하면 온전, 0줄이면 빈 파일, 그 밖은 반쪽으로 센다. 쓰는 쪽은 버전 2 ~ 21을 5ms 간격으로 쓴다. (나)의 다른 JVM은 `version=2`를 첫 줄로 한 줄에 1ms씩 쓰고, 파일이 20,000바이트(약 1,000줄)를 넘으면 `kill -9`(자바 `destroyForcibly`)로 죽인다. 출력의 `반쪽` 수에는 빈 파일도 들어 있고, 괄호가 그중 빈 파일 수다.

**예측**: (가)에서 읽는 쪽이 "반쪽 파일"(2,000줄이 안 되거나 끝줄이 없는 파일)을 본 횟수는 두 방법 각각 0번일까, 아닐까? (나)에서 죽은 뒤 남은 파일의 첫 줄은 `version=1` · `version=2` · 빈 파일 중 무엇일까?

```bash
# FileDemo.java · main() → section5()
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.FileDemo -Pargs=5
```

<details>
<summary>답 펼치기</summary>

```text
## 5절 · 설정 파일(2000줄)을 새 버전으로 바꾸는 동안 다른 스레드가 읽는다
  그 자리에 덮어쓰기      읽기  1,654번 · 온전  1,608 · 반쪽   46 (빈 파일 25)
  임시 파일 + 이름 바꾸기 읽기  1,569번 · 온전  1,569 · 반쪽    0 (빈 파일 0)

## 5절 · 덮어쓰는 도중에 프로세스가 죽으면 (kill -9, 다른 JVM)
  그 자리에 덮어쓰기      남은 줄 1,235 · 첫 줄 version=2 · 반쪽
  임시 파일 + 이름 바꾸기 남은 줄 2,000 · 첫 줄 version=1 · 온전함
```

세 번 돌린 숫자는 이렇다. 반쪽 수는 매번 달랐지만 0이 된 적은 없고, 이름 바꾸기는 매번 0이었다.

| 회차 | 덮어쓰기: 읽기 · 반쪽   | 이름 바꾸기: 읽기 · 반쪽 | 죽은 뒤 덮어쓰기 남은 줄 | 죽은 뒤 이름 바꾸기 |
| ---- | ----------------------- | ------------------------ | ------------------------ | ------------------- |
| 1    | 1,654 · 46 (빈 파일 25) | 1,569 · 0                | 1,235 (반쪽)             | 2,000 (옛 버전)     |
| 2    | 1,530 · 57 (빈 파일 34) | 1,463 · 0                | 1,237 (반쪽)             | 2,000 (옛 버전)     |
| 3    | 1,696 · 53 (빈 파일 26) | 1,454 · 0                | 1,238 (반쪽)             | 2,000 (옛 버전)     |

- **덮어쓰기는 쓰는 동안 반쪽이 보인다.** 열자마자 비워지고 조금씩 채워지니, 그 사이에 읽으면 빈 파일이나 앞부분만 있는 파일을 읽는다. 반쪽의 절반쯤이 **0바이트 빈 파일**이었다. 죽으면 **반쪽이 그대로 남는다.** [3절 디스크가 꽉 차면](#3-디스크가-꽉-차면)의 "빈 설정 파일"과 같은 결과다.
- **이름 바꾸기는 옛 것 아니면 새 것이다.** 같은 디스크 안에서 이름 바꾸기는 한 번에 일어난다(원자적, [man 2 rename](https://man7.org/linux/man-pages/man2/rename.2.html)). 읽는 쪽은 옛 파일 전체나 새 파일 전체 중 하나만 본다. 도중에 죽으면 임시 파일만 반쪽으로 남고, 진짜 파일은 옛 버전 그대로다.
- 조건: 임시 파일은 **같은 폴더**에 만든다. 다른 디스크로의 이동은 복사 + 지우기가 되어 한 번에 일어나지 않는다. `ATOMIC_MOVE`면 예외가 난다. 컨테이너의 `/tmp`에서 마운트한 폴더로 옮길 때가 흔한 예다. 같은 이미지에서 `/tmp`에서 tmpfs로 옮기자 `AtomicMoveNotSupportedException: /tmp/a.tmp -> /data/a: Invalid cross-device link`가 났다.
- 이름을 바꾸기 전에 이미 파일을 열어 둔 쪽은 계속 옛 내용을 읽는다. 2절과 같은 원리(이름과 내용은 따로)다.
- 설정 파일 말고도 같은 패턴이 필요한 곳: 업로드한 파일을 저장할 때, 배치가 만든 CSV를 다른 시스템이 폴더에서 집어 갈 때(반쪽 CSV를 집어 가지 않게).
- 첫 버전의 실험은 두 방법을 데우지 않고 돌려서, 먼저 돈 덮어쓰기가 덜 읽었다(약 700번 대 1,580번). 검토자가 순서를 바꾸자 뒤집혔다. JIT 예열 차이였다. 지금은 미리 한 번씩 돌린 뒤 잰다.

**전원이 나가는 경우는 다르다.** `kill -9`는 프로세스만 죽인다. 이미 운영체제에 넘긴 내용은 살아 있다([02. 운영체제 7-6절 프로세스 크래시 · OS 크래시 · 정전](02-os.md#7-6-무엇이-무엇을-지우나--프로세스-크래시--os-크래시--정전)). 정전까지 견디려면 이름을 바꾸기 전에 임시 파일을 `fsync`해야 한다. 그 이야기는 [내구성 노트 6-1 rename은 원자적이지만 내구적이지 않다](../durability/concept.md#6-1-rename은-원자적이지만-내구적이지-않다)에 있다.

</details>

---

## 6. 다 했다면

### 할 수 있다

- [ ] `ls`의 크기와 `du`의 크기가 왜 다른지 1절 출력(1바이트 → 4KB, 희소 파일 0KB)으로 설명할 수 있다
- [ ] "로그를 지웠는데 용량이 그대로"라는 말을 들으면, 무엇이 원인인지 말하고 `/proc/<pid>/fd` 또는 `lsof +L1`로 찾을 수 있다
- [ ] 쓰고 있는 로그 파일을 지우는 대신 무엇을 해야 하는지 두 가지(재시작, 비우기)를 말할 수 있다
- [ ] 로그에서 `No space left on device`를 보면 3절의 순서(`df -h` → `du -xh -d 1`, 합이 모자라면 2절)로, `Too many open files`를 보면 `/proc/<pid>/limits` · 열린 수로 확인할 수 있다
- [ ] `FileNotFoundException`의 괄호(`No such file or directory` · `Permission denied` · `Too many open files`)를 보고 원인을 가를 수 있다
- [ ] 4절 "직접 고쳐 보기"를 답 없이 고칠 수 있고, `Files.lines` · `Files.list`도 닫아야 하는 이유를 말할 수 있다
- [ ] 설정 파일을 바꾸는 코드를 "같은 폴더의 임시 파일 + `ATOMIC_MOVE`"로 쓸 수 있고, 덮어쓰기가 왜 위험한지 5절 출력으로 보여 줄 수 있다

### 기억할 것 셋

| 무엇        | 한 줄                                                                                  |
| ----------- | -------------------------------------------------------------------------------------- |
| 지우기      | 이름을 떼는 일이다. 누가 열어 두고 있으면 공간은 닫을 때 돌아온다                      |
| fd 한도     | 파일과 소켓이 같은 한도를 나눠 쓴다. 파일을 새게 하면 DB 연결이 실패한다               |
| 파일 바꾸기 | 덮어쓰면 쓰는 동안 · 죽은 뒤 반쪽이 보인다. 같은 폴더의 임시 파일에 쓰고 이름을 바꾼다 |

### 지금은 건너뛰어도 되는 것

| 주제                                                | 이런 일이 생기면 펼친다                                                                           | 어디서                                                                                                                                 |
| --------------------------------------------------- | ------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------- |
| inode가 바닥남                                      | `df -h`는 여유가 있는데 `No space left on device`가 날 때. 작은 파일이 수백만 개                  | `df -i`, 파일시스템 문서                                                                                                               |
| 로그 롤링 설정(크기 · 개수 · 압축)                  | 로그 파일이 한없이 커지거나 오래된 파일이 안 지워질 때                                            | [Logback `SizeAndTimeBasedRollingPolicy` 문서](https://logback.qos.ch/manual/appenders-rolling.html#SizeAndTimeBasedRollingPolicy)     |
| `logrotate`의 `copytruncate` 대 `create`            | 서버의 `logrotate`가 앱 로그를 돌리는데 2절 증상이 날 때                                          | [`man logrotate`](https://man7.org/linux/man-pages/man8/logrotate.8.html)                                                              |
| 정전에도 안전한 파일 바꾸기                         | 임시 파일 + 이름 바꾸기로도 정전 뒤 빈 파일이 남을 때                                             | [내구성 노트 6절](../durability/concept.md#6-파일시스템이-지켜-주는-것-안-지켜-주는-것)                                                |
| 컨테이너의 디스크와 한도                            | 컨테이너 안에서 2 ~ 4절 증상을 볼 때. 쓰기 계층 · 볼륨 · `--ulimit`                               | [10 1절](10-container.md#1-지우면-사라지는-파일--쓰기-계층과-볼륨), [컨테이너 JVM 노트](../container-jvm/concept.md)                   |
| 파일 락(`FileLock`)                                 | 서버 두 대 · 프로세스 둘이 같은 파일을 쓸 때                                                      | [`FileChannel.lock` javadoc](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/channels/FileChannel.html#lock())   |
| 이름 바꾸기가 잃는 것                               | 덮은 뒤 권한 · 소유자가 바뀌었거나, 심볼릭 링크가 일반 파일이 됐을 때. 새 파일로 갈아 끼우기 때문 | [`rename(2)`](https://man7.org/linux/man-pages/man2/rename.2.html)                                                                     |
| 소켓을 처음 만들 때의 `ExceptionInInitializerError` | fd 한도에 걸린 상태에서 처음 소켓을 만들면 `Error`가 난다. 실험은 그래서 소켓을 미리 한 번 연다   | `FileDemo` 4절 주석                                                                                                                    |

다음: [10. 컨테이너](10-container.md). 그리고 배포 · 운영 줄기의 노트([배포 생명주기](../deploy/concept.md), [관측 비용](../observability/concept.md))에서 재시작 · 로그 파일이 나오면 이 문서의 2 · 3 · 5절(지웠는데 안 돌아오는 공간 · 꽉 찬 디스크 · 반쯤 쓴 파일)을 떠올린다.

[기초 목차](README.md)
