#!/usr/bin/env bash
# E6 · MySQL 커밋 TPS — innodb_flush_log_at_trx_commit {1,2,0} × sync_binlog {1,0} × 클라이언트 {1,4,16}
# mysqlslap 이 이미지에 없으므로: 클라이언트마다 `yes "UPDATE t SET v=v+1 WHERE id=<자기 행>;"` 를
# mysql 클라이언트에 파이프하고 T 초 뒤 timeout 으로 끊는다. autocommit 이라 UPDATE 1개 = 커밋 1회.
# 클라이언트마다 다른 행을 고쳐 행 잠금 경합을 없앴다 → 남는 병목은 커밋 시 로그 flush.
# 전후 SHOW GLOBAL STATUS 차이로 TPS 와 "커밋당 fsync 수"를 계산한다:
#   Innodb_os_log_fsyncs(redo) · Innodb_data_fsyncs(전체 fsync) · binlog 파일 sync 횟수(performance_schema)
#   + /sys/block/vdb/stat flush 카운터 (데이터는 named volume → vdb)
#
#   ./bench/e6_mysql_commit.sh binlog [초=15] [반복=1]   (dur-mysql, binlog ON)
#   ./bench/e6_mysql_commit.sh nobin  [초=15] [반복=1]   (dur-mysql-nobin, --skip-log-bin)
source "$(dirname "$0")/_lib.sh"
WHAT=${1:-binlog}
SECS=${2:-15}
REPS=${3:-1}
REP0=${REP0:-1}   # 파일 이름의 반복 번호 시작값 (나눠서 돌릴 때)
cd "$NOTE"
if [ "$WHAT" = nobin ]; then
  docker compose stop mysql >/dev/null 2>&1 || true
  docker compose --profile nobin up -d mysql-nobin >/dev/null
  CN=dur-mysql-nobin
else
  docker compose stop mysql-nobin >/dev/null 2>&1 || true
  docker compose up -d mysql >/dev/null
  CN=dur-mysql
fi
MY=(docker exec -e MYSQL_PWD=dur "$CN" mysql -uroot -N -B)
# 첫 기동 때는 entrypoint 가 임시 서버(port: 0)를 띄웠다 내리므로, 진짜 서버(port: 3306)가 뜰 때까지 기다린다
until docker logs "$CN" 2>&1 | grep -q "ready for connections.*port: 3306"; do sleep 2; done
until "${MY[@]}" -e "select 1" >/dev/null 2>&1; do sleep 2; done
"${MY[@]}" dur -e "CREATE TABLE IF NOT EXISTS t (id INT PRIMARY KEY, v BIGINT NOT NULL) ENGINE=InnoDB;
  INSERT IGNORE INTO t SELECT n, 0 FROM (WITH RECURSIVE s(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM s WHERE n<16) SELECT n FROM s) x;"

snap() {  # 상태 스냅숏: 이름 값 줄들
  "${MY[@]}" -e "SHOW GLOBAL STATUS WHERE Variable_name IN
     ('Com_update','Innodb_os_log_fsyncs','Innodb_data_fsyncs','Innodb_log_writes','Innodb_os_log_written');
   SELECT 'binlog_sync', IFNULL(SUM(COUNT_MISC),0) FROM performance_schema.file_summary_by_event_name
     WHERE EVENT_NAME='wait/io/file/sql/binlog';
   SELECT 'redo_sync', IFNULL(SUM(COUNT_MISC),0) FROM performance_schema.file_summary_by_event_name
     WHERE EVENT_NAME='wait/io/file/innodb/innodb_log_file';"
  docker exec "$CN" cat /sys/block/vdb/stat | awk '{print "vdb_flush", $16; print "vdb_flush_ms", $17}'
}

