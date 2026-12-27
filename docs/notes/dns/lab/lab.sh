#!/usr/bin/env bash
# DNS 노트 실험 무대. 레포 루트에서: bash docs/notes/dns/lab/lab.sh <명령>
#
#   up | down | status            무대 올리기(남은 것은 먼저 지움) · 내리기 · 보기
#   set db=<ip> ttl=<초> soattl=<초> min=<초> new=<ip|없음>   영역 파일 바꾸기
#   dig                           2절 dig 출력 (맥의 dig로 18420 · 18421에 묻는다)
#   docker                        2절 컨테이너 안의 resolv.conf · 컨테이너 이름
#   ttl [레코드TTL] [-D… --…]     1절 자바가 바뀐 IP를 언제 보나
#   stale [-D… --…]               1절 리졸버가 죽으면
#   slow                          1절 리졸버가 죽었을 때 getent가 걸리는 시간
#   pool http|keep|life|kill|cut  3절 연결은 IP에 붙는다
#   neg [SOA TTL] [-D… --…]       4절 없는 이름의 캐시
#   search <이름> <ndots> [java [-D…] | all]  5절 search · ndots 질의 수
#   hosts                         6절 /etc/hosts · localhost · host.docker.internal
#
# 첫 숫자는 레코드(또는 SOA) TTL이다. -D로 시작하는 인자는 JVM에,
# --로 시작하는 인자는 Lookup.java에 간다.
#   --security-ttl=N        첫 조회 전 Security.setProperty("networkaddress.cache.ttl")
#   --security-stale=N      같은 방법으로 networkaddress.cache.stale.ttl
#   --security-negative=N   같은 방법으로 networkaddress.cache.negative.ttl
#   --late-security-ttl=N   첫 조회 "뒤"에 Security.setProperty (듣지 않는 것을 보기)
#   -Djava.security.properties=/lab/ttl5.security   보안 속성 파일을 덧붙이기
set -euo pipefail

LAB="$(cd "$(dirname "$0")" && pwd)"
RUN="$LAB/run"
NET=dns-lab-net
SUB=172.29.53
JDK=eclipse-temurin:21-jdk
DNS=coredns/coredns:1.15.0
PY=python:3-alpine
EXPORTS="--add-exports java.base/sun.net=ALL-UNNAMED"

hms() { date -u +%H:%M:%S; }
say() { echo "[$(hms)] $*"; }

# ---- 영역 파일 ---------------------------------------------------------------
load_state() {
    DB=$SUB.10 TTL=5 SOATTL=3600 MIN=30 NEW=없음 SERIAL=1
    # shellcheck disable=SC1091
    [ -f "$RUN/state" ] && . "$RUN/state"
    return 0
}

save_state() {
    printf 'DB=%s\nTTL=%s\nSOATTL=%s\nMIN=%s\nNEW=%s\nSERIAL=%s\n' \
        "$DB" "$TTL" "$SOATTL" "$MIN" "$NEW" "$SERIAL" >"$RUN/state"
}

write_zones() {
    mkdir -p "$RUN/zones"
    {
        echo "\$ORIGIN lab.test."
        echo "@    $SOATTL IN SOA ns.lab.test. admin.lab.test. $SERIAL 60 60 3600 $MIN"
        echo "@    3600 IN NS  ns.lab.test."
        echo "ns   3600 IN A   $SUB.53"
        echo "db   $TTL IN A   $DB"
        echo "api  $TTL IN CNAME db.lab.test."
        [ "$NEW" != 없음 ] && echo "new  $TTL IN A   $NEW"
        true
    } >"$RUN/zones/lab.test.db.tmp"
    mv "$RUN/zones/lab.test.db.tmp" "$RUN/zones/lab.test.db"
    cat >"$RUN/zones/example.test.db" <<EOF
\$ORIGIN example.test.
@    3600 IN SOA ns.example.test. admin.example.test. 1 60 60 3600 30
@    3600 IN NS  ns.example.test.
ns   3600 IN A   $SUB.53
api  300  IN A   $SUB.20
EOF
}

