package kr.codesquad.fuse;

import jnr.ffi.Pointer;
import jnr.ffi.types.off_t;
import jnr.ffi.types.size_t;
import kr.codesquad.fuse.model.MemoryDirectory;
import kr.codesquad.fuse.model.MemoryFile;
import kr.codesquad.fuse.model.MemoryNode;
import kr.codesquad.fuse.model.MemorySymlink;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.serce.jnrfuse.ErrorCodes;
import ru.serce.jnrfuse.FuseFillDir;
import ru.serce.jnrfuse.FuseStubFS;
import ru.serce.jnrfuse.struct.FileStat;
import ru.serce.jnrfuse.struct.FuseFileInfo;
import ru.serce.jnrfuse.struct.Statvfs;
import ru.serce.jnrfuse.struct.Timespec;

/**
 * FUSE 파일시스템 구현체.
 *
 * FuseStubFS를 상속해서 필요한 연산만 오버라이드합니다.
 * FuseStubFS는 모든 FUSE 연산에 대해 기본으로 -ENOSYS(미구현)를 반환합니다.
 *
 * FUSE 동작 원리:
 *   1. 사용자가 마운트된 경로에서 파일 연산을 수행
 *   2. 커널 VFS(Virtual File System)가 FUSE 드라이버에 요청 전달
 *   3. FUSE 드라이버가 /dev/fuse를 통해 사용자 공간의 이 프로그램에 전달
 *   4. 이 클래스의 메서드가 호출되어 결과를 반환
 *   5. 결과가 커널을 통해 사용자 프로세스에 전달
 *
 * 반환 코드:
 *   0 = 성공
 *   음수 = POSIX 에러 코드의 부호를 바꾼 값
 *     -ErrorCodes.ENOENT() = 파일 없음 (-2)
 *     -ErrorCodes.ENOTDIR() = 디렉토리 아님 (-20)
 *     -ErrorCodes.EISDIR() = 디렉토리임 (-21)
 *     -ErrorCodes.ENOTEMPTY() = 디렉토리가 비어있지 않음 (-39)
 */
public class MemoryFuse extends FuseStubFS {

    private static final Logger log = LoggerFactory.getLogger(MemoryFuse.class);

    private final MemoryFileSystem fs;

    public MemoryFuse(MemoryFileSystem fs) {
        this.fs = fs;
    }

    /**
     * getattr: 파일/디렉토리의 속성(stat)을 반환합니다.
     *
     * ls, stat 명령어가 파일 정보를 표시할 때 호출됩니다.
     * FileStat은 POSIX의 struct stat에 대응합니다.
     *
     * 주요 stat 필드:
     *   st_ino   : inode 번호
     *   st_mode  : 파일 타입 + 권한
     *   st_nlink : 하드링크 수
     *   st_uid   : 소유자 UID
     *   st_gid   : 소유자 GID
     *   st_size  : 파일 크기 (bytes)
     *   st_atime : 마지막 접근 시간
     *   st_mtime : 마지막 수정 시간
     *   st_ctime : 마지막 메타데이터 변경 시간
     */
    @Override
    public int getattr(String path, FileStat stat) {
        log.debug("getattr: {}", path);
        MemoryNode node = fs.getNode(path);
        if (node == null) {
            return -ErrorCodes.ENOENT();
        }
        fillStat(stat, node);
        return 0;
    }

    /**
     * readdir: 디렉토리 내용을 나열합니다.
     *
     * ls 명령어가 디렉토리 내용을 표시할 때 호출됩니다.
     * filler 함수를 통해 각 항목을 커널에 전달합니다.
     * "."(현재 디렉토리)와 ".."(부모 디렉토리)는 항상 포함해야 합니다.
     */
    @Override
    public int readdir(String path, Pointer buf, FuseFillDir filler,
                       @off_t long offset, FuseFileInfo fi) {
        log.debug("readdir: {}", path);
        MemoryNode node = fs.getNode(path);
        if (node == null) return -ErrorCodes.ENOENT();
        if (!(node instanceof MemoryDirectory dir)) return -ErrorCodes.ENOTDIR();

        filler.apply(buf, ".", null, 0);
        filler.apply(buf, "..", null, 0);
        dir.getChildren().forEach((name, child) -> filler.apply(buf, name, null, 0));
        return 0;
    }

    /**
     * read: 파일 내용을 읽습니다.
     *
     * cat, less 등 파일 읽기 시 호출됩니다.
     * offset부터 size 바이트를 읽어 buf에 저장합니다.
     * 실제로 읽은 바이트 수를 반환합니다.
     */
    @Override
    public int read(String path, Pointer buf, @size_t long size,
                    @off_t long offset, FuseFileInfo fi) {
        log.debug("read: {} (offset={}, size={})", path, offset, size);
        MemoryNode node = fs.getNode(path);
        if (node == null) return -ErrorCodes.ENOENT();
        if (!(node instanceof MemoryFile file)) return -ErrorCodes.EISDIR();

        byte[] data = file.read(offset, (int) size);
        buf.put(0, data, 0, data.length);
        return data.length;
    }

