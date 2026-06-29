# read() 시스템 콜 따라가기

> 선행 지식: [05-linux-filesystem-structure.md](05-linux-filesystem-structure.md), [06-vfs-layer.md](06-vfs-layer.md)
>
> 이 문서는 `cat hello.txt`가 실행될 때 커널 내부에서 일어나는 일을
> 사용자 공간부터 FUSE 핸들러까지 단계별로 추적합니다.

---

## 전체 여정 지도

```
[사용자 공간]                  [커널 공간]                  [파일시스템]
                                                            (일반 또는 FUSE)
cat 프로그램
  │
  │ 1. C 라이브러리 호출
  │    fread() / read()
  ▼
glibc
  │ 2. 시스템 콜 발생
  │    syscall(SYS_read, fd, buf, count)
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━ 사용자/커널 경계 (ring 0/3)
  ▼
시스템 콜 진입점
  │ 3. 레지스터 저장, 컨텍스트 전환
  │    sys_read() → ksys_read()
  ▼
VFS
  │ 4. fd → file 객체 변환
  │    파일 종류에 맞는 read 함수 디스패치
  ▼
파일시스템 레이어   ┌────────────────┐   ┌────────────────┐
  │                 │  ext4/xfs 등   │   │  FUSE 드라이버  │
  │                 │  (디스크 읽기) │   │  (우리 앱 호출) │
  ▼                 └────────────────┘   └───────┬────────┘
                                                  │
                                    ━━━━━━━━━━━━━┿━━━━━━ 사용자/커널 경계
                                                  ▼
                                         우리의 MemoryFuse
                                         read() 메서드
```

---

## 1단계: cat 프로그램이 read() 를 호출

```c
// cat의 단순화된 내부 동작 (C 코드)
int main(int argc, char *argv[]) {
    int fd = open(argv[1], O_RDONLY);   // 파일 열기
    char buf[4096];
    ssize_t n;
    while ((n = read(fd, buf, sizeof(buf))) > 0) {  // 반복해서 읽기
        write(1, buf, n);  // stdout(fd=1)에 출력
    }
    close(fd);
}
```

```bash
# cat의 실제 시스템 콜 추적
strace cat /tmp/mnt/hello.txt 2>&1 | grep -E "open|read|write|close"
# openat(AT_FDCWD, "/tmp/mnt/hello.txt", O_RDONLY) = 3
# fstat(3, {st_mode=S_IFREG|0644, st_size=19, ...}) = 0
# read(3, "Hello, FUSE World!\n", 131072) = 19  ← 이게 핵심!
# write(1, "Hello, FUSE World!\n", 19) = 19
# read(3, "", 131072) = 0                       ← EOF
# close(3) = 0
```

---

## 2단계: 시스템 콜 발생

`read(fd, buf, count)`는 사용자 공간에서 커널로 넘어가는 경계입니다.

```
glibc의 read() 래퍼 (x86-64):
  1. rax 레지스터 = 0 (SYS_read의 번호)
  2. rdi = fd (첫 번째 인수)
  3. rsi = buf (두 번째 인수)
  4. rdx = count (세 번째 인수)
  5. syscall 명령어 실행 → CPU가 ring3(사용자)에서 ring0(커널)으로 전환
```

```
시스템 콜 번호 확인:
  cat /usr/include/x86_64-linux-gnu/asm/unistd_64.h | grep "read"
  # define __NR_read  0      ← read()는 0번
  # define __NR_write 1      ← write()는 1번
  # define __NR_open  2      ← open()은 2번

  또는:
  ausyscall --dump | grep "^0 "
```

**왜 시스템 콜이 필요한가?**

```
링 구조 (CPU 보호 레벨):
  Ring 0 (커널): 모든 하드웨어 접근 가능, 모든 명령 실행 가능
  Ring 3 (사용자): 제한된 접근만 허용

사용자 프로그램이 직접 디스크를 읽으면:
  → 다른 프로세스의 데이터를 읽을 수 있음 → 보안 문제
  → 잘못된 드라이버 코드가 시스템을 망가뜨릴 수 있음

시스템 콜로 커널에 요청하면:
  → 커널이 권한 확인 후 대신 수행
  → 안전하고 통제된 하드웨어 접근
```

---

## 3단계: 커널에서 sys_read() 실행

```c
// Linux 커널 fs/read_write.c (단순화)
SYSCALL_DEFINE3(read, unsigned int, fd, char __user *, buf, size_t, count)
{
    return ksys_read(fd, buf, count);
}

ssize_t ksys_read(unsigned int fd, char __user *buf, size_t count)
{
    // 1. fd 번호로 file 객체 가져오기
    struct fd f = fdget_pos(fd);
    if (!f.file)
        return -EBADF;  // 유효하지 않은 fd

    // 2. 파일 위치(offset) 가져오기
    loff_t pos, *ppos = file_ppos(f.file);
    if (ppos) {
        pos = *ppos;
        ppos = &pos;
    }

    // 3. VFS read 디스패치
    ret = vfs_read(f.file, buf, count, ppos);

    // 4. 파일 위치 업데이트
    if (ret >= 0 && ppos)
        f.file->f_pos = pos;

    fdput_pos(f);
    return ret;
}
```

