# notes/cache — 캐시 실험 (`@Cacheable` · Redis · MyBatis)

[캐시 노트](../../../../../../../../docs/notes/cache/concept.md)의 실험 코드다. 실행 절차와 실제 출력은 [런북](../../../../../../../../docs/notes/cache/runbook.md)에 있다.

이 코드는 별도 소스 세트 `src/cache`에 있다. 이 노트를 위해 받은 라이브러리 `spring-boot-starter-data-redis` · `mybatis-spring-boot-starter`(3.0.5)를 레포 앱(`src/main`)에 섞지 않기 위해서다. `src/cache` 폴더와 `build.gradle`의 "docs/notes/cache" 블록을 지우면 나머지는 그대로 동작한다.

Docker와 이미지 `redis:7-alpine` · `mysql:8.0`이 있어야 한다. 실험 컨테이너는 `cache-lab-redis`(127.0.0.1:18379) · `cache-lab-mysql`(127.0.0.1:18306)이고, 끝나도 다음 실행을 위해 남겨 둔다. 지우는 법은 런북 13절.

```bash
./gradlew -q cacheLab -Pscenario=key
./gradlew -q cacheLab -Pscenario=evict -Pargs='--ca.part=timeline'
./gradlew -q cacheLab -Pscenario=outage -Pargs='--ca.only=1,3'
```

(Gradle은 JDK 17로 띄운다. 런북 0절의 `env JAVA_HOME=…` 형태를 쓴다.)

| 시나리오   | 무엇을 보나                                                   | 노트  |
| ---------- | ------------------------------------------------------------- | ----- |
| `hit`      | Zipf 요청에서 캐시 크기 · 교체 정책마다 적중률 (Docker 없음)  | 10절  |
| `proxy`    | `@Cacheable`이 걸리는 호출 · 안 걸리는 호출, MyBatis 1차 캐시 | 3절   |
| `key`      | 키 실수 다섯 가지 (Redis · 로컬)                              | 4절   |
| `nulls`    | 없는 id · `null` 캐싱 · 빈 리스트 · "없음"의 TTL              | 5절   |
| `serial`   | JDK · JSON 직렬화 크기 · 시간, 클래스가 바뀐 채 배포          | 6절   |
| `evict`    | 지우는 순서 타임라인 · 방법 10가지의 낡은 값 수               | 7절   |
| `stampede` | 만료 한 번의 DB 조회, 막는 법, TTL 지터, 남은 잠금            | 8절   |
| `outage`   | Redis를 멈추거나 끌 때 상품 API · `/ping`                     | 9절   |
| `policy`   | 진짜 Redis의 `maxmemory` · 교체 정책                          | 10절  |
| `cost`     | `KEYS` · `SCAN` · 큰 값 · 큰 키 삭제가 옆 연결을 붙잡는 시간  | 11절  |

| 파일 · 폴더            | 하는 일                                                                                     |
| ---------------------- | ------------------------------------------------------------------------------------------- |
| `CacheLab.java`        | 시나리오 이름으로 실험의 `main`을 부른다                                                    |
| `common/Box.java`      | 컨테이너 띄우기 · 다시 쓰기, `products` 10만 행 넣기, `redis-cli`                           |
| `common/OpenLoop.java` | 열린 루프 부하기. 보냈어야 할 시각부터 지연을 재고, 제 시각에 못 보낸 실행을 표시한다       |
| `common/Zipf.java`     | 씨앗을 고정한 Zipf 난수                                                                     |
| `common/Lat.java`      | 지연 표본 · 백분위수(가장 가까운 순위)                                                      |
| `app/`                 | 상품 POJO · MyBatis 매퍼 · DB 조회 세는 인터셉터 · 실험용 Spring Boot 시작 도우미           |
| `sc/`                  | 시나리오별 실험 (`ProxyLab` · `KeyLab` · … · `CostLab`). `sc/ser/`는 직렬화 버전 실험용 클래스 |
| `sim/HitSim.java`      | 적중률 시뮬레이션                                                                           |
