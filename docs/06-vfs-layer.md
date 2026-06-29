# VFS 레이어: 모든 파일시스템의 공통 언어

> 선행 지식: [05-linux-filesystem-structure.md](05-linux-filesystem-structure.md)

---

## 1. 문제: 파일시스템이 너무 다양하다

```
cat /etc/hostname        ← ext4 파일시스템
cat /proc/cpuinfo        ← procfs (가상 파일시스템)
cat /tmp/mnt/hello.txt   ← 우리의 FUSE 파일시스템
```

이 세 명령은 완전히 다른 곳에서 데이터를 읽어오지만,
`cat` 프로그램은 구분 없이 똑같이 동작합니다.
어떻게 가능할까요?

답은 **VFS(Virtual File System)**입니다.

---

## 2. VFS란 무엇인가?

VFS는 커널 내부의 **추상화 레이어**입니다.
모든 파일시스템 타입 위에 공통 인터페이스를 제공합니다.

```
사용자 공간
┌─────────────────────────────────────────────────────┐
│  cat    vim    cp    python    java    ...           │
│  (모두 open/read/write 시스템 콜만 사용)             │
└────────────────────────┬────────────────────────────┘
                         │ 시스템 콜 (open, read, write, ...)
━━━━━━━━━━━━━━━━━━━━━━━━━┿━━━━━━━━━━━━━━━ 사용자/커널 경계
                         │
커널 공간               ▼
┌─────────────────────────────────────────────────────┐
│                  VFS (가상 파일시스템)                │
│  • 공통 인터페이스 정의                              │
│  • 경로 → inode 변환 (path lookup)                  │
│  • 파일 디스크립터 관리                              │
│  • 페이지 캐시 관리                                  │
└──────┬──────────┬──────────┬──────────┬─────────────┘
       │          │          │          │
       ▼          ▼          ▼          ▼
   ┌───────┐ ┌───────┐ ┌───────┐ ┌─────────┐
   │ ext4  │ │ xfs   │ │ proc  │ │  FUSE   │  ← 실제 구현
   │driver │ │driver │ │driver │ │ driver  │
   └───┬───┘ └───┬───┘ └───────┘ └────┬────┘
       │         │                     │
       ▼         ▼                   ┌─┴──────────────┐
   [디스크]   [디스크]               │ 우리의 Java 앱 │
                                     └────────────────┘
```

---

## 3. VFS의 4가지 핵심 자료구조

VFS는 4개의 핵심 객체로 파일시스템을 추상화합니다.

### 3.1 Superblock (슈퍼블록)

**"마운트된 파일시스템 하나"를 표현**

```c
// 커널 코드 (Linux 소스의 include/linux/fs.h 참고, 단순화)
struct super_block {
    dev_t           s_dev;        // 장치 번호 (어느 디스크인지)
    unsigned long   s_blocksize;  // 블록 크기 (보통 4096)
    unsigned char   s_blocksize_bits; // 블록 크기의 비트 수
    loff_t          s_maxbytes;   // 파일 최대 크기
    struct file_system_type *s_type; // ext4? xfs? fuse?
    const struct super_operations *s_op; // 연산 함수 포인터들
    struct inode    *s_root;      // 루트 디렉토리 inode
    // ... 더 많은 필드들
};

struct super_operations {
    struct inode *(*alloc_inode)(struct super_block *sb);
    void (*destroy_inode)(struct inode *);
    void (*dirty_inode)(struct inode *, int flags);
    int (*write_inode)(struct inode *, struct writeback_control *wbc);
    void (*put_super)(struct super_block *);
    int (*statfs)(struct dentry *, struct kstatfs *); // df 명령어
    // ...
};
```

```bash
# 각 마운트 = 슈퍼블록 하나
cat /proc/mounts
# sysfs /sys sysfs rw,nosuid,...    ← sysfs 슈퍼블록
# proc /proc proc rw,nosuid,...     ← proc 슈퍼블록
# /dev/sda1 / ext4 rw,...           ← ext4 슈퍼블록
```

### 3.2 inode

**"파일 하나"의 메타데이터를 표현**

