# lab/*.sh 가 함께 쓰는 도우미. 직접 부르지 않는다.
set -euo pipefail
LAB="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
COMPOSE=(docker compose -f "$LAB/../docker-compose.yml")

# 운영 DB(db) · 새 서버(restore)에 SQL 보내기. 비밀번호는 실습용
db() { docker exec -i -e MYSQL_PWD=bk backup-lab-db mysql -uroot "$@"; }
rs() { docker exec -i -e MYSQL_PWD=bk backup-lab-restore mysql -uroot "$@"; }
# 컨테이너 안에서 셸 명령(덤프 · mysqlbinlog 는 DB 서버 안의 것을 쓴다)
dbsh() { docker exec -i -e MYSQL_PWD=bk backup-lab-db bash -c "$1"; }
rssh() { docker exec -i -e MYSQL_PWD=bk backup-lab-restore bash -c "$1"; }

# 벽시계(서버와 같은 Asia/Seoul) — binlog 시각과 견주려고 컨테이너 안에서 찍는다
now() { docker exec backup-lab-db date +%T.%3N 2>/dev/null || date +%T; }
say() { printf '[%s] %s\n' "$(now)" "$*"; }

# 운영 DB를 새로 띄운다(데이터 · 백업 볼륨까지 지우고)
fresh_db() {
  "${COMPOSE[@]}" down -v --remove-orphans >/dev/null 2>&1 || true
  "${COMPOSE[@]}" up -d --wait db >/dev/null 2>&1
  db shop < "$LAB/sql/schema.sql"
}

# 되살릴 새 서버를 빈 상태로 다시 띄운다
fresh_restore() {
  "${COMPOSE[@]}" rm -sfv restore >/dev/null 2>&1 || true
  docker volume rm -f backup-lab_restoredata >/dev/null 2>&1 || true
  "${COMPOSE[@]}" up -d --wait restore >/dev/null 2>&1
}

# 새 서버에 정답 표(answer.orders)를 만든다
answer() {
  rs < "$LAB/sql/answer.sql"
  rs -e "CALL answer.make_answer($1, $2)"
}

# 새 서버의 shop.orders 를 정답 표(answer.orders)와 견준다
compare() {
  rs -N -e "
    SELECT CONCAT('  주문 ', (SELECT COUNT(*) FROM shop.orders), '건 / 정답 ',
                  (SELECT COUNT(*) FROM answer.orders), '건');
    SELECT CONCAT('  정답에 있는데 없는 주문 ', COUNT(*), '건')
      FROM answer.orders a LEFT JOIN shop.orders o USING (id) WHERE o.id IS NULL;
    SELECT CONCAT('  있는데 상태가 다른 주문 ', COUNT(*), '건',
                  IFNULL(CONCAT(' (id ', GROUP_CONCAT(a.id ORDER BY a.id), ')'), ''))
      FROM answer.orders a JOIN shop.orders o USING (id) WHERE o.status <> a.status;
    SELECT CONCAT('  정답에 없는 주문 ', COUNT(*), '건')
      FROM shop.orders o LEFT JOIN answer.orders a USING (id) WHERE a.id IS NULL;"
}

# ---- s3 · s4 가 쓰는 것: s1-scene.sh 가 남긴 무대 ----
scene() { eval "$(docker exec backup-lab-db cat /backup/scene.env)"; }   # N_SEED, LAST

# 새 서버를 비우고 백업 파일을 붓고, 정답 표를 만든다
restore_dump() {
  scene
  fresh_restore
  rs -e "CREATE DATABASE shop"
  rssh 'mysql -uroot shop < /backup/full.sql'
  answer "$N_SEED" "$LAST"
}

# 백업에 적힌 binlog 위치(FILE, START)와 사고 트랜잭션(ACC_GTID, ACC_START, ACC_END, ACC_TIME)
find_accident() {
  FILE=$(dbsh 'grep -oE "MASTER_LOG_FILE=.[a-z0-9.]+" /backup/full.sql' | cut -c18-)
  START=$(dbsh 'grep -oE "MASTER_LOG_POS=[0-9]+" /backup/full.sql' | cut -d= -f2)
  BINLOG=/var/lib/mysql/$FILE
  # 첫 DELETE 행 이벤트가 든 트랜잭션: GTID 이벤트가 시작하는 위치 ~ COMMIT 다음 위치
  read -r ACC_GTID ACC_START ACC_END ACC_TIME < <(dbsh "mysqlbinlog --base64-output=decode-rows -v $BINLOG" | awk '
    /^# at /                 { at = $3; if (want_end) { print gtid, start, at, when; exit } }
    /\tGTID\t/               { gstart = at; gwhen = $1 " " $2 }
    /GTID_NEXT= .[0-9a-f-]+:/ { match($0, /[0-9a-f-]+:[0-9]+/); g = substr($0, RSTART, RLENGTH) }
    /^### DELETE FROM `shop`.`orders`/ && !found { found = 1; gtid = g; start = gstart; when = gwhen }
    found && /^COMMIT/       { want_end = 1 }')
}
