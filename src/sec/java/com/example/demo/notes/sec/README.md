# notes.sec — Spring Security 필터 체인 실험

노트: [docs/notes/security-chain](../../../../../../../../docs/notes/security-chain/concept.md)

| 파일          | 하는 일                                                                                   |
| ------------- | ----------------------------------------------------------------------------------------- |
| `SecApp`      | 실험 앱과 작은 컨트롤러. 레포 앱(`DemoApplication`)과 따로 뜬다                          |
| `Chains`      | 시나리오별 보안 설정(프로필 = 시나리오), 실험용 필터 넷, 대조 횟수를 세는 `PasswordEncoder` |
| `SecLab`      | 시나리오를 골라 `127.0.0.1:8096`에 띄우고 HTTP 요청을 보내 결과를 찍는다                  |

```bash
./gradlew -q secLab -Pscenario=chain
```

시나리오: `chain` · `deny` · `trace` · `csrf` · `filter` · `thread` · `inherit` · `hash`. 자세한 것은 [runbook](../../../../../../../../docs/notes/security-chain/runbook.md).

`spring-boot-starter-security`는 소스 세트 `sec`(`secImplementation`)에만 들어 있다.
