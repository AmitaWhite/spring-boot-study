# 1절의 답 · 3절 시점 복구. s1-scene.sh 가 남긴 운영 DB 와 백업으로 새 서버에 되살린다.
#   bash docs/notes/backup/lab/s3-pitr.sh
source "$(dirname "$0")/common.sh"

echo "== (가) 백업 파일만 되살리면"
restore_dump
compare

echo
echo "== (나) 사고 이벤트 찾기"
find_accident
echo "  백업에 적힌 binlog 위치: $FILE 의 $START"
echo "  사고 트랜잭션 GTID $ACC_GTID"
echo "  binlog 위치 $ACC_START ~ $ACC_END, 시각 $ACC_TIME"
echo "  지운 행(### DELETE 줄 수): $(dbsh "mysqlbinlog --base64-output=decode-rows -v \
  --start-position=$ACC_START --stop-position=$ACC_END $BINLOG" | grep -c '^### DELETE')"
echo "  첫 행의 before image(지우기 전 값):"
dbsh "mysqlbinlog --base64-output=decode-rows -vv --start-position=$ACC_START \
  --stop-position=$ACC_END $BINLOG" | grep -m1 -A7 '^### DELETE' | cut -c1-60 | sed 's/^/    /' || true

echo
echo "== (다) 위치로: 백업 위치 ~ 사고 직전, 사고 직후 ~ 끝"
restore_dump
dbsh "mysqlbinlog --start-position=$START --stop-position=$ACC_START $BINLOG \
      | mysql -h restore -uroot"
rs -N -e "SELECT CONCAT('  사고 직전까지 부은 뒤 주문 ', COUNT(*), '건') FROM shop.orders"
BEFORE=$(rs -N -e "SELECT COUNT(*) FROM shop.orders")
dbsh "mysqlbinlog --start-position=$ACC_END $BINLOG | mysql -h restore -uroot"
compare

echo
echo "== (라) GTID 로: $FILE 을 파일 처음부터, 사고 GTID 만 빼고"
restore_dump
dbsh "mysqlbinlog --exclude-gtids=$ACC_GTID $BINLOG | mysql -h restore -uroot"
compare

echo
STOP="20${ACC_TIME:1:2}-${ACC_TIME:3:2}-${ACC_TIME:5:2} ${ACC_TIME#* }"
echo "== (마) 시각으로: --stop-datetime='$STOP' (사고가 일어난 초)"
restore_dump
dbsh "mysqlbinlog --start-position=$START --stop-datetime='$STOP' $BINLOG \
      | mysql -h restore -uroot"
rs -N -e "SELECT CONCAT('  부은 뒤 주문 ', COUNT(*), '건 (위치로 멈춘 (다)는 $BEFORE건)')
          FROM shop.orders"

echo
echo "== (바) 같은 일을 GTID 를 떼고(--skip-gtids) 하면"
restore_dump
set +e
OUT=$(dbsh "mysqlbinlog --skip-gtids --exclude-gtids=$ACC_GTID $BINLOG \
            | mysql -h restore -uroot" 2>&1)
CODE=$?
set -e
echo "  $OUT" | cut -c1-76
echo "  mysql 종료 코드 $CODE"
rs -N -e "SELECT CONCAT('  주문 ', COUNT(*), '건') FROM shop.orders"
