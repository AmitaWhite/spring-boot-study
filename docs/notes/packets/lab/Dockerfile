# 패킷 노트 실험 이미지 (pkt-lab:local)
# eclipse-temurin:21-jdk(Ubuntu)에 tcpdump · iproute2(ss · tc · ip)를 더한다.
FROM eclipse-temurin:21-jdk
RUN apt-get update \
 && apt-get install -y --no-install-recommends tcpdump iproute2 \
 && rm -rf /var/lib/apt/lists/*
WORKDIR /lab
