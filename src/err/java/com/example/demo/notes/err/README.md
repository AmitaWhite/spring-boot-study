# notes.err — 예외가 HTTP 응답이 될 때

노트: [docs/notes/error-response](../../../../../../../../docs/notes/error-response/concept.md)

| 파일           | 하는 일                                                                                                                                         |
| -------------- | ----------------------------------------------------------------------------------------------------------------------------------------------- |
| `ErrApp`       | 실험 앱과 컨트롤러(예외를 던지는 주소 · `@Valid` · `@Validated` · `@ResponseStatus` · 커밋 뒤 실패 · `@Async`). 레포 앱과 따로 뜬다             |
| `Advices`      | 시나리오별 `@RestControllerAdvice`. 프로필(`naive` · `handler` · `order1` · `order2` · `log`)로 하나씩 켠다                                     |
| `Extras`       | 예외를 던지는 필터와 `@EnableAsync`(`outside`), 트랜잭션 서비스(6절), 찍고 다시 던지는 서비스(7절), Security 설정 · `@PreAuthorize` 주소(`sec`) |
| `ExceptionSpy` | 관찰용. 디스패처 서블릿 안에서 난 예외 이름만 적는다(출력의 `MVC 예외:` 줄). 응답 · 로그는 바꾸지 않는다                                        |
| `LogTap`       | WARN 이상 로그를 모아 한 줄씩 요약한다(출력의 `로그 N줄:`)                                                                                      |
| `ErrLab`       | 시나리오를 골라 `127.0.0.1`의 빈 포트에 띄우고, `HttpClient`로 실제 요청을 보내 결과를 찍는다                                                   |

```bash
./gradlew -q errLab -Pscenario=basic
```

시나리오: `basic` · `mock` · `valid` · `advice` · `handler` · `problem` · `order` · `outside` · `async` · `tx` · `log` · `sec`. 앱 설정은 `-Pargs='--server.error.include-message=always'`처럼 넘긴다. 자세한 것은 [runbook](../../../../../../../../docs/notes/error-response/runbook.md).

`spring-boot-starter-validation`과 `spring-boot-starter-security`는 소스 세트 `err`(`errImplementation`)에만 들어 있다. Security는 `sec` 시나리오에서만 켜고, 다른 시나리오는 Security 자동 설정을 빼고 띄운다(`ErrLab.start`). 앱이 뜨지 못하면 `앱 시작 실패:`와 맨 안쪽 원인을 찍는다.
