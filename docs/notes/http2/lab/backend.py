# 느린 · 빠른 · 끊는 · 되돌려 주는 HTTP/1.1 백엔드 (nginx 뒤, 컨테이너 h2-lab-backend)
#   /slow?ms=2000  ms 만큼 잠든 뒤 "slow"
#   /fast          바로 "fast"
#   /cut           헤더와 본문 일부만 보내고 연결을 끊는다
#   /echo          받은 요청 줄의 버전과 헤더를 돌려준다
#   /inflight      지금 잠들어 있는 /slow 수 (run.sh 가 "다 들어왔나"를 볼 때)
import socket
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse


INFLIGHT = 0
LOCK = threading.Lock()


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def send_text(self, text):
        body = text.encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/plain")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        u = urlparse(self.path)
        if u.path == "/slow":
            global INFLIGHT
            ms = int(parse_qs(u.query).get("ms", ["2000"])[0])
            with LOCK:
                INFLIGHT += 1
            time.sleep(ms / 1000)
            with LOCK:
                INFLIGHT -= 1
            self.send_text("slow\n")
        elif u.path == "/inflight":
            self.send_text(f"{INFLIGHT}\n")
        elif u.path == "/fast":
            self.send_text("fast\n")
        elif u.path == "/cut":
            self.send_response(200)
            self.send_header("Content-Length", "100000")
            self.end_headers()
            self.wfile.write(b"x" * 1000)
            self.wfile.flush()
            time.sleep(0.3)
            self.connection.shutdown(socket.SHUT_RDWR)
            self.close_connection = True
        elif u.path == "/echo":
            lines = [f"backend saw {self.request_version}"]
            lines += [f"{k}: {v}" for k, v in self.headers.items()]
            self.send_text("\n".join(lines) + "\n")
        else:
            self.send_error(404)

    def log_message(self, fmt, *args):
        if self.path == "/inflight":
            return
        print(f"backend {self.request_version} {self.path}", flush=True)


# 기본 대기열(5)이면 nginx 가 한꺼번에 여는 연결이 SYN 재전송(1초 · 3초 …)으로 밀린다
ThreadingHTTPServer.request_queue_size = 1024
ThreadingHTTPServer(("0.0.0.0", 18443), H).serve_forever()
