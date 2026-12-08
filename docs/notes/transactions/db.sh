#!/usr/bin/env bash
# 대화형 클라이언트.  ./db.sh mysql   |   ./db.sh pg   |   ./db.sh redis
set -euo pipefail
cd "$(dirname "$0")"
case ${1:-mysql} in
  mysql) exec docker compose exec -e MYSQL_PWD=tx mysql mysql -uroot tx ;;
  pg)    exec docker compose exec postgres psql -U postgres -d tx ;;
  redis) exec docker compose exec redis redis-cli ;;
esac