---

## 4단계: VFS가 파일시스템 드라이버로 디스패치

```c
// Linux 커널 fs/read_write.c
ssize_t vfs_read(struct file *file, char __user *buf,
                 size_t count, loff_t *pos)
{
    ssize_t ret;

    // 1. 파일이 읽기 가능한지 확인
    if (!(file->f_mode & FMODE_READ))
        return -EBADF;

    // 2. 사용자가 제공한 buf 포인터가 유효한지 확인
    if (!access_ok(buf, count))
        return -EFAULT;

    // 3. 파일시스템이 read_iter를 구현했으면 사용
    if (file->f_op->read_iter)
        ret = new_sync_read(file, buf, count, pos);
    // 4. 아니면 기본 read 사용
    else if (file->f_op->read)
        ret = file->f_op->read(file, buf, count, pos);
    else
        return -EINVAL;

    // 5. 접근 시간(atime) 갱신 알림
    if (ret > 0)
        fsnotify_access(file);

    return ret;
}
```

**여기서 `file->f_op->read`가 분기점입니다**:
- ext4라면 → ext4의 read 함수로
- FUSE라면 → FUSE 드라이버의 read 함수로

---

## 5단계: FUSE 드라이버가 요청을 사용자 공간으로 전달

FUSE를 사용할 때의 특별한 경로:

```c
// FUSE 드라이버 (단순화)
static ssize_t fuse_file_read_iter(struct kiocb *iocb, struct iov_iter *to)
{
    // 1. FUSE 요청 구조체 생성
    struct fuse_read_in inarg = {
        .fh     = ff->fh,        // 파일 핸들
        .offset = pos,           // 읽을 위치
        .size   = count,         // 읽을 크기
    };

    // 2. 요청을 /dev/fuse 장치를 통해 사용자 공간으로 전달
    //    (이 때 커널 스레드는 응답이 올 때까지 블록됨)
    err = fuse_do_ioctl(fc, FUSE_READ, &inarg, ...);

    // 3. 사용자 공간(우리 Java 앱)이 응답하면 재개
    // 4. 데이터를 사용자 buf에 복사
    return copied;
}
```

```
/dev/fuse를 통한 통신:
                   [커널]                    [사용자 공간: MemoryFuse.java]
                     │
  FUSE_READ 요청 ──→ │──→ write to /dev/fuse
                     │                         │
                     │                    jnr-fuse가 읽음
                     │                         │
                     │                    read() 메서드 호출
                     │                    byte[] data = file.read(offset, size)
                     │                         │
                     │←── write to /dev/fuse ←─┘
  FUSE 드라이버 응답 처리
                     │
  데이터를 buf에 복사 →  사용자 프로세스(cat)
```

---

## 6단계: 우리의 Java read() 핸들러

```java
// MemoryFuse.java
@Override
public int read(String path, Pointer buf, @size_t long size,
                @off_t long offset, FuseFileInfo fi) {

    // 1. 경로로 파일 찾기
    MemoryNode node = fs.getNode(path);
    if (node == null) return -ErrorCodes.ENOENT();
    if (!(node instanceof MemoryFile file)) return -ErrorCodes.EISDIR();

    // 2. 파일 내용 읽기
    byte[] data = file.read(offset, (int) size);

    // 3. 커널 버퍼에 데이터 복사 (JNR이 네이티브 메모리 조작)
    buf.put(0, data, 0, data.length);

    // 4. 읽은 바이트 수 반환 (0이면 EOF, 음수면 에러)
    return data.length;
}
```

---

## 7단계: 데이터가 사용자 공간으로 돌아오기

```
커널이 read() 시스템 콜 완료 처리:

  1. FUSE 드라이버에서 받은 데이터를 사용자 buf에 복사
     copy_to_user(buf, kernel_buf, n)   ← 커널 → 사용자 메모리
  
  2. CPU가 ring0(커널) → ring3(사용자)로 전환
  
  3. read() 반환값(읽은 바이트 수) rax 레지스터에 저장
  
  4. cat 프로그램 재개
     n = read(fd, buf, sizeof(buf))  ← n = 19 받음
     write(1, buf, 19)               ← stdout에 출력
```

---

## 전체 흐름 한눈에 보기

