# notes.aop — 내 어노테이션이 안 먹을 때

노트: [docs/notes/annotation-aop](../../../../../../../../docs/notes/annotation-aop/concept.md)

| 파일                            | 하는 일                                                                                                                                          |
| ------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------ |
| `Timed`                         | 이 노트의 중심. `@Retention(RUNTIME)` · `@Target({METHOD, TYPE})`, 요소 `value` 하나                                                             |
| `TimedNoRet`                    | `@Retention`만 뺀 `@Timed`(4절)                                                                                                                  |
| `TimedOrder` · `TimedOrderNoAlias` | `@Timed`를 메타로 단 합성 어노테이션. 뒤의 것은 `@AliasFor`만 없다(6절)                                                                      |
| `Tagged` · `TaggedPlain`        | 클래스에 붙이는 꼬리표. `@Inherited`가 있고 없고만 다르다(9절 표)                                                                                |
| `Aspects`                       | 읽는 쪽(애스펙트) 모음. 기준 `TimedAspect`, 값을 묶는 `TimedValueAspect`, 포인트컷을 일부러 틀린 셋, 8-1의 `OtherAspect`, 3-2의 예외를 삼키는 · 잘못 돌려주는 애스펙트, `@TimedNoRet`용 둘, 5 · 6절용 넷 |
| `Services`                      | 실험 대상 빈. `OrderService`(1 · 2절) · `CallService` · `Warmup`(3-1) · `FakeTxManager` · `Writer` · `Calc`(3-2) · `NoRetService`(4절) · `PayApi` · `PayService` · `OrderMapper` · `PayTxApi` · `ClassLevelService`(5절) · `MetaService`(6절) |
| `reader/`                       | 2-1. `@Aspect`만 붙은 애스펙트와 서비스를 스캔한다                                                                                               |
| `lib/`                          | 2-1. `@Aspect @Component`를 다 붙였지만 스캔 밖에 있는 애스펙트(공통 jar 흉내)                                                                   |
| `other/`                        | 2-2. 다른 패키지에서 짧은 이름 `@annotation(Timed)`를 쓴 애스펙트                                                                                |
| `stereo/`                       | 4절. `@Component`를 메타로 단 내 스테레오타입(`RUNTIME` · `@Retention` 없음)                                                                     |
| `WebApp`                        | 7절. 컨트롤러 셋과 `HandlerInterceptor`. `127.0.0.1:18330`에 뜬다                                                                                 |
| `Hits`                          | 애스펙트가 찍은 줄을 센다(출력의 `찍힌 줄 N`). `note`는 세지 않는 줄(본문 · 가짜 트랜잭션 매니저)                                               |
| `AopLab`                        | 시나리오를 골라 작은 Boot 컨텍스트를 띄우고(컴포넌트 스캔 없이, 필요한 빈만), 메서드를 불러 결과와 줄 수를 찍는다                                |

```bash
./gradlew -q aopLab -Pscenario=first
```

시나리오: `first` · `reader` · `call` · `advice` · `retention` · `where` · `meta` · `web`. 앱 설정은 `-Pargs='--logging.level.org.springframework.aop.aspectj=debug'`처럼 넘긴다(모든 컨텍스트에 들어간다). 자세한 것은 [runbook](../../../../../../../../docs/notes/annotation-aop/runbook.md).

`spring-boot-starter-aop`(새로 받음)와 `spring-boot-starter-web` · `spring-tx`(둘 다 캐시에 있던 것)는 소스 세트 `aop`(`aopImplementation`)에만 들어 있다. 레포 앱(`src/main`)의 클래스패스는 바뀌지 않는다. 앱이 뜨지 못하면 `앱 시작 실패:`와 맨 안쪽 원인을 찍는다.

애스펙트 클래스에 `@Component`가 없는 것은 일부러다. 시나리오마다 필요한 애스펙트만 빈으로 올리려고 `AopLab.start(…, sources)`로 하나씩 등록한다. 실무 코드라면 `@Aspect`와 `@Component`를 같이 붙인다(노트 2-1).