# 권한 서버가 새 영역을 읽을 때까지 기다린다(SOA 일련번호로 확인).
wait_serial() {
    local i
    for i in $(seq 1 50); do
        if [ "$(dig @127.0.0.1 -p 18420 +short SOA lab.test | awk '{print $3}')" = "$SERIAL" ]; then
            return 0
        fi
        sleep 0.1
    done
    echo "권한 서버가 일련번호 $SERIAL 을 5초 안에 읽지 않았다" >&2
    return 1
}

set_zone() {
    load_state
    local kv
    for kv in "$@"; do
        case "$kv" in
            db=*) DB=${kv#db=} ;;
            ttl=*) TTL=${kv#ttl=} ;;
            soattl=*) SOATTL=${kv#soattl=} ;;
            min=*) MIN=${kv#min=} ;;
            new=*) NEW=${kv#new=} ;;
            *) echo "모르는 값: $kv" >&2; exit 2 ;;
        esac
    done
    SERIAL=$((SERIAL + 1))
    save_state
    write_zones
    wait_serial
    say "권한 서버 영역 바뀜: db=$DB ttl=$TTL soattl=$SOATTL min=$MIN new=$NEW (일련번호 $SERIAL)"
}

# ---- 무대 --------------------------------------------------------------------
up() {
    docker ps -a --format '{{.Names}}' | { grep '^dns-lab-' || true; } |
        while read -r c; do docker rm -f "$c" >/dev/null; done
    mkdir -p "$RUN"
    rm -f "$RUN/state"
    load_state
    save_state
    write_zones
    docker network inspect $NET >/dev/null 2>&1 ||
        docker network create --subnet $SUB.0/24 $NET >/dev/null
    docker run -d --name dns-lab-auth --network $NET --ip $SUB.53 \
        -p 127.0.0.1:18420:53/udp -p 127.0.0.1:18420:53/tcp \
        -v "$LAB/Corefile.auth:/Corefile:ro" -v "$RUN/zones:/zones:ro" \
        $DNS -conf /Corefile >/dev/null
    docker run -d --name dns-lab-res --network $NET --ip $SUB.54 \
        -p 127.0.0.1:18421:53/udp -p 127.0.0.1:18421:53/tcp \
        -v "$LAB/Corefile.res:/Corefile:ro" \
        $DNS -conf /Corefile >/dev/null
    start_backend a A
    start_backend b B
    wait_serial
    say "무대 올림: 권한 $SUB.53(맥 18420) · 리졸버 $SUB.54(맥 18421) · 백엔드 A $SUB.10 · B $SUB.11"
}

start_backend() { # 이름 표시
    local ip=$SUB.10 alias=()
    [ "$1" = b ] && ip=$SUB.11 && alias=(--network-alias pay.internal)
    docker rm -f dns-lab-"$1" >/dev/null 2>&1 || true
    docker run -d --name dns-lab-"$1" --network $NET --ip "$ip" ${alias[@]+"${alias[@]}"} \
        -v "$LAB:/lab:ro" $PY python -I /lab/backend.py "$2" >/dev/null
}

down() {
    docker ps -a --format '{{.Names}}' | { grep '^dns-lab-' || true; } |
        while read -r c; do docker rm -f "$c" >/dev/null; done
    docker network rm $NET >/dev/null 2>&1 || true
    rm -rf "$RUN"
    say "무대 내림"
}

status() {
    docker ps -a --filter name=dns-lab- --format '{{.Names}}\t{{.Status}}\t{{.Ports}}'
    load_state
    echo "영역: db=$DB ttl=$TTL soattl=$SOATTL min=$MIN new=$NEW 일련번호=$SERIAL"
}

# 리졸버 캐시를 비운다(다시 띄운다).
fresh_resolver() {
    docker restart dns-lab-res >/dev/null
    local i
    for i in $(seq 1 50); do
        dig @127.0.0.1 -p 18421 +short +time=1 +tries=1 ns.lab.test >/dev/null 2>&1 && break
        sleep 0.1
    done
    # 확인 질의(ns.lab.test)는 세지 않게, 이 시각 뒤 로그만 본다.
    sleep 1
}

# ---- 자바 실행 -----------------------------------------------------------------
JOPTS=()
POPTS=()
split_opts() {
    JOPTS=()
    POPTS=()
    local a
    for a in "$@"; do
        case "$a" in
            -D*) JOPTS+=("$a") ;;
            --*) POPTS+=("$a") ;;
            *) echo "모르는 인자: $a" >&2; exit 2 ;;
        esac
    done
}

