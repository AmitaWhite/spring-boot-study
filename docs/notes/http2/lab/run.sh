#!/usr/bin/env bash
# docs/notes/http2 실험. 레포 루트에서 `bash docs/notes/http2/lab/run.sh <시나리오>`.
#   setup   이미지 둘 만들기 · 인증서 · 파일 100개 · 컨테이너 넷 띄우기
#   first   1절 조각 100개, HTTP/1.1(연결 6개 상한) vs HTTP/2(그냥 · 연결 하나), 지연 0 · 100ms
#   version 3절 ALPN · curl · openssl · Java · h2c
#   hol     4절 느린 응답 하나가 빠른 응답을 막나 · Java 가 맺는 연결 수
#   loss    5절 손실 0 · 1 · 5% (+ 지연 20ms), 버전 둘 × 연결 수 둘, 3회씩
#   h3      6절 HTTP/3 · Alt-Svc · UDP 막기 · 손실에서 h2 vs h3
#   proxy   7절 nginx · Caddy 뒤에서 위(upstream)로 가는 버전
#   cut     8-2절 한 스트림 끊기 · reload(GOAWAY) · 연결 죽이기
#   streams 8-1 · 8-3절 의사 헤더 · SETTINGS · connection 헤더 · 동시 스트림 상한을 넘기면
#   boot    7절 Spring Boot h2c (먼저 ./gradlew -q --offline http2Lab 을 띄워 둔다)
#   down    컨테이너 · 네트워크 · 볼륨 지우기(이미지는 남긴다, 지우려면 down images)
# 포트: 맥 127.0.0.1 의 18440(TLS, UDP 도) · 18441 · 18442 · 18444(Caddy, UDP 도).
set -euo pipefail
LAB="$(cd "$(dirname "$0")" && pwd)"
NET=h2-lab-net
NGX=h2-lab-nginx
SRV=https://h2-lab-nginx:18440

tools() {
  docker run --rm --network "$NET" -v h2-lab-certs:/certs:ro -v "$LAB":/lab:ro \
    h2-lab-tools:local "$@"
}
jfetch() {
  docker run --rm --network "$NET" -v h2-lab-certs:/certs:ro -v "$LAB":/lab:ro \
    eclipse-temurin:21-jdk java /lab/Fetch.java "$@"
}
netem() { # netem <설정...> | netem off — nginx 컨테이너 자기 eth0 에만
  if [ "$1" = off ]; then
    docker exec "$NGX" tc qdisc del dev eth0 root 2>/dev/null || true
  else
    docker exec "$NGX" tc qdisc replace dev eth0 root netem "$@"
  fi
}
log_reset() { docker exec "$NGX" sh -c ': > /var/log/nginx/h2lab.log'; }
log_conns() { # 로그에 남은 서로 다른 연결 번호 수 · 프로토콜별 요청 수
  docker exec "$NGX" sh -c "grep -o 'c=[0-9]*' /var/log/nginx/h2lab.log | sort -u | wc -l" \
    | tr -d ' ' | sed 's/^/  nginx가 본 연결 수: /'
  docker exec "$NGX" sh -c "awk '{print \$3}' /var/log/nginx/h2lab.log | sort | uniq -c"
}
say() { printf '\n== %s\n' "$*"; }

