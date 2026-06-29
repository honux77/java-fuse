package kr.codesquad.fuse.model;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 파일시스템의 모든 노드(파일/디렉토리)의 기반 클래스.
 *
 * POSIX 파일시스템에서 모든 파일과 디렉토리는 "inode"(index node)로 표현됩니다.
 * inode는 파일의 메타데이터(권한, 소유자, 크기, 타임스탬프 등)를 담고 있습니다.
 * 실제 파일명은 inode가 아니라 디렉토리 엔트리(dentry)에 저장됩니다.
 *
 * 이 클래스는 POSIX stat 구조체의 주요 필드를 Java로 표현합니다:
 *   st_ino   : inode 번호 (파일시스템 내 고유 식별자)
 *   st_mode  : 파일 타입 + 권한 비트 (예: 0644, 0755)
 *   st_uid   : 소유자 UID
 *   st_gid   : 소유자 GID
 *   st_atime : 마지막 접근 시간 (access time)
 *   st_mtime : 마지막 수정 시간 (modification time)
 *   st_ctime : 마지막 메타데이터 변경 시간 (change time)
 */
public abstract class MemoryNode {

    // inode 번호를 자동 증가시키는 전역 카운터 (1부터 시작, 0은 예약됨)
    private static final AtomicLong INODE_COUNTER = new AtomicLong(1);

    protected final long inode;
    protected int mode;        // 파일 타입 + 권한 (예: 0100644 = regular file, rw-r--r--)
    protected int uid;         // 소유자 User ID
    protected int gid;         // 소유자 Group ID
    protected long atime;      // access time (초 단위 Unix timestamp)
    protected long mtime;      // modification time
    protected long ctime;      // change time

    protected MemoryNode(int mode) {
        this.inode = INODE_COUNTER.getAndIncrement();
        this.mode = mode;
        this.uid = 0;
        this.gid = 0;
        long now = System.currentTimeMillis() / 1000L;
        this.atime = now;
        this.mtime = now;
        this.ctime = now;
    }

    public long getInode() { return inode; }
    public int getMode() { return mode; }
    public void setMode(int mode) { this.mode = mode; touchCtime(); }
    public int getUid() { return uid; }
    public void setUid(int uid) { this.uid = uid; touchCtime(); }
    public int getGid() { return gid; }
    public void setGid(int gid) { this.gid = gid; touchCtime(); }
    public long getAtime() { return atime; }
    public long getMtime() { return mtime; }
    public long getCtime() { return ctime; }

    public void touchAtime() {
        this.atime = System.currentTimeMillis() / 1000L;
    }

    public void touchMtime() {
        long now = System.currentTimeMillis() / 1000L;
        this.mtime = now;
        this.ctime = now;
    }

    public void touchCtime() {
        this.ctime = System.currentTimeMillis() / 1000L;
    }

    /** utimens 시스템 콜: atime과 mtime을 명시적으로 설정합니다 */
    public void setTimes(long atimeSec, long mtimeSec) {
        this.atime = atimeSec;
        this.mtime = mtimeSec;
        this.ctime = System.currentTimeMillis() / 1000L;
    }

    /** 파일인지 디렉토리인지 반환 */
    public abstract boolean isDirectory();

    /** POSIX st_nlink: 이 inode를 가리키는 하드링크 수 */
    public abstract int getNlink();

    /** POSIX st_size: 파일이면 바이트 크기, 디렉토리면 관례적으로 4096 */
    public abstract long getSize();
}
