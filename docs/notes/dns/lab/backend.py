# 백엔드 흉내 — HTTP/1.1 keep-alive로 답한다. 본문은 "자기 이름 + 손님 IP:포트".
# 손님 포트가 같으면 같은 TCP 연결이다.
import http.server
import sys

NAME = sys.argv[1]


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_GET(self):
        ip, port = self.client_address[0], self.client_address[1]
        body = f"{NAME} {ip}:{port}\n".encode()
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


http.server.ThreadingHTTPServer(("0.0.0.0", 8000), Handler).serve_forever()
