#!/usr/bin/env bash
# 두 세션(A · B)을 동시에 돌리고, 출력을 시간순으로 섞어 보여 준다.
#   ./lab.sh sql/m01_gap_lock.sh               시나리오 파일의 기본 엔진으로
#   ENGINE=pg ./lab.sh sql/x01_lost_update.sh  엔진을 바꿔서 (x* 파일은 둘 다 됨)
#
# 시나리오 파일은 bash 다. 정의하는 것:
#   TITLE, ENGINE(mysql|pg|redis), setup(), A(), B()
#   q "SQL;"      그 세션에 문장 하나를 보낸다 (바로 실행된다)
#   at 2          스크립트 시작 2초 시점까지 기다린 뒤 다음 문장을 보낸다
#   begin LEVEL   격리 수준을 정해 트랜잭션 시작 (엔진별 문법 차이를 감춘다)
# 출력 한 줄 = "시각  세션 │ 내용". 문장이 막히면 결과 줄의 시각과 (n sec)로 보인다.
# 80칸이 넘는 줄은 접어서 다음 줄에 이어 쓴다. WIDTH=0 이면 접지 않는다.
set -euo pipefail
cd "$(dirname "$0")"
scenario=$1
q() { printf '%s\n' "$*"; }
at() { perl -MTime::HiRes=time,sleep -e \
  '$d = $ARGV[0] - (time - $ARGV[1]); sleep $d if $d > 0' "$1" "$T0"; }
begin() {
  case $ENGINE in
    mysql) q "SET TRANSACTION ISOLATION LEVEL $*;"; q "BEGIN;" ;;
    pg)    q "BEGIN ISOLATION LEVEL $*;" ;;
  esac
}
client() {
  case $ENGINE in
    # 2>&1 을 컨테이너 "안"에서 해야 에러 줄이 일반 출력과 안 섞인다
    mysql) docker compose exec -T -e MYSQL_PWD=tx mysql \
             sh -c 'mysql -uroot -n -vvv --table --force tx 2>&1' ;;
    pg)    docker compose exec -T postgres \
             sh -c 'psql -X -e -U postgres -d tx 2>&1' ;;
    redis) while IFS= read -r line; do         # 명령마다 따로 보낸다
             echo "> $line"
             printf '%s\n' "$line" | docker compose exec -T redis redis-cli --no-raw 2>&1
           done ;;
  esac
}
# 줄마다 "경과 시간 세션 │" 를 붙인다.
# 표 테두리 · 빈 줄 · "Rows matched" 처럼 매번 나오는 잡음은 뺀다.
tag() {
  TAG=$1 perl -CSD -Mutf8 -MTime::HiRes=time -ne '
    BEGIN { $| = 1 }
    sub w { my $n = 0; $n += /\p{EA=W}|\p{EA=F}/ ? 2 : 1 for split //, $_[0]; $n }
    chomp;
    next if /^\s*$/ || /^Bye$/ || /^[-+]+$/ || /^\+-/
         || /^Rows matched:/ || /^Query OK, 0 rows affected/;
    my $p = sprintf "%5.2fs  %s │ ", time - $ENV{T0}, $ENV{TAG};
    my $c = (" " x (w($p) - 2)) . "│   ";
    my ($max, $rest, $first) = ($ENV{WIDTH} // 80, $_, 1);
    while (1) {
      my $pre = $first ? $p : $c;
      my $room = $max - w($pre);
      if ($max <= 0 || w($rest) <= $room) { print $pre, $rest, "\n"; last }
      my ($cut, $n) = (0, 0);                 # 들어갈 만큼 자르되 가능하면 공백에서
      for my $i (0 .. length($rest) - 1) {
        $n += w(substr $rest, $i, 1);
        last if $n > $room;
        $cut = $i + 1;
      }
      my $sp = rindex substr($rest, 0, $cut), " ";
      $cut = $sp if $sp > $cut / 2;
      print $pre, substr($rest, 0, $cut), "\n";
      ($rest = substr $rest, $cut) =~ s/^ +//;
      $first = 0;
    }'
}

ENGINE_OVERRIDE=${ENGINE:-}
# shellcheck source=/dev/null
source "$scenario"
ENGINE=${ENGINE_OVERRIDE:-$ENGINE}
echo "== $TITLE  [$ENGINE]"
setup | client > /dev/null              # 준비: 출력은 버린다
T0=$(perl -MTime::HiRes=time -e 'printf "%.3f", time')
export T0
{ A | client | tag A; } &
{ B | client | tag "    B"; } &
wait
