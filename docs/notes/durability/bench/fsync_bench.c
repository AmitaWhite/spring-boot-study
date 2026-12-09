/*
 * fsync_bench.c — 4KiB 쓰기 한 번 + "내구화 호출" 한 번의 지연을 방식별로 잰다.
 *
 *   clang -O2 -Wall -o fsync_bench fsync_bench.c        (macOS)
 *   cc    -O2 -Wall -o fsync_bench fsync_bench.c        (Linux, 컴파일러가 있으면)
 *
 *   ./fsync_bench <디렉터리> <overwrite|append> <N> [방식 ...]
 *   예) ./fsync_bench /tmp/w overwrite 1000 none fsync fullfsync
 *
 * 방식 (지원 안 되는 OS 에서는 "n/a" 로 표시)
 *   none        write 만 (페이지 캐시까지)
 *   fsync       write + fsync(fd)
 *   fdatasync   write + fdatasync(fd)
 *   fullfsync   write + fcntl(fd, F_FULLFSYNC)        macOS 전용: 드라이브 캐시까지 비움
 *   barrier     write + fcntl(fd, F_BARRIERFSYNC=85)  macOS 전용: 순서만 보장
 *   odsync      O_DSYNC 로 연 파일에 write
 *   osync       O_SYNC  로 연 파일에 write
 *   odirect     O_DIRECT 로 연 파일에 write (sync 없음)  Linux 전용
 *   nocache     F_NOCACHE 켠 파일에 write (sync 없음)    macOS 전용
 *
 * overwrite: 미리 4KiB 를 써서 fsync 해 둔 파일의 오프셋 0 을 계속 덮어쓴다 (파일 크기 불변)
 * append   : 빈 파일 끝에 4KiB 씩 붙인다 (매번 크기·블록 할당이 바뀐다)
 * 처음 WARMUP 회는 버리고 N 회를 잰다. 결과는 µs.
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#ifdef __APPLE__
#ifndef F_BARRIERFSYNC
#define F_BARRIERFSYNC 85
#endif
int fdatasync(int);   /* macOS 는 시스템 콜이 있지만 헤더 선언이 없다 */
#endif

#define BS 4096
#define WARMUP 50

static uint64_t now_ns(void) {
#ifdef __APPLE__
    return clock_gettime_nsec_np(CLOCK_UPTIME_RAW); /* macOS CLOCK_MONOTONIC 은 µs 단위라 ns 시계를 쓴다 */
#else
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
#endif
#ifndef __APPLE__
    return (uint64_t)ts.tv_sec * 1000000000ull + ts.tv_nsec;
#endif
}

static int cmp_u64(const void *a, const void *b) {
    uint64_t x = *(const uint64_t *)a, y = *(const uint64_t *)b;
    return x < y ? -1 : x > y;
}

enum sync_kind { S_NONE, S_FSYNC, S_FDATASYNC, S_FULL, S_BARRIER };

struct method {
    const char *name;
    int open_flags;       /* 추가 open 플래그 */
    enum sync_kind sync;  /* write 뒤에 부를 것 */
    int supported;
    int nocache;
};

static struct method METHODS[] = {
    {"none", 0, S_NONE, 1, 0},
    {"fsync", 0, S_FSYNC, 1, 0},
    {"fdatasync", 0, S_FDATASYNC, 1, 0},
#ifdef __APPLE__
    {"fullfsync", 0, S_FULL, 1, 0},
    {"barrier", 0, S_BARRIER, 1, 0},
#else
    {"fullfsync", 0, S_FULL, 0, 0},
    {"barrier", 0, S_BARRIER, 0, 0},
#endif
    {"odsync", O_DSYNC, S_NONE, 1, 0},
    {"osync", O_SYNC, S_NONE, 1, 0},
#ifdef O_DIRECT
    {"odirect", O_DIRECT, S_NONE, 1, 0},
#else
    {"odirect", 0, S_NONE, 0, 0},
#endif
#ifdef __APPLE__
    {"nocache", 0, S_NONE, 1, 1},
#else
    {"nocache", 0, S_NONE, 0, 0},
#endif
};
#define NMETHODS (sizeof METHODS / sizeof METHODS[0])

