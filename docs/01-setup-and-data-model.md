# Step 1: 프로젝트 설정 및 데이터 모델

## 학습 목표

- FUSE(Filesystem in Userspace)가 무엇인지 이해한다
- POSIX 파일시스템의 핵심 개념(inode, stat, mode)을 이해한다
- 메모리 파일시스템의 자료구조를 설계한다

---

## FUSE란 무엇인가?

FUSE는 **사용자 공간(userspace)에서 파일시스템을 구현**할 수 있는 커널 모듈입니다.

### 전통적인 파일시스템 vs FUSE

```
[전통 파일시스템]
사용자 프로세스 → 시스템 콜 → 커널 VFS → 파일시스템 드라이버(커널 공간)

[FUSE 파일시스템]
사용자 프로세스 → 시스템 콜 → 커널 VFS → FUSE 드라이버 → /dev/fuse → 우리의 Java 프로그램
```

커널이 `/dev/fuse`라는 특수 장치를 통해 사용자 공간 프로그램과 통신합니다.
이로 인해 **커널 코드 작성 없이** 파일시스템을 구현할 수 있습니다.

### FUSE의 장단점

| 장점 | 단점 |
|------|------|
| 커널 지식 없이 파일시스템 구현 가능 | 커널 파일시스템보다 성능이 낮음 |
| 어떤 언어로도 구현 가능 | 커널↔사용자 공간 컨텍스트 스위칭 오버헤드 |
| 디버깅이 쉬움 | FUSE 모듈이 커널에 로드되어 있어야 함 |
| GDB, strace 등 일반 도구 사용 가능 | |

---

## POSIX 파일시스템 핵심 개념

### inode (Index Node)

inode는 파일시스템에서 **파일의 메타데이터**를 저장하는 자료구조입니다.

```
/home/honux/hello.txt
      ↓ 디렉토리 엔트리 (dentry): "hello.txt" → inode #42
      
inode #42:
  st_mode  = 0100644  (일반 파일, rw-r--r--)
  st_uid   = 1000     (소유자 UID)
  st_gid   = 1000     (소유자 GID)
  st_size  = 18       (파일 크기)
  st_mtime = 1720000000 (Unix timestamp)
  data ptr → [블록 주소들...]
```

**중요**: 파일명은 inode에 저장되지 않고, 디렉토리 엔트리에 저장됩니다.
그래서 하드링크로 같은 inode를 여러 이름으로 참조할 수 있습니다.

### stat 구조체

`stat()` 시스템 콜이 반환하는 구조체입니다. `ls -l`이 이 정보를 사용합니다.

```c
struct stat {
    ino_t    st_ino;    // inode 번호
    mode_t   st_mode;  // 파일 타입 + 권한
    nlink_t  st_nlink; // 하드링크 수
    uid_t    st_uid;   // 소유자 UID
    gid_t    st_gid;   // 소유자 GID
    off_t    st_size;  // 파일 크기
    time_t   st_atime; // 마지막 접근 시간
    time_t   st_mtime; // 마지막 수정 시간
    time_t   st_ctime; // 마지막 메타데이터 변경 시간
};
```

### mode 비트 구조

`st_mode`는 16비트 정수로, 파일 타입과 권한을 인코딩합니다:

```
비트:  15 14 13 12 | 11 10 9 | 8 7 6 | 5 4 3 | 2 1 0
역할:  [파일 타입  ] [setuid] [소유자] [그룹  ] [기타]

파일 타입 (상위 4비트, 8진수 앞 2자리):
  0100 = 일반 파일 (S_IFREG)
  0040 = 디렉토리  (S_IFDIR)
  0120 = 심볼릭 링크 (S_IFLNK)
  0060 = 블록 장치  (S_IFBLK)
  0020 = 문자 장치  (S_IFCHR)

권한 (하위 9비트):
  rwxrwxrwx
  ↑↑↑ 소유자
     ↑↑↑ 그룹
        ↑↑↑ 기타

예:
  0100644 = S_IFREG | rw-r--r--  (일반 파일)
  0040755 = S_IFDIR | rwxr-xr-x  (디렉토리)
```

### nlink (하드링크 수)

```
디렉토리의 nlink:
  /home/          nlink=3 (. + .. + user1/..)
  ├── user1/      nlink=2 (. + ..)
  └── .           (자기 자신)

일반 파일의 nlink:
  기본값 1, 하드링크 생성 시 증가
```

---

## 프로젝트 구조

```
java-fuse/
├── build.gradle                     # Gradle 빌드 설정
├── libs/
│   └── native/
│       └── libfuse.so.2             # libfuse2 (직접 추출)
└── src/main/java/kr/codesquad/fuse/
    ├── model/
    │   ├── MemoryNode.java          # inode 추상 클래스
    │   ├── MemoryFile.java          # 파일 구현
    │   └── MemoryDirectory.java     # 디렉토리 구현
    ├── MemoryFileSystem.java        # 파일시스템 트리 관리
    ├── MemoryFuse.java              # FUSE 연산 구현
    └── Main.java                    # 진입점
```

### 의존성

- **jnr-fuse 0.5.7**: Java Native Runtime 기반 FUSE 바인딩
  - JNR은 JNI(Java Native Interface)보다 사용하기 쉽고 성능이 좋은 네이티브 코드 호출 라이브러리
  - `FuseStubFS`를 상속해서 필요한 연산만 구현하면 됨
- **libfuse2**: 커널 FUSE 모듈과 통신하는 네이티브 라이브러리

---

## 클래스 설계

### MemoryNode (추상 클래스)

```
MemoryNode
  ├── inode: long         (고유 식별자)
  ├── mode: int           (파일 타입 + 권한)
  ├── uid/gid: int        (소유자)
  ├── atime/mtime/ctime: long  (타임스탬프)
  ├── isDirectory(): boolean
  ├── getNlink(): int
  └── getSize(): long
```

### MemoryFile extends MemoryNode

```
MemoryFile
  └── content: byte[]     (파일 내용)
      ├── read(offset, size): byte[]
      ├── write(data, offset): void
      └── truncate(size): void
```

### MemoryDirectory extends MemoryNode

```
MemoryDirectory
  └── children: Map<String, MemoryNode>  (이름 → 노드)
      ├── get(name): MemoryNode
      ├── put(name, node): void
      └── remove(name): MemoryNode
```

---

## 실습: 빌드 확인

```bash
# 컴파일
./gradlew compileJava

# 의존성 확인
./gradlew dependencies --configuration runtimeClasspath
```

---

## 다음 단계

Step 2에서는 실제로 파일시스템을 마운트하고 읽기 연산(getattr, readdir, read)을 구현합니다.
