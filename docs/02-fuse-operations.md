# Step 2: FUSE 연산 구현 및 마운트 테스트

## 학습 목표

- FUSE 연산(syscall 핸들러)이 어떻게 동작하는지 이해한다
- jnr-fuse의 `FuseStubFS`를 활용하는 방법을 익힌다
- 실제 마운트하고 shell 명령어로 파일시스템을 검증한다

---

## FUSE 연산 흐름

사용자가 `cat /tmp/mnt/hello.txt`를 실행하면:

```
[사용자 프로세스]
  cat /tmp/mnt/hello.txt
       ↓ open() 시스템 콜
[커널 VFS]
  경로 "/tmp/mnt/hello.txt" 해석
       ↓
[FUSE 커널 드라이버]
  FUSE_OPEN 요청을 /dev/fuse에 씀
       ↓
[우리의 Java 프로세스]
  MemoryFuse.open("/hello.txt") 호출
  → return 0 (성공)
       ↓
[커널 VFS]
  FUSE_READ 요청 전달
       ↓
[우리의 Java 프로세스]
  MemoryFuse.read("/hello.txt", buf, size, offset) 호출
  → buf에 "Hello, FUSE World!\n" 복사
  → return 19 (읽은 바이트 수)
       ↓
[cat 프로세스]
  출력: Hello, FUSE World!
```

---

## 구현한 FUSE 연산

### getattr (stat)

**호출 시점**: `ls`, `stat`, 거의 모든 파일 연산 전

```java
public int getattr(String path, FileStat stat) {
    MemoryNode node = fs.getNode(path);
    if (node == null) return -ErrorCodes.ENOENT();  // -2
    fillStat(stat, node);
    return 0;
}
```

`FileStat`은 C의 `struct stat`을 Java로 래핑한 클래스입니다.
FUSE가 가장 자주 호출하는 연산으로, 파일 존재 여부와 타입을 판단합니다.

### readdir (opendir + readdir)

**호출 시점**: `ls` 명령어, `find`, 파일 탐색기 등

```java
public int readdir(String path, Pointer buf, FuseFillDir filler,
                   long offset, FuseFileInfo fi) {
    MemoryDirectory dir = ...;
    filler.apply(buf, ".", null, 0);    // 필수: 현재 디렉토리
    filler.apply(buf, "..", null, 0);   // 필수: 부모 디렉토리
    dir.getChildren().forEach((name, _) -> filler.apply(buf, name, null, 0));
    return 0;
}
```

`filler` 함수는 커널 버퍼에 디렉토리 엔트리를 추가하는 콜백입니다.

### read

**호출 시점**: `cat`, `less`, `cp`, `vim` (읽기 모드) 등

```java
public int read(String path, Pointer buf, long size, long offset, FuseFileInfo fi) {
    byte[] data = file.read(offset, (int) size);
    buf.put(0, data, 0, data.length);
    return data.length;    // 실제로 읽은 바이트 수 반환 (중요!)
}
```

반드시 **실제로 읽은 바이트 수**를 반환해야 합니다.
EOF에 도달하면 요청한 size보다 작은 값을 반환합니다.

### write

**호출 시점**: `echo > file`, `cp`, `vim` (저장) 등

```java
public int write(String path, Pointer buf, long size, long offset, FuseFileInfo fi) {
    byte[] data = new byte[(int) size];
    buf.get(0, data, 0, (int) size);   // 커널 버퍼에서 데이터 복사
    file.write(data, offset);
    return (int) size;    // 쓴 바이트 수 반환
}
```

### create vs open

- **create**: 새 파일 생성 (`touch`, `> file`, `vim new_file`)
- **open**: 기존 파일 열기 (파일 존재 여부만 확인, 우리는 메모리에 다 있음)

### truncate

**호출 시점**: `echo "text" > existing_file` (덮어쓰기 전 크기를 0으로 초기화)

```java
public int truncate(String path, long size) {
    file.truncate(size);    // size=0이면 내용 전체 삭제
    return 0;
}
```

### statfs

**호출 시점**: `df`, 디스크 사용량 확인

```java
public int statfs(String path, Statvfs stbuf) {
    stbuf.f_bsize.set(4096);    // 블록 크기
    stbuf.f_blocks.set(262144); // 전체 블록 수 (가상)
    ...
}
```

---

## 에러 코드

FUSE 연산은 성공 시 `0`, 실패 시 **음수 POSIX errno**를 반환합니다.

| 코드 | 의미 | 사용 예 |
|------|------|---------|
| `ENOENT` (-2) | 파일 없음 | 존재하지 않는 경로 접근 |
| `ENOTDIR` (-20) | 디렉토리 아님 | 파일에 readdir 시도 |
| `EISDIR` (-21) | 디렉토리임 | 디렉토리에 read/write 시도 |
| `ENOTEMPTY` (-39) | 비어있지 않음 | 내용 있는 디렉토리 rmdir |
| `EEXIST` (-17) | 이미 존재함 | 기존 파일/디렉토리 create |

---

## 실습: 마운트하고 테스트

```bash
# 1. 마운트 포인트 생성 및 마운트
mkdir -p /tmp/mnt
./gradlew run --args="/tmp/mnt"

# (다른 터미널에서)

# 2. 디렉토리 구조 확인
ls -la /tmp/mnt
# 결과:
# drwxr-xr-x docs/
# -rw-r--r-- hello.txt

# 3. 파일 읽기
cat /tmp/mnt/hello.txt
# Hello, FUSE World!

# 4. 파일 쓰기
echo "test" > /tmp/mnt/new_file.txt
cat /tmp/mnt/new_file.txt
# test

# 5. 디렉토리 생성
mkdir /tmp/mnt/mydir
ls /tmp/mnt

# 6. 파일 이름 변경
mv /tmp/mnt/hello.txt /tmp/mnt/greet.txt

# 7. 파일 삭제
rm /tmp/mnt/new_file.txt

# 8. 디스크 사용량
df -h /tmp/mnt

# 9. 마운트 해제
fusermount -u /tmp/mnt
```

---

## jnr-fuse 구조 이해

```
FuseStubFS (jnr-fuse 제공)
  └── 모든 FUSE 연산을 -ENOSYS로 기본 구현
  
MemoryFuse extends FuseStubFS
  └── 필요한 연산만 오버라이드
      ├── getattr   ← ls, stat 지원
      ├── readdir   ← ls 지원
      ├── read      ← cat, cp 지원
      ├── write     ← echo, cp 지원
      ├── create    ← touch, > 지원
      ├── mkdir     ← mkdir 지원
      ├── unlink    ← rm 지원 (파일)
      ├── rmdir     ← rmdir 지원 (빈 디렉토리)
      ├── rename    ← mv 지원
      ├── truncate  ← 덮어쓰기 지원
      ├── open      ← 파일 존재 확인
      └── statfs    ← df 지원
```

---

## 다음 단계

Step 3에서는 권한(permission), 소유자(ownership), 심볼릭 링크 등 고급 POSIX 기능을 추가합니다.
