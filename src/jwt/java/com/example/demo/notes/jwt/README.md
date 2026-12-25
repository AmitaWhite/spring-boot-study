# src/jwt — JWT 노트의 실험 코드

[docs/notes/jwt/concept.md](../../../../../../../../docs/notes/jwt/concept.md)의 실험이다. 명령과 원본 출력은 [runbook.md](../../../../../../../../docs/notes/jwt/runbook.md).

| 파일          | 하는 일                                                                                            |
| ------------- | -------------------------------------------------------------------------------------------------- |
| `JwtApp.java` | 실험 앱. 토큰 발급 · 검증(HS256), 권한 변환, 막을 목록 검증기, 쿠키 resolver                       |
| `JwtLab.java` | 시나리오(`see` · `sign` · `exp` · `logout` · `where` · `serve`)를 돌리고 결과를 80열 안으로 찍는다 |

```bash
./gradlew -q jwtLab -Pscenario=see
```

서버는 `127.0.0.1:18320`에만 뜬다. 비밀 키를 코드에 둔 것은 실험이라서다.
