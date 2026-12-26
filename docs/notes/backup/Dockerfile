# 운영 DB 역할 컨테이너 = mysql:8.0 + mysqlbinlog
#
# mysql:8.0 공식 이미지에는 서버 최소 패키지(server-minimal)만 들어 있어 mysqlbinlog 가 없다
# (mysqldump · mysqlpump · mysqlsh 는 있다). 서버와 같은 버전의 클라이언트 RPM(약 3.7MB)을
# MySQL 공식 저장소에서 받아, 이미지에 들어 있는 MySQL 서명 키로 확인한 뒤 설치한다.
# 클라이언트 도구(mysql · mysqldump 등)는 같은 버전의 같은 파일로 덮인다.
FROM mysql:8.0
RUN set -eux; \
    curl -fsSLo /tmp/client.rpm \
      "https://repo.mysql.com/yum/mysql-8.0-community/el/9/x86_64/mysql-community-client-${MYSQL_VERSION}.x86_64.rpm"; \
    rpm --import /etc/pki/rpm-gpg/RPM-GPG-KEY-mysql; \
    rpm -K /tmp/client.rpm; \
    rpm -i --nodeps --replacefiles --excludedocs /tmp/client.rpm; \
    rm /tmp/client.rpm; \
    mysqlbinlog --version