# 앱 컨테이너를 뒤에서 띄운다. $1=클래스 파일, 나머지는 프로그램 인자.
start_app() {
    local file=$1
    shift
    docker rm -f dns-lab-app >/dev/null 2>&1 || true
    docker run -d --name dns-lab-app --network $NET --dns $SUB.54 \
        -v "$LAB:/lab:ro" -w /lab $JDK \
        java $EXPORTS ${JOPTS[@]+"${JOPTS[@]}"} "/lab/$file" "$@" >/dev/null
}

wait_line() { # 패턴이 앱 출력에 나올 때까지(최대 120초)
    local i
    for i in $(seq 1 1200); do
        docker logs dns-lab-app 2>&1 | grep -q -- "$1" && return 0
        sleep 0.1
    done
    echo "앱 출력에 '$1'이 나오지 않았다" >&2
    return 1
}

wait_app() {
    docker wait dns-lab-app >/dev/null
    docker logs dns-lab-app 2>&1
    docker rm dns-lab-app >/dev/null
}

# 서버 로그에서 이름 하나에 대한 질의를 시각 · 종류 · 결과로 줄여 찍는다.
qlog() { # 컨테이너 since(유닉스 초) 이름
    docker logs -t --since "$2" "$1" 2>&1 |
        grep -F " IN $3" |
        sed -E 's/^[0-9-]+T([0-9:]+\.[0-9]{3})[0-9]*Z .*"([A-Z]+) IN ([^ ]+) [^"]*" ([A-Z]+) .*/\1 \2 \3 \4/'
}

qsummary() { # 컨테이너 since 이름 → 종류 · 결과별 개수
    qlog "$1" "$2" "$3" | awk '{print $2, $4}' | sort | uniq -c | sed 's/^ */  /'
}

# ---- 시나리오 ------------------------------------------------------------------
sc_ttl() {
    local rttl=5
    if [ $# -gt 0 ] && [[ "$1" =~ ^[0-9]+$ ]]; then rttl=$1; shift; fi
    split_opts "$@"
    set_zone db=$SUB.10 ttl="$rttl" >/dev/null
    fresh_resolver
    local since
    since=$(date +%s)
    say "자바 시작: 1초마다 db.lab.test 조회, 45초. 레코드 TTL ${rttl}초. JVM ${JOPTS[*]:-} 프로그램 ${POPTS[*]:-}"
    start_app Lookup.java db.lab.test 45 ${POPTS[@]+"${POPTS[@]}"}
    wait_line " 10.0s "
    set_zone db=$SUB.11
    wait_app
    echo "--- 리졸버(dns-lab-res)가 받은 질의 수: db.lab.test"
    qsummary dns-lab-res "$since" db.lab.test.
    echo "--- 권한 서버(dns-lab-auth)가 받은 질의 (시각 · 종류 · 결과)"
    qlog dns-lab-auth "$since" db.lab.test. | sed 's/^/  /'
}

sc_stale() {
    split_opts "$@"
    set_zone db=$SUB.10 ttl=5 >/dev/null
    fresh_resolver
    say "자바 시작: 1초마다 db.lab.test 조회, 30초. JVM ${JOPTS[*]:-} 프로그램 ${POPTS[*]:-}"
    start_app Lookup.java db.lab.test 30 ${POPTS[@]+"${POPTS[@]}"}
    wait_line "  5.0s "
    docker stop dns-lab-res >/dev/null
    say "리졸버(dns-lab-res)를 멈췄다"
    wait_app
    docker start dns-lab-res >/dev/null
    say "리졸버를 다시 띄웠다"
}

sc_pool() {
    local v=${1:-keep} file=DbPool.java
    local popts=(--interval=200 --seconds=40)
    case "$v" in
        http) file=HttpPool.java ;;
        keep | kill) ;;
        life) popts+=(--max-life=10) ;;
        cut) popts+=(--timeout=2000) ;;
        *) echo "pool http|keep|life|kill|cut" >&2; exit 2 ;;
    esac
    JOPTS=()
    start_backend a A
    start_backend b B
    set_zone db=$SUB.10 ttl=5 >/dev/null
    fresh_resolver
    say "자바 시작: 0.2초마다 db.lab.test:8000에 GET ($v, $file ${popts[*]})"
    start_app "$file" "${popts[@]}"
    wait_line "   4s "
    set_zone db=$SUB.11
    if [ "$v" = kill ]; then
        wait_line "  19s "
        docker kill dns-lab-a >/dev/null
        say "A(dns-lab-a)를 docker kill로 죽였다"
    elif [ "$v" = cut ]; then
        wait_line "  19s "
        docker network disconnect $NET dns-lab-a
        say "A(dns-lab-a)를 네트워크에서 뗐다(패킷이 답 없이 사라진다)"
    fi
    wait_app
    start_backend a A
}