```c
struct inode {
    umode_t         i_mode;     // 파일 타입 + 권한 (우리의 mode 필드)
    kuid_t          i_uid;      // 소유자 UID
    kgid_t          i_gid;      // 소유자 GID
    unsigned int    i_nlink;    // 하드링크 수
    loff_t          i_size;     // 파일 크기
    struct timespec64 i_atime;  // 마지막 접근 시간
    struct timespec64 i_mtime;  // 마지막 수정 시간
    struct timespec64 i_ctime;  // 마지막 변경 시간
    unsigned long   i_ino;      // inode 번호
    const struct inode_operations *i_op;  // 연산 함수 포인터
    struct address_space *i_mapping;      // 페이지 캐시
    // ...
};

struct inode_operations {
    int (*create)(struct inode *, struct dentry *, umode_t, bool);
    struct dentry *(*lookup)(struct inode *, struct dentry *, unsigned int);
    int (*link)(struct dentry *, struct inode *, struct dentry *);
    int (*unlink)(struct inode *, struct dentry *);
    int (*symlink)(struct inode *, struct dentry *, const char *);
    int (*mkdir)(struct inode *, struct dentry *, umode_t);
    int (*rmdir)(struct inode *, struct dentry *);
    int (*rename)(struct inode *, struct dentry *,
                  struct inode *, struct dentry *, unsigned int);
    int (*setattr)(struct dentry *, struct iattr *);  // chmod, chown
    int (*getattr)(const struct path *, struct kstat *, ...); // stat
    // ...
};
```

**inode는 메모리와 디스크에 모두 존재합니다**:
- 디스크의 inode: 영구 저장 (파일시스템마다 포맷이 다름)
- 메모리의 inode: VFS가 사용하는 공통 형식 (캐시됨)

```bash
# 커널 inode 캐시 통계
cat /proc/sys/fs/inode-nr
# 38000 200    ← 총 inode 수, 사용 가능한 inode 수
```

### 3.3 dentry (Directory Entry)

**"경로의 한 구성요소"를 표현**

inode와 별개로 존재하는 이유: **경로 탐색 캐시**

```
경로: /home/honux/project/Main.java 를 해석할 때:

  dentry("/")       → inode #2   (루트 디렉토리)
  dentry("home")    → inode #58388
  dentry("honux")   → inode #58391
  dentry("project") → inode #58410
  dentry("Main.java")→ inode #62001

각 dentry는 dcache(Directory Entry Cache)에 저장됩니다.
같은 경로를 다시 접근할 때 inode 번호를 다시 찾지 않아도 됩니다.
```

```c
struct dentry {
    unsigned int    d_flags;
    struct inode    *d_inode;    // 이 dentry가 가리키는 inode
    struct dentry   *d_parent;  // 부모 dentry
    struct qstr     d_name;     // 파일명 (Quick String - 해시 포함)
    const struct dentry_operations *d_op;
    // ...
};
```

```bash
# dcache 통계
cat /proc/sys/fs/dentry-state
# 65536 45000 45 0 0 0
# ↑총수  ↑미사용  ↑나이

# 캐시 비우기 (테스트 목적)
sync && echo 2 | sudo tee /proc/sys/vm/drop_caches  # dentry + inode 캐시
```

### 3.4 file (파일 오브젝트)

**"열린 파일 하나"를 표현** (프로세스마다 독립적)

```c
struct file {
    struct path         f_path;   // 파일 경로 (dentry + vfsmount)
    struct inode        *f_inode; // 연결된 inode
    const struct file_operations *f_op; // 파일 연산들
    loff_t              f_pos;   // 현재 읽기/쓰기 위치 ← 프로세스마다 다름
    unsigned int        f_flags; // O_RDONLY, O_WRONLY, O_APPEND, ...
    fmode_t             f_mode;  // 읽기/쓰기 허용 여부
    // ...
};

struct file_operations {
    loff_t (*llseek)(struct file *, loff_t, int);
    ssize_t (*read)(struct file *, char __user *, size_t, loff_t *);
    ssize_t (*write)(struct file *, const char __user *, size_t, loff_t *);
    int (*open)(struct inode *, struct file *);
    int (*release)(struct inode *, struct file *); // close
    int (*fsync)(struct file *, loff_t, loff_t, int datasync);
    // ...
};
```

