# notes/tcp — TCP 연결이 느릴 때

[TCP 노트](../../../../../../../../docs/notes/tcp/concept.md)의 실험 코드다. 실행 절차와 실제 출력은 [런북](../../../../../../../../docs/notes/tcp/runbook.md)에 있다.

별도 소스 세트 `src/tcp`에 있고, 새 의존성은 없다. Linux에서 재려고 Docker와 이미지 `eclipse-temurin:21-jdk`를 쓴다. 컨테이너는 `tcp-lab-<클래스>` 이름으로 뜨고 끝나면 지워진다. 포트는 컨테이너 밖으로 열지 않는다.

| 파일           | 절  | 무엇을 재나                                                                                      |
| -------------- | --- | ------------------------------------------------------------------------------------------------ |
| `Nagle.java`   | 2   | 작은 `write` 두 번 → 왕복 200번의 p50. `split` · `nodelay` · `one` · `buffered`                  |
| `Churn.java`   | 3   | 요청마다 새 연결 vs 연결 하나, 누가 먼저 닫나, 초당 몇 번. 끝나고 TIME_WAIT를 쪽별로 센다        |
| `PerDest.java` | 3-4 | 9090 → 9091 → 9090으로 연결 열고 닫기를 실패할 때까지. 임시 포트 한도가 목적지마다 따로인지 본다 |
| `Backlog.java` | 4   | 작은 accept 대기열이 찬 뒤 connect가 얼마나 걸리고 어떻게 끝나나                                 |

```bash
./gradlew -q tcpLab -Pmain=Nagle -Pargs=split
./gradlew -q tcpLab -Pmain=Churn -Pargs='20000 new client'
./gradlew -q tcpLab -Pmain=Churn -Pargs='5000 new client' \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50999'
./gradlew -q tcpLab -Pmain=Churn -Pargs='3000 new client 0 400' \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50999'
./gradlew -q tcpLab -Pmain=PerDest \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50099'
./gradlew -q tcpLab -Pmain=Backlog -Pargs='2 15000 2500'
./gradlew -q tcpLocal -Pmain=Nagle -Pargs=split
```

- `tcpLab`은 컨테이너에서, `tcpLocal`은 맥에서 바로 돌린다. `-Psysctl`(쉼표로 여러 개)은 `tcpLab`만 받고, 그 컨테이너 안에서만 바뀐다. 값 안의 띄어쓰기는 그대로 넘어간다.
- `Churn` 인자: 횟수, `new` · `keep`, `client` · `server`, 지켜볼 초(0 = 안 봄), 초당 요청 수(0 = 최대한 빨리).
- Gradle은 JDK 17로 띄운다(레포 규칙).
- `Churn`의 TIME_WAIT 세기는 Linux의 `/proc/net/tcp`를 읽는다. 맥(`tcpLocal`)에서는 세지 못하고, 맥의 임시 포트를 쓰게 되니 `Churn` · `Backlog` · `PerDest`는 `tcpLab`으로 돌린다.
- `Backlog`에 타임아웃 0을 주면 연결 하나에 2분 넘게 기다린다. 전체가 7분 가까이 걸린다.
