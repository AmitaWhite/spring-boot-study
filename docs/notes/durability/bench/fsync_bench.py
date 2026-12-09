#!/usr/bin/env python3
"""fsync_bench.py — fsync_bench.c 의 파이썬판. 컴파일러가 없는 리눅스 컨테이너(python:3-alpine)용.

  python3 fsync_bench.py <디렉터리> <overwrite|append> <N> [방식 ...] [--dev vdb]

리눅스에서는 방식마다 전후로 /sys/block/<dev>/stat 를 읽어
"쓰기 1회당 디바이스 FLUSH 요청 수"(flush/op)와 "쓰기 요청 수"(wr/op)를 같이 찍는다.
  stat 필드(1부터): 5=완료된 쓰기 요청, 16=완료된 flush 요청, 17=flush 에 쓴 ms (커널 5.5+)
  이 카운터는 VM 전체(모든 컨테이너) 합계라서 다른 컨테이너가 쉬고 있을 때만 의미가 있다.

방식: none fsync fdatasync odsync osync odirect odirect_fsync  (+ macOS: fullfsync barrier)
"""
import mmap
import os
import sys
import time

BS = 4096
WARMUP = 50
F_BARRIERFSYNC = 85  # 파이썬 fcntl 모듈에 상수가 없다


def read_stat(dev):
    try:
        with open(f"/sys/block/{dev}/stat") as f:
            v = [int(x) for x in f.read().split()]
        return {"wr": v[4], "flush": v[15] if len(v) >= 17 else None, "flush_ms": v[16] if len(v) >= 17 else None}
    except OSError:
        return None


def backing(path):
    """경로를 받는 마운트(소스, 타입)를 /proc/mounts 의 가장 긴 접두사로 찾는다."""
    best = ("?", "?", "")
    try:
        real = os.path.realpath(path)
        with open("/proc/mounts") as f:
            for line in f:
                src, mnt, typ = line.split()[:3]
                if (real == mnt or real.startswith(mnt.rstrip("/") + "/")) and len(mnt) > len(best[2]):
                    best = (src, typ, mnt)
    except OSError:
        pass
    return best


def run(dirpath, method, append, n, dev):
    import fcntl  # noqa: F401  (macOS 방식에서만 필요)

    path = os.path.join(dirpath, f"fsync_bench_{method}.dat")
    try:
        os.unlink(path)
    except FileNotFoundError:
        pass
    buf = mmap.mmap(-1, BS)  # 페이지 정렬 버퍼 (O_DIRECT 요구사항)
    buf.write(b"x" * BS)

    if not append:  # 미리 할당
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o644)
        os.pwrite(fd, buf, 0)
        os.fsync(fd)
        os.close(fd)

    flags = os.O_WRONLY | os.O_CREAT
    sync = None
    if method == "fsync":
        sync = os.fsync
    elif method == "fdatasync":
        if not hasattr(os, "fdatasync"):
            return None
        sync = os.fdatasync
    elif method == "odsync":
        flags |= os.O_DSYNC
    elif method == "osync":
        flags |= os.O_SYNC
    elif method in ("odirect", "odirect_fsync"):
        if not hasattr(os, "O_DIRECT"):
            return None
        flags |= os.O_DIRECT
        if method == "odirect_fsync":
            sync = os.fsync
    elif method == "fullfsync":
        if not hasattr(fcntl, "F_FULLFSYNC"):
            return None
        sync = lambda fd: fcntl.fcntl(fd, fcntl.F_FULLFSYNC)  # noqa: E731
    elif method == "barrier":
        if sys.platform != "darwin":
            return None
        sync = lambda fd: fcntl.fcntl(fd, F_BARRIERFSYNC)  # noqa: E731
    elif method != "none":
        raise SystemExit(f"모르는 방식: {method}")

    try:
        fd = os.open(path, flags, 0o644)
        os.pwrite(fd, buf, 0)  # O_DIRECT 를 그 파일시스템이 받는지 먼저 확인
    except OSError as e:
        return f"n/a ({e.strerror})"

    lat = []
    off = 0
    s0 = None
    t_all0 = 0
    for i in range(WARMUP + n):
        if i == WARMUP:
            s0 = read_stat(dev)
            t_all0 = time.perf_counter_ns()
        buf[i % BS] ^= 1
        t0 = time.perf_counter_ns()
        os.pwrite(fd, buf, off if append else 0)
        if sync:
            sync(fd)
        t1 = time.perf_counter_ns()
        if append:
            off += BS
        if i >= WARMUP:
            lat.append(t1 - t0)
    t_all = time.perf_counter_ns() - t_all0
    s1 = read_stat(dev)
    os.close(fd)
    os.unlink(path)

    lat.sort()
    us = lambda v: v / 1000  # noqa: E731
    row = (us(lat[n // 2]), us(lat[int(n * 0.9)]), us(lat[int(n * 0.99)]), us(lat[-1]),
           us(sum(lat) / n), n / (t_all / 1e9))
    fl = wr = fms = None
    if s0 and s1 and s0["flush"] is not None:
        fl = (s1["flush"] - s0["flush"]) / n
        wr = (s1["wr"] - s0["wr"]) / n
        d = s1["flush"] - s0["flush"]
        fms = (s1["flush_ms"] - s0["flush_ms"]) / d if d else 0.0
    return row, fl, wr, fms


def main():
    args = [a for a in sys.argv[1:]]
    dev = "vdb"
    if "--dev" in args:
        i = args.index("--dev")
        dev = args[i + 1]
        del args[i:i + 2]
    if len(args) < 3:
        print(__doc__)
        sys.exit(2)
    d, mode, n = args[0], args[1], int(args[2])
    methods = args[3:] or ["none", "fsync", "fdatasync", "odsync", "osync", "odirect", "odirect_fsync"]
    os.makedirs(d, exist_ok=True)
    src, typ, mnt = backing(d)
    print(f"# fsync_bench.py  dir={d}  mount={src} ({typ})  mode={mode}  N={n}  warmup={WARMUP}  4KiB")
    print(f"# 카운터: /sys/block/{dev}/stat (VM 전체 합계)" if read_stat(dev) else "# 카운터 없음")
    print(f"{'method':<13}{'p50us':>8}{'p90us':>8}{'p99us':>8}{'maxus':>9}{'avgus':>8}{'ops/s':>8}"
          f"{'flush/op':>9}{'wr/op':>7}{'ms/fl':>6}")
    for m in methods:
        r = run(d, m, mode == "append", n, dev)
        if r is None or isinstance(r, str):
            print(f"{m:<13}{r or 'n/a'}")
            continue
        (p50, p90, p99, mx, avg, ops), fl, wr, fms = r
        extra = f"{fl:9.2f}{wr:7.2f}{fms:6.2f}" if fl is not None else ""
        print(f"{m:<13}{p50:8.1f}{p90:8.1f}{p99:8.1f}{mx:9.1f}{avg:8.1f}{ops:8.0f}{extra}", flush=True)


if __name__ == "__main__":
    main()
