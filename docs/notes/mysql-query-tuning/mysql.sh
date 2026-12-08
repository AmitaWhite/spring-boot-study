#!/usr/bin/env bash
# 실습 DB 에 mysql 클라이언트로 붙는다.
#   ./mysql.sh                       대화형
#   ./mysql.sh < sql/01_explain.sql  파일 통째로 (쿼리 · 소요 시간도 출력)
cd "$(dirname "$0")"
client=(mysql -uroot --default-character-set=utf8mb4 tuning)
if [ -t 0 ]; then
  exec docker compose exec -e MYSQL_PWD=tuning mysql "${client[@]}" "$@"
else
  # -T     : 파일 입력이라 가상 터미널을 붙이지 않는다
  # -vvv   : 실행한 쿼리와 "(0.85 sec)" 같은 소요 시간을 함께 출력
  # --table: 파일 입력이어도 표 모양으로
  # --force: 일부러 에러를 내 보는 문장이 있어도 다음 문장으로 계속
  exec docker compose exec -T -e MYSQL_PWD=tuning mysql \
    "${client[@]}" --table -vvv --force "$@"
fi
