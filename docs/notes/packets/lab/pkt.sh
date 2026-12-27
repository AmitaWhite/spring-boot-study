#!/usr/bin/env bash
# 패킷 노트 실험 무대. 레포 루트에서 `bash docs/notes/packets/lab/pkt.sh up`
#
#   build  이미지 pkt-lab:local 만들기 (tcpdump · iproute2를 apt로 받는다)
#   up     네트워크 pkt-lab-net, 서버 pkt-lab-srv, 클라이언트 pkt-lab-cli
#   down   셋을 지운다 (이미지는 남긴다)
#   netem '<netem 인자>'  서버(pkt-lab-srv)가 18410에서 내보내는 패킷에만
#          netem을 건다. 예: netem 'delay 100ms' · netem 'loss 5%'
#          (eth0 전체에 걸면 ARP 응답까지 버려진다 — 노트 3절)
#   show   두 컨테이너의 tc 설정과 netem이 버린 패킷 수
#   clear  두 컨테이너의 eth0에 건 tc 설정을 지운다
set -euo pipefail
LAB="$(cd "$(dirname "$0")" && pwd)"

case "${1:-}" in
  build)
    docker build -t pkt-lab:local "$LAB"
    ;;
  up)
    docker network inspect pkt-lab-net >/dev/null 2>&1 \
      || docker network create pkt-lab-net >/dev/null
    for name in pkt-lab-srv pkt-lab-cli; do
      docker rm -f "$name" >/dev/null 2>&1 || true
    done
    # NET_ADMIN: tc 에 필요하다(tcpdump 는 기본 권한의 NET_RAW 로 된다).
    # 포트는 컨테이너 밖으로 열지 않는다
    docker run -d --name pkt-lab-srv --network pkt-lab-net \
      --cap-add NET_ADMIN -v "$LAB:/lab:ro" pkt-lab:local java Srv.java >/dev/null
    docker run -d --name pkt-lab-cli --network pkt-lab-net \
      --cap-add NET_ADMIN -v "$LAB:/lab:ro" pkt-lab:local sleep infinity >/dev/null
    for _ in $(seq 1 30); do
      docker logs pkt-lab-srv 2>&1 | grep -q '듣는 중' && break
      sleep 1
    done
    # 대조군: JDK 가 아닌 서버(18416, lab/unread.pl)
    docker exec -d pkt-lab-srv perl /lab/unread.pl
    sleep 1
    docker logs pkt-lab-srv
    docker exec pkt-lab-cli getent hosts pkt-lab-srv
    docker exec pkt-lab-srv getent hosts pkt-lab-cli
    ;;
  netem)
    docker exec pkt-lab-srv tc qdisc del dev eth0 root 2>/dev/null || true
    # eth0 전체에 netem 을 걸면 ARP 응답까지 버려진다(노트 3-5). 그래서
    # prio 로 내보내는 줄을 띠(band) 셋으로 나누고(보통 패킷은 1:2),
    # u32 필터로 18410 에서 나가는 패킷만 1:3 으로 보내 1:3 에만 netem 을 단다.
    # 같은 일을 손으로:
    #   tc qdisc add dev eth0 root handle 1: prio
    #   tc qdisc add dev eth0 parent 1:3 handle 30: netem delay 100ms
    #   tc filter add dev eth0 parent 1: protocol ip \
    #     u32 match ip sport 18410 0xffff flowid 1:3
    docker exec pkt-lab-srv tc qdisc add dev eth0 root handle 1: prio
    # shellcheck disable=SC2086 # netem 인자는 띄어쓰기로 나눠 넘긴다
    docker exec pkt-lab-srv tc qdisc add dev eth0 parent 1:3 handle 30: \
      netem ${2:?netem 인자}
    docker exec pkt-lab-srv tc filter add dev eth0 parent 1: protocol ip \
      u32 match ip sport 18410 0xffff flowid 1:3
    docker exec pkt-lab-srv tc qdisc show dev eth0
    ;;
  show)
    for name in pkt-lab-srv pkt-lab-cli; do
      echo "== $name"
      docker exec "$name" tc -s qdisc show dev eth0
    done
    ;;
  clear)
    for name in pkt-lab-srv pkt-lab-cli; do
      docker exec "$name" tc qdisc del dev eth0 root 2>/dev/null || true
      echo "$name: $(docker exec "$name" tc qdisc show dev eth0)"
    done
    ;;
  down)
    docker rm -f pkt-lab-srv pkt-lab-cli >/dev/null 2>&1 || true
    docker network rm pkt-lab-net >/dev/null 2>&1 || true
    docker ps -a --filter name=pkt-lab --format '{{.Names}}'
    ;;
  *)
    echo "쓰는 법: bash pkt.sh build|up|netem|show|clear|down" >&2
    exit 1
    ;;
esac
