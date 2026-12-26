#!/usr/bin/env bash
# docs/notes/reverse-proxy 의 프록시 컨테이너를 띄운다 (OrbStack/Docker, 로컬 이미지만 쓴다).
#   ./run-proxy.sh nginx    proxy-nginx  호스트 18360 → 80       (nginx/nginx.conf)
#   ./run-proxy.sh caddy    proxy-caddy  호스트 18364 → 80, 18365 → 81 (caddy/Caddyfile)
#   ./run-proxy.sh stop     둘 다 내린다
# proxyLab 시나리오가 이 스크립트로 띄우고 끝나면 stop 한다. 손으로 curl 해 볼 때도 같은 것을 쓴다.
set -euo pipefail
cd "$(dirname "$0")"
case "${1:-}" in
  nginx)
    docker rm -f proxy-nginx >/dev/null 2>&1 || true
    docker run -d --name proxy-nginx -p 127.0.0.1:18360:80 \
      -v "$PWD/nginx/nginx.conf:/etc/nginx/nginx.conf:ro" \
      nginx:alpine >/dev/null
    echo "nginx: http://localhost:18360" ;;
  caddy)
    docker rm -f proxy-caddy >/dev/null 2>&1 || true
    docker run -d --name proxy-caddy -p 127.0.0.1:18364:80 -p 127.0.0.1:18365:81 \
      -v "$PWD/caddy/Caddyfile:/etc/caddy/Caddyfile:ro" \
      caddy:2-alpine >/dev/null
    echo "caddy: http://localhost:18364 · http://localhost:18365" ;;
  stop)
    docker rm -f proxy-nginx proxy-caddy >/dev/null 2>&1 || true ;;
  *)
    echo "usage: $0 nginx|caddy|stop" >&2; exit 2 ;;
esac
