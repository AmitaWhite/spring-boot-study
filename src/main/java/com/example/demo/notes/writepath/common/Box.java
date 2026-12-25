package com.example.demo.notes.writepath.common;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * 실험마다 MySQL 컨테이너를 새로 띄우고 지우는 상자.
 *
 * 실험마다 버퍼 풀 · flush_method · 저장소가 달라서, 컨테이너를 매번 새로 만든다.
 * 이름 pk-lab, 포트 127.0.0.1:3314, 볼륨 pk-data. 이 랩이 만든 것만 지운다.
 *
 * 저장소 세 가지:
 * - VOLUME: Docker named volume. OrbStack VM 안의 btrfs 디스크(/dev/vdb).
 * - BIND: 맥 폴더(build/pk-bind)를 virtiofs 로 붙인다. 파일은 맥 APFS 에 있다.
 * - TMPFS: VM 의 메모리. 디스크에 아무것도 안 쓴다(전원이 나가면 다 사라진다).
 */
public final class Box implements AutoCloseable {

    public enum Storage {
        VOLUME,
        BIND,
        TMPFS
    }

    public static final String NAME = "pk-lab";
    public static final String VOLUME = "pk-data";
    public static final int PORT = 3314;
    public static final String PASSWORD = "pk";
    public static final Path BIND_DIR = Path.of("build", "pk-bind").toAbsolutePath();

    public final Storage storage;
    public final List<String> mysqldArgs;

    private Box(Storage storage, List<String> mysqldArgs) {
        this.storage = storage;
        this.mysqldArgs = mysqldArgs;
    }

    /**
     * 이 노트에서 고정한 설정. 실험별 설정(extra)이 뒤에 붙어 같은 이름을 덮어쓴다.
     *
     * - binlog 끔: InnoDB 쓰기 경로만 보려고 (binlog 는 복제 노트에서 봤다)
     * - O_DIRECT: VM 페이지 캐시가 버퍼 풀 미스를 대신 받아 주지 않게 (8.0 기본은 fsync, 8.4 기본은 O_DIRECT)
     * - change buffer 끔 · adaptive hash index 끔: 보조 인덱스 비용을 숨기거나 버퍼 풀을 나눠 쓰지 않게 (8.4 기본과 같다)
     * - io_capacity 2000/4000 · redo 1GB: 체크포인트 때문에 강제로 내보내는 일이 결과를 섞지 않게
     * - performance_schema 켬: 파일 읽기 지연을 보려고
     * - 커밋마다 redo fsync(innodb_flush_log_at_trx_commit=1)는 기본 그대로
     */
    public static final List<String> BASE = List.of(
            "--skip-log-bin",
            "--performance-schema=ON",
            "--innodb-flush-method=O_DIRECT",
            "--innodb-change-buffering=none",
            "--innodb-adaptive-hash-index=OFF",
            "--innodb-io-capacity=2000",
            "--innodb-io-capacity-max=4000",
            "--innodb-redo-log-capacity=1G");

    /** --wp.mysqld=--a=1,--b=2 로 모든 컨테이너에 덧붙일 mysqld 설정. */
    public static final List<String> MORE = new ArrayList<>();

