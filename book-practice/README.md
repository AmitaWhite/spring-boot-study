# book-practice — 책을 따라 직접 쓰는 곳

「처음부터 제대로 배우는 스프링부트」를 따라가며 **학습자가 직접 치는** 프로젝트다. 레포 루트 프로젝트(Gradle 이름 `demo`)와는 따로 빌드되는 별도 Gradle 프로젝트다.

- 처음 상태는 start.spring.io가 만들어 주는 것과 같은 빈 앱이다(Spring Web만). 의존성은 책 진도에 맞춰 `build.gradle`에 직접 더한다.
- 패키지는 `com.example.book`이다. 책과 같은 이름을 쓰고 싶으면 바꿔도 된다.
- 레포 루트 프로젝트의 `coffee` · `product` 패키지는 노트(특히 Spring 기초 노트)가 기대고 있어서 **고치지 않고 그대로 둔다.** 책을 따라 바꾸는 코드는 여기에 새로 쓴다.

## 실행

이 폴더에서 실행한다.

```bash
cd book-practice
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn ./gradlew bootRun
```

- 기본 포트는 8080이다. 레포 루트 앱과 동시에 띄우려면 한쪽 포트를 바꾼다(`--args='--server.port=8081'`).
- IntelliJ에서는 이 폴더의 `build.gradle`을 Gradle 프로젝트로 따로 연결해야 인식한다(Gradle 창 → `+` → `book-practice/build.gradle`).
- 코드 포맷은 레포 루트와 같은 규칙이다(`../gradle/format.gradle`). 컴파일할 때 자동으로 맞춰지고, 바로 맞추려면 이 폴더에서 `./gradlew format`. 친 내용은 그대로이고 들여쓰기 · 줄바꿈만 바뀐다.

## 장별 기록

책 진도 정리는 [docs/book/](../docs/book/README.md)에 장마다 남긴다.
