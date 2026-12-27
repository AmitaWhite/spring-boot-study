#!/usr/bin/env bash
# 컨테이너 안에서 패킷을 뜨면서 명령 하나를 돌린다.
#   docker exec pkt-lab-cli bash /lab/cap.sh '<tcpdump 필터>' <명령 ...>
# 예: docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Call.java ok
#
# tcpdump 를 먼저 띄우고 1초 기다린 뒤 명령을 돌린다. 명령이 끝나면 1초
# (CAP_WAIT 초) 더 뜨고 멈춘다. 출력은 명령의 출력 → 빈 줄 → 패킷 표다.
# 표는 short.pl 이 줄인 것이다. 줄이기 전 tcpdump 출력은 CAP_RAW=1 로 함께 본다.
# 뜬 파일은 컨테이너의 /tmp/cap.pcap 에 남는다(컨테이너를 지우면 사라진다).
set -u
FILTER="$1"; shift
tcpdump -i eth0 -nn -U -w /tmp/cap.pcap "$FILTER" 2>/tmp/cap.err &
TD=$!
sleep 1
(cd /lab && "$@")
sleep "${CAP_WAIT:-1}"
kill -INT "$TD"; wait "$TD" 2>/dev/null
echo
CLI=$(getent hosts pkt-lab-cli | cut -d' ' -f1)
SRV=$(getent hosts pkt-lab-srv | cut -d' ' -f1)
tcpdump -nn -ttttt -r /tmp/cap.pcap 2>/dev/null > /tmp/cap.txt
perl /lab/short.pl "$CLI" "$SRV" < /tmp/cap.txt
if [ "${CAP_RAW:-0}" = 1 ]; then echo; cat /tmp/cap.txt; fi
