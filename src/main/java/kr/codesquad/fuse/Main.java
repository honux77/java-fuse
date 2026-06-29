package kr.codesquad.fuse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 메모리 파일시스템 진입점.
 *
 * 사용법: ./gradlew run --args="<마운트 경로>"
 * 예:    ./gradlew run --args="/tmp/mnt"
 *
 * 마운트 해제:  fusermount -u /tmp/mnt
 */
public class Main {

    private static final Logger log = LoggerFactory.getLogger(Main.class);

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: java-fuse <mount-point>");
            System.err.println("Example: ./gradlew run --args=\"/tmp/mnt\"");
            System.exit(1);
        }

        Path mountPoint = Paths.get(args[0]);
        if (!Files.exists(mountPoint)) {
            Files.createDirectories(mountPoint);
            log.info("Created mount point: {}", mountPoint);
        }
        if (!Files.isDirectory(mountPoint)) {
            System.err.println("Mount point must be a directory: " + mountPoint);
            System.exit(1);
        }

        MemoryFileSystem memoryFs = new MemoryFileSystem();
        MemoryFuse fuse = new MemoryFuse(memoryFs);

        log.info("Mounting memory filesystem at: {}", mountPoint.toAbsolutePath());
        log.info("To unmount, run: fusermount -u {}", mountPoint.toAbsolutePath());

        try {
            // mount() 블록됩니다 — fusermount -u 또는 Ctrl+C로 해제할 때까지 실행
            // 옵션:
            //   -f : foreground (백그라운드로 가지 않음, 디버깅에 유용)
            //   -d : debug mode (FUSE 연산 로그 출력)
            //   -s : single-thread mode (멀티스레드 문제 없이 디버깅 가능)
            fuse.mount(mountPoint, true, false, new String[]{"-s"});
        } finally {
            fuse.umount();
            log.info("Filesystem unmounted");
        }
    }
}
