# basics 패키지 — 기초 개념 데모

[기초 개념 문서](../../../../../../../../docs/notes/basics/README.md)의 "직접 해 보기"에 쓰는 작은 `main` 프로그램들이다.
Spring 앱을 띄우지 않는 순수 자바라 앱(`bootRun`)에 영향이 없고, 패키지째 지워도 나머지는 동작한다. `ServletDemo`만 내장 Tomcat과 spring-web의 `RequestContextHolder`를 쓴다(앱과 따로, 포트 8093 · 8094).

| 클래스                          | 보는 것                                                                                                       | 문서           |
| ------------------------------- | ------------------------------------------------------------------------------------------------------------- | -------------- |
| `MemoryLatencyDemo`             | 배열이 캐시를 넘칠 때마다 계단처럼 느려지는 접근 시간                                                         | 01 4-3절       |
| `ThreadCountDemo`               | 자바 스레드 = OS 스레드, VSZ와 RSS                                                                            | 02 3-3 · 6-2   |
| `Counter`                       | `count++`의 바이트코드 (`javap -c -p`로 본다)                                                                 | 03 2절         |
| `StackDepthDemo`                | 스레드 스택 크기(`-Xss`)에 따라 재귀가 몇 번에서 터지나                                                       | 03 3-2절       |
| `GarbageDemo`                   | 금방 버리는 객체 vs 붙잡는 객체 — GC 로그와 OOM                                                               | 03 6-4절       |
| `DeadlockDemo`                  | 락 순서가 엇갈리면 데드락, 고정하면 해결                                                                      | 06 7절         |
| `VisibilityDemo`                | `volatile` 없는 플래그는 다른 스레드에 영원히 안 보인다                                                       | 06 8절         |
| `ServletDemo`                   | Spring 없이 서블릿 하나 — 스레드 · 호출 스택 · 세션 · 서버 두 대 · `RequestContextHolder`                     | 07 2 ~ 7절     |
| `ExceptionDemo`                 | 스택 트레이스 · 체크 예외 컴파일(javac API) · `finally` · cause · 삼키기 · H2 예외 번역                       | 08 1 · 3 ~ 7절 |
| `FileDemo`                      | 희소 파일 · 열린 채 지운 파일 · 꽉 찬 디스크 · fd 한도 · 덮어쓰기 대 이름 바꾸기 (2 ~ 4절은 docker)           | 09 1 ~ 5절     |
| `ContainerDemo`                 | 컨테이너 안에서 `log` · `serve` · `call` · `wait` (모두 docker로)                                             | 10 1 ~ 3절     |
| `SecurityDemo`                  | SQL 주입 · 로그 주입 · 솔트와 느린 해시 · 인코딩 · 암호화 · 해시 · `toString`과 예외 메시지로 새는 비밀값                            | 11 2 ~ 4절     |
| `AnnotationDemo`                | 붙이기만 한 어노테이션 · 보존 정책 · `@Target` · `getAnnotation`의 동적 프록시 · `@Inherited` · `@Repeatable` | 12 1 ~ 6절     |
| `ScaleDemo`                     | 앱 두 대 앞의 nginx(3절은 docker) · 큐 대 동기 · 큐와 로그 · `hash % N` 대 일관 해싱 · RAID 패리티                | 13 3 · 4 · 6 · 7절 |
| `session/SessionOverrideAnswer` | 07 8절 연습(`src/practice/.../session`)의 정답지                                                              | 07 8절         |

경쟁 조건 데모(`RaceConditionDemo`)는 스레드 모델 노트와 같이 쓰려고 `notes/threads/basics/`에 있다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.DeadlockDemo
```

JVM 옵션은 `-Pjvm`, 프로그램 인자는 `-Pargs`로 넘긴다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.GarbageDemo \
  -Pjvm='-Xmx64m -Xlog:gc::uptime' -Pargs=leak
```