setup() {
  docker build -q -t h2-lab-tools:local -f "$LAB/Dockerfile.tools" "$LAB"
  docker build -q -t h2-lab-nginx:local -f "$LAB/Dockerfile.nginx" "$LAB"
  docker network create "$NET" >/dev/null 2>&1 || true
  docker volume create h2-lab-certs >/dev/null
  docker volume create h2-lab-www >/dev/null
  docker run --rm -v h2-lab-certs:/certs -v h2-lab-www:/www h2-lab-tools:local sh -c '
    openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 30 \
      -keyout /certs/key.pem -out /certs/cert.pem -subj "/CN=h2-lab" \
      -addext "subjectAltName=DNS:h2-lab-nginx,DNS:h2-lab-caddy,DNS:localhost,IP:127.0.0.1" \
      2>/dev/null
    chmod 644 /certs/key.pem
    mkdir -p /www/img /www/obj
    for i in $(seq 0 99); do
      head -c 2048 /dev/urandom > /www/img/$i.bin
      head -c 32768 /dev/urandom > /www/obj/$i.bin
    done
    echo hello > /www/index.html
    echo "certs: $(ls /certs | tr "\n" " ") img: $(ls /www/img | wc -l)  obj: $(ls /www/obj | wc -l)"'
  docker rm -f h2-lab-backend "$NGX" h2-lab-caddy >/dev/null 2>&1 || true
  docker run -d --name h2-lab-backend --network "$NET" -v "$LAB":/lab:ro \
    h2-lab-tools:local python3 -u /lab/backend.py >/dev/null
  docker run -d --name "$NGX" --network "$NET" --cap-add NET_ADMIN \
    -p 127.0.0.1:18440:18440/tcp -p 127.0.0.1:18440:18440/udp \
    -p 127.0.0.1:18441:18441 -p 127.0.0.1:18442:18442 \
    -v "$LAB/nginx.conf":/etc/nginx/nginx.conf:ro \
    -v h2-lab-certs:/certs:ro -v h2-lab-www:/www:ro h2-lab-nginx:local >/dev/null
  docker run -d --name h2-lab-caddy --network "$NET" \
    -p 127.0.0.1:18444:18444/tcp -p 127.0.0.1:18444:18444/udp \
    -v "$LAB/Caddyfile":/etc/caddy/Caddyfile:ro -v h2-lab-certs:/certs:ro \
    caddy:2-alpine >/dev/null
  sleep 2
  docker ps --filter name=h2-lab- --format '{{.Names}} {{.Status}}'
}

first() {
  # 세 가지: h1 연결 6개 상한(브라우저처럼) · h2 그냥(상한 없음) · h2 연결 하나 맺어 두고(warm)
  for d in 0 100; do
    if [ "$d" = 0 ]; then netem off; else netem delay ${d}ms; fi
    say "지연 ${d}ms (nginx 쪽 eth0)"
    for args in "h1 100 6" "h2 100 0" "h2 100 0 warm"; do
      for run in 1 2 3; do
        log_reset
        printf -- '-- %s | %s회: ' "$args" "$run"
        # shellcheck disable=SC2086
        jfetch many "$SRV/img/{i}.bin" $args
        log_conns | sed -n 1p
      done
    done
  done
  netem off
}

version() {
  say "curl --http1.1 / --http2 (TLS 18440)"
  for f in --http1.1 --http2; do
    echo "-- curl $f"
    tools curl -sv $f --cacert /certs/cert.pem -o /dev/null "$SRV/" 2>&1 \
      | grep -E 'ALPN|^> GET|^< HTTP|using HTTP' || true
  done
  say "openssl s_client -alpn"
  for p in h2 http/1.1 none; do
    echo "-- 제안: $p"
    if [ "$p" = none ]; then a=""; else a="-alpn $p"; fi
    echo | tools openssl s_client -connect h2-lab-nginx:18440 $a \
      -CAfile /certs/cert.pem 2>/dev/null | grep -E '^ALPN|^No ALPN|^Verify return' || true
  done
  say "Java HttpClient (TLS)"
  log_reset
  for v in h1 h2; do echo "-- $v"; jfetch get "$SRV/" "$v"; done
  say "nginx 로그"
  docker exec "$NGX" cat /var/log/nginx/h2lab.log
  say "평문(h2c): 18441 은 http2 on, 18442 는 아님"
  log_reset
  for port in 18441 18442; do
    for f in --http1.1 --http2 --http2-prior-knowledge; do
      printf -- '-- %s curl %s: ' "$port" "$f"
      tools curl -s -o /dev/null -w '%{http_version} %{http_code}\n' $f \
        "http://h2-lab-nginx:$port/" || echo "실패(exit $?)"
    done
  done
  for port in 18441 18442; do
    printf -- '-- %s Java h2(평문): ' "$port"
    jfetch get "http://h2-lab-nginx:$port/" h2
  done
  say "curl --http2 평문이 보낸 헤더"
  tools curl -sv --http2 -o /dev/null http://h2-lab-nginx:18441/ 2>&1 | grep -E '^> ' || true
  say "Java h2 가 평문에서 보내는 요청 (nc 로 받아 본다)"
  docker rm -f h2-lab-nc >/dev/null 2>&1 || true
  # -i: nc 의 표준 입력을 열어 둔다(닫혀 있으면 받기 전에 끝나 버릴 때가 있다)
  docker run -d -i --name h2-lab-nc --network "$NET" h2-lab-tools:local \
    nc -l -p 18449 -w 8 >/dev/null
  for _ in $(seq 1 50); do # nc 가 듣기 시작할 때까지
    docker exec h2-lab-nc netstat -ltn | grep -q :18449 && break
    sleep 0.1
  done
  # nc 는 답하지 않고 닫는다. 그래서 Java 쪽은 예외로 끝난다(여기서는 버린다)
  jfetch get http://h2-lab-nc:18449/ h2 >/dev/null 2>&1 || true
  docker logs h2-lab-nc | tr -d '\r'
  docker rm -f h2-lab-nc >/dev/null
  say "nginx 로그"
  docker exec "$NGX" cat /var/log/nginx/h2lab.log
}

