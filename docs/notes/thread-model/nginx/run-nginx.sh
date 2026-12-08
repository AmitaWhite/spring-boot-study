#!/usr/bin/env bash
# nginx 컨테이너를 띄운다. 처음 한 번 self-signed 인증서를 만든다 (certs/ 는 git 에 안 올라감).
#   ./run-nginx.sh         띄우기 (이미 있으면 다시 만든다)
#   docker rm -f thread-nginx   내리기
set -euo pipefail
cd "$(dirname "$0")"
if [[ ! -f certs/localhost.crt ]]; then
  mkdir -p certs
  openssl req -x509 -newkey rsa:2048 -nodes -days 365 -subj "/CN=localhost" \
    -keyout certs/localhost.key -out certs/localhost.crt 2>/dev/null
fi
docker rm -f thread-nginx >/dev/null 2>&1 || true
docker run -d --name thread-nginx -p 8090:80 -p 8443:443 \
  -v "$PWD/nginx.conf:/etc/nginx/nginx.conf:ro" \
  -v "$PWD/certs:/etc/nginx/certs:ro" \
  -v "$PWD/html:/usr/share/nginx/html:ro" \
  nginx:alpine >/dev/null
echo "nginx: http://localhost:8090  https://localhost:8443"
