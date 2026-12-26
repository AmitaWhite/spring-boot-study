# src/proxy — 리버스 프록시 노트의 실험 코드

[docs/notes/reverse-proxy/concept.md](../../../../../../../../docs/notes/reverse-proxy/concept.md)의 실험이다. 명령과 원본 출력은 [runbook.md](../../../../../../../../docs/notes/reverse-proxy/runbook.md).

| 파일              | 하는 일                                                                                                       |
| ----------------- | ------------------------------------------------------------------------------------------------------------- |
| `ProxyApp.java`   | 프록시 뒤에 서는 Spring 앱. 오래 걸리는 일 · 누구냐(`whoami`) · 카운터 · 업로드 · Location 을 만드는 주소들 |
| `RawBackend.java` | 소켓으로 짠 "일부러 끊는" 백엔드. 응답 없이 닫기 · RST · 본문 반쯤 쓰고 닫기 · 처리하고 끊기 · 받은 요청 머리 돌려주기(`/echo`) |
| `ProxyLab.java`   | 시나리오를 고른다. 앱을 이 JVM 안에 띄우고, 프록시 컨테이너를 띄우고, curl 로 보내고, 프록시 로그를 찍는다     |

```bash
./gradlew -q proxyLab -Pscenario=gateway
```

앱은 `127.0.0.1:18361` · `18362`, 끊는 백엔드는 `18366`에만 뜬다. 프록시 컨테이너(`proxy-nginx` · `proxy-caddy`)는
[run-proxy.sh](../../../../../../../../docs/notes/reverse-proxy/run-proxy.sh)로 띄우고 시나리오가 끝나면 내린다.