hol() {
  say "h1: 느린 요청(2초) 6개 + 0.2초 뒤 빠른 요청 1개, 연결 6개 상한 (브라우저처럼)"
  log_reset
  jfetch hol "$SRV" h1 6 6 | sort
  log_conns
  say "h2: 같은 7개를 연결 하나에 (상한 없음, 연결을 먼저 맺어 둠)"
  log_reset
  jfetch hol "$SRV" h2 6 0 warm | sort
  log_conns
  say "h1: Java 에 상한 없이"
  log_reset
  jfetch hol "$SRV" h1 6 0 | sort
  log_conns
}

loss() {
  # 네 가지: 버전 둘 × 연결 수 둘. "HTTP 버전 탓인가, 연결 수 탓인가"를 가른다
  #   h1-6   HTTP/1.1 연결 6개(상한 6)         h2-1   HTTP/2 연결 1개(warm)
  #   h1-1   HTTP/1.1 연결 1개(상한 1, warm)   h2-100 HTTP/2 warm 없이(연결 100개)
  for l in 0 1 5; do
    netem delay 20ms loss ${l}%
    say "지연 20ms 손실 ${l}% — 32KB × 100"
    for v in h1-6 h2-1 h1-1 h2-100; do
      for run in 1 2 3; do
        log_reset
        printf -- '-- %s %s회: ' "$v" "$run"
        case "$v" in
          h1-6) jfetch many "$SRV/obj/{i}.bin" h1 100 6 ;;
          h2-1) jfetch many "$SRV/obj/{i}.bin" h2 100 0 warm ;;
          h1-1) jfetch many "$SRV/obj/{i}.bin" h1 100 1 warm ;;
          h2-100) jfetch many "$SRV/obj/{i}.bin" h2 100 0 ;;
        esac
        log_conns | sed -n 1p
      done
    done
  done
  netem off
}

