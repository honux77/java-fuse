# Step 3: 권한, 타임스탬프, 심볼릭 링크

## 학습 목표

- POSIX 파일 권한(permission bits)의 구조를 이해한다
- chmod, chown, utimens의 내부 동작을 이해한다
- 심볼릭 링크(symlink)와 하드링크의 차이를 이해한다

---

## 파일 권한 (Permission Bits)

### mode 비트 상세 구조

```
  15  14  13  12  11  10   9   8   7   6   5   4   3   2   1   0
[ 파일 타입  4비트 ] [s] [s] [t] [r] [w] [x] [r] [w] [x] [r] [w] [x]
                   setuid  sticky  <-- 소유자 -->  <-- 그룹 -->  <-- 기타 -->

파일 타입 (비트 15-12):
  1000 = 일반 파일   (S_IFREG  = 0x8000)
  0100 = 디렉토리   (S_IFDIR  = 0x4000)
  1010 = 심볼릭 링크 (S_IFLNK  = 0xA000)
  0110 = 블록 장치   (S_IFBLK  = 0x6000)
  0010 = 문자 장치   (S_IFCHR  = 0x2000)
  0001 = 파이프      (S_IFIFO  = 0x1000)

특수 비트 (비트 11-9):
  setuid (bit 11): 실행 시 소유자 권한으로 실행 (예: /usr/bin/passwd)
  setgid (bit 10): 실행 시 그룹 권한으로 실행
  sticky (bit 9) : 디렉토리에서 소유자만 자기 파일 삭제 가능 (예: /tmp)

권한 비트 (비트 8-0):
  8 7 6 = r w x (소유자)
  5 4 3 = r w x (그룹)
  2 1 0 = r w x (기타)
```

### chmod 구현의 핵심

```java
public int chmod(String path, long mode) {
    int fileTypeBits = node.getMode() & 0170000;  // 파일 타입 비트 추출
    node.setMode(fileTypeBits | (int)(mode & 07777));  // 권한 비트 교체
    return 0;
}
```

왜 `0170000`으로 마스킹할까요?
- `chmod`는 권한만 변경하고 파일 타입은 건드리지 않아야 합니다
- `0170000` = `1111 000 000 000 000` (파일 타입 4비트만 추출)
- `07777`   = `0000 111 111 111 111` (권한 12비트만 추출)

```bash
# 실습
chmod 755 /tmp/mnt/hello.txt
ls -la /tmp/mnt/hello.txt
# -rwxr-xr-x  ← 755 권한 적용됨
```

---

## 타임스탬프 (utimens)

POSIX 파일에는 3가지 시간이 있습니다:

| 이름 | 의미 | 갱신 시점 |
|------|------|----------|
| `atime` | 마지막 접근 시간 | 파일 읽기, readdir |
| `mtime` | 마지막 수정 시간 | 파일 내용 변경 |
| `ctime` | 마지막 변경 시간 | mtime 변경, chmod, chown 등 메타데이터 변경 |

```java
public int utimens(String path, Timespec[] times) {
    if (times == null) {
        node.touchAtime();  // 현재 시간으로 설정
        node.touchMtime();
    } else {
        node.setTimes(times[0].tv_sec.longValue(),  // atime
                      times[1].tv_sec.longValue()); // mtime
    }
    return 0;
}
```

```bash
# touch: atime, mtime을 현재 시간으로 갱신
touch /tmp/mnt/hello.txt
stat /tmp/mnt/hello.txt | grep -E "Access:|Modify:|Change:"
```

---

## 심볼릭 링크 (Symlink)

### 하드링크 vs 심볼릭 링크

```
[하드링크]
file.txt ──────→ inode #42 ──→ 데이터
hardlink.txt ──→ inode #42 ──→ 데이터  (같은 inode!)

특징:
- 같은 inode를 가리킴 → nlink 증가
- 파일 삭제 시 nlink가 0이 되어야 실제 데이터 삭제
- 디렉토리에는 사용 불가 (순환 참조 위험)
- 다른 파일시스템 경계를 넘을 수 없음

[심볼릭 링크]
link.txt ──→ inode #99 (S_IFLNK) ──→ "hello.txt" (문자열)
                                           ↓ 링크 따라가기
hello.txt ──→ inode #42 ──→ 데이터

특징:
- 별도의 inode를 가짐
- 대상 경로 문자열을 저장
- 디렉토리에도 사용 가능
- 다른 파일시스템 경계를 넘을 수 있음
- 대상이 없어도 링크 자체는 존재 (dangling symlink)
```

### symlink 구현

```java
// MemorySymlink: 대상 경로 문자열만 저장
public class MemorySymlink extends MemoryNode {
    public static final int DEFAULT_MODE = 0120777;  // S_IFLNK | 0777
    private String target;  // 가리키는 경로
    
    @Override
    public long getSize() {
        return target.length();  // 경로 문자열 길이가 파일 크기
    }
}
```

```java
// FUSE readlink: 링크 대상을 buf에 씀
public int readlink(String path, Pointer buf, long size) {
    MemorySymlink link = ...;
    byte[] target = link.getTarget().getBytes();
    buf.put(0, target, 0, len);
    buf.putByte(len, (byte) 0);  // null terminator 필수!
    return 0;
}
```

```bash
# 실습
ln -s hello.txt /tmp/mnt/link_to_hello    # symlink 생성
ls -la /tmp/mnt/                           # lrwxrwxrwx ... link_to_hello -> hello.txt
cat /tmp/mnt/link_to_hello                 # Hello, FUSE World! (링크 따라감)
readlink /tmp/mnt/link_to_hello            # hello.txt (링크 자체 읽기)
```

### lstat vs stat

```bash
stat /tmp/mnt/link_to_hello    # 링크를 따라가 hello.txt의 stat 반환
lstat /tmp/mnt/link_to_hello   # 링크 자체의 stat 반환 (S_IFLNK)
```

FUSE에서 `getattr`는 항상 링크를 따라가는 방식으로 호출됩니다.
(lstat에 해당하는 것은 FUSE 내부에서 처리)

---

## 구현 요약

| 연산 | syscall | shell 명령 |
|------|---------|-----------|
| chmod | `chmod(2)` | `chmod 755 file` |
| chown | `chown(2)` | `chown user file` |
| utimens | `utimensat(2)` | `touch file` |
| symlink | `symlink(2)` | `ln -s target link` |
| readlink | `readlink(2)` | `readlink link` |

---

## 다음 단계

Step 4에서는 파일시스템 상태를 보존하는 영속성(persistence)과 스냅샷 기능을 추가합니다.