    /**
     * write: 파일에 내용을 씁니다.
     *
     * echo, cp, vim 등 파일 쓰기 시 호출됩니다.
     * offset부터 buf의 내용을 씁니다.
     * 실제로 쓴 바이트 수를 반환합니다.
     */
    @Override
    public int write(String path, Pointer buf, @size_t long size,
                     @off_t long offset, FuseFileInfo fi) {
        log.debug("write: {} (offset={}, size={})", path, offset, size);
        MemoryNode node = fs.getNode(path);
        if (node == null) return -ErrorCodes.ENOENT();
        if (!(node instanceof MemoryFile file)) return -ErrorCodes.EISDIR();

        byte[] data = new byte[(int) size];
        buf.get(0, data, 0, (int) size);
        file.write(data, offset);
        return (int) size;
    }

    /**
     * create: 새 파일을 생성하고 엽니다.
     *
     * touch, >, vim 새 파일 등 새 파일 생성 시 호출됩니다.
     * mode에는 파일 권한이 포함됩니다 (umask가 적용되기 전 값).
     */
    @Override
    public int create(String path, long mode, FuseFileInfo fi) {
        log.debug("create: {} (mode=0{:o})", path, mode);
        if (fs.getNode(path) != null) return -ErrorCodes.EEXIST();
        boolean ok = fs.createFile(path, (int) mode);
        return ok ? 0 : -ErrorCodes.ENOENT();
    }

    /**
     * mkdir: 새 디렉토리를 생성합니다.
     *
     * mkdir 명령어 사용 시 호출됩니다.
     */
    @Override
    public int mkdir(String path, long mode) {
        log.debug("mkdir: {} (mode=0{:o})", path, mode);
        if (fs.getNode(path) != null) return -ErrorCodes.EEXIST();
        boolean ok = fs.createDirectory(path, (int) mode);
        return ok ? 0 : -ErrorCodes.ENOENT();
    }

    /**
     * unlink: 파일을 삭제합니다 (디렉토리 제외).
     *
     * rm 명령어 사용 시 호출됩니다.
     * 하드링크가 여러 개인 경우 nlink가 0이 될 때 실제로 삭제됩니다.
     * 우리 구현에서는 단순히 제거합니다.
     */
    @Override
    public int unlink(String path) {
        log.debug("unlink: {}", path);
        MemoryNode node = fs.getNode(path);
        if (node == null) return -ErrorCodes.ENOENT();
        if (node.isDirectory()) return -ErrorCodes.EISDIR();
        fs.remove(path);
        return 0;
    }

    /**
     * rmdir: 빈 디렉토리를 삭제합니다.
     *
     * rmdir 명령어 사용 시 호출됩니다.
     * 비어있지 않은 디렉토리는 ENOTEMPTY 오류를 반환합니다.
     */
    @Override
    public int rmdir(String path) {
        log.debug("rmdir: {}", path);
        MemoryNode node = fs.getNode(path);
        if (node == null) return -ErrorCodes.ENOENT();
        if (!node.isDirectory()) return -ErrorCodes.ENOTDIR();
        if (!((MemoryDirectory) node).isEmpty()) return -ErrorCodes.ENOTEMPTY();
        fs.remove(path);
        return 0;
    }

    /**
     * rename: 파일/디렉토리를 이동하거나 이름을 바꿉니다.
     *
     * mv 명령어 사용 시 호출됩니다.
     * POSIX rename은 원자적이어야 합니다 (덮어쓰기 포함).
     */
    @Override
    public int rename(String oldPath, String newPath) {
        log.debug("rename: {} → {}", oldPath, newPath);
        MemoryNode node = fs.getNode(oldPath);
        if (node == null) return -ErrorCodes.ENOENT();
        boolean ok = fs.rename(oldPath, newPath);
        return ok ? 0 : -ErrorCodes.ENOENT();
    }

    /**
     * truncate: 파일 크기를 조절합니다.
     *
     * echo "text" > file, truncate 명령어 등에서 호출됩니다.
     * size가 0이면 파일 내용을 모두 지웁니다.
     */
    @Override
    public int truncate(String path, long size) {
        log.debug("truncate: {} (size={})", path, size);
        MemoryNode node = fs.getNode(path);
        if (node == null) return -ErrorCodes.ENOENT();
        if (!(node instanceof MemoryFile file)) return -ErrorCodes.EISDIR();
        file.truncate(size);
        return 0;
    }

    /**
     * statfs: 파일시스템 전체 통계를 반환합니다.
     *
     * df 명령어 사용 시 호출됩니다.
     * 우리는 메모리 기반이므로 의미있는 값 대신 적당한 가상 값을 반환합니다.
     */
    @Override
    public int statfs(String path, Statvfs stbuf) {
        // 가상의 1GB 파일시스템 정보 제공
        stbuf.f_bsize.set(4096);        // 블록 크기 (4KB)
        stbuf.f_blocks.set(262144);     // 전체 블록 수 (1GB / 4KB)
        stbuf.f_bfree.set(262144);      // 빈 블록 수
        stbuf.f_bavail.set(262144);     // 비특권 사용자용 빈 블록
        stbuf.f_namemax.set(255);       // 파일명 최대 길이
        return 0;
    }

