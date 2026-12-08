#!/usr/bin/env python3
"""느린 클라이언트 흉내 — 모바일 3G 처럼 요청을 찔끔찔끔 보낸다.

    python3 slowclient.py body   8081   # 헤더는 바로, 본문 10바이트를 1초에 1바이트씩 (POST /threads/upload)
    python3 slowclient.py header 8081   # 헤더 자체를 1초에 한 줄씩 (GET /threads/slow?ms=0)

본문을 느리게 보내면 Tomcat 워커 스레드가 readAllBytes() 에서 그동안 묶인다.
헤더를 느리게 보내면 NIO Poller 가 헤더를 다 받을 때까지 워커를 배정하지 않으므로 스레드가 묶이지 않는다.
"""
import socket
import sys
import time

mode = sys.argv[1] if len(sys.argv) > 1 else "body"
port = int(sys.argv[2]) if len(sys.argv) > 2 else 8081
body_len = 10

s = socket.create_connection(("127.0.0.1", port))
start = time.time()
if mode == "body":
    s.sendall((f"POST /threads/upload HTTP/1.1\r\nHost: localhost\r\n"
               f"Content-Type: application/octet-stream\r\nContent-Length: {body_len}\r\n"
               f"Connection: close\r\n\r\n").encode())
    for _ in range(body_len):
        time.sleep(1)
        s.sendall(b"x")
else:
    for line in ["GET /threads/slow?ms=0 HTTP/1.1", "Host: localhost", "User-Agent: slow",
                 "Accept: */*", "X-Pad: 1", "X-Pad: 2", "X-Pad: 3", "X-Pad: 4", "Connection: close"]:
        s.sendall((line + "\r\n").encode())
        time.sleep(1)
    s.sendall(b"\r\n")
resp = b""
while chunk := s.recv(4096):
    resp += chunk
last = resp.decode(errors="replace").strip().splitlines()[-1]
print(f"[slow-{mode}] {time.time() - start:.1f}s 후 응답: {last}")
