#!/usr/bin/env bash
# 실패한 문장 뒤에 같은 트랜잭션을 계속하면? — MySQL vs PostgreSQL
#   docker compose up -d --wait 뒤에 노트 폴더에서 ./sql/after-error.sh
set -u

SQL_SETUP='DROP TABLE IF EXISTS t; CREATE TABLE t (id INT PRIMARY KEY);'

SQL_PLAIN="
BEGIN;
INSERT INTO t VALUES (1);
INSERT INTO t VALUES (1);
INSERT INTO t VALUES (2);
COMMIT;
SELECT COUNT(*) AS rows_left FROM t;
"

SQL_SAVEPOINT="
BEGIN;
INSERT INTO t VALUES (1);
SAVEPOINT before_dup;
INSERT INTO t VALUES (1);
ROLLBACK TO SAVEPOINT before_dup;
INSERT INTO t VALUES (2);
COMMIT;
SELECT COUNT(*) AS rows_left FROM t;
"

mysql_run() {
  docker exec -i fail-lab-mysql sh -c 'mysql -uroot -pfail fail --force --table -vvv 2>&1' \
    | grep -v 'Using a password' | grep -v '^Bye' | grep -v '^--------------$' | sed '/^$/d'
}
pg_run() {
  docker exec -i fail-lab-postgres sh -c 'psql -U postgres -d fail -e 2>&1'
}

echo "=== MySQL 8.0 — 1 넣고, 1 다시(중복), 2 넣고, COMMIT"
echo "$SQL_SETUP" | mysql_run >/dev/null
echo "$SQL_PLAIN" | mysql_run
echo
echo "=== PostgreSQL 16 — 같은 순서"
echo "$SQL_SETUP" | pg_run >/dev/null
echo "$SQL_PLAIN" | pg_run
echo
echo "=== PostgreSQL 16 — 중복 앞에 SAVEPOINT, 실패하면 거기로 되돌리고 계속"
echo "$SQL_SETUP" | pg_run >/dev/null
echo "$SQL_SAVEPOINT" | pg_run