one_run() {  # one_run <trx_commit> <sync_binlog> <clients>
  local tc=$1 sb=$2 c=$3
  "${MY[@]}" -e "SET GLOBAL innodb_flush_log_at_trx_commit=$tc;" -e "SET GLOBAL sync_binlog=$sb;" 2>/dev/null || \
  "${MY[@]}" -e "SET GLOBAL innodb_flush_log_at_trx_commit=$tc;"
  sleep 1
  local a b t0 t1
  a=$(snap)
  t0=$(python3 -c 'import time;print(time.time())')
  docker exec -e MYSQL_PWD=dur -e SECS="$SECS" -e C="$c" "$CN" bash -c '
    for i in $(seq $C); do
      ( yes "UPDATE t SET v=v+1 WHERE id=$i;" | timeout $SECS mysql -uroot dur >/dev/null 2>&1 ) &
    done
    wait' || true
  t1=$(python3 -c 'import time;print(time.time())')
  b=$(snap)
  echo "--- 설정: innodb_flush_log_at_trx_commit=$tc sync_binlog=$sb clients=$c 시간=${SECS}s"
  "${MY[@]}" -e "SELECT @@log_bin, @@innodb_flush_log_at_trx_commit, @@sync_binlog, @@innodb_flush_method, @@version"
  paste <(echo "$a") <(echo "$b") | awk -v secs="$SECS" '
    { d[$1]=$4-$2 }
    END {
      n=d["Com_update"];
      printf "커밋(Com_update)=%d  TPS=%.0f  커밋 1회 평균=%.3f ms (클라이언트당)\n", n, n/secs, (n>0? secs*1000/(n/'"$c"') : 0);
      printf "Innodb_os_log_fsyncs=%d  Innodb_data_fsyncs=%d  Innodb_log_writes=%d  redo_sync(pfs)=%d  binlog_sync(pfs)=%d  vdb_flush=%d\n",
        d["Innodb_os_log_fsyncs"], d["Innodb_data_fsyncs"], d["Innodb_log_writes"], d["redo_sync"], d["binlog_sync"], d["vdb_flush"];
      if (n>0) printf "커밋당: redo fsync=%.3f  binlog sync=%.3f  전체 fsync=%.3f  vdb flush=%.3f  (flush 평균 %.2f ms)\n",
        d["Innodb_os_log_fsyncs"]/n, d["binlog_sync"]/n, d["Innodb_data_fsyncs"]/n, d["vdb_flush"]/n,
        (d["vdb_flush"]>0? d["vdb_flush_ms"]/d["vdb_flush"] : 0);
      if (d["binlog_sync"]>0) printf "binlog 그룹 크기(커밋/binlog sync)=%.2f\n", n/d["binlog_sync"];
      if (d["Innodb_os_log_fsyncs"]>0) printf "redo 그룹 크기(커밋/redo fsync)=%.2f\n", n/d["Innodb_os_log_fsyncs"];
    }'
  echo "(벽시계 경과 $(awk -v a="$t0" -v b="$t1" 'BEGIN{printf "%.1f", b-a}')s, 위 TPS 는 timeout 시간 기준)"
}

for r in $(seq "$REP0" $((REP0 + REPS - 1))); do
  if [ "$WHAT" = nobin ]; then
    for tc in 1 2 0; do for c in 1 4 16; do
      record "e6_nobin_tc${tc}_c${c}_r$r" one_run "$tc" 0 "$c"
    done; done
  else
    for tc in 1 2 0; do for sb in 1 0; do for c in 1 4 16; do
      record "e6_tc${tc}_sb${sb}_c${c}_r$r" one_run "$tc" "$sb" "$c"
    done; done; done
  fi
done
"${MY[@]}" -e "SET GLOBAL innodb_flush_log_at_trx_commit=1; SET GLOBAL sync_binlog=1;" >/dev/null 2>&1 || true
# 다음 실험의 디스크 카운터를 오염시키지 않게 멈춘다 (지우는 건 정리 단계에서 down -v)
docker compose stop "${CN#dur-}" >/dev/null 2>&1 || true
