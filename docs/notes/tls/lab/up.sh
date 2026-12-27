#!/usr/bin/env bash
# TLS 노트 실험장을 띄운다. 매번 인증서를 새로 만든다.
#   tls-lab-net      컨테이너끼리만 쓰는 네트워크 (맥으로 포트를 열지 않는다)
#   tls-lab-nginx    api · default · wrong.lab.test  443, 4431 ~ 4438
#   tls-lab-backend  backend · aia.lab.test          9000(http) 9443(https)
#   tls-lab-client   curl · openssl · java 를 치는 곳. 실습 루트를 OS 신뢰 저장소에만 넣었다
# 쓰는 법: bash docs/notes/tls/lab/up.sh  →  docker exec tls-lab-client <명령>
set -euo pipefail
cd "$(dirname "$0")"
LAB="$PWD"
bash down.sh >/dev/null 2>&1 || true
docker run --rm -v "$LAB:/lab" eclipse-temurin:21-jdk bash /lab/make-certs.sh
docker network create tls-lab-net >/dev/null
docker run -d --name tls-lab-backend --network tls-lab-net \
  --network-alias backend.lab.test --network-alias aia.lab.test \
  -v "$LAB:/lab:ro" python:3-alpine python -u /lab/backend.py >/dev/null
docker run -d --name tls-lab-nginx --network tls-lab-net \
  --network-alias api.lab.test --network-alias default.lab.test \
  --network-alias wrong.lab.test \
  -v "$LAB/nginx.conf:/etc/nginx/nginx.conf:ro" -v "$LAB:/lab:ro" \
  nginx:alpine >/dev/null
docker run -d --name tls-lab-client --network tls-lab-net -w /lab \
  -v "$LAB:/lab" eclipse-temurin:21-jdk sleep infinity >/dev/null
# curl · openssl 이 쓰는 OS 신뢰 저장소에만 실습 루트를 넣는다. 자바 cacerts 는 그대로 둔다
docker exec tls-lab-client sh -c \
  'cp /lab/out/root.pem /usr/local/share/ca-certificates/tls-lab-root.crt && update-ca-certificates >/dev/null 2>&1'
sleep 1
docker exec tls-lab-nginx nginx -t 2>&1 | tail -1
docker ps --filter name=tls-lab- --format '{{.Names}}  {{.Status}}'
