# Redis 분산 락 — SET key value NX PX ttl
# 서버가 여러 대면 synchronized 같은 JVM 안 잠금은 소용없다. 모두가 보는 곳(Redis)에 깃발을 꽂는다.
#   기본: A가 TTL(1초)보다 오래 일하다가 그냥 DEL → B의 락을 지워 버린다
#   SAFE=1: "내 토큰일 때만 지운다"를 Lua 로 원자적으로 → B의 락은 안전
TITLE="Redis 락 — 만료 뒤 남의 락을 지우는 사고 (SAFE=${SAFE:=0})"
ENGINE=redis
setup() { q "DEL lock:stock:1"; }
A() {
  q "SET lock:stock:1 token-A NX PX 1000"       # 1초짜리 락
  at 1.6                                        # 일이 1.6초 걸렸다 (TTL 초과)
  if [ "$SAFE" = 1 ]; then
    q "EVAL \"if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end\" 1 lock:stock:1 token-A"
  else
    q "DEL lock:stock:1"
  fi
}
B() {
  at 0.5
  q "SET lock:stock:1 token-B NX PX 1000"       # A가 쥐고 있어 실패 (nil)
  at 1.2
  q "SET lock:stock:1 token-B NX PX 1000"       # A의 락이 만료 → 성공
  at 2.0
  q "GET lock:stock:1"                          # B는 아직 일하는 중인데 락은?
}