```
cat hello.txt 실행
        │
        ▼
┌─────────────────┐
│   C 라이브러리   │  read(3, buf, 131072)
│   (glibc)       │
└────────┬────────┘
         │ syscall 명령어 (rax=0, rdi=3, ...)
━━━━━━━━━▼━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━ 사용자/커널 경계
         │
┌────────▼────────┐
│  sys_read()     │  fd 검증, fdget_pos()
│  ksys_read()    │
└────────┬────────┘
         │
┌────────▼────────┐
│   vfs_read()    │  권한 확인, file->f_op->read 호출
└────────┬────────┘
         │  (파일시스템에 따라 다른 경로)
    ┌────┴──────┐
    │           │
    ▼           ▼
┌───────┐  ┌──────────────┐
│ ext4  │  │ FUSE 드라이버 │   FUSE_READ 메시지 생성
│ xfs   │  │              │   /dev/fuse에 씀 → 블록
└───────┘  └──────┬───────┘
                  │
━━━━━━━━━━━━━━━━━━▼━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━ 사용자/커널 경계
                  │
         ┌────────▼────────┐
         │  jnr-fuse       │  /dev/fuse에서 읽기
         │  (네이티브 루프) │  요청 파싱
         └────────┬────────┘
                  │  Java 메서드 호출
         ┌────────▼────────┐
         │ MemoryFuse      │  fs.getNode(path)
         │ .read()         │  file.read(offset, size)
         └────────┬────────┘
                  │  byte[] data 반환
         ┌────────▼────────┐
         │  jnr-fuse       │  /dev/fuse에 응답 씀
         │  (네이티브 루프) │
         └────────┬────────┘
━━━━━━━━━━━━━━━━━━▼━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━ 사용자/커널 경계
                  │
         ┌────────▼────────┐
         │ FUSE 드라이버   │  응답 수신, 블록 해제
         │ (재개)          │  copy_to_user(buf, data, n)
         └────────┬────────┘
━━━━━━━━━━━━━━━━━━▼━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━ 사용자/커널 경계
                  │
         ┌────────▼────────┐
         │  cat 프로그램   │  n = 19 받음
         │  (재개)         │  write(1, "Hello, FUSE World!\n", 19)
         └─────────────────┘
```

---

## 실습: strace로 직접 추적하기

### 기본 추적

```bash
# 파일시스템 마운트
mkdir -p /tmp/mnt
./gradlew run --args="/tmp/mnt" &
sleep 6

# cat의 시스템 콜 추적
strace cat /tmp/mnt/hello.txt 2>&1

# 예상 출력:
# execve("/usr/bin/cat", ["cat", "/tmp/mnt/hello.txt"], ...) = 0
# ...
# openat(AT_FDCWD, "/tmp/mnt/hello.txt", O_RDONLY) = 3
# fstat(3, {st_mode=S_IFREG|0644, st_size=19, ...}) = 0
# fadvise64(3, 0, 0, POSIX_FADV_SEQUENTIAL) = 0
# mmap(NULL, 139264, ...) = 0x7f...
# read(3, "Hello, FUSE World!\n", 131072) = 19
# write(1, "Hello, FUSE World!\n", 19) = 19
# read(3, "", 131072) = 0
# munmap(0x7f..., 139264) = 0
# close(3) = 0
# close(1) = 0
# close(2) = 0
```

### 시스템 콜 통계

```bash
# 얼마나 많은 시스템 콜이 발생하는가?
strace -c cat /tmp/mnt/hello.txt 2>&1

# 예상 출력:
# % time     seconds  usecs/call     calls    errors syscall
# ------ ----------- ----------- --------- --------- --------
#  45.32    0.000321         107         3           read
#  23.15    0.000164          54         3           openat
#  ...
# Total calls: 약 30-50개
```

### 시간 측정

```bash
# 각 시스템 콜의 소요 시간 측정
strace -T cat /tmp/mnt/hello.txt 2>&1 | grep "read\|openat"
# openat(... "/tmp/mnt/hello.txt" ...) = 3 <0.005123>  ← 5ms (FUSE 오버헤드)
# read(3, "Hello, FUSE World!\n", ...) = 19 <0.002341>  ← 2ms

# 일반 파일과 비교
strace -T cat /etc/hostname 2>&1 | grep "read\|openat"
# openat(... "/etc/hostname" ...) = 3 <0.000123>  ← 0.1ms (ext4 + 캐시)
# read(3, "myhost\n", ...) = 7 <0.000012>          ← 0.01ms
```

---

## FUSE vs ext4: 왜 FUSE가 느린가?

```
ext4 read():
  사용자 공간 → 시스템 콜 → VFS → ext4 → 페이지 캐시 → 사용자 공간
  컨텍스트 스위치: 1번 (사용자 → 커널 → 사용자)

FUSE read():
  사용자 공간(cat) → 시스템 콜 → VFS → FUSE 드라이버 → /dev/fuse
  → 커널 스레드 블록 → 사용자 공간(MemoryFuse) → /dev/fuse
  → FUSE 드라이버 재개 → 사용자 공간(cat)
  컨텍스트 스위치: 4번 (cat→커널→FUSE앱→커널→cat)
```

