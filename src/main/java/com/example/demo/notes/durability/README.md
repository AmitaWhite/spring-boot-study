# notes/durability — fsync 비용 측정

[내구성과 fsync 노트](../../../../../../../../docs/notes/durability/concept.md)의 Java 쪽 실험 코드다.
Spring과 무관한 순수 `main` 하나뿐이라, 이 패키지를 지워도 나머지는 동작한다.

| 파일              | 하는 일                                                               |
| ----------------- | --------------------------------------------------------------------- |
| `FsyncBench.java` | 4KiB 쓰기 + "디스크에 내려라"를 자바 API 6가지로 반복하고 지연을 잰다 |

방식은 `none` · `fd-sync`(`FileDescriptor.sync()`) · `force-false` · `force-true`(`FileChannel.force()`) · `rwd` · `rws`(`RandomAccessFile` 모드)다.
macOS에서는 `fd-sync`가 `fsync`, `force-*`가 `F_FULLFSYNC`가 되어 약 700배 차이가 난다(노트 5-3절).

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.durability.FsyncBench \
    -Pargs='build/fsync overwrite 1000'
```

인자는 `[디렉터리] [overwrite|append] [반복 수] [방식...]`이다. 방식을 생략하면 6가지를 모두 돈다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.durability.FsyncBench \
    -Pargs='build/fsync append 200 fd-sync force-true'
```

테스트 파일은 방식이 끝날 때마다 지운다. 남은 디렉터리는 `rm -rf build/fsync`로 지우면 된다.
C 벤치 · 컨테이너 실험 스크립트는 [docs/notes/durability/bench](../../../../../../../../docs/notes/durability/bench)에 있다.
