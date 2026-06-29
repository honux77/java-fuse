package kr.codesquad.fuse;

import kr.codesquad.fuse.persistence.FsSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 메모리 파일시스템 진입점.
 *
 * 사용법:
 *   ./gradlew run --args="<마운트 경로> [스냅샷 파일]"
 *
 * 예:
 *   ./gradlew run --args="/tmp/mnt"
 *   ./gradlew run --args="/tmp/mnt /tmp/fs.json"
 *
 * 마운트 해제: fusermount -u /tmp/mnt
 *
 * 스냅샷 파일을 지정하면:
 *   - 시작 시 해당 파일이 있으면 파일시스템 상태를 복원합니다
 *   - 마운트 해제(Ctrl+C) 시 자동으로 상태를 저장합니다
 */
public class Main {

    private static final Logger log = LoggerFactory.getLogger(Main.class);

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: java-fuse <mount-point> [snapshot-file]");
            System.err.println("Example: ./gradlew run --args=\"/tmp/mnt\"");
            System.err.println("         ./gradlew run --args=\"/tmp/mnt /tmp/fs.json\"");
            System.exit(1);
        }

        Path mountPoint = Paths.get(args[0]);
        Path snapshotFile = args.length >= 2 ? Paths.get(args[1]) : null;

        if (!Files.exists(mountPoint)) {
            Files.createDirectories(mountPoint);
            log.info("Created mount point: {}", mountPoint);
        }
        if (!Files.isDirectory(mountPoint)) {
            System.err.println("Mount point must be a directory: " + mountPoint);
            System.exit(1);
        }

        MemoryFileSystem memoryFs = new MemoryFileSystem();

        // 스냅샷에서 복원
        if (snapshotFile != null) {
            FsSnapshot.load(memoryFs.getRoot(), snapshotFile);
            log.info("Snapshot: {}", snapshotFile);
        }

        MemoryFuse fuse = new MemoryFuse(memoryFs);

        // JVM 종료 시 스냅샷 저장 (Ctrl+C, fusermount -u 포함)
        if (snapshotFile != null) {
            final Path snap = snapshotFile;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    FsSnapshot.save(memoryFs.getRoot(), snap);
                    log.info("Snapshot saved on exit");
                } catch (Exception e) {
                    log.error("Failed to save snapshot", e);
                }
            }, "snapshot-saver"));
        }

        log.info("Mounting at: {}", mountPoint.toAbsolutePath());
        log.info("Unmount: fusermount -u {}", mountPoint.toAbsolutePath());

        try {
            fuse.mount(mountPoint, true, false, new String[]{"-s"});
        } finally {
            fuse.umount();
        }
    }
}