    /**
     * open: 파일을 엽니다.
     *
     * 실제로 파일을 메모리에 올리는 작업을 합니다.
     * 우리는 이미 모든 것이 메모리에 있으므로 존재 여부만 확인합니다.
     */
    @Override
    public int open(String path, FuseFileInfo fi) {
        log.debug("open: {}", path);
        MemoryNode node = fs.getNode(path);
        if (node == null) return -ErrorCodes.ENOENT();
        if (node.isDirectory()) return -ErrorCodes.EISDIR();
        return 0;
    }

    /**
     * chmod: 파일/디렉토리 권한을 변경합니다.
     *
     * chmod 명령어 사용 시 호출됩니다.
     * mode에는 파일 타입 비트는 포함되지 않고 권한 비트만 포함됩니다.
     * 기존 파일 타입 비트를 유지하면서 권한만 교체합니다.
     */
    @Override
    public int chmod(String path, long mode) {
        log.debug("chmod: {} (mode=0{:o})", path, mode);
        MemoryNode node = fs.getNode(path);
        if (node == null) return -ErrorCodes.ENOENT();
        // 파일 타입 비트(상위 4비트)는 유지하고 권한 비트만 교체
        int fileTypeBits = node.getMode() & 0170000;
        node.setMode(fileTypeBits | (int)(mode & 07777));
        return 0;
    }

    /**
     * chown: 파일/디렉토리 소유자를 변경합니다.
     *
     * chown 명령어 사용 시 호출됩니다.
     * uid=-1 또는 gid=-1이면 해당 값을 변경하지 않습니다.
     */
    @Override
    public int chown(String path, long uid, long gid) {
        log.debug("chown: {} (uid={}, gid={})", path, uid, gid);
        MemoryNode node = fs.getNode(path);
        if (node == null) return -ErrorCodes.ENOENT();
        if (uid != -1) node.setUid((int) uid);
        if (gid != -1) node.setGid((int) gid);
        return 0;
    }

    /**
     * utimens: 파일의 접근 시간과 수정 시간을 설정합니다.
     *
     * touch 명령어 사용 시 호출됩니다.
     * times[0] = atime, times[1] = mtime
     * times가 null이면 현재 시간으로 설정합니다.
     */
    @Override
    public int utimens(String path, Timespec[] times) {
        log.debug("utimens: {}", path);
        MemoryNode node = fs.getNode(path);
        if (node == null) return -ErrorCodes.ENOENT();
        if (times == null || times.length < 2) {
            node.touchAtime();
            node.touchMtime();
        } else {
            node.setTimes(times[0].tv_sec.longValue(), times[1].tv_sec.longValue());
        }
        return 0;
    }

    /**
     * symlink: 심볼릭 링크를 생성합니다.
     *
     * ln -s target linkpath 사용 시 호출됩니다.
     * target: 링크가 가리킬 경로 (절대 또는 상대)
     * linkpath: 생성할 링크의 경로
     */
    @Override
    public int symlink(String target, String linkpath) {
        log.debug("symlink: {} → {}", linkpath, target);
        if (fs.getNode(linkpath) != null) return -ErrorCodes.EEXIST();
        boolean ok = fs.createSymlink(linkpath, target);
        return ok ? 0 : -ErrorCodes.ENOENT();
    }

    /**
     * readlink: 심볼릭 링크의 대상 경로를 반환합니다.
     *
     * readlink 명령어, ls -la 등에서 호출됩니다.
     * 대상 경로를 buf에 null-terminated 문자열로 씁니다.
     */
    @Override
    public int readlink(String path, Pointer buf, @size_t long size) {
        log.debug("readlink: {}", path);
        MemoryNode node = fs.getNode(path);
        if (node == null) return -ErrorCodes.ENOENT();
        if (!(node instanceof MemorySymlink link)) return -ErrorCodes.EINVAL();

        byte[] target = link.getTarget().getBytes();
        int len = (int) Math.min(target.length, size - 1);
        buf.put(0, target, 0, len);
        buf.putByte(len, (byte) 0);  // null terminator
        return 0;
    }

    /**
     * FileStat 구조체에 노드의 메타데이터를 채웁니다.
     * 이것이 getattr에서 반환되는 실제 데이터입니다.
     */
    private void fillStat(FileStat stat, MemoryNode node) {
        stat.st_ino.set(node.getInode());
        stat.st_mode.set(node.getMode());
        stat.st_nlink.set(node.getNlink());
        stat.st_uid.set(node.getUid());
        stat.st_gid.set(node.getGid());
        stat.st_size.set(node.getSize());
        stat.st_atim.tv_sec.set(node.getAtime());
        stat.st_mtim.tv_sec.set(node.getMtime());
        stat.st_ctim.tv_sec.set(node.getCtime());
    }
}
