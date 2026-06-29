package kr.codesquad.fuse.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 메모리 내 디렉토리 표현.
 *
 * 디렉토리는 "이름 → MemoryNode" 매핑을 관리합니다.
 * 이것이 POSIX에서 "디렉토리 엔트리(dentry)"의 역할입니다.
 *
 * 디렉토리의 nlink 계산:
 *   최소 2 (자기 자신 "." + 부모 디렉토리의 "..")
 *   + 자식 디렉토리 수 (각 자식의 ".."이 부모를 가리킴)
 *
 * 예: /home 디렉토리 안에 user1/, user2/ 가 있으면
 *   nlink = 2 (. + ..) + 2 (user1/.., user2/..) = 4
 */
public class MemoryDirectory extends MemoryNode {

    // S_IFDIR | 0755 = 0040755 (8진수)
    public static final int DEFAULT_MODE = 0040755;

    // 순서 유지를 위해 LinkedHashMap 사용 (ls 결과가 일관되게 나오도록)
    private final Map<String, MemoryNode> children = new LinkedHashMap<>();

    public MemoryDirectory() {
        this(DEFAULT_MODE);
    }

    public MemoryDirectory(int mode) {
        super(mode);
    }

    @Override
    public boolean isDirectory() {
        return true;
    }

    @Override
    public int getNlink() {
        // 자기 자신(.) + 부모(..) + 자식 디렉토리 수
        int subdirCount = (int) children.values().stream()
                .filter(MemoryNode::isDirectory)
                .count();
        return 2 + subdirCount;
    }

    @Override
    public long getSize() {
        // 디렉토리 크기는 관례적으로 4096 (블록 크기)
        return 4096L;
    }

    /** 자식 노드를 이름으로 조회합니다. 없으면 null 반환 */
    public MemoryNode get(String name) {
        return children.get(name);
    }

    /** 자식 노드를 추가합니다 */
    public void put(String name, MemoryNode node) {
        children.put(name, node);
        touchMtime();
    }

    /** 자식 노드를 제거합니다. 제거한 노드를 반환, 없으면 null */
    public MemoryNode remove(String name) {
        MemoryNode removed = children.remove(name);
        if (removed != null) touchMtime();
        return removed;
    }

    /** 자식 노드 목록을 이름 기준으로 반환합니다 */
    public Map<String, MemoryNode> getChildren() {
        return Collections.unmodifiableMap(children);
    }

    /** 해당 이름의 자식이 존재하는지 확인합니다 */
    public boolean contains(String name) {
        return children.containsKey(name);
    }

    /** 비어 있는 디렉토리인지 확인합니다 */
    public boolean isEmpty() {
        return children.isEmpty();
    }
}