```
같은 파일을 두 프로세스가 열면:

파일 "hello.txt"          inode #4823
                              ↑      ↑
               ┌─────────────┘      └──────────────┐
        file 객체 A                        file 객체 B
        (프로세스 cat)                   (프로세스 vim)
        f_pos = 0                        f_pos = 1024
        f_flags = O_RDONLY               f_flags = O_RDWR

→ 각 프로세스는 독립적인 파일 위치(f_pos)를 가짐
→ inode(메타데이터)는 공유
```

---

## 4. 파일 디스크립터 (fd)

사용자 공간에서 "열린 파일"은 **정수(fd)**로 표현됩니다.

```
프로세스의 파일 디스크립터 테이블:

fd 0 → file 객체 (stdin,  /dev/pts/0)
fd 1 → file 객체 (stdout, /dev/pts/0)
fd 2 → file 객체 (stderr, /dev/pts/0)
fd 3 → file 객체 ("/etc/hostname", f_pos=0)
fd 4 → file 객체 ("/tmp/output.log", f_pos=512)
```

```bash
# 현재 셸의 열린 fd 목록
ls -la /proc/$$/fd
# lrwx------ 1 honux honux 64 ... 0 -> /dev/pts/0
# lrwx------ 1 honux honux 64 ... 1 -> /dev/pts/0
# lrwx------ 1 honux honux 64 ... 2 -> /dev/pts/0
# lr-x------ 1 honux honux 64 ... 255 -> /dev/pts/0

# 파일 열기 후 fd 확인 (bash 문법)
exec 3< /etc/hostname   # fd 3으로 열기
ls -la /proc/$$/fd/3    # fd 3의 실체 확인
cat /proc/$$/fdinfo/3   # 현재 위치(pos) 포함
exec 3<&-               # 닫기
```

```
fd → file 객체 → inode → 데이터
           ↑
     (커널 내부, 사용자는 fd 정수만 알 수 있음)
```

---

## 5. VFS 연산의 흐름

`open("/home/honux/hello.txt", O_RDONLY)` 가 내부적으로 하는 일:

```
1. 시스템 콜 진입
   sys_openat() 호출

2. 경로 해석 (Path Lookup / namei)
   "/" → dentry 조회 (dcache hit) → inode #2
   "home" → inode #2의 lookup() 호출 → inode #58388
   "honux" → inode #58388의 lookup() 호출 → inode #58391
   "hello.txt" → inode #58391의 lookup() 호출 → inode #4823

3. 권한 확인
   inode #4823의 i_mode, i_uid, i_gid vs 현재 프로세스의 uid/gid

4. file 객체 생성
   inode #4823의 i_fop(file_operations) 연결
   f_pos = 0

5. fd 할당
   프로세스의 fd 테이블에서 빈 슬롯 찾기 (예: fd 3)
   fd 3 → file 객체 연결

6. fd 반환
   return 3;  ← 사용자 공간에서 받는 값
```

---

## 6. FUSE는 VFS의 구현체

우리가 만든 `MemoryFuse`는 VFS 관점에서 어디에 위치할까요?

```
VFS inode_operations         FUSE 커널 드라이버     우리의 MemoryFuse
─────────────────────        ─────────────────        ─────────────────
.lookup()           ─────→   FUSE_LOOKUP      ─────→  getattr()
.create()           ─────→   FUSE_CREATE      ─────→  create()
.mkdir()            ─────→   FUSE_MKDIR       ─────→  mkdir()
.unlink()           ─────→   FUSE_UNLINK      ─────→  unlink()
.symlink()          ─────→   FUSE_SYMLINK     ─────→  symlink()
.rename()           ─────→   FUSE_RENAME      ─────→  rename()
.setattr()          ─────→   FUSE_SETATTR     ─────→  chmod() / chown()
                                                       utimens() / truncate()

VFS file_operations          FUSE 커널 드라이버     우리의 MemoryFuse
─────────────────────        ─────────────────        ─────────────────
.read()             ─────→   FUSE_READ        ─────→  read()
.write()            ─────→   FUSE_WRITE       ─────→  write()
.readdir()          ─────→   FUSE_READDIR     ─────→  readdir()
.open()             ─────→   FUSE_OPEN        ─────→  open()
.release()          ─────→   FUSE_RELEASE     ─────→  (FuseStubFS 기본)
.statfs()           ─────→   FUSE_STATFS      ─────→  statfs()
```