static void die(const char *what) {
    fprintf(stderr, "오류: %s: %s\n", what, strerror(errno));
    exit(1);
}

static int do_sync(int fd, enum sync_kind k) {
    switch (k) {
    case S_NONE: return 0;
    case S_FSYNC: return fsync(fd);
    case S_FDATASYNC: return fdatasync(fd);
#ifdef __APPLE__
    case S_FULL: return fcntl(fd, F_FULLFSYNC);
    case S_BARRIER: return fcntl(fd, F_BARRIERFSYNC);
#endif
    default: errno = ENOTSUP; return -1;
    }
}

static void run(const char *dir, int append, int n, struct method *m) {
    char path[4096];
    snprintf(path, sizeof path, "%s/fsync_bench_%s.dat", dir, m->name);
    unlink(path);

    /* 버퍼는 4KiB 정렬 (O_DIRECT 요구사항) */
    void *buf;
    if (posix_memalign(&buf, BS, BS)) die("posix_memalign");
    memset(buf, 'x', BS);

    if (!append) { /* 미리 할당: 4KiB 쓰고 fsync 해서 블록을 확정해 둔다 */
        int pfd = open(path, O_WRONLY | O_CREAT | O_TRUNC, 0644);
        if (pfd < 0) die("open(prealloc)");
        if (pwrite(pfd, buf, BS, 0) != BS) die("pwrite(prealloc)");
        fsync(pfd);
        close(pfd);
    }

    int flags = O_WRONLY | O_CREAT | m->open_flags;
    int fd = open(path, flags, 0644);
    if (fd < 0) die("open");
#ifdef __APPLE__
    if (m->nocache && fcntl(fd, F_NOCACHE, 1) < 0) die("F_NOCACHE");
#endif

    uint64_t *lat = malloc(sizeof(uint64_t) * n);
    off_t off = 0;
    uint64_t t_all0 = 0;
    for (int i = 0; i < WARMUP + n; i++) {
        if (i == WARMUP) t_all0 = now_ns();
        ((char *)buf)[i % BS] ^= 1; /* 매번 내용이 조금씩 다르게 */
        uint64_t t0 = now_ns();
        if (pwrite(fd, buf, BS, append ? off : 0) != BS) die("pwrite");
        if (do_sync(fd, m->sync) < 0) die(m->name);
        uint64_t t1 = now_ns();
        if (append) off += BS;
        if (i >= WARMUP) lat[i - WARMUP] = t1 - t0;
    }
    uint64_t t_all = now_ns() - t_all0;
    close(fd);
    unlink(path);
    free(buf);

    qsort(lat, n, sizeof lat[0], cmp_u64);
    double sum = 0;
    for (int i = 0; i < n; i++) sum += lat[i];
#define US(x) ((double)(x) / 1000.0)
    printf("%-10s %9.1f %9.1f %9.1f %9.1f %9.1f %9.0f\n", m->name,
           US(lat[n / 2]), US(lat[(int)(n * 0.90)]), US(lat[(int)(n * 0.99)]),
           US(lat[n - 1]), US(sum / n), n / (t_all / 1e9));
    fflush(stdout);
    free(lat);
}

int main(int argc, char **argv) {
    if (argc < 4) {
        fprintf(stderr, "사용법: %s <디렉터리> <overwrite|append> <N> [방식 ...]\n", argv[0]);
        return 2;
    }
    const char *dir = argv[1];
    int append = strcmp(argv[2], "append") == 0;
    int n = atoi(argv[3]);

    printf("# fsync_bench  dir=%s  mode=%s  N=%d  warmup=%d  4KiB\n", dir, argv[2], n, WARMUP);
    printf("%-10s %9s %9s %9s %9s %9s %9s\n", "method", "p50us", "p90us", "p99us", "maxus",
           "avgus", "ops/s");
    for (size_t j = 0; j < NMETHODS; j++) {
        struct method *m = &METHODS[j];
        int wanted = argc == 4;
        for (int a = 4; a < argc; a++)
            if (strcmp(argv[a], m->name) == 0) wanted = 1;
        if (!wanted) continue;
        if (!m->supported) { printf("%-10s n/a\n", m->name); continue; }
        run(dir, append, n, m);
    }
    return 0;
}
