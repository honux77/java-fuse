# java-fuse: 메모리 파일시스템 학습 프로젝트

Java로 구현한 FUSE(Filesystem in Userspace) 기반 메모리 파일시스템입니다.
학습 목적으로 단계별 구현과 문서화에 초점을 맞췄습니다.

## 환경 요구사항

- Java 21+
- Linux (FUSE 지원 커널)
- `fuse` 패키지 (`fusermount` 명령어)

```bash
# FUSE 설치 확인
fusermount --version

# 커널 FUSE 모듈 확인
cat /proc/filesystems | grep fuse
```

## 빌드 및 실행

```bash
# 빌드
./gradlew build

# 마운트 (기본 - 재시작 시 초기화됨)
mkdir -p /tmp/mnt
./gradlew run --args="/tmp/mnt"

# 마운트 (스냅샷 지원 - 재시작 시 복원됨)
./gradlew run --args="/tmp/mnt /tmp/fs.json"

# 마운트 해제
fusermount -u /tmp/mnt
```

## 지원하는 연산

| 연산 | shell 명령 | 설명 |
|------|-----------|------|
| getattr | `ls -la`, `stat` | 파일/디렉토리 속성 조회 |
| readdir | `ls` | 디렉토리 내용 나열 |
| read | `cat`, `less` | 파일 읽기 |
| write | `echo > file` | 파일 쓰기 |
| create | `touch`, `>` | 파일 생성 |
| mkdir | `mkdir` | 디렉토리 생성 |
| unlink | `rm` | 파일 삭제 |
| rmdir | `rmdir` | 빈 디렉토리 삭제 |
| rename | `mv` | 이름 변경/이동 |
| truncate | 덮어쓰기 | 파일 크기 조절 |
| chmod | `chmod` | 권한 변경 |
| chown | `chown` | 소유자 변경 |
| utimens | `touch` | 타임스탬프 설정 |
| symlink | `ln -s` | 심볼릭 링크 생성 |
| readlink | `readlink` | 링크 대상 읽기 |
| statfs | `df` | 파일시스템 통계 |

## 프로젝트 구조

```
java-fuse/
├── docs/                              # 단계별 학습 문서
│   ├── 01-setup-and-data-model.md    # FUSE, inode, stat, mode 비트
│   ├── 02-fuse-operations.md         # FUSE 연산 흐름, 에러 코드
│   ├── 03-permissions-and-symlinks.md # 권한, 타임스탬프, 심볼릭 링크
│   └── 04-persistence-snapshot.md    # JSON 직렬화, shutdown hook
├── libs/native/
│   └── libfuse.so.2                  # libfuse2 (로컬 추출)
└── src/main/java/kr/codesquad/fuse/
    ├── model/
    │   ├── MemoryNode.java            # inode 추상 클래스
    │   ├── MemoryFile.java            # byte[] 기반 파일
    │   ├── MemoryDirectory.java       # Map 기반 디렉토리
    │   └── MemorySymlink.java         # 심볼릭 링크
    ├── persistence/
    │   └── FsSnapshot.java            # JSON 직렬화/역직렬화
    ├── MemoryFileSystem.java          # 파일시스템 트리 관리
    ├── MemoryFuse.java                # FUSE 연산 구현체
    └── Main.java                      # 진입점
```

## 단계별 학습 순서

1. **[Step 1](docs/01-setup-and-data-model.md)**: FUSE 개념, inode, stat 구조체, mode 비트
2. **[Step 2](docs/02-fuse-operations.md)**: FUSE 연산 흐름, 각 syscall 핸들러 구현
3. **[Step 3](docs/03-permissions-and-symlinks.md)**: chmod/chown, utimens, 심볼릭 링크
4. **[Step 4](docs/04-persistence-snapshot.md)**: JSON 스냅샷, Base64, shutdown hook

## 주요 의존성

- **[jnr-fuse 0.5.7](https://github.com/SerCeMan/jnr-fuse)**: Java FUSE 바인딩
  - JNR(Java Native Runtime)로 libfuse C 라이브러리 호출
  - `FuseStubFS`가 기본 구현 제공, 필요한 연산만 오버라이드
- **libfuse2**: 커널 FUSE 모듈과 통신하는 네이티브 라이브러리

## 추가 실습 아이디어

- 파일 내용에 암호화 적용 (AES-256)
- 특정 파일을 읽으면 동적으로 내용을 생성하는 "가상 파일" (예: `/time`, `/random`)
- 하드링크 지원 (`link` syscall)
- extended attributes (`getxattr`, `setxattr`)
- FUSE 성능 측정 (`fio` 벤치마크)