    public static Box start(Storage storage, String... extra) {
        removeQuietly();
        List<String> cmd = new ArrayList<>(List.of(
                "docker",
                "run",
                "-d",
                "--name",
                NAME,
                "--memory",
                storage == Storage.TMPFS ? "2560m" : "1536m",
                "-p",
                "127.0.0.1:" + PORT + ":3306",
                "-e",
                "MYSQL_ROOT_PASSWORD=" + PASSWORD,
                "-e",
                "MYSQL_DATABASE=wp"));
        switch (storage) {
            case VOLUME -> cmd.addAll(List.of("-v", VOLUME + ":/var/lib/mysql"));
            case BIND -> {
                deleteDir(BIND_DIR);
                try {
                    Files.createDirectories(BIND_DIR);
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
                cmd.addAll(List.of("-v", BIND_DIR + ":/var/lib/mysql"));
            }
            case TMPFS -> cmd.addAll(List.of("--tmpfs", "/var/lib/mysql:rw,size=1200m"));
        }
        cmd.add("mysql:8.0");
        List<String> args = new ArrayList<>(BASE);
        args.addAll(List.of(extra));
        args.addAll(MORE); // --wp.mysqld 로 덧붙인 설정(뒤에 온 값이 이긴다)
        cmd.addAll(args);
        sh(cmd);
        Box box = new Box(storage, args);
        box.waitReady();
        return box;
    }

    private void waitReady() {
        long until = System.nanoTime() + 180_000_000_000L;
        while (System.nanoTime() < until) {
            try (Connection c = connect()) {
                c.createStatement().execute("SELECT 1");
                return;
            } catch (SQLException e) {
                sleep(500);
            }
        }
        throw new IllegalStateException(
                "MySQL 이 3분 안에 뜨지 않았다:\n" + sh(List.of("docker", "logs", "--tail", "30", NAME)));
    }

    public Connection connect() throws SQLException {
        return DriverManager.getConnection(
                "jdbc:mysql://127.0.0.1:" + PORT
                        + "/wp?rewriteBatchedStatements=true&useSSL=false&allowPublicKeyRetrieval=true",
                "root",
                PASSWORD);
    }

    public String jdbcUrl() {
        return "jdbc:mysql://127.0.0.1:" + PORT
                + "/wp?rewriteBatchedStatements=true&useSSL=false&allowPublicKeyRetrieval=true";
    }

    /** 컨테이너 안에서 명령 실행 (결과 문자열). */
    public String exec(String... command) {
        List<String> cmd = new ArrayList<>(List.of("docker", "exec", NAME));
        cmd.addAll(List.of(command));
        return sh(cmd);
    }

    /** VM 디스크(/dev/vdb)의 누적 카운터 [쓰기 요청, 쓰기 섹터(512B), FLUSH 요청]. VM 전체 합계다. */
    public long[] vdb() {
        for (String line : exec("cat", "/proc/diskstats").split("\n")) {
            String[] f = line.trim().split("\\s+");
            if (f.length >= 20 && f[2].equals("vdb")) {
                return new long[] {Long.parseLong(f[7]), Long.parseLong(f[9]), Long.parseLong(f[18])};
            }
        }
        return new long[] {0, 0, 0};
    }

    /** 이 컨테이너가 VM 디스크(254:16 = vdb)에 쓴 바이트 (cgroup io.stat 의 wbytes). named volume 일 때만 뜻이 있다. */
    public long ioWrittenBytes() {
        for (String line : exec("cat", "/sys/fs/cgroup/io.stat").split("\n")) {
            if (line.startsWith("254:16 ")) {
                for (String kv : line.split(" ")) {
                    if (kv.startsWith("wbytes=")) {
                        return Long.parseLong(kv.substring(7));
                    }
                }
            }
        }
        return 0;
    }

    /** 컨테이너가 쓰는 페이지 캐시(memory.stat 의 file, 바이트). */
    public long pageCache() {
        for (String line : exec("cat", "/sys/fs/cgroup/memory.stat").split("\n")) {
            if (line.startsWith("file ")) {
                return Long.parseLong(line.substring(5).trim());
            }
        }
        return -1;
    }

    @Override
    public void close() {
        removeQuietly();
        if (storage == Storage.BIND) {
            deleteDir(BIND_DIR);
        }
    }

    public static void removeQuietly() {
        sh(List.of("docker", "rm", "-f", NAME), true);
        sh(List.of("docker", "volume", "rm", "-f", VOLUME), true);
    }

    static String sh(List<String> cmd) {
        return sh(cmd, false);
    }

    static String sh(List<String> cmd, boolean quiet) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int code = p.waitFor();
            if (code != 0 && !quiet) {
                throw new IllegalStateException(String.join(" ", cmd) + " → " + code + "\n" + out);
            }
            return out;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    static void deleteDir(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
