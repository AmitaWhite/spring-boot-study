#!/usr/bin/env python3
"""replace_bench.py — "설정 파일 하나를 안전하게 바꾸기" 4가지 패턴의 비용.

  python3 replace_bench.py <디렉터리> [N=200] [--sync fsync|fullfsync] [--dev vdb]

  (i)   overwrite        : open(O_TRUNC) → write → close                 (크래시 시 빈/반쪽 파일 가능)
  (ii)  rename           : tmp 에 write → close → rename(tmp, f)          (rename 이 데이터보다 먼저 영속될 수 있음)
  (iii) fsync+rename     : tmp 에 write → fsync → close → rename          (rename 자체가 사라질 수 있음)
  (iv)  fsync+rename+dir : (iii) + 디렉터리 fsync                          (POSIX/Linux man page 가 요구하는 완전한 형태)

--sync fullfsync 는 macOS 에서 fsync 대신 fcntl(F_FULLFSYNC) 를 쓴다 (파일·디렉터리 모두).
리눅스에서는 패턴마다 /sys/block/<dev>/stat 의 flush·쓰기 요청 증가분을 1회당으로 찍는다.
파일 크기 4KiB, 처음 20회는 워밍업으로 버린다.
"""
import os
import sys
import time

BS = 4096
WARMUP = 20


def read_stat(dev):
    try:
        with open(f"/sys/block/{dev}/stat") as f:
            v = [int(x) for x in f.read().split()]
        return v[4], v[15], v[16]
    except (OSError, IndexError):
        return None


def main():
    args = sys.argv[1:]
    sync_kind, dev = "fsync", "vdb"
    for opt in ("--sync", "--dev"):
        if opt in args:
            i = args.index(opt)
            if opt == "--sync":
                sync_kind = args[i + 1]
            else:
                dev = args[i + 1]
            del args[i:i + 2]
    if not args:
        print(__doc__)
        sys.exit(2)
    d = args[0]
    n = int(args[1]) if len(args) > 1 else 200
    os.makedirs(d, exist_ok=True)

    if sync_kind == "fullfsync":
        import fcntl
        do_sync = lambda fd: fcntl.fcntl(fd, fcntl.F_FULLFSYNC)  # noqa: E731
    else:
        do_sync = os.fsync

    target = os.path.join(d, "config.dat")
    tmp = target + ".tmp"
    with open(target, "wb") as f:
        f.write(b"0" * BS)
        os.fsync(f.fileno())

    def overwrite(data):
        fd = os.open(target, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o644)
        os.write(fd, data)
        os.close(fd)

    def via_rename(data, sync_file, sync_dir):
        fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o644)
        os.write(fd, data)
        if sync_file:
            do_sync(fd)
        os.close(fd)
        os.rename(tmp, target)
        if sync_dir:
            dfd = os.open(d, os.O_RDONLY)
            do_sync(dfd)
            os.close(dfd)

    patterns = [
        ("i overwrite", lambda b: overwrite(b)),
        ("ii rename", lambda b: via_rename(b, False, False)),
        ("iii fsync+rename", lambda b: via_rename(b, True, False)),
        ("iv +dir fsync", lambda b: via_rename(b, True, True)),
    ]
    has_stat = read_stat(dev) is not None
    print(f"# replace_bench.py  dir={d}  N={n}  sync={sync_kind}  4KiB  {sys.platform}")
    print(f"{'pattern':<18}{'p50us':>9}{'p90us':>9}{'p99us':>9}{'maxus':>9}{'ops/s':>8}"
          + (f"{'flush/op':>9}{'wr/op':>7}" if has_stat else ""))
    for name, fn in patterns:
        lat = []
        s0 = None
        for i in range(WARMUP + n):
            if i == WARMUP:
                s0 = read_stat(dev)
            data = (str(i).encode() * BS)[:BS]
            t0 = time.perf_counter_ns()
            fn(data)
            lat.append(time.perf_counter_ns() - t0)
        s1 = read_stat(dev)
        lat = sorted(lat[WARMUP:])
        us = lambda v: v / 1000  # noqa: E731
        line = (f"{name:<18}{us(lat[n // 2]):9.1f}{us(lat[int(n * .9)]):9.1f}{us(lat[int(n * .99)]):9.1f}"
                f"{us(lat[-1]):9.1f}{n / (sum(lat) / 1e9):8.0f}")
        if has_stat:
            line += f"{(s1[1] - s0[1]) / n:9.2f}{(s1[0] - s0[0]) / n:7.2f}"
        print(line, flush=True)
    for p in (target, tmp):
        try:
            os.unlink(p)
        except FileNotFoundError:
            pass


if __name__ == "__main__":
    main()