**이제 이해됩니다**: jnr-fuse의 `FuseStubFS`가 제공하는 메서드 목록이
바로 VFS의 `inode_operations`와 `file_operations`를 Java로 옮긴 것입니다!

---

## 7. VFS가 해결하는 문제들

### 7.1 경로 → inode 변환 (Path Lookup)

모든 파일시스템이 공통으로 필요한 작업입니다.
VFS가 dcache를 이용해 캐싱하므로, 각 파일시스템 드라이버는 구현하지 않아도 됩니다.

### 7.2 페이지 캐시 (Page Cache)

파일 내용을 메모리에 캐싱합니다.
VFS가 관리하므로, 각 파일시스템 드라이버는 캐싱을 직접 구현하지 않아도 됩니다.

```bash
# 페이지 캐시 상태 확인
cat /proc/meminfo | grep -E "Cached|Buffers"
# Buffers:          120380 kB  ← 블록 장치 메타데이터 캐시
# Cached:          3241856 kB  ← 파일 내용 페이지 캐시
# SwapCached:            0 kB
```

### 7.3 파일 잠금 (File Locking)

`flock()`, `fcntl()` 등 파일 잠금 메커니즘을 VFS가 통합 관리합니다.

### 7.4 inotify / fanotify

파일 변경 알림 메커니즘도 VFS 레벨에서 구현됩니다.

```bash
# 파일 변경 감시 (inotify 기반)
inotifywait -m /tmp/test_dir &
touch /tmp/test_dir/newfile   # 이벤트 발생
```

---

## 8. VFS 인터페이스 직접 보기

Linux 커널 소스를 보지 않고도 VFS 인터페이스를 간접적으로 볼 수 있습니다:

```bash
# strace로 VFS 시스템 콜 추적
strace -e trace=file ls /tmp 2>&1 | head -20
# openat(AT_FDCWD, "/tmp", O_RDONLY|O_DIRECTORY|O_CLOEXEC) = 3
# getdents64(3, ...) = 280   ← readdir
# getdents64(3, ...) = 0     ← 끝

strace -e trace=file cat /etc/hostname 2>&1
# openat(AT_FDCWD, "/etc/hostname", O_RDONLY) = 3
# fstat(3, {...}) = 0         ← getattr
# read(3, "myhost\n", 131072) = 7
# read(3, "", 131072) = 0    ← EOF
# close(3) = 0

# 파일시스템 관련 커널 함수 호출 추적 (perf 사용, 고급)
# sudo perf trace -e 'fs:*' ls /tmp 2>&1 | head -20
```

---

## 9. VFS vs 실제 파일시스템 드라이버

```
                 VFS가 처리                    파일시스템 드라이버가 처리
─────────────────────────────────────────────────────────────────────────
• 경로 → inode 변환 (dcache 사용)    • 디스크에서 inode 읽기
• 페이지 캐시 관리                    • 데이터를 디스크 블록에 저장
• 파일 디스크립터 관리                • 저널링 (ext4, xfs)
• 권한 확인 (DAC)                     • 트랜잭션 관리
• 파일 잠금                           • RAID/압축/암호화 (btrfs)
• inotify/fanotify 알림              • 공간 할당 최적화
```

---

## 정리

```
┌─────────────────────────────────────────────────────────┐
│                    VFS 핵심 정리                         │
├─────────────────────────────────────────────────────────┤
│ • VFS = 커널 내 파일시스템 추상화 레이어                │
│ • 4 핵심 객체: superblock / inode / dentry / file       │
│ • superblock: 마운트된 파일시스템 하나                  │
│ • inode: 파일 메타데이터 (파일명 제외)                  │
│ • dentry: 경로 구성요소 + 캐시 (dcache)                 │
│ • file: 열린 파일 (프로세스별, f_pos 독립)              │
│ • fd(정수) → file → inode → 데이터                     │
│ • FUSE는 VFS의 file_operations/inode_operations 구현체  │
└─────────────────────────────────────────────────────────┘
```

## 다음 단계

→ **[07-read-syscall-trace.md](07-read-syscall-trace.md)**: `read()` 시스템 콜이 커널을 어떻게 지나가는지 단계별로 따라가기