h3() {
  say "TLS 응답의 Alt-Svc (nginx · Caddy)"
  tools curl -sI --http2 --cacert /certs/cert.pem "$SRV/" | grep -i -E '^HTTP|alt-svc'
  tools curl -sI --http2 --cacert /certs/cert.pem https://h2-lab-caddy:18444/hello \
    | grep -i -E '^HTTP|alt-svc'
  say "HTTP/3 로 요청 하나 (aioquic)"
  log_reset
  tools /usr/bin/python3 /lab/h3get.py one h2-lab-nginx 18440 / | grep -E 'alpn|:status|alt-svc|size'
  tools /usr/bin/python3 /lab/h3get.py one h2-lab-caddy 18444 /hello | grep -E 'alpn|:status|size'
  docker exec "$NGX" cat /var/log/nginx/h2lab.log
  say "UDP 를 막으면 (nginx eth0 에서 UDP 를 버린다)"
  docker exec "$NGX" tc qdisc replace dev eth0 root handle 1: prio
  docker exec "$NGX" tc filter add dev eth0 parent 1: protocol ip u32 \
    match ip protocol 17 0xff action drop
  printf -- '-- h3: '
  s=$(date +%s)
  tools /usr/bin/python3 /lab/h3get.py one h2-lab-nginx 18440 / >/dev/null 2>&1 \
    && echo 성공 || echo "실패 $(($(date +%s) - s))초"
  printf -- '-- h2: '
  tools curl -s -o /dev/null -w '%{http_version} %{http_code} %{time_total}s\n' \
    --http2 --cacert /certs/cert.pem "$SRV/"
  netem off
  for l in 0 1 5; do
    netem delay 20ms loss ${l}%
    say "지연 20ms 손실 ${l}% — 32KB × 100, 연결 하나"
    for run in 1 2 3; do
      printf -- '-- h2(Java) %s회: ' "$run"
      jfetch many "$SRV/obj/{i}.bin" h2 100 0 warm
      printf -- '-- h3(aioquic) %s회: ' "$run"
      tools /usr/bin/python3 /lab/h3get.py many h2-lab-nginx 18440 '/obj/{i}.bin' 100
    done
  done
  netem off
}

proxy() {
  say "nginx(h2) → 백엔드: proxy_http_version 기본"
  tools curl -s --http2 --cacert /certs/cert.pem "$SRV/echo"
  say "nginx → 위(upstream)도 HTTP/2: proxy_http_version 2"
  tools curl -s --http2 --cacert /certs/cert.pem "$SRV/up2/x"
  say "grpc_pass (위가 h2c)"
  tools curl -s --http2 --cacert /certs/cert.pem "$SRV/grpc"
  say "Caddy reverse_proxy: h2c:// 와 http://"
  tools curl -s --http2 --cacert /certs/cert.pem https://h2-lab-caddy:18444/h2c/x
  tools curl -s --http2 --cacert /certs/cert.pem https://h2-lab-caddy:18444/h1/x
  say "nginx 로그"
  docker exec "$NGX" tail -n 6 /var/log/nginx/h2lab.log
}

inflight() { # 백엔드에 느린 요청이 n 개 들어올 때까지 기다린다(JVM 이 뜨는 데 2초 남짓 걸린다)
  for _ in $(seq 1 100); do
    k=$(docker exec h2-lab-backend curl -s localhost:18443/inflight)
    [ "${k:-0}" -ge "$1" ] && return 0
    sleep 0.1
  done
}

ready() { # nginx 가 다시 답하고, 백엔드에 남은 느린 요청이 없을 때까지
  for _ in $(seq 1 100); do
    k=$(docker exec h2-lab-backend curl -s localhost:18443/inflight)
    if [ "${k:-1}" = 0 ] && docker exec h2-lab-backend curl -sf -o /dev/null \
      http://h2-lab-nginx:18442/; then
      return 0
    fi
    sleep 0.2
  done
}