오버헤드 요인:
1. 컨텍스트 스위치 4번 (ext4는 2번)
2. `/dev/fuse` 경유 데이터 복사 2번 추가
3. JVM 오버헤드 (GC, JIT 준비)

---

## 알아두면 좋은 시스템 콜들

| 시스템 콜 | 번호 | 설명 | FUSE 연산 |
|-----------|------|------|----------|
| `read` | 0 | 파일 읽기 | `read()` |
| `write` | 1 | 파일 쓰기 | `write()` |
| `open` / `openat` | 2 / 257 | 파일 열기 | `open()` + `create()` |
| `close` | 3 | 파일 닫기 | `release()` |
| `stat` / `fstat` | 4 / 5 | 파일 속성 조회 | `getattr()` |
| `lstat` | 6 | 링크 자체 속성 조회 | `getattr()` (링크용) |
| `getdents64` | 217 | 디렉토리 읽기 | `readdir()` |
| `mkdir` | 83 | 디렉토리 생성 | `mkdir()` |
| `rmdir` | 84 | 디렉토리 삭제 | `rmdir()` |
| `unlink` / `unlinkat` | 87 / 263 | 파일 삭제 | `unlink()` |
| `rename` / `renameat2` | 82 / 316 | 이름 변경 | `rename()` |
| `chmod` / `fchmod` | 90 / 91 | 권한 변경 | `chmod()` |
| `chown` | 92 | 소유자 변경 | `chown()` |
| `utimensat` | 280 | 시간 설정 | `utimens()` |
| `symlink` | 88 | 심볼릭 링크 생성 | `symlink()` |
| `readlink` | 89 | 링크 대상 읽기 | `readlink()` |
| `truncate` | 76 | 파일 크기 변경 | `truncate()` |
| `statfs` | 137 | 파일시스템 통계 | `statfs()` |

---

## 심화: read()가 블록되는 경우들

`read()` 시스템 콜이 즉시 반환하지 않는 경우:

```bash
# 1. 파이프에서 읽기 (데이터가 없으면 대기)
cat /dev/stdin    # 키보드 입력 대기

# 2. 소켓에서 읽기 (데이터가 없으면 대기)
# nc localhost 8080 (서버 응답 대기)

# 3. /dev/fuse에서 읽기 (FUSE 앱 응답 대기) ← 우리가 구현한 것!

# 4. 느린 디스크 I/O (HDD, 네트워크 스토리지)
# → 커널이 I/O 완료 인터럽트를 받을 때까지 프로세스 SLEEP 상태

# 프로세스 상태 확인
ps aux | grep cat
# D = uninterruptible sleep (I/O 대기 중)  ← 디스크 I/O 대기
# S = interruptible sleep (신호 받을 수 있음) ← 파이프/소켓 대기
# R = running 또는 runnable
```

---

## 정리

```
┌─────────────────────────────────────────────────────────┐
│              read() 시스템 콜 핵심 정리                  │
├─────────────────────────────────────────────────────────┤
│ 1. 사용자 공간의 read() = glibc 래퍼 → syscall 명령어  │
│ 2. 커널 진입: 레지스터로 인수 전달, ring3→ring0 전환    │
│ 3. ksys_read(): fd → file 객체 → vfs_read() 호출       │
│ 4. vfs_read(): file->f_op->read 로 파일시스템 디스패치  │
│ 5. FUSE: /dev/fuse를 통해 사용자 공간 앱에 위임         │
│6. MemoryFuse.read(): 메모리에서 데이터 읽어 반환        │
│ 7. copy_to_user(): 커널 → 사용자 buf 복사              │
│ 8. ring0→ring3 복귀, cat 프로그램 재개                  │
│                                                         │
│ FUSE는 read() 경로에서 사용자/커널 경계를 4번 넘음      │
│ (ext4는 2번) → FUSE가 느린 근본 이유                   │
└─────────────────────────────────────────────────────────┘
```

## 참고 자료

- [Linux 커널 소스 - fs/read_write.c](https://elixir.bootlin.com/linux/latest/source/fs/read_write.c)
- [Linux 커널 소스 - fs/fuse/](https://elixir.bootlin.com/linux/latest/source/fs/fuse)
- [Linux VFS 문서](https://www.kernel.org/doc/html/latest/filesystems/vfs.html)
- [The Linux Programming Interface (책)](https://man7.org/tlpi/) - Chapter 13, 14
- [Linux man pages: read(2)](https://man7.org/linux/man-pages/man2/read.2.html)
