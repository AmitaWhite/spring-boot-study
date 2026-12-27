# HTTP/3 클라이언트(aioquic). h2-lab-tools 컨테이너 안에서 /usr/bin/python3 로 돈다.
#   h3get.py one  <host> <port> <path>             요청 하나, ALPN · 상태 · 헤더
#   h3get.py many <host> <port> <path({i})> <n>    QUIC 연결 하나에 n 개를 동시에
# 인증서: /certs/cert.pem 을 신뢰한다(검증은 끄지 않는다).
import asyncio
import sys
import time

from aioquic.asyncio import connect
from aioquic.asyncio.protocol import QuicConnectionProtocol
from aioquic.h3.connection import H3_ALPN, H3Connection
from aioquic.h3.events import DataReceived, HeadersReceived
from aioquic.quic.configuration import QuicConfiguration


class Client(QuicConnectionProtocol):
    def __init__(self, *a, **kw):
        super().__init__(*a, **kw)
        self.h3 = H3Connection(self._quic)
        self.waiting = {}

    def quic_event_received(self, event):
        for e in self.h3.handle_event(event):
            box = self.waiting.get(getattr(e, "stream_id", None))
            if box is None:
                continue
            if isinstance(e, HeadersReceived):
                box["headers"] = e.headers
            elif isinstance(e, DataReceived):
                box["size"] += len(e.data)
            if getattr(e, "stream_ended", False):
                box["done"].set_result(time.perf_counter())

    async def get(self, host, port, path):
        sid = self._quic.get_next_available_stream_id()
        box = {"size": 0, "done": self._loop.create_future()}
        self.waiting[sid] = box
        self.h3.send_headers(
            sid,
            [
                (b":method", b"GET"),
                (b":scheme", b"https"),
                (b":authority", f"{host}:{port}".encode()),
                (b":path", path.encode()),
            ],
            end_stream=True,
        )
        self.transmit()
        start = time.perf_counter()
        end = await box["done"]
        return box, (end - start) * 1000


async def main():
    mode, host, port, path = sys.argv[1], sys.argv[2], int(sys.argv[3]), sys.argv[4]
    cfg = QuicConfiguration(is_client=True, alpn_protocols=H3_ALPN)
    cfg.load_verify_locations("/certs/cert.pem")
    async with connect(host, port, configuration=cfg, create_protocol=Client) as c:
        t0 = time.perf_counter()  # 연결(핸드셰이크)이 끝난 뒤부터 잰다 — Java 의 warm 과 맞춘다
        if mode == "one":
            box, took = await c.get(host, port, path)
            print("alpn=" + str(c._quic.tls.alpn_negotiated))
            for k, v in box["headers"]:
                print(k.decode() + ": " + v.decode())
            print(f"size={box['size']} took={took:.0f}ms")
        else:
            n = int(sys.argv[5])
            res = await asyncio.gather(*[c.get(host, port, path.replace("{i}", str(i))) for i in range(n)])
            total = (time.perf_counter() - t0) * 1000
            took = sorted(t for _, t in res)
            p99 = took[max(0, int(len(took) * 0.99 + 0.999) - 1)]
            print(
                f"h3 n={n} total={total:.0f}ms p50={took[len(took) // 2]:.0f}ms "
                f"p99={p99:.0f}ms max={took[-1]:.0f}ms"
            )


asyncio.run(main())
