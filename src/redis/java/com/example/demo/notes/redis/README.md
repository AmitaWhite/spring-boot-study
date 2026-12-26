# src/redis — Redis 실무 노트의 실험 코드

[docs/notes/redis/concept.md](../../../../../../../../docs/notes/redis/concept.md)의 실험이다. 명령과 원본 출력은 [runbook.md](../../../../../../../../docs/notes/redis/runbook.md).

| 파일              | 하는 일                                                                                                   |
| ----------------- | --------------------------------------------------------------------------------------------------------- |
| `RedisLab.java`   | 시나리오를 고른다. `slow`(느린 명령 · SLOWLOG · LATENCY · SCAN)와 `bigkey`(크기 재기 · HGETALL · DEL · UNLINK)도 여기 있다 |
| `TimeoutLab.java` | `timeout` — Spring Boot가 만든 `StringRedisTemplate`으로 명령 타임아웃 · 타임아웃 뒤의 쓰기 · 공유 커넥션 |
| `ReplicaLab.java` | `lag` · `failover` · `wait` — 마스터 하나 + 레플리카 둘. 컨테이너를 죽이고 네트워크를 뗐다 붙인다       |
| `Probe.java`      | 옆 연결에서 1ms마다 GET을 보내는 탐침(열린 루프). 지연은 "보냈어야 할 시각"부터 잰다                     |
| `Redis.java`      | 공용 도구 — Lettuce 연결, `DEBUG` 같은 날 명령, `docker` · 컨테이너 안의 `redis-cli`                      |

```bash
sh docs/notes/redis/lab.sh up        # 컨테이너 넷 (127.0.0.1:18390 ~ 18393)
./gradlew -q redisLab -Pscenario=slow
sh docs/notes/redis/lab.sh down
```

웹 서버는 띄우지 않는다. 컨테이너는 `DEBUG` 명령을 켠 실험용이다. 운영 Redis에서는 켜지 않는다.
