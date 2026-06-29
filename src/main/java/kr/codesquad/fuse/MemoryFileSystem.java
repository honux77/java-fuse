package kr.codesquad.fuse;

import kr.codesquad.fuse.model.MemoryDirectory;
import kr.codesquad.fuse.model.MemoryFile;
import kr.codesquad.fuse.model.MemoryNode;
import kr.codesquad.fuse.model.MemorySymlink;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;

/**
 * 메모리 기반 파일시스템의 핵심 로직.
 *
 * 파일시스템을 트리 구조로 관리합니다:
 *   root (MemoryDirectory "/")
 *   ├── hello.txt (MemoryFile)
 *   ├── docs/ (MemoryDirectory)
 *   │   └── readme.txt (MemoryFile)
 *   └── ...
 *
 * 경로(path) 처리:
 *   FUSE는 항상 절대 경로("/foo/bar")로 파일 연산을 요청합니다.
 *   경로를 분리해서 트리를 탐색합니다: "/" → ["foo", "bar"]
 *
 * 스레드 안전성:
 *   FUSE는 멀티스레드로 동작할 수 있어, 공유 상태에 동기화가 필요합니다.
 *   여기서는 단순히 synchronized 메서드를 사용합니다.
 */
public class MemoryFileSystem {

    private static final Logger log = LoggerFactory.getLogger(MemoryFileSystem.class);

    private final MemoryDirectory root;

    public MemoryFileSystem() {
        this.root = new MemoryDirectory();
        initSampleContent();
    }

    /** 학습용 초기 콘텐츠를 생성합니다 */
    private void initSampleContent() {
        MemoryFile hello = new MemoryFile();
        hello.write("Hello, FUSE World!\n".getBytes(), 0);
        root.put("hello.txt", hello);

        MemoryDirectory docs = new MemoryDirectory();
        root.put("docs", docs);

        MemoryFile readme = new MemoryFile();
        readme.write("This is an in-memory filesystem built with jnr-fuse.\n".getBytes(), 0);
        docs.put("readme.txt", readme);

        log.info("Memory filesystem initialized with sample content");
    }

    /**
     * 경로 문자열을 파싱해서 해당 노드를 반환합니다.
     * 경로가 "/"이면 루트 디렉토리를 반환합니다.
     * 경로가 없거나 유효하지 않으면 null을 반환합니다.
     */
    public synchronized MemoryNode getNode(String path) {
        if (path == null) return null;
        if ("/".equals(path)) return root;

        String[] parts = splitPath(path);
        MemoryNode current = root;

        for (String part : parts) {
            if (!(current instanceof MemoryDirectory dir)) return null;
            current = dir.get(part);
            if (current == null) return null;
        }

        return current;
    }

    /**
     * 주어진 경로의 부모 디렉토리와 파일명을 찾습니다.
     * 예: "/docs/readme.txt" → (docs 디렉토리, "readme.txt")
     */
    public synchronized ParentAndName getParentAndName(String path) {
        if ("/".equals(path)) return null;
        String[] parts = splitPath(path);
        String name = parts[parts.length - 1];

        MemoryNode parentNode = (parts.length == 1)
                ? root
                : getNode("/" + String.join("/", Arrays.copyOf(parts, parts.length - 1)));

        if (!(parentNode instanceof MemoryDirectory parent)) return null;
        return new ParentAndName(parent, name);
    }

    /** 새 파일을 생성합니다 */
    public synchronized boolean createFile(String path, int mode) {
        ParentAndName pan = getParentAndName(path);
        if (pan == null || pan.parent.contains(pan.name)) return false;
        MemoryFile file = new MemoryFile(mode | 0100000, new byte[0]);
        pan.parent.put(pan.name, file);
        log.debug("Created file: {}", path);
        return true;
    }

    /** 새 디렉토리를 생성합니다 */
    public synchronized boolean createDirectory(String path, int mode) {
        ParentAndName pan = getParentAndName(path);
        if (pan == null || pan.parent.contains(pan.name)) return false;
        MemoryDirectory dir = new MemoryDirectory(mode | 0040000);
        pan.parent.put(pan.name, dir);
        log.debug("Created directory: {}", path);
        return true;
    }

    /** 파일 또는 빈 디렉토리를 삭제합니다 */
    public synchronized boolean remove(String path) {
        ParentAndName pan = getParentAndName(path);
        if (pan == null) return false;
        MemoryNode removed = pan.parent.remove(pan.name);
        if (removed != null) {
            log.debug("Removed: {}", path);
            return true;
        }
        return false;
    }

    /** 심볼릭 링크를 생성합니다 */
    public synchronized boolean createSymlink(String path, String target) {
        ParentAndName pan = getParentAndName(path);
        if (pan == null || pan.parent.contains(pan.name)) return false;
        MemorySymlink link = new MemorySymlink(target);
        pan.parent.put(pan.name, link);
        log.debug("Created symlink: {} → {}", path, target);
        return true;
    }

    /** 노드를 이동/이름변경합니다 */
    public synchronized boolean rename(String oldPath, String newPath) {
        ParentAndName oldPan = getParentAndName(oldPath);
        ParentAndName newPan = getParentAndName(newPath);
        if (oldPan == null || newPan == null) return false;

        MemoryNode node = oldPan.parent.remove(oldPan.name);
        if (node == null) return false;

        // 대상 경로에 기존 파일이 있으면 교체 (POSIX rename 의미론)
        newPan.parent.put(newPan.name, node);
        log.debug("Renamed: {} → {}", oldPath, newPath);
        return true;
    }

    /** 경로를 "/" 기준으로 분리하고 빈 요소를 제거합니다 */
    private String[] splitPath(String path) {
        return Arrays.stream(path.split("/"))
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);
    }

    public MemoryDirectory getRoot() {
        return root;
    }

    /** 부모 디렉토리와 파일명을 묶은 불변 값 객체 */
    public record ParentAndName(MemoryDirectory parent, String name) {}
}
