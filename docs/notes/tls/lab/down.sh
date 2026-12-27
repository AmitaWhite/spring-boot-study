#!/usr/bin/env bash
# 이 노트가 띄운 컨테이너 · 네트워크만 지운다 (이름이 tls-lab- 로 시작하는 것)
docker rm -f tls-lab-client tls-lab-nginx tls-lab-backend tls-lab-fake >/dev/null 2>&1
docker network rm tls-lab-net >/dev/null 2>&1
docker ps -a --filter name=tls-lab- --format '{{.Names}}' | wc -l | xargs echo "남은 tls-lab 컨테이너:"
