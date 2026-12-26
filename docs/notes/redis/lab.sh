#!/bin/sh
# Redis 노트의 실험용 컨테이너를 띄우고 내린다.
#   sh docs/notes/redis/lab.sh up     넷을 띄운다
#   sh docs/notes/redis/lab.sh down   넷과 네트워크를 지운다 (이미지 redis:7-alpine 은 남긴다)
#
#   redis-lab-solo      127.0.0.1:18390  혼자 도는 Redis (slow · bigkey · timeout)
#   redis-lab-master    127.0.0.1:18391  마스터
#   redis-lab-replica1  127.0.0.1:18392  레플리카 (마스터를 따라간다)
#   redis-lab-replica2  127.0.0.1:18393  레플리카
#
# 영속화(RDB · AOF)는 끈다. DEBUG 명령(SLEEP · POPULATE · SEGFAULT)은 실험 때문에 켠다 — 운영 Redis에서는 켜지 않는다.
set -e
NET=redis-lab-net
IMG=redis:7-alpine

case "$1" in
up)
	docker network inspect $NET >/dev/null 2>&1 || docker network create $NET >/dev/null
	docker run -d --name redis-lab-solo -p 127.0.0.1:18390:6379 $IMG \
		redis-server --save '' --appendonly no --enable-debug-command yes >/dev/null
	docker run -d --name redis-lab-master --network $NET -p 127.0.0.1:18391:6379 $IMG \
		redis-server --save '' --appendonly no --enable-debug-command yes >/dev/null
	for i in 1 2; do
		docker run -d --name redis-lab-replica$i --network $NET -p 127.0.0.1:1839$((i + 1)):6379 $IMG \
			redis-server --save '' --appendonly no --enable-debug-command yes \
			--replicaof redis-lab-master 6379 >/dev/null
	done
	sleep 1
	docker exec redis-lab-solo redis-server --version
	docker ps --filter name=redis-lab- --format '{{.Names}}  {{.Ports}}'
	;;
down)
	docker rm -f redis-lab-solo redis-lab-master redis-lab-replica1 redis-lab-replica2 >/dev/null 2>&1 || true
	docker network rm $NET >/dev/null 2>&1 || true
	echo "내렸다"
	;;
*)
	echo "usage: sh $0 up|down"
	exit 1
	;;
esac
