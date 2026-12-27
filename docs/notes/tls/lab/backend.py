# 6절 뒤쪽 서버 + 3절 AIA 주소. python:3-alpine 에서 돈다(표준 라이브러리만).
#   9000  평문 HTTP: /int.der 는 중간 인증서를 내주고, 나머지는 받은 요청을 그대로 찍어 돌려준다
#   9443  TLS: 자체 서명 backend.pem (실습 루트가 서명하지 않았다)
import http.server
import ssl
import threading


class Echo(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == "/int.der":
            body = open("/lab/out/int.der", "rb").read()
            ctype = "application/pkix-cert"
        else:
            tls = isinstance(self.connection, ssl.SSLSocket)
            lines = [f"backend saw: {'https' if tls else 'http'} {self.path}"]
            for k in ("Host", "X-Forwarded-Proto", "X-Forwarded-For", "X-Real-IP"):
                lines.append(f"  {k}: {self.headers.get(k, '(없음)')}")
            body = ("\n".join(lines) + "\n").encode()
            ctype = "text/plain; charset=utf-8"
        self.send_response(200)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, fmt, *args):
        print(f"{self.client_address[0]} {self.command} {self.path}", flush=True)


plain = http.server.ThreadingHTTPServer(("0.0.0.0", 9000), Echo)
secure = http.server.ThreadingHTTPServer(("0.0.0.0", 9443), Echo)
ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
ctx.load_cert_chain("/lab/out/backend.pem", "/lab/out/backend.key")
secure.socket = ctx.wrap_socket(secure.socket, server_side=True)
threading.Thread(target=secure.serve_forever, daemon=True).start()
print("backend: 9000 http, 9443 https", flush=True)
plain.serve_forever()
