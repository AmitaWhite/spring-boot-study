# 6절: 백업 파일이 있다 ≠ 되살릴 수 있다 — 디스크가 꽉 찰 때, 중간에 죽을 때
#   bash docs/notes/backup/lab/s6-broken.sh
source "$(dirname "$0")/common.sh"

fresh_db
db shop -e "CALL seed(1000000)"
echo "주문 · 주문 상품 각 1000000건(덤프 약 66MB). /small 은 8MB 짜리 디스크다"

echo
echo "== (가) 8MB 디스크에 덤프하면"
set +e
dbsh 'mysqldump -uroot --single-transaction --set-gtid-purged=OFF shop \
        > /small/a.sql 2> /tmp/err; echo "  mysqldump 종료 코드 $?"; sed "s/^/  /" /tmp/err' \
  | cut -c1-76
set -e
dbsh 'ls -l /small/a.sql | awk "{ print \"  파일 \" \$5 \"바이트\" }"'
echo "  끝 줄: $(dbsh 'tail -c 60 /small/a.sql | tail -1 | cut -c1-50')"
dbsh 'rm -f /small/a.sql'

echo
echo "== (나) gzip 으로 줄이며 뜨다가 1초 만에 죽으면(timeout 1)"
dbsh 'timeout 1 mysqldump -uroot --single-transaction --set-gtid-purged=OFF shop \
        | gzip > /backup/b.sql.gz; echo "  파이프 종료 코드 $? (pipefail 없이)"'
dbsh 'set -o pipefail; timeout 1 mysqldump -uroot --single-transaction --set-gtid-purged=OFF shop \
        | gzip > /backup/b2.sql.gz; echo "  파이프 종료 코드 $? (set -o pipefail)"'
dbsh 'echo "  gzip -t: $(gzip -t /backup/b.sql.gz 2>&1 && echo 정상)"'
echo "  끝 줄: $(dbsh 'zcat /backup/b.sql.gz | tail -c 60 | tail -1 | cut -c1-50')"
echo "  온전한 덤프의 끝 줄:"
dbsh 'mysqldump -uroot --single-transaction --set-gtid-purged=OFF shop > /backup/ok.sql'
dbsh 'tail -1 /backup/ok.sql | sed "s/^/    /"'

echo
echo "== (다) 잘린 덤프를 새 서버에 부으면"
fresh_restore
rs -e "CREATE DATABASE shop"
set +e
rssh 'zcat /backup/b.sql.gz | mysql -uroot shop; echo "  mysql 종료 코드 $?"' 2>&1 | cut -c1-76
set -e
rs -N shop -e "SELECT CONCAT('  표: ', GROUP_CONCAT(table_name ORDER BY table_name))
               FROM information_schema.tables WHERE table_schema = 'shop'"
rs -N shop -e "SELECT CONCAT('  order_items ', COUNT(*), '건') FROM order_items" 2>&1 | cut -c1-76
rs -N shop -e "SELECT CONCAT('  orders ', COUNT(*), '건') FROM orders" 2>&1 | cut -c1-76

echo
echo "== (라) 잘리는 자리가 문장 경계라면 — 마지막 INSERT 문 앞에서 자른 파일"
dbsh 'n=$(grep -n "^INSERT INTO \`orders\`" /backup/ok.sql | tail -1 | cut -d: -f1);
      head -n $((n - 1)) /backup/ok.sql > /backup/cut.sql'
rs -e "DROP DATABASE shop; CREATE DATABASE shop"
rssh 'mysql -uroot shop < /backup/cut.sql; echo "  mysql 종료 코드 $?"'
rs -N shop -e "SELECT CONCAT('  order_items ', (SELECT COUNT(*) FROM order_items),
               '건, orders ', (SELECT COUNT(*) FROM orders), '건')"
