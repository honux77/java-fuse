package kr.codesquad.fuse.model;

/**
 * 심볼릭 링크(symlink) 구현.
 *
 * 심볼릭 링크는 다른 경로를 가리키는 특수 파일입니다.
 * 하드링크와의 차이점:
 *   - 하드링크: 같은 inode를 공유 (파일 타입과 무관)
 *   - 심볼릭 링크: 대상 경로 문자열을 저장하는 별도 inode
 *
 * mode 비트에서 S_IFLNK = 0120000 (8진수)
 *
 * readlink 시스템 콜로 링크 대상을 읽습니다.
 * open/stat 시에는 기본적으로 링크를 따라가며 (symlink following),
 * lstat은 링크 자체의 정보를 반환합니다.
 */
public class MemorySymlink extends MemoryNode {

    // S_IFLNK | 0777 = 0120777 (심볼릭 링크는 항상 0777 권한)
    public static final int DEFAULT_MODE = 0120777;

    private String target;  // 링크가 가리키는 경로

    public MemorySymlink(String target) {
        super(DEFAULT_MODE);
        this.target = target;
    }

    @Override
    public boolean isDirectory() {
        return false;
    }

    @Override
    public int getNlink() {
        return 1;
    }

    @Override
    public long getSize() {
        // 심볼릭 링크의 크기는 대상 경로 문자열의 길이
        return target.length();
    }

    public String getTarget() {
        return target;
    }

    public void setTarget(String target) {
        this.target = target;
        touchCtime();
    }
}