cut() {
  docker start "$NGX" >/dev/null # 앞 회차가 죽인 채 끝났을 때
  ready
  say "h1: 느린 요청(1초) 3개 + 중간에 끊기는 요청 1개"
  jfetch multi "$SRV" h1 3 1000 1 | sort
  say "h2: 같은 4개를 연결 하나에 (연결을 먼저 맺어 둠)"
  log_reset
  jfetch multi "$SRV" h2 3 1000 1 warm | sort
  log_conns | sed -n 1p
  say "nghttp: 느린 요청(3초) 하나가 도는 동안 nginx reload — 받은 프레임"
  (sleep 1; docker exec "$NGX" nginx -s reload 2>/dev/null) &
  tools nghttp -nv "$SRV/slow?ms=3000" 2>&1 \
    | grep -E 'recv (GOAWAY|DATA|HEADERS)|last_stream|:status' || true
  wait
  ready
  say "h2: 느린 요청(4초) 5개가 도는 동안 nginx reload"
  log_reset
  (inflight 5; sleep 0.5; docker exec "$NGX" nginx -s reload 2>/dev/null; echo "  (reload 보냄)") &
  jfetch multi "$SRV" h2 5 4000 0 warm | sort
  wait
  log_conns
  ready
  for v in h1 h2; do
    say "$v: 느린 요청(4초) 5개가 도는 동안 nginx 컨테이너를 죽이면"
    (inflight 5; sleep 0.5; docker kill "$NGX" >/dev/null; echo "  (kill 보냄)") &
    if [ "$v" = h1 ]; then
      jfetch multi "$SRV" h1 5 4000 0 | sort
    else
      jfetch multi "$SRV" h2 5 4000 0 warm | sort
    fi
    wait
    docker start "$NGX" >/dev/null
    ready
  done
}

streams() {
  say "nghttp -nv: 클라이언트가 보낸 HEADERS 와 서버가 보낸 SETTINGS"
  tools nghttp -nv "$SRV/" 2>/dev/null \
    | awk '/send HEADERS/{p=1} /recv SETTINGS frame <length=[1-9]/{p=1} /recv WINDOW_UPDATE/{p=0} /recv SETTINGS frame <length=0/{p=0} p' \
    | grep -v -E 'padlen|Open new' || true
  say "HTTP/2 요청에 connection 헤더를 넣으면 (nghttp · Java)"
  tools nghttp -v -H 'connection: close' "$SRV/" 2>/dev/null | grep -E ':status' || true
  jfetch hdr "$SRV/" h2
  for n in 100 300; do
    say "Java h2, 느린 요청(1초) $n개를 한꺼번에"
    log_reset
    jfetch many "$SRV/slow?ms=1000&i={i}" h2 "$n" 0 warm
    log_conns
  done
}

boot() { # 먼저 다른 터미널에서 ./gradlew -q --offline http2Lab 을 띄워 둔다 (127.0.0.1:18445)
  if ! curl -s -m 2 -o /dev/null http://127.0.0.1:18445/proto; then
    echo "127.0.0.1:18445 에 앱이 없다. 다른 터미널에서 ./gradlew -q --offline http2Lab"
    exit 1
  fi
  say "맥 curl → Spring Boot(Tomcat)"
  for f in --http1.1 --http2 --http2-prior-knowledge; do
    printf -- '-- curl %s: ' "$f"
    curl -sS -w '[%{http_version}]' $f http://127.0.0.1:18445/proto 2>&1 | tr -d '\n' || true
    echo
  done
  curl -sv --http2 -o /dev/null http://127.0.0.1:18445/proto 2>&1 | grep -E '^< HTTP' || true
  say "Java HttpClient(컨테이너) → host.docker.internal:18445"
  for v in h1 h2; do
    printf -- '-- %s: ' "$v"
    docker run --rm -v h2-lab-certs:/certs:ro -v "$LAB":/lab:ro eclipse-temurin:21-jdk \
      java /lab/Fetch.java get http://host.docker.internal:18445/proto "$v"
  done
}

down() {
  netem off 2>/dev/null || true
  docker rm -f h2-lab-backend "$NGX" h2-lab-caddy >/dev/null 2>&1 || true
  docker network rm "$NET" >/dev/null 2>&1 || true
  docker volume rm h2-lab-certs h2-lab-www >/dev/null 2>&1 || true
  if [ "${1:-}" = images ]; then
    docker rmi h2-lab-tools:local h2-lab-nginx:local >/dev/null 2>&1 || true
  fi
  docker ps -a --filter name=h2-lab- --format '{{.Names}}' | sed 's/^/남음: /'
  echo "down 끝"
}

case "${1:-}" in
  setup | first | version | hol | loss | h3 | proxy | cut | streams | boot) "$1" ;;
  down) down "${2:-}" ;;
  *) sed -n '2,15p' "$0"; exit 1 ;;
esac
