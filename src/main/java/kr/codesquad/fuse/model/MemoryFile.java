package kr.codesquad.fuse.model;

import java.util.Arrays;

/**
 * 메모리 내 파일 표현.
 *
 * 실제 내용(content)을 byte[] 배열로 저장합니다.
 * POSIX 파일 mode에서 일반 파일은 S_IFREG (0100000) 비트가 설정됩니다.
 *
 * mode 비트 구조 (8진수로 표현):
 *   0100000 = S_IFREG (일반 파일)
 *   0040000 = S_IFDIR (디렉토리)
 *   0000644 = rw-r--r-- (소유자 읽기/쓰기, 나머지 읽기만)
 *   0000755 = rwxr-xr-x (소유자 모든 권한, 나머지 읽기/실행)
 *
 * 조합 예: 0100644 = S_IFREG | 0644 → 일반 파일, rw-r--r--
 */
public class MemoryFile extends MemoryNode {

    // S_IFREG | 0644 = 0100644 (8진수)
    public static final int DEFAULT_MODE = 0100644;

    private byte[] content;

    public MemoryFile() {
        this(DEFAULT_MODE, new byte[0]);
    }

    public MemoryFile(int mode, byte[] content) {
        super(mode);
        this.content = Arrays.copyOf(content, content.length);
    }

    @Override
    public boolean isDirectory() {
        return false;
    }

    @Override
    public int getNlink() {
        // 일반 파일의 하드링크 수는 기본 1 (디렉토리 참조 제외)
        return 1;
    }

    @Override
    public long getSize() {
        return content.length;
    }

    public byte[] getContent() {
        return content;
    }

    /**
     * 파일 내용을 교체합니다 (write 시스템 콜 시뮬레이션).
     * offset부터 data를 기록하며, 필요시 파일 크기를 늘립니다.
     */
    public void write(byte[] data, long offset) {
        int off = (int) offset;
        int newSize = Math.max(content.length, off + data.length);
        byte[] newContent = Arrays.copyOf(content, newSize);
        System.arraycopy(data, 0, newContent, off, data.length);
        this.content = newContent;
        touchMtime();
    }

    /**
     * 파일을 지정한 크기로 잘라냅니다 (truncate 시스템 콜 시뮬레이션).
     * size보다 크면 잘라내고, 작으면 null byte로 패딩합니다.
     */
    public void truncate(long size) {
        this.content = Arrays.copyOf(content, (int) size);
        touchMtime();
    }

    /** offset부터 최대 size 바이트만큼 읽어 반환합니다 */
    public byte[] read(long offset, int size) {
        int off = (int) offset;
        if (off >= content.length) return new byte[0];
        int len = Math.min(size, content.length - off);
        touchAtime();
        return Arrays.copyOfRange(content, off, off + len);
    }
}
