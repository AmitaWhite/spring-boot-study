#!/usr/bin/env bash
# SQL 튜닝 연습 환경 — 레포 루트에서: bash docs/notes/sql-tuning-practice/lab/lab.sh <명령>
#
#   up                 MySQL 컨테이너 띄우기(포트 3311)
#   gen  [SF]          TPC-H 데이터 만들기 (기본 SF 0.5). tpchgen-cli 를 uvx 로 부릅니다
#   load [SF]          테이블 만들기 → 데이터 넣기 → 손보기(03_fix.sql) → 행 수 보기
#   sql                mysql 클라이언트 열기 (tpch 데이터베이스)
#   q "SQL"            SQL 한 줄 실행하고 결과 보기
#   file 파일.sql      파일 하나 실행
#   run 이름           튜토리얼 조회 실행 (sql/tutorial/이름.sql, 예: run 03_orphans)
#   check 번호 파일.sql   내 쿼리를 답안과 맞춰 보기 (check.sh)
#   counts             테이블별 행 수
#   down               내리기 (데이터는 볼륨에 남습니다)
#   reset              데이터까지 지우기
set -euo pipefail
LAB="$(cd "$(dirname "$0")" && pwd)"
C=stp-mysql
SF_DEFAULT=0.5
GEN_VERSION=4.0.0   # tpchgen-cli 버전(Apache-2.0). 바꾸면 데이터가 달라질 수 있습니다

mysqlx() { docker exec -i -e MYSQL_PWD=practice "$C" mysql -uroot tpch "$@"; }

wait_ready() {
  for _ in $(seq 1 90); do
    if docker exec -e MYSQL_PWD=practice "$C" mysql -uroot -e 'SELECT 1' >/dev/null 2>&1; then
      sleep 2   # 첫 기동은 초기화 뒤 한 번 다시 시작합니다
      if docker exec -e MYSQL_PWD=practice "$C" mysql -uroot -e 'SELECT 1' >/dev/null 2>&1; then
        return 0
      fi
    fi
    sleep 2
  done
  echo "MySQL 이 3분 안에 뜨지 않았습니다: docker logs $C" >&2; exit 1
}

counts() {
  mysqlx -t -e "
    SELECT 'region' t, COUNT(*) n FROM region UNION ALL
    SELECT 'nation', COUNT(*) FROM nation UNION ALL
    SELECT 'supplier', COUNT(*) FROM supplier UNION ALL
    SELECT 'customer', COUNT(*) FROM customer UNION ALL
    SELECT 'part', COUNT(*) FROM part UNION ALL
    SELECT 'partsupp', COUNT(*) FROM partsupp UNION ALL
    SELECT 'orders', COUNT(*) FROM orders UNION ALL
    SELECT 'lineitem', COUNT(*) FROM lineitem UNION ALL
    SELECT 'legacy_stock', COUNT(*) FROM legacy_stock"
}

cmd="${1:-}"; shift || true
case "$cmd" in
  up)
    (cd "$LAB" && docker compose up -d)
    wait_ready && echo "준비됐습니다: 127.0.0.1:3311 (root / practice, DB tpch)" ;;
  gen)
    sf="${1:-$SF_DEFAULT}"
    out="$LAB/data/sf$sf"
    mkdir -p "$out"
    uvx "tpchgen-cli@$GEN_VERSION" -s "$sf" -o "$out" --overwrite
    (cd "$out" && wc -l *.tbl) ;;
  load)
    sf="${1:-$SF_DEFAULT}"
    [ -f "$LAB/data/sf$sf/lineitem.tbl" ] || { echo "먼저: lab.sh gen $sf" >&2; exit 1; }
    SECONDS=0
    echo "[1/3] 테이블 만들기"; mysqlx < "$LAB/sql/01_schema.sql"
    echo "[2/3] 데이터 넣기 (SF $sf)"
    sed "s|__DIR__|/tpch/sf$sf|" "$LAB/sql/02_load.sql" | mysqlx --local-infile=1
    echo "      ${SECONDS}초"; SECONDS=0
    echo "[3/3] 손보기 (03_fix.sql)"; mysqlx < "$LAB/sql/03_fix.sql" >/dev/null
    echo "      ${SECONDS}초"
    counts ;;
  sql)    docker exec -it -e MYSQL_PWD=practice "$C" mysql -uroot tpch ;;
  q)      mysqlx -t -e "$1" ;;
  file)   mysqlx -t < "$1" ;;
  run)    mysqlx -t < "$LAB/sql/tutorial/$1.sql" ;;
  check)  bash "$LAB/check.sh" "$@" ;;
  counts) counts ;;
  down)   (cd "$LAB" && docker compose down) ;;
  reset)  (cd "$LAB" && docker compose down -v) ;;
  *) sed -n '2,16p' "$0"; exit 1 ;;
esac