sc_neg() {
    local soattl=3600
    if [ $# -gt 0 ] && [[ "$1" =~ ^[0-9]+$ ]]; then soattl=$1; shift; fi
    split_opts "$@"
    set_zone new=없음 soattl="$soattl" min=30 >/dev/null
    fresh_resolver
    local since
    since=$(date +%s)
    say "자바 시작: 1초마다 new.lab.test 조회, 45초. SOA TTL ${soattl}초 · SOA 최소 30초. JVM ${JOPTS[*]:-} 프로그램 ${POPTS[*]:-}"
    start_app Lookup.java new.lab.test 45 ${POPTS[@]+"${POPTS[@]}"}
    wait_line "  3.0s "
    set_zone new=$SUB.12
    wait_app
    echo "--- 리졸버가 받은 질의 수: new.lab.test"
    qsummary dns-lab-res "$since" new.lab.test.
    echo "--- 권한 서버가 받은 질의 (시각 · 종류 · 결과)"
    qlog dns-lab-auth "$since" new.lab.test. | sed 's/^/  /'
    echo "--- 끝난 뒤 리졸버에 dig (ANSWER가 있나, 없으면 AUTHORITY의 SOA TTL)"
    dig @127.0.0.1 -p 18421 new.lab.test | grep -E 'status:|IN[[:space:]]+(A|SOA)[[:space:]]' | grep -v '^;new'
    set_zone new=없음 soattl=3600 min=30 >/dev/null
}

sc_search() {
    local name=$1 ndots=$2 how=${3:-getent}
    shift 3 2>/dev/null || shift $#
    local since
    sleep 1
    since=$(date +%s)
    local cmd="cat /etc/resolv.conf | grep -v '^#'; echo '---'; getent ahosts $name | head -1 || echo '(못 찾음)'"
    [ "$how" = java ] && cmd="java $EXPORTS $* /lab/Lookup.java $name 0"
    [ "$how" = all ] && cmd="getent --no-addrconfig ahosts $name | head -1 || echo '(못 찾음)'"
    docker run --rm --network $NET --dns $SUB.54 \
        --dns-search shop.svc.lab.test --dns-search svc.lab.test --dns-search lab.test \
        --dns-opt ndots:"$ndots" -v "$LAB:/lab:ro" $JDK bash -c "$cmd"
    sleep 1
    echo "--- 리졸버가 받은 질의 (시각 · 종류 · 이름 · 결과)"
    docker logs -t --since "$since" dns-lab-res 2>&1 | grep -F '[INFO]' |
        sed -E 's/^[0-9-]+T([0-9:]+\.[0-9]{3})[0-9]*Z .*"([A-Z]+) IN ([^ ]+) [^"]*" ([A-Z]+) .*/  \1 \2 \3 \4/'
}

sc_slow() {
    docker stop dns-lab-res >/dev/null
    say "리졸버(dns-lab-res)를 멈췄다"
    local o
    for o in "" "--dns-opt attempts:1"; do
        echo "===== --dns $SUB.54 ${o:-(옵션 없음)}"
        # shellcheck disable=SC2086
        docker run --rm --network $NET --dns $SUB.54 $o $JDK bash -c '
            grep -E "^(nameserver|options)" /etc/resolv.conf
            for n in 1 2; do
                s=$(date +%s%N); getent ahosts db.lab.test >/dev/null; rc=$?
                e=$(date +%s%N); echo "getent ahosts db.lab.test  rc=$rc  $(( (e-s)/1000000 )) ms"
            done'
    done
    docker start dns-lab-res >/dev/null
    say "리졸버를 다시 띄웠다"
}

sc_dig() {
    set_zone db=$SUB.10 ttl=5 >/dev/null
    fresh_resolver
    local q
    for q in "18420 db.lab.test" "18421 db.lab.test" "18421 db.lab.test" \
        "18420 api.lab.test" "18420 AAAA db.lab.test" "18420 nope.lab.test"; do
        set -- $q
        echo "===== dig @127.0.0.1 -p ${*}"
        dig @127.0.0.1 -p "$@" | grep -v '^$' | grep -v '^;; \(WHEN\|MSG SIZE\)'
        [ "$q" = "18421 db.lab.test" ] && sleep 2
    done
}

sc_docker() {
    echo "===== 사용자 정의 네트워크($NET) + --dns $SUB.54"
    docker run --rm --network $NET --dns $SUB.54 $JDK bash -c '
        echo "--- /etc/resolv.conf"; cat /etc/resolv.conf
        echo "--- getent hosts"
        for n in dns-lab-a dns-lab-b pay.internal db.lab.test; do
            getent hosts $n || echo "(못 찾음) $n"; done'
    echo "===== 기본 bridge 네트워크(--network 없음) — 이름은 묻지 않는다(바깥 DNS로 간다)"
    docker run --rm $JDK bash -c 'echo "--- /etc/resolv.conf"; grep -v "^#" /etc/resolv.conf | grep -v "^$"'
}

# 컨테이너 하나에서 명령 하나를 돌리고, 그동안 리졸버가 받은 질의를 따로 센다.
hosts_one() { # 제목 명령
    local since
    sleep 1
    since=$(date +%s)
    echo "--- $1"
    docker run --rm --network $NET --dns $SUB.54 --add-host db.lab.test:$SUB.99 \
        -v "$LAB:/lab:ro" $JDK bash -c "$2"
    sleep 1
    echo "  리졸버가 받은 db.lab.test 질의:"
    { qlog dns-lab-res "$since" db.lab.test. || true; } | sed 's/^/    /'
    echo "    (끝)"
}

sc_hosts() {
    set_zone db=$SUB.10 ttl=5 >/dev/null
    echo "===== --add-host db.lab.test:$SUB.99"
    docker run --rm --network $NET --add-host db.lab.test:$SUB.99 $JDK bash -c '
        echo "--- /etc/nsswitch.conf"; grep "^hosts" /etc/nsswitch.conf
        echo "--- /etc/hosts의 db.lab.test 줄"; grep db.lab.test /etc/hosts'
    hosts_one "getent hosts db.lab.test" "getent hosts db.lab.test"
    hosts_one "getent ahosts db.lab.test" "getent ahosts db.lab.test"
    hosts_one "자바 (Lookup.java)" "java $EXPORTS /lab/Lookup.java db.lab.test 0"
    echo "===== 맥 127.0.0.1:18425에 작은 서버를 띄우고 컨테이너에서 부르기"
    python3 -m http.server 18425 --bind 127.0.0.1 >/dev/null 2>&1 &
    local pid=$!
    sleep 1
    docker run --rm --network $NET $JDK bash -c '
        echo "--- /etc/hosts에 host.docker.internal이 있나"
        grep host.docker.internal /etc/hosts || echo "(없다)"
        for h in localhost host.docker.internal; do
            echo "--- $h"; getent ahosts $h | awk "{print \$1}" | sort -u | tr "\n" " "; echo
            if timeout 3 bash -c "echo > /dev/tcp/$h/18425" 2>/dev/null
            then echo "연결됨"; else echo "연결 실패"; fi
        done'
    kill $pid
}

cmd=${1:-}
shift || true
case "$cmd" in
    up) up ;;
    down) down ;;
    status) status ;;
    set) set_zone "$@" ;;
    dig) sc_dig ;;
    docker) sc_docker ;;
    ttl) sc_ttl "$@" ;;
    stale) sc_stale "$@" ;;
    pool) sc_pool "$@" ;;
    neg) sc_neg "$@" ;;
    search) sc_search "$@" ;;
    hosts) sc_hosts ;;
    slow) sc_slow ;;
    *) sed -n '2,24p' "$0"; exit 2 ;;
esac
