# Spring Playground

여러 책과 자료로 학습한 Spring / Spring Boot 개념을 **직접 실행해서 확인**하며 정리하는 연습용 프로젝트다.

- **Spring Boot** 3.5.15
- **Java** 17
- **Gradle** (wrapper 포함)
- **H2** 인메모리 DB + Spring Data JPA

---

## 학습 자료

| 문서 | 내용 |
|---|---|
| [docs/SPRING_CONCEPT.md](docs/SPRING_CONCEPT.md) | 개념 정리 — IoC/DI, Bean 생명주기, DispatcherServlet, 어노테이션 조합, 스코프 |
| [docs/SPRING_RUNBOOK.md](docs/SPRING_RUNBOOK.md) | 실습 10개 — 직접 실행하며 확인하는 절차 |
| [docs/spring-lifecycle.html](docs/spring-lifecycle.html) | 인터랙티브 시각화 (브라우저로 열기) |

시각화 페이지는 의존성이 없는 단일 HTML이라 클론 후 바로 열면 된다.

```bash
open docs/spring-lifecycle.html
```

---

## 실행

```bash
./gradlew bootRun
```

`Unable to locate a Java Runtime`이 나오면 JDK 17을 지정한다.

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 17) ./gradlew bootRun
```

8080 포트가 이미 쓰이고 있으면 다른 포트로 띄운다.

```bash
./gradlew bootRun --args='--server.port=8081'
```

---

## 엔드포인트

### coffee — JPA + `CrudRepository`

| 메서드 | 경로 | 설명 |
|---|---|---|
| `GET` | `/api/coffees` | 전체 조회 |
| `GET` | `/api/coffees/{id}` | 단건 조회 |
| `POST` | `/api/coffees` | 등록 |
| `PUT` | `/api/coffees/{id}` | 수정 (없으면 201) |
| `DELETE` | `/api/coffees/{id}` | 삭제 |
| `GET` | `/greeting` | `@Value` 프로퍼티 주입 확인 |

### product — 인메모리 `Map` 기반 3계층

| 메서드 | 경로 | 설명 |
|---|---|---|
| `GET` | `/products/{id}` | 상품명 조회 |
| `GET` | `/productsDetail/{id}` | 상품 상세 |
| `POST` | `/products` | 등록 |
| `GET` | `/note` | Repository 직접 호출 |

### lifecycle — 학습 전용

| 메서드 | 경로 | 설명 |
|---|---|---|
| `GET` | `/lifecycle/scope` | 싱글톤 vs 프로토타입 인스턴스 비교 |
| `GET` | `/lifecycle/bean-info` | 주입된 객체의 실제 런타임 타입 |
| `GET` | `/lifecycle/beans` | 컨테이너에 등록된 빈 목록 |

### 컨테이너 들여다보기 (Actuator)

| 경로 | 설명 |
|---|---|
| `/actuator/beans` | 등록된 모든 빈과 의존 관계 |
| `/actuator/mappings` | URL → 핸들러 메서드 매핑 표 |
| `/actuator/env` | 프로퍼티와 그 출처·우선순위 |
| `/actuator/conditions` | 자동 설정이 적용/미적용된 이유 |
| `/h2-console` | JDBC URL `jdbc:h2:mem:demodb`, User `sa`, 비밀번호 없음 |

> ⚠️ `application.properties`의 actuator 노출 설정과 `management.endpoint.env.show-values=ALWAYS`는
> **학습용**이다. 내부 구조와 설정값이 그대로 드러나므로 운영 환경에서는 켜면 안 된다.

---

## 패키지 구조

```
com.example.demo
├── coffee      JPA + Spring Data 리포지토리
├── product     인메모리 3계층 (@Repository / @Service / @RestController)
└── lifecycle   생명주기·스코프 실습 전용 (삭제해도 나머지는 동작)
```

`lifecycle` 패키지는 학습이 끝나면 통째로 지워도 된다. 자세한 내용은
[해당 패키지 README](src/main/java/com/example/demo/lifecycle/README.md) 참고.
