# 내구성 · fsync 런북 — 실험을 직접 돌려 보기

[concept.md](concept.md)의 숫자를 만든 실험을 처음부터 다시 돌리는 절차다. 명령, 전체 출력, 데이터가 어떻게 만들어지고 어떻게 지우는지를 적었다.

> **먼저 읽으면 좋은 것**
>
> - [concept.md](concept.md) — 이 런북의 결과를 해석한 본문
> - [02. 운영체제 7-2절](../basics/02-os.md#7-2-쓰기도-일단-캐시에--그래서-db는-fsync를-한다) — 페이지 캐시와 `fsync`
> - 용어가 막히면 [용어집](../basics/glossary.md)

## 목차

- [0. 준비](#0-준비)
- [1. 출력 읽는 법](#1-출력-읽는-법)
- [2. E1 · 맥에서 sync 방식별 비용](#2-e1--맥에서-sync-방식별-비용)
- [3. E2 · 컨테이너의 세 경로](#3-e2--컨테이너의-세-경로)
- [4. E3 · OrbStack이 부르는 시스템 콜 (막힘)](#4-e3--orbstack이-부르는-시스템-콜-막힘)
- [5. E4 · pg_test_fsync](#5-e4--pg_test_fsync)
- [6. E5 · PostgreSQL 커밋 TPS](#6-e5--postgresql-커밋-tps)
- [7. E6 · MySQL 커밋 TPS](#7-e6--mysql-커밋-tps)
- [8. E7 · 안전한 파일 교체 4패턴](#8-e7--안전한-파일-교체-4패턴)
- [9. E8 · Redis AOF](#9-e8--redis-aof)
- [10. 데이터는 어떻게 만들어지나](#10-데이터는-어떻게-만들어지나)
- [11. 정리](#11-정리)
- [12. 더 해 볼 것](#12-더-해-볼-것)

---

## 0. 준비

**필요한 것**

- macOS (E1 · E7의 맥 쪽 측정). 리눅스에서도 C 벤치는 돌아가지만 `F_FULLFSYNC` 같은 맥 전용 방식은 `n/a`가 된다.
- Xcode Command Line Tools의 `clang` (E1이 C 벤치를 컴파일한다)
- JDK는 Gradle 툴체인이 알아서 쓴다 (E1의 Java 쪽)
- Docker (이 노트는 OrbStack). 이미지 네 개를 쓴다. **로컬에 없으면 docker가 실행할 때 자동으로 받는다**(합쳐서 수백 MB). 원치 않으면 먼저 아래로 확인하자.

```bash
docker image ls --format '{{.Repository}}:{{.Tag}}'
```

`mysql:8.0`, `postgres:16-alpine`, `redis:7-alpine`, `python:3-alpine`이 보이면 된다.

**파일 구성**

```text
docs/notes/durability/
├── docker-compose.yml     MySQL 3310 · PostgreSQL 5434 · Redis 6381
│                          · bench(일회성) · dur-mysql-nobin(binlog 끔, 프로필)
├── my.cnf                 MySQL 설정 (8.0 기본값을 눈에 보이게 적어 둠)
└── bench/
    ├── _lib.sh            공용 함수 (출력 기록 · 홈 경로 가리기)
    ├── fsync_bench.c      맥/리눅스 마이크로벤치 (E1)
    ├── fsync_bench.py     같은 벤치의 파이썬판, 컨테이너용 (E2)
    ├── replace_bench.py   안전한 파일 교체 4패턴 (E7)
    └── e1_host.sh … e8_redis_aof.sh   실험별 스크립트
src/main/java/com/example/demo/notes/durability/FsyncBench.java   (E1 Java)
```

포트 3310 · 5434 · 6381을 쓴다. 다른 노트의 컨테이너(3307 · 3309 등)와 겹치지 않는다.

**모든 스크립트는 저장소 루트에서** 실행한다. 스크립트는 bash로 돌기 때문에 fish에서 실행해도 된다. 원문 출력을 파일로도 남기려면 앞에 `env OUT=<디렉터리>`를 붙인다. 상대 경로로 줘도 스크립트가 절대 경로로 바꿔 쓴다.

```bash
env OUT=build/durability-out ./docs/notes/durability/bench/e1_host.sh
```

> **측정할 때 주의할 것**
>
> - 다른 무거운 일(빌드, 다른 컨테이너)을 멈추고 돌리자. 특히 E2 이후는 VM 전체의 디스크 카운터를 읽으므로, **다른 컨테이너가 디스크를 쓰면 숫자가 오염된다.**
> - 노트북이라면 전원을 연결하자. 저전력 모드에서는 숫자가 달라질 수 있다.
> - E5 · E6 · E8 스크립트는 끝나면 자기 DB 컨테이너를 멈춘다(지우지는 않는다). 다음 실험 중에 놀고 있는 DB가 체크포인트 같은 백그라운드 쓰기로 카운터를 흐리지 않게 하려는 것이다.
> - 각 실험은 3회 반복을 기본으로 한다. 전체를 다 돌리면 1시간 반쯤 걸린다.

---

## 1. 출력 읽는 법

이 런북에 실은 출력은 모두 **3회 반복 중 2회차**다. 화면 폭(80칸)을 넘는 줄은 `↩`에서 나눠 적었고, 맥의 작업 디렉터리 경로는 `<WORK>`로 가렸다.

| 열                    | 뜻                                                                      |
| --------------------- | ----------------------------------------------------------------------- |
| `p50us`               | 지연의 중앙값(µs). 4KiB 쓰기 1회 + sync 1회를 한 묶음으로 잰다          |
| `p90` · `p99` · `max` | 느린 쪽 꼬리. 디스크 flush는 꼬리가 길다                                |
| `ops/s`               | 초당 횟수 = 반복 수 ÷ 전체 시간                                         |
| `flush/op`            | 1회당 게스트 디스크(`vdb`)가 처리한 **FLUSH 요청 수** (컨테이너 측정만) |
| `wr/op`               | 1회당 `vdb`가 처리한 쓰기 요청 수                                       |
| `ms/fl`               | FLUSH 1회에 걸린 평균 시간(ms)                                          |

방식 이름은 이렇다.

| 이름                              | 하는 일                                                                         |
| --------------------------------- | ------------------------------------------------------------------------------- |
| `none`                            | `write()`만                                                                     |
| `fsync` · `fdatasync`             | `write()` 다음 `fsync(fd)` · `fdatasync(fd)`                                    |
| `fullfsync` · `barrier`           | `write()` 다음 `fcntl(fd, F_FULLFSYNC)` · `fcntl(fd, F_BARRIERFSYNC)` (맥 전용) |
| `odsync` · `osync`                | `O_DSYNC` · `O_SYNC`로 연 파일에 `write()`                                      |
| `odirect`                         | `O_DIRECT`로 연 파일에 `write()` (리눅스 전용)                                  |
| `nocache`                         | `fcntl(F_NOCACHE)` 뒤 `write()` (맥 전용, 페이지 캐시 우회)                     |
| Java `fd-sync`                    | `FileDescriptor.sync()`                                                         |
| Java `force-false` · `force-true` | `FileChannel.force(false)` · `force(true)`                                      |
| Java `rwd` · `rws`                | `new RandomAccessFile(f, "rwd")` · `"rws"`로 연 파일에 쓰기                     |

**`/sys/block/vdb/stat`은 무엇인가.** 리눅스 커널이 블록 디바이스마다 내놓는 누적 통계다. 공백으로 나뉜 17개 필드 중 5번째가 완료된 쓰기 요청 수, 16번째가 완료된 FLUSH 요청 수, 17번째가 FLUSH에 쓴 총 ms다(커널 5.5 이상). 측정 전후로 읽어 차이를 낸다. OrbStack에서 컨테이너의 named volume은 이 `vdb` 위의 btrfs에 있다. 이 카운터는 **VM 전체의 합계**라서 측정 중 다른 컨테이너가 쉬고 있어야 의미가 있다.

---

## 2. E1 · 맥에서 sync 방식별 비용

같은 4KiB 쓰기 + sync를 C와 Java로 1,000번씩(워밍업 50번 버림) 잰다. 덮어쓰기와 append를 각각 3회씩 반복한다.

```bash
./docs/notes/durability/bench/e1_host.sh 1000 3
```

스크립트는 임시 디렉터리에 C 벤치를 컴파일하고, 그 디렉터리에서 파일을 만들었다가 끝나면 파일과 빈 디렉터리를 지운다. Java만 따로 돌리려면 이렇게 한다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.durability.FsyncBench \
    -Pargs='build/fsync overwrite 1000'
```

방식을 골라서 돌릴 수도 있다. 마지막 인자들이 방식 이름이다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.durability.FsyncBench \
    -Pargs='build/fsync append 200 fd-sync force-true'
```

**C · 덮어쓰기** (3회 중 2회차. `odirect`는 맥에 없어 `n/a`)

```text
# fsync_bench  dir=<WORK>  mode=overwrite  N=1000  warmup=50  4KiB
method         p50us     p90us     p99us     maxus     avgus     ops/s
none             2.1       2.1       2.2       5.3       2.1    462532
fsync           28.3      29.5      94.2     140.7      31.2     31983
fdatasync       29.0      35.3     109.5     178.2      32.1     31093
fullfsync    20933.5   21220.3   36579.1   40234.8   21144.3        47
barrier        240.7     419.9    1027.5    2003.8     291.4      3431
odsync          27.4      28.8     106.9     224.2      30.3     32928
osync           27.1      28.2     106.1     143.7      30.3     32906
odirect    n/a
nocache          2.2       2.2       2.2       5.6       2.2    457977
```

**C · append**

```text
# fsync_bench  dir=<WORK>  mode=append  N=1000  warmup=50  4KiB
method         p50us     p90us     p99us     maxus     avgus     ops/s
none            10.0      10.4      20.2      69.8      10.4     96182
fsync          103.6     124.6     159.9     219.1      99.4     10052
fdatasync      103.7     135.3     334.0    1042.2     108.2      9235
fullfsync    20829.8   21219.3   36347.9   37235.4   20316.5        49
barrier        485.9     735.0    1933.1    2384.7     565.8      1767
odsync         129.3     402.8     584.9    1209.6     185.9      5378
osync          107.0     145.2     399.4    1149.5     116.8      8559
odirect    n/a
nocache         32.2      64.9     534.8    1285.0      67.3     14853
```

**Java · 덮어쓰기**

```text
# FsyncBench  Mac OS X  overwrite  N=1000  워밍업 50  4KiB  java 21.0.10
방식         p50(µs)   p90(µs)   p99(µs)   max(µs)    초당 횟수
------------------------------------------------------------------
none              7.5      11.7      44.9     231.1       110094
fd-sync          32.5      35.5     102.0     130.4        27981
force-false   20919.6   21384.5   36465.2   85838.2           47
force-true    20866.6   21353.6   36234.2   37982.2           47
rwd              33.0      53.8     135.3     174.0        24661
rws              29.6      35.1     115.7     135.4        29691
```

**Java · append**

```text
# FsyncBench  Mac OS X  append  N=1000  워밍업 50  4KiB  java 21.0.10
방식         p50(µs)   p90(µs)   p99(µs)   max(µs)    초당 횟수
------------------------------------------------------------------
none             19.6      45.5     226.7    1596.9        34334
fd-sync         110.3     144.9     208.7     252.5         8746
force-false   20861.2   21815.2   27629.3   37229.2           48
force-true    20877.3   21681.7   37099.7   59018.2           47
rwd             104.9     139.8     208.9     257.2         9381
rws             104.2     141.5     187.5     429.0         9382
```

3회의 중앙값과 해석은 [concept.md 5-3절](concept.md#5-3-실측--이-맥에서-세-단계의-비용)에 있다. 확인할 것은 세 가지다.

- `fd-sync` ≈ C `fsync` (약 30µs), `force-false` ≈ `force-true` ≈ C `fullfsync` (약 20.9ms)
- `odsync` · `osync` · `rwd` · `rws`가 `fsync`와 같은 대역
- append가 덮어쓰기보다 3배 이상 느림 (`fsync` 30 → 104µs)

---

## 3. E2 · 컨테이너의 세 경로

`bench` 서비스(python:3-alpine)를 일회성으로 띄워 같은 벤치를 세 경로에서 돌린다. `/vol`은 named volume, `/bind`는 맥의 `/tmp/durability-bind` 폴더, `/tmpfs`는 RAM이다.

```bash
./docs/notes/durability/bench/e2_container_paths.sh 1000 3
```

bind mount할 맥 쪽 폴더를 바꾸려면 `env BIND_DIR=<폴더>`를 앞에 붙인다.

**먼저 디스크 구성** — 스크립트가 맨 처음 기록한다.

```text
7.0.14-orbstack-00380-ga7e0a2dc9535
tmpfs /tmpfs tmpfs rw,nosuid,nodev,noexec,relatime,size=262144k 0 0
/dev/vdb1 /vol btrfs ↩
  rw,noatime,nodatasum,nodatacow,ssd,discard,space_cache=v2,subvolid=256, ↩
  subvol=/docker 0 0
mac /bind virtiofs rw,relatime 0 0
vda write_cache=write back fua=0 rotational=1
vdb write_cache=write back fua=0 rotational=1
vdc write_cache=write back fua=0 rotational=1
```

`/vol`은 `/dev/vdb1`의 btrfs, `/bind`는 `virtiofs`다. btrfs 옵션의 `nodatacow`는 "데이터를 덮어쓸 때 새 자리에 복사하지 않고 제자리에 쓴다", `nodatasum`은 "데이터 체크섬을 안 만든다"는 뜻이다. DB 파일에 흔히 쓰는 설정이다. 세 디스크 모두 `write_cache=write back`(휘발성 캐시가 있다고 광고), `fua=0`(FUA 미지원)이다.

아래 표들은 지면 때문에 `p90us` · `avgus` 열을 뺐다. 스크립트의 원래 출력에는 있다. docker compose의 진행 메시지(`Container dur-bench Creating` 등)도 뺐다.

**named volume · 덮어쓰기**

```text
# fsync_bench.py  dir=/vol/fb  mount=/dev/vdb1 (btrfs)  mode=overwrite  N=1000 ↩
  warmup=50  4KiB
# 카운터: /sys/block/vdb/stat (VM 전체 합계)
method          p50us   p99us    maxus   ops/s flush/op  wr/op ms/fl
none              1.4    20.4    102.4  342698     0.00   0.00  0.00
fsync          1082.0  4290.0  24866.8     777     2.00   4.01  0.53
fdatasync      1089.5  2323.1  23719.3     839     2.00   4.01  0.49
odsync         1083.0  2397.7  27598.5     834     2.00   4.01  0.49
osync          1092.1  3312.8  26667.1     795     2.00   4.00  0.51
odirect          28.3    54.9     81.0   31634     0.00   1.00  0.00
odirect_fsync  1087.8  2495.0  25621.2     832     2.00   4.00  0.49
```

**named volume · append**

```text
# fsync_bench.py  dir=/vol/fb  mount=/dev/vdb1 (btrfs)  mode=append  N=1000 ↩
  warmup=50  4KiB
# 카운터: /sys/block/vdb/stat (VM 전체 합계)
method          p50us   p99us    maxus   ops/s flush/op  wr/op ms/fl
none              1.7    20.8     60.6  265682     0.00   0.00  0.00
fsync          1377.4  2197.2  27267.6     690     2.00   4.02  0.54
fdatasync      1413.5  4122.9  31283.4     630     2.00   4.02  0.60
odsync         1422.3  3476.3  25020.3     661     2.00   4.02  0.56
osync          1372.4  3455.4  28708.3     658     2.00   4.03  0.57
odirect          40.2    75.6    151.2   22302     0.00   1.00  0.00
odirect_fsync  1219.2  3254.8  30060.7     724     2.00   4.02  0.55
```

**bind mount · 덮어쓰기**

```text
# fsync_bench.py  dir=/bind/fb  mount=mac (virtiofs)  mode=overwrite  N=1000 ↩
  warmup=50  4KiB
# 카운터: /sys/block/vdb/stat (VM 전체 합계)
method          p50us   p99us    maxus   ops/s flush/op  wr/op ms/fl
none             18.4    51.9     77.8   44472     0.00   0.00  0.00
fsync           313.0  2010.3   7692.9    2525     0.00   0.01  2.75
fdatasync       302.2  1425.2   5342.6    2759     0.00   0.00  0.00
odsync          300.5  1370.8   2246.4    2787     0.00   0.00  0.00
osync           300.9  1359.4   2113.1    2836     0.00   0.00  0.00
odirect          18.3    51.9     96.9   45400     0.00   0.00  0.00
odirect_fsync   309.8  1497.8   2137.0    2672     0.00   0.00  0.00
```

**tmpfs · 덮어쓰기**

```text
# fsync_bench.py  dir=/tmpfs/fb  mount=tmpfs (tmpfs)  mode=overwrite  N=1000 ↩
  warmup=50  4KiB
# 카운터: /sys/block/vdb/stat (VM 전체 합계)
method          p50us   p99us    maxus   ops/s flush/op  wr/op ms/fl
none              0.6     8.5     29.5  578366     0.00   0.00  0.00
fsync             0.8     9.2     25.6  595053     0.00   0.00  0.00
fdatasync         0.8     9.3     25.1  594995     0.00   0.00  0.00
odsync            0.6     1.2     26.1  945307     0.00   0.00  0.00
osync             0.6     1.6     28.5  918457     0.00   0.00  0.00
odirect           0.6     0.9     24.4  985495     0.00   0.00  0.00
odirect_fsync     0.8     1.2     26.2  803561     0.00   0.00  0.00
```

확인할 것:

- named volume에서 sync 계열은 모두 `flush/op` **2.00**, `ms/fl` 약 0.5
- `odirect`는 `flush/op` **0.00**, `wr/op` 1.00 — 페이지 캐시는 건너뛰지만 FLUSH는 없다
- bind mount는 vdb를 지나지 않아 FLUSH 0, `fsync` 약 300µs
- tmpfs는 모든 방식이 1µs 안팎

---

## 4. E3 · OrbStack이 부르는 시스템 콜 (막힘)

컨테이너가 FLUSH를 보낼 때 맥의 OrbStack 프로세스가 어떤 시스템 콜을 부르는지 보면, 11절의 질문에 바로 답할 수 있다. 하지만 도구가 sudo를 요구해 이 노트에서는 하지 못했다.

```text
$ dtruss -t fcntl ./fsync_bench <work> overwrite 10 fullfsync   (sudo 없이)
dtrace: system integrity protection is on, some features will not be available
dtrace: failed to initialize dtrace: DTrace requires additional privileges
exit=0

$ csrutil status
System Integrity Protection status: enabled.

$ fs_usage -w -f filesys (sudo 없이)
'fs_usage' must be run as root...
```

sudo를 쓸 수 있다면 이렇게 해 볼 수 있다. 터미널 하나에서 E2의 named volume 측정을 돌리고, 다른 터미널에서 OrbStack의 파일시스템 호출을 본다.

```bash
sudo fs_usage -w -f filesys | grep -i -E 'fsync|fcntl'
```

`F_FULLFSYNC`(51)인지 `F_BARRIERFSYNC`(85)인지가 보이면 확정이다.

**대신 한 것 — 정적 분석.** OrbStack Helper 바이너리를 `otool`과 `strings`로 봤다. `fcntl` 호출 132곳 중 직전에 두 번째 인자로 85를 넣는 곳이 11곳, 51을 넣는 곳이 2곳이었다. `vmgr.barrierFsyncPath`라는 Go 심볼과, Apple Virtualization.framework의 디스크 연결 생성자 이름(`...synchronizationMode:...`)도 있었다. 어느 호출이 FLUSH를 처리하는지는 정적으로 확정할 수 없었다.

---

## 5. E4 · pg_test_fsync

PostgreSQL에 들어 있는 `pg_test_fsync`로, WAL에 쓸 수 있는 sync 방식별 비용을 세 경로에서 잰다. 테스트마다 3초, 3회 반복이다.

```bash
./docs/notes/durability/bench/e4_pg_test_fsync.sh 3 3
```

**named volume** — 끝의 두 줄은 실행 전후의 `/sys/block/vdb/stat`이다.

```text
3 seconds per test
O_DIRECT supported on this platform for open_datasync and open_sync.

Compare file sync methods using one 8kB write:
(in wal_sync_method preference order, except fdatasync is Linux's default)
        open_datasync                       426.490 ops/sec    2345 usecs/op
        fdatasync                           877.569 ops/sec    1140 usecs/op
        fsync                               885.376 ops/sec    1129 usecs/op
        fsync_writethrough                              n/a
        open_sync                           422.770 ops/sec    2365 usecs/op

Compare file sync methods using two 8kB writes:
(in wal_sync_method preference order, except fdatasync is Linux's default)
        open_datasync                       214.249 ops/sec    4667 usecs/op
        fdatasync                           823.609 ops/sec    1214 usecs/op
        fsync                               822.875 ops/sec    1215 usecs/op
        fsync_writethrough                              n/a
        open_sync                           224.658 ops/sec    4451 usecs/op

Compare open_sync with different write sizes:
(This is designed to compare the cost of writing 16kB in different write
open_sync sizes.)
         1 * 16kB open_sync write           446.049 ops/sec    2242 usecs/op
         2 *  8kB open_sync writes          213.448 ops/sec    4685 usecs/op
         4 *  4kB open_sync writes           66.973 ops/sec   14931 usecs/op
         8 *  2kB open_sync writes           99.962 ops/sec   10004 usecs/op
        16 *  1kB open_sync writes           54.047 ops/sec   18502 usecs/op

Test if fsync on non-write file descriptor is honored:
(If the times are similar, fsync() can sync data written on a different
descriptor.)
        write, fsync, close                 884.622 ops/sec    1130 usecs/op
        write, close, fsync                 844.142 ops/sec    1185 usecs/op

Non-sync'ed 8kB writes:
        write                            487873.867 ops/sec       2 usecs/op
vdb stat before:    29631      269  3612017      464   779975   315779 ↩
  22876968   309412        0   347652   627738    13316        0 19055888 ↩
  11119   375996   306742
vdb stat after :    34731      269  3653937      464   923321   352165 ↩
  26141008   348418        0   391376   707139    15224        0 20782864 ↩
  12806   451308   345449
```

**bind mount**

```text
3 seconds per test
O_DIRECT supported on this platform for open_datasync and open_sync.

Compare file sync methods using one 8kB write:
(in wal_sync_method preference order, except fdatasync is Linux's default)
        open_datasync                      2834.401 ops/sec     353 usecs/op
        fdatasync                          2916.559 ops/sec     343 usecs/op
        fsync                              2822.984 ops/sec     354 usecs/op
        fsync_writethrough                              n/a
        open_sync                          2911.500 ops/sec     343 usecs/op

Compare file sync methods using two 8kB writes:
(in wal_sync_method preference order, except fdatasync is Linux's default)
        open_datasync                      1441.920 ops/sec     694 usecs/op
        fdatasync                          2677.042 ops/sec     374 usecs/op
        fsync                              2555.062 ops/sec     391 usecs/op
        fsync_writethrough                              n/a
        open_sync                          1434.285 ops/sec     697 usecs/op

Compare open_sync with different write sizes:
(This is designed to compare the cost of writing 16kB in different write
open_sync sizes.)
         1 * 16kB open_sync write          2875.967 ops/sec     348 usecs/op
         2 *  8kB open_sync writes         1431.282 ops/sec     699 usecs/op
         4 *  4kB open_sync writes          725.435 ops/sec    1378 usecs/op
         8 *  2kB open_sync writes          362.931 ops/sec    2755 usecs/op
        16 *  1kB open_sync writes          177.496 ops/sec    5634 usecs/op

Test if fsync on non-write file descriptor is honored:
(If the times are similar, fsync() can sync data written on a different
descriptor.)
        write, fsync, close                1981.277 ops/sec     505 usecs/op
        write, close, fsync                2190.367 ops/sec     457 usecs/op

Non-sync'ed 8kB writes:
        write                             58962.636 ops/sec      17 usecs/op
```

(bind mount와 tmpfs의 `vdb stat` 줄은 뺐다. 실행 중 FLUSH 증가가 4~8회로 사실상 0이다.)

volume의 `fdatasync`(리눅스 기본) 약 1,176µs의 절반, 약 600µs가 E5에서 시험할 `commit_delay` 후보값이다. `fsync_writethrough`는 리눅스에 없어 `n/a`다. 맥에서 PostgreSQL을 돌리면 이 줄이 `F_FULLFSYNC`의 값이 된다.

---

## 6. E5 · PostgreSQL 커밋 TPS

`dur-postgres`를 띄우고(스크립트가 알아서 띄운다) `pgbench -N`을 돌린다. 런마다 `pg_stat_wal`을 리셋하고, 끝에 커밋 수와 WAL fsync 수를 읽어 그 비(k)를 낸다.

```bash
./docs/notes/durability/bench/e5_pgbench.sh matrix 20 3
```

```bash
./docs/notes/durability/bench/e5_pgbench.sh delay 20 3 0 600 2000
```

`matrix`는 `synchronous_commit` {on, off} × 클라이언트 {1, 4, 16}, `delay`는 `synchronous_commit=on`에서 `commit_delay` 값들 × 클라이언트 {4, 16}이다. 설정은 `ALTER SYSTEM` + `pg_reload_conf()`로 재시작 없이 바꾼다. 끝의 `---` 줄은 스크립트가 통계를 읽어 붙인 것이다.

**on · 클라이언트 1**

```text
pgbench (16.14)
transaction type: <builtin: simple update>
scaling factor: 10
query mode: simple
number of clients: 1
number of threads: 1
maximum number of tries: 1
duration: 20 s
number of transactions actually processed: 10774
number of failed transactions: 0 (0.000%)
latency average = 1.856 ms
initial connection time = 2.008 ms
tps = 538.705576 (without initial connection time)
--- 설정: synchronous_commit=on commit_delay=0us commit_siblings=5 ↩
  wal_sync_method=fdatasync
--- pg_stat_wal (런 시작 시 리셋):
wal_records=43481 wal_write=10801 wal_sync=10788 wal_sync_time_ms=14998.4 ↩
  wal_buffers_full=0
--- 커밋(xact_commit 차이)=10780  wal_sync=10788  커밋/wal_sync=1.00  vdb ↩
  flush=21574  커밋/flush=0.50  flush 평균 0.55 ms
```

**on · 클라이언트 16**

```text
pgbench (16.14)
transaction type: <builtin: simple update>
scaling factor: 10
query mode: simple
number of clients: 16
number of threads: 16
maximum number of tries: 1
duration: 20 s
number of transactions actually processed: 77050
number of failed transactions: 0 (0.000%)
latency average = 4.155 ms
initial connection time = 10.756 ms
tps = 3850.837401 (without initial connection time)
--- 설정: synchronous_commit=on commit_delay=0us commit_siblings=5 ↩
  wal_sync_method=fdatasync
--- pg_stat_wal (런 시작 시 리셋):
wal_records=313790 wal_write=10694 wal_sync=10664 wal_sync_time_ms=18976.9 ↩
  wal_buffers_full=0
--- 커밋(xact_commit 차이)=77071  wal_sync=10664  커밋/wal_sync=7.23  vdb ↩
  flush=21328  커밋/flush=3.61  flush 평균 0.71 ms
```

**off · 클라이언트 1**

```text
pgbench (16.14)
transaction type: <builtin: simple update>
scaling factor: 10
query mode: simple
number of clients: 1
number of threads: 1
maximum number of tries: 1
duration: 20 s
number of transactions actually processed: 52429
number of failed transactions: 0 (0.000%)
latency average = 0.381 ms
initial connection time = 3.113 ms
tps = 2621.777460 (without initial connection time)
--- 설정: synchronous_commit=off commit_delay=0us commit_siblings=5 ↩
  wal_sync_method=fdatasync
--- pg_stat_wal (런 시작 시 리셋):
wal_records=216001 wal_write=17427 wal_sync=167 wal_sync_time_ms=1203.0 ↩
  wal_buffers_full=0
--- 커밋(xact_commit 차이)=52442  wal_sync=167  커밋/wal_sync=314.02  vdb ↩
  flush=332  커밋/flush=157.96  flush 평균 2.98 ms
```

**commit_delay=2000 · 클라이언트 16**

```text
pgbench (16.14)
transaction type: <builtin: simple update>
scaling factor: 10
query mode: simple
number of clients: 16
number of threads: 16
maximum number of tries: 1
duration: 20 s
number of transactions actually processed: 61419
number of failed transactions: 0 (0.000%)
latency average = 5.210 ms
initial connection time = 16.258 ms
tps = 3071.253440 (without initial connection time)
--- 설정: synchronous_commit=on commit_delay=2000us commit_siblings=5 ↩
  wal_sync_method=fdatasync
--- pg_stat_wal (런 시작 시 리셋):
wal_records=245482 wal_write=3917 wal_sync=3890 wal_sync_time_ms=7383.2 ↩
  wal_buffers_full=0
--- 커밋(xact_commit 차이)=61440  wal_sync=3890  커밋/wal_sync=15.79  vdb ↩
  flush=7780  커밋/flush=7.90  flush 평균 0.76 ms
```

전체 조건의 중앙값:

| 조건                       | TPS                   | k (커밋/wal_sync)  |
| -------------------------- | --------------------- | ------------------ |
| on, c=1                    | 539                   | 1.00               |
| on, c=4                    | 1,308                 | 2.00               |
| on, c=16                   | 3,851                 | 7.32               |
| off, c=1                   | 2,424                 | 307                |
| off, c=4                   | 5,612                 | 549                |
| off, c=16                  | 12,008                | 1,054              |
| delay 0 / 600 / 2000, c=4  | 1,337 / 1,310 / 1,277 | 1.99 / 1.99 / 1.99 |
| delay 0 / 600 / 2000, c=16 | 3,815 / 3,303 / 3,071 | 7.35 / 8.95 / 15.8 |

---

## 7. E6 · MySQL 커밋 TPS

이미지에 `mysqlslap`이 없어서, 클라이언트마다 `yes "UPDATE t SET v=v+1 WHERE id=<자기 행>;"`를 `mysql` 클라이언트에 흘려 넣고 15초 뒤 `timeout`으로 끊는다. autocommit이라 `UPDATE` 1개가 커밋 1회다. 클라이언트마다 다른 행을 고치니 행 잠금 경합이 없고, 남는 병목은 커밋 때의 로그 flush다.

binlog를 켠 MySQL(8.0 기본값)과 끈 MySQL을 차례로 돈다. 두 컨테이너가 동시에 돌면 디스크 카운터가 섞이므로, 스크립트가 다른 쪽을 먼저 멈추고 시작한다.

```bash
./docs/notes/durability/bench/e6_mysql_commit.sh binlog 15 3
```

```bash
./docs/notes/durability/bench/e6_mysql_commit.sh nobin 15 3
```

끝나면 `innodb_flush_log_at_trx_commit`과 `sync_binlog`를 1로 돌려놓고 컨테이너를 멈춘다. `binlog`는 `innodb_flush_log_at_trx_commit` {1, 2, 0} × `sync_binlog` {1, 0} × 클라이언트 {1, 4, 16}, `nobin`은 `innodb_flush_log_at_trx_commit` {1, 2, 0} × 클라이언트 {1, 4, 16}을 돈다. 둘 다 동적 변수라 `SET GLOBAL`로 바꾼다. 출력 둘째 줄은 `SELECT @@log_bin, @@innodb_flush_log_at_trx_commit, @@sync_binlog, @@innodb_flush_method, @@version`의 결과다. `커밋당:` 줄의 `전체 fsync`는 InnoDB 전체의 fsync 수(`Innodb_data_fsyncs`)이고 binlog sync는 들어 있지 않다.

> 이 노트의 측정은 시간을 나눠 `binlog`를 `env REP0=1`, `REP0=2`, `REP0=3`으로 1회씩 세 번 돌렸다. `REP0`은 출력 파일 이름의 반복 번호 시작값일 뿐이고, 결과는 `binlog 15 3` 한 번과 같다.

**기본값 (tc=1, sb=1) · 클라이언트 1**

```text
--- 설정: innodb_flush_log_at_trx_commit=1 sync_binlog=1 clients=1 시간=15s
1  1  1  fsync  8.0.46
커밋(Com_update)=4294  TPS=286  커밋 1회 평균=3.493 ms (클라이언트당)
Innodb_os_log_fsyncs=5417  Innodb_data_fsyncs=6307  Innodb_log_writes=8622 ↩
  redo_sync(pfs)=5424  binlog_sync(pfs)=4294  vdb_flush=19428
커밋당: redo fsync=1.262  binlog sync=1.000  전체 fsync=1.469  vdb flush=4.524 ↩
  (flush 평균 0.55 ms)
binlog 그룹 크기(커밋/binlog sync)=1.00
redo 그룹 크기(커밋/redo fsync)=0.79
(벽시계 경과 15.2s, 위 TPS 는 timeout 시간 기준)
```

**tc=2, sb=1 · 클라이언트 1** — binlog sync가 커밋당 1.00 그대로 남는다

```text
--- 설정: innodb_flush_log_at_trx_commit=2 sync_binlog=1 clients=1 시간=15s
1  2  1  fsync  8.0.46
커밋(Com_update)=6922  TPS=461  커밋 1회 평균=2.167 ms (클라이언트당)
Innodb_os_log_fsyncs=78  Innodb_data_fsyncs=761  Innodb_log_writes=13563 ↩
  redo_sync(pfs)=89  binlog_sync(pfs)=6922  vdb_flush=14690
커밋당: redo fsync=0.011  binlog sync=1.000  전체 fsync=0.110  vdb flush=2.122 ↩
  (flush 평균 0.73 ms)
binlog 그룹 크기(커밋/binlog sync)=1.00
redo 그룹 크기(커밋/redo fsync)=88.74
(벽시계 경과 15.1s, 위 TPS 는 timeout 시간 기준)
```

**tc=2, sb=0 · 클라이언트 1**

```text
--- 설정: innodb_flush_log_at_trx_commit=2 sync_binlog=0 clients=1 시간=15s
1  2  0  fsync  8.0.46
커밋(Com_update)=76085  TPS=5072  커밋 1회 평균=0.197 ms (클라이언트당)
Innodb_os_log_fsyncs=246  Innodb_data_fsyncs=1432  Innodb_log_writes=367953 ↩
  redo_sync(pfs)=373  binlog_sync(pfs)=0  vdb_flush=2442
커밋당: redo fsync=0.003  binlog sync=0.000  전체 fsync=0.019  vdb flush=0.032 ↩
  (flush 평균 0.91 ms)
redo 그룹 크기(커밋/redo fsync)=309.29
(벽시계 경과 15.2s, 위 TPS 는 timeout 시간 기준)
```

**기본값 · 클라이언트 16** — 그룹 커밋

```text
--- 설정: innodb_flush_log_at_trx_commit=1 sync_binlog=1 clients=16 시간=15s
1  1  1  fsync  8.0.46
커밋(Com_update)=21300  TPS=1420  커밋 1회 평균=11.268 ms (클라이언트당)
Innodb_os_log_fsyncs=3654  Innodb_data_fsyncs=4638  Innodb_log_writes=10033 ↩
  redo_sync(pfs)=3737  binlog_sync(pfs)=2965  vdb_flush=12652
커밋당: redo fsync=0.172  binlog sync=0.139  전체 fsync=0.218  vdb flush=0.594 ↩
  (flush 평균 1.02 ms)
binlog 그룹 크기(커밋/binlog sync)=7.18
redo 그룹 크기(커밋/redo fsync)=5.83
(벽시계 경과 15.2s, 위 TPS 는 timeout 시간 기준)
```

**binlog 끔, tc=1 · 클라이언트 1**

```text
--- 설정: innodb_flush_log_at_trx_commit=1 sync_binlog=0 clients=1 시간=15s
0  1  0  fsync  8.0.46
커밋(Com_update)=7366  TPS=491  커밋 1회 평균=2.036 ms (클라이언트당)
Innodb_os_log_fsyncs=7816  Innodb_data_fsyncs=9100  Innodb_log_writes=11412 ↩
  redo_sync(pfs)=7820  binlog_sync(pfs)=0  vdb_flush=16554
커밋당: redo fsync=1.061  binlog sync=0.000  전체 fsync=1.235  vdb flush=2.247 ↩
  (flush 평균 0.69 ms)
redo 그룹 크기(커밋/redo fsync)=0.94
(벽시계 경과 15.2s, 위 TPS 는 timeout 시간 기준)
```

**binlog 끔, tc=2 · 클라이언트 1**

```text
--- 설정: innodb_flush_log_at_trx_commit=2 sync_binlog=0 clients=1 시간=15s
0  2  0  fsync  8.0.46
커밋(Com_update)=115150  TPS=7677  커밋 1회 평균=0.130 ms (클라이언트당)
Innodb_os_log_fsyncs=312  Innodb_data_fsyncs=1860  Innodb_log_writes=432287 ↩
  redo_sync(pfs)=393  binlog_sync(pfs)=0  vdb_flush=3024
커밋당: redo fsync=0.003  binlog sync=0.000  전체 fsync=0.016  vdb flush=0.026 ↩
  (flush 평균 0.97 ms)
redo 그룹 크기(커밋/redo fsync)=369.07
(벽시계 경과 15.1s, 위 TPS 는 timeout 시간 기준)
```

나머지 조건까지 모은 표는 [concept.md 9-3절](concept.md#9-3-실측--mysql)에 있다.

---

## 8. E7 · 안전한 파일 교체 4패턴

4KiB 파일을 네 가지 방법으로 200번씩 교체한다(워밍업 20번 버림). 맥에서는 sync를 `os.fsync`로 한 번, `F_FULLFSYNC`로 한 번 돌리고, 컨테이너에서는 named volume과 bind mount에서 돌린다.

```bash
./docs/notes/durability/bench/e7_replace.sh 200 3
```

| 패턴 | 하는 일                                        |
| ---- | ---------------------------------------------- |
| i    | 원래 파일을 `O_TRUNC`로 열어 write → close     |
| ii   | 임시 파일에 write → close → rename으로 덮기    |
| iii  | 임시 파일에 write → **fsync** → close → rename |
| iv   | iii + 디렉터리를 열어 **fsync**                |

**맥 · fsync**

```text
# replace_bench.py  dir=<WORK>/rep  N=200  sync=fsync  4KiB  darwin
pattern               p50us    p90us    p99us    maxus   ops/s
i overwrite           149.6    227.3    315.7    357.0    6139
ii rename             320.2    547.9    748.9   1227.6    2730
iii fsync+rename      416.8    594.7    738.7    766.5    2219
iv +dir fsync         495.3    580.4    703.1    761.0    1971
```

**맥 · F_FULLFSYNC**

```text
# replace_bench.py  dir=<WORK>/rep  N=200  sync=fullfsync  4KiB  darwin
pattern               p50us    p90us    p99us    maxus   ops/s
i overwrite           121.1    163.5    231.1    284.4    7726
ii rename             305.5    384.9    501.5    542.8    3101
iii fsync+rename    22109.0  22761.2  37745.2  38286.3      45
iv +dir fsync       43119.7  44935.6  74862.3  76066.3      23
```

**컨테이너 named volume**

```text
# replace_bench.py  dir=/vol/rep  N=200  sync=fsync  4KiB  linux
pattern               p50us    p90us    p99us    maxus   ops/s flush/op  wr/op
i overwrite            62.5    103.7    220.4    414.6   13496     0.00   1.00
ii rename              90.2    119.5    167.6    194.1   10327     0.00   1.00
iii fsync+rename     1402.3   1679.1   2019.2   2219.6     691     2.00   4.00
iv +dir fsync        2971.1   3459.6   8675.9  32323.2     310     4.02   7.08
```

**컨테이너 bind mount**

```text
# replace_bench.py  dir=/bind/rep  N=200  sync=fsync  4KiB  linux
pattern               p50us    p90us    p99us    maxus   ops/s flush/op  wr/op
i overwrite           186.9    250.5    364.2    393.3    5102     0.00   0.00
ii rename             493.2    590.3    778.3    793.6    1958     0.00   0.00
iii fsync+rename     1041.5   1185.7   1427.1   1513.9     940     0.00   0.00
iv +dir fsync        1538.2   1977.6   3168.9  31542.2     564     0.01   0.02
```

확인할 것: 맥 `F_FULLFSYNC`에서 iii 약 22ms, iv 약 43ms. volume에서 iii FLUSH 2회, iv FLUSH 4회. i · ii도 쓰기 요청이 1회씩 나간다.

---

## 9. E8 · Redis AOF

`dur-redis`(AOF 켬, RDB 스냅숏 끔)에 `redis-benchmark`로 64바이트 `SET`을 2만 번 보낸다. `appendfsync`는 `CONFIG SET`으로 바꾼다.

```bash
./docs/notes/durability/bench/e8_redis_aof.sh 20000 3
```

**always · 클라이언트 1**

```text
appendfsync always 
SET: 558.07 requests per second, p50=1.663 msec
vdb flush=40002  SET 당 flush=2.000  flush 평균 0.70 ms
aof_enabled:1
aof_last_write_status:ok
aof_delayed_fsync:0
```

**always · 클라이언트 16**

```text
appendfsync always 
SET: 4038.77 requests per second, p50=3.807 msec
vdb flush=4810  SET 당 flush=0.240  flush 평균 0.78 ms
aof_enabled:1
aof_last_write_status:ok
aof_delayed_fsync:0
```

**everysec · 클라이언트 1**

```text
appendfsync everysec 
SET: 38461.54 requests per second, p50=0.023 msec
vdb flush=2  SET 당 flush=0.000  flush 평균 14.00 ms
aof_enabled:1
aof_last_write_status:ok
aof_delayed_fsync:0
```

`everysec`와 `no`는 2만 건이 0.5초 안에 끝나서 초당 fsync가 카운터에 거의 잡히지 않는다. 처리량 범위가 넓은(21k~45k) 것도 런이 짧아서다. 요청 수를 늘리면 안정된다.

---

## 10. 데이터는 어떻게 만들어지나

이 노트의 실험은 **저장소에 데이터를 남기지 않는다.** 모두 실행할 때 만들고 끝나면 지운다.

| 실험 | 만드는 것                                                        | 어디에                                    | 지우는 때                                        |
| ---- | ---------------------------------------------------------------- | ----------------------------------------- | ------------------------------------------------ |
| E1   | 4KiB 테스트 파일(방식마다 하나), 컴파일한 C 벤치                 | `mktemp -d`로 만든 임시 디렉터리          | 방식이 끝날 때마다, 스크립트 끝(빈 디렉터리까지) |
| E2   | 4KiB 테스트 파일                                                 | `/vol`(named volume) · `/bind` · `/tmpfs` | 방식이 끝날 때마다                               |
| E4   | `pg_test_fsync`의 테스트 파일 (16MB 안팎)                        | 같은 세 경로                              | 런 끝                                            |
| E5   | `pgbench -i -s 10` — `pgbench_accounts` 100만 행 등              | `dur-postgres`의 볼륨                     | `docker compose down -v`                         |
| E6   | `t(id INT PRIMARY KEY, v BIGINT)` 16행 (`WITH RECURSIVE`로 생성) | `dur-mysql` · `dur-mysql-nobin`의 볼륨    | `docker compose down -v`                         |
| E7   | 4KiB 파일과 임시 파일                                            | 임시 디렉터리 · `/vol` · `/bind`          | 런 끝                                            |
| E8   | `key:000000000000`~ 형태의 키 최대 10만 개 (`-r 100000`)         | `dur-redis`의 AOF (볼륨)                  | `docker compose down -v`                         |

원문 출력(190개 파일, 이 노트의 숫자 전부)은 저장소에 넣지 않았다. 필요하면 `env OUT=<디렉터리>`로 다시 만든다.

---

## 11. 정리

컨테이너와 볼륨을 모두 지운다. 다른 노트의 컨테이너는 건드리지 않는다.

```bash
docker compose -f docs/notes/durability/docker-compose.yml \
    --profile bench --profile nobin down -v
```

```bash
rm -rf /tmp/durability-bind build/fsync build/durability-out
```

남은 게 없는지 확인한다. 아무것도 안 나오면 된다.

```bash
docker ps -a --filter name=dur- --format '{{.Names}}'
```

---

## 12. 더 해 볼 것

- **sudo가 있다면** 4절의 `fs_usage`로 OrbStack의 `fcntl` 인자를 직접 확인하자. 이 노트의 가장 큰 빈칸이다.
- **맥에서 PostgreSQL을 직접 돌려** `wal_sync_method`를 `open_datasync`(기본)와 `fsync_writethrough`로 바꿔 `pgbench`를 비교해 보자. TPS가 수십 배 차이 난다면 "기본값은 드라이브 flush를 하지 않는다"는 5-3절의 추론에 정황이 하나 더 생긴다.
- **리눅스 서버가 있다면** 같은 E1 · E5를 돌려 보자. PLP SSD라면 `fsync`가 수십 µs로 맥 `F_FULLFSYNC`의 수백 분의 1일 것이다. `cat /sys/block/<dev>/queue/write_cache`가 `write through`라면 커널이 FLUSH를 아예 보내지 않는다.
- **E6을 `innodb_flush_method=O_DIRECT`로** 돌려 보자. `O_DIRECT`여도 InnoDB가 redo에 fsync를 부르는지 카운터로 확인할 수 있다.
- **`commit_delay`가 이득인 환경 찾기.** fsync가 느린 디스크(예: 맥 `F_FULLFSYNC`, 수십 ms)에서는 9-2절의 결론이 뒤집힐 수 있다.
