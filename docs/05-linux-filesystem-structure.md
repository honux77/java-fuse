# 리눅스 파일시스템 구조

> 대상 독자: 리눅스 파일시스템을 처음 공부하는 개발자
> 선행 지식: 기본적인 리눅스 명령어 사용 경험

---

## 1. "파일시스템"이란 무엇인가?

"파일시스템"이라는 단어는 문맥에 따라 세 가지 의미로 쓰입니다.

| 의미 | 예시 | 설명 |
|------|------|------|
| 디렉토리 트리 구조 | `/usr/bin/ls` 같은 경로 체계 | 사용자가 경험하는 계층 구조 |
| 파일시스템 타입 | ext4, xfs, btrfs, NTFS | 데이터를 디스크에 저장하는 형식 |
| 마운트된 파티션 | `df -h` 출력 한 줄 | 특정 장치가 특정 경로에 연결된 것 |

이 문서는 세 가지 의미를 모두 다룹니다.

---

## 2. 리눅스 디렉토리 트리

리눅스는 **단일 루트(`/`)에서 시작하는 트리 구조**를 사용합니다.
Windows의 `C:\`, `D:\` 같은 드라이브 문자 개념이 없습니다.

```
/                           ← 루트 (everything starts here)
├── bin/                    ← 필수 실행 파일 (ls, cp, mv, ...)
├── boot/                   ← 부트로더, 커널 이미지 (vmlinuz)
├── dev/                    ← 장치 파일 (/dev/sda, /dev/null, ...)
├── etc/                    ← 시스템 설정 파일 (hosts, fstab, ...)
├── home/                   ← 사용자 홈 디렉토리
│   └── honux/              ← 특정 사용자의 홈
├── lib/                    ← 공유 라이브러리 (.so 파일)
├── proc/                   ← 커널/프로세스 정보 (가상 파일시스템)
├── sys/                    ← 하드웨어/커널 정보 (가상 파일시스템)
├── tmp/                    ← 임시 파일 (재시작 시 삭제)
├── usr/                    ← 사용자 프로그램
│   ├── bin/                ← 일반 실행 파일 (git, python, ...)
│   ├── lib/                ← 라이브러리
│   └── share/              ← 아키텍처 독립 데이터 (문서, 아이콘, ...)
└── var/                    ← 가변 데이터 (로그, 캐시, 데이터베이스)
    ├── log/                ← 시스템 로그
    └── tmp/                ← 재시작 후에도 유지되는 임시 파일
```

### FHS (Filesystem Hierarchy Standard)

이 구조는 임의로 정한 것이 아니라 [FHS](https://refspecs.linuxfoundation.org/FHS_3.0/fhs-3.0.html)라는
표준으로 정의되어 있습니다. 대부분의 리눅스 배포판이 이 표준을 따릅니다.

---

## 3. 파일의 정체: inode

파일은 두 부분으로 이루어집니다:

```
이름 (디렉토리 엔트리)          inode (메타데이터 + 데이터 위치)
"hello.txt"          ────→     inode #4823
                                 mode:  0100644
                                 uid:   1000
                                 size:  42 bytes
                                 mtime: 2026-06-30
                                 blocks: [→ block 1247, block 1248]
                                          ↓              ↓
                                       [데이터]        [데이터]
```

**핵심 포인트**: 파일명은 inode에 저장되지 않습니다.
파일명은 디렉토리라는 특수 파일 안에 `"이름 → inode 번호"` 형태로 저장됩니다.

```bash
# inode 번호 확인
ls -i /etc/hostname
# 출력 예: 1572870 /etc/hostname

# 파일의 상세 메타데이터 확인
stat /etc/hostname
# File: /etc/hostname
# Size: 8          Blocks: 8    IO Block: 4096  regular file
# Device: 8,1      Inode: 1572870  Links: 1
# Access: (0644/-rw-r--r--)  Uid: (0/root)  Gid: (0/root)
```

### 이것이 의미하는 것들

**하드링크**: 같은 inode를 가리키는 여러 이름

```bash
ln hello.txt hello2.txt    # 새 이름, 같은 inode
ls -i hello.txt hello2.txt
# 4823 hello.txt
# 4823 hello2.txt    ← 같은 inode 번호!

rm hello.txt               # "hello.txt"라는 이름 제거 (inode는 남음)
cat hello2.txt             # 여전히 읽힘! (inode가 살아있으므로)
rm hello2.txt              # 이제 inode의 nlink=0 → 실제 삭제
```

**파일 이동은 거의 공짜**: 같은 파일시스템 내에서 `mv`는 inode를 복사하지 않고
디렉토리 엔트리만 수정합니다.

```bash
# 같은 파티션 내 이동 → O(1) (파일 크기와 무관)
mv /home/honux/huge_file.dat /home/honux/archive/

# 다른 파티션 간 이동 → O(n) (실제 데이터 복사 필요)
mv /home/honux/file.dat /tmp/
```

---

## 4. 디렉토리는 특수한 파일이다

디렉토리는 "이름 → inode 번호" 매핑 테이블을 내용으로 가진 특수 파일입니다.

```
/home/honux/ 디렉토리의 실제 내용 (개념적 표현):

+--------------------+----------+
| 파일명             | inode 번호|
+--------------------+----------+
| .                  | 58391    | ← 자기 자신
| ..                 | 58388    | ← 부모 디렉토리
| .bashrc            | 58392    |
| .ssh/              | 58401    |
| projects/          | 58410    |
+--------------------+----------+
```

```bash
# 디렉토리도 파일임을 확인
file /home/honux
# /home/honux: directory

# 디렉토리 자체의 크기 (내용물 크기 아님)
ls -la /home/ | grep honux
# drwxr-xr-x 15 honux honux 4096 Jun 30 ...
#                             ↑
#             디렉토리 블록 크기 (보통 4096 = 1 블록)
```

---

## 5. 파일 타입

리눅스에는 7가지 파일 타입이 있습니다. `ls -la`의 첫 번째 문자로 구분합니다:

```
-  일반 파일     (-rw-r--r--) /etc/hostname
d  디렉토리      (drwxr-xr-x) /home/honux
l  심볼릭 링크   (lrwxrwxrwx) /usr/bin/python -> python3
c  문자 장치     (crw-rw-rw-) /dev/null, /dev/tty
b  블록 장치     (brw-rw----) /dev/sda
p  파이프        (prw-r--r--) mkfifo로 생성
s  소켓          (srwxrwxrwx) /run/docker.sock
```

```bash
# 각 타입 확인
ls -la /dev/null    # 문자 장치
ls -la /dev/sda     # 블록 장치 (없을 수도 있음)
ls -la /run/docker.sock  # 소켓 (Docker 설치 시)

# 파이프 직접 만들기
mkfifo /tmp/my_pipe
ls -la /tmp/my_pipe    # prw-r--r-- 1 honux honux 0 ...
```

---

## 6. 마운트: 트리에 파일시스템 붙이기

리눅스는 여러 파티션/장치를 단일 트리에 연결합니다. 이것을 **마운트**라고 합니다.

```
물리적 구조:                    논리적 트리:

[SSD /dev/sda1]                /
  └── (ext4)                   ├── bin/
                                ├── home/     ← /dev/sda1 (ext4)
[SSD /dev/sda2]                │   └── honux/
  └── (ext4)                   ├── boot/
                                ├── proc/     ← procfs (가상)
[RAM]                          ├── sys/      ← sysfs (가상)
  └── (tmpfs)                  └── tmp/      ← tmpfs (RAM)

마운트 = 특정 경로에 파일시스템을 연결하는 것
```

```bash
# 현재 마운트 상태 확인
mount | head -10
# sysfs on /sys type sysfs (rw,nosuid,nodev,noexec,relatime)
# proc on /proc type proc (rw,nosuid,nodev,noexec,relatime)
# /dev/sda1 on / type ext4 (rw,relatime,errors=remount-ro)

# 또는 df -h로 더 읽기 쉽게
df -h
# Filesystem      Size  Used Avail Use% Mounted on
# /dev/sda1        50G   12G   36G  25% /
# tmpfs           3.9G     0  3.9G   0% /tmp

# /proc/mounts도 동일한 정보 (커널 직접)
cat /proc/mounts | head -5
```

### fstab: 부팅 시 자동 마운트

`/etc/fstab`에 마운트 설정을 저장하면 부팅 시 자동으로 마운트됩니다:

```
# /etc/fstab
# 장치              마운트 경로  타입    옵션            dump fsck
UUID=a1b2c3d4-...   /           ext4    errors=remount-ro 0    1
UUID=e5f6a7b8-...   /boot       ext4    defaults          0    2
UUID=c9d0e1f2-...   /home       ext4    defaults          0    2
tmpfs               /tmp        tmpfs   defaults          0    0
```

---

## 7. 주요 파일시스템 타입

### 디스크 파일시스템

| 타입 | 특징 | 주요 사용 |
|------|------|----------|
| **ext4** | 리눅스 표준, 안정적 | 대부분의 리눅스 시스템 |
| **xfs** | 대용량 파일 성능 우수 | 서버, Red Hat 기본 |
| **btrfs** | CoW, 스냅샷, RAID 내장 | 고급 기능이 필요할 때 |
| **exFAT** | USB 드라이브 호환성 | USB, SD카드 (Windows/Mac 호환) |
| **NTFS** | Windows 파일시스템 | Windows 파티션 접근 |

### 가상 파일시스템 (실제 저장 없음)

| 타입 | 마운트 경로 | 내용 |
|------|------------|------|
| **proc** | `/proc` | 프로세스 정보, 커널 파라미터 |
| **sysfs** | `/sys` | 하드웨어, 드라이버 정보 |
| **tmpfs** | `/tmp`, `/run` | RAM 기반 임시 저장 |
| **devtmpfs** | `/dev` | 장치 파일 |
| **FUSE** | 사용자 지정 | 우리가 구현한 것! |

```bash
# /proc 탐험
cat /proc/cpuinfo | head -20      # CPU 정보
cat /proc/meminfo | head -10      # 메모리 정보
cat /proc/$$/status | head -10   # 현재 셸 프로세스 정보
ls /proc/$$                       # 현재 프로세스의 상세 정보
cat /proc/$$/maps | head -5       # 메모리 맵

# /sys 탐험
cat /sys/class/net/lo/address     # 루프백 인터페이스 MAC 주소
ls /sys/block/                    # 블록 장치 목록
```

---

## 8. 블록 장치와 데이터 저장

디스크 파일시스템은 실제로 어떻게 데이터를 저장할까요?

```
디스크 (예: ext4 파티션)
┌──────────────────────────────────────────────────────────────┐
│ 슈퍼블록  │ 블록 그룹 0          │ 블록 그룹 1          │ ...│
│ (파일시스 │ ┌──────────────────┐ │ ┌──────────────────┐ │    │
│  템 메타) │ │inode 테이블      │ │ │inode 테이블      │ │    │
│           │ │inode#1: ...      │ │ │inode#8193: ...   │ │    │
│           │ │inode#2: ...      │ │ │inode#8194: ...   │ │    │
│           │ ├──────────────────┤ │ └──────────────────┘ │    │
│           │ │데이터 블록들     │ │ │데이터 블록들     │ │    │
│           │ │[파일 내용]       │ │ │[파일 내용]       │ │    │
│           │ └──────────────────┘ │ └──────────────────┘ │    │
└──────────────────────────────────────────────────────────────┘

슈퍼블록: 파일시스템 전체 메타데이터
  - 총 inode 수, 빈 inode 수
  - 총 블록 수, 빈 블록 수
  - 블록 크기 (보통 4096 bytes)
  - 파일시스템 타입, UUID
```

```bash
# ext4 슈퍼블록 정보 확인 (root 필요 또는 읽기 권한)
sudo dumpe2fs /dev/sda1 2>/dev/null | head -30
# 또는
sudo tune2fs -l /dev/sda1 | head -20

# 파일시스템 사용 통계
df -i    # inode 사용 현황 (inode가 고갈되면 파일 생성 불가!)
```

---

## 9. 파일 읽기의 물리적 과정

`cat hello.txt`를 실행하면 디스크 수준에서 무슨 일이 일어날까요?

```
1. 커널이 "/hello.txt" 경로 파싱
2. 루트 디렉토리 inode 조회 (inode #2 = 루트)
3. 루트 디렉토리 데이터 블록 읽기
   → "hello.txt" 항목 찾기 → inode #4823
4. inode #4823 읽기
   → 파일 크기: 42 bytes
   → 데이터 블록 위치: [블록 #1247]
5. 블록 #1247 읽기 (4096 bytes)
6. 처음 42 bytes를 프로세스에 전달

실제 디스크 I/O: 최소 3번 (루트 inode + 루트 데이터 + 파일 inode + 파일 데이터)
캐시가 있으면: 0번 (이미 메모리에 있으면 디스크 접근 없음)
```

### 페이지 캐시 (Page Cache)

커널은 읽은 디스크 데이터를 **페이지 캐시**에 보관합니다.
같은 파일을 다시 읽으면 디스크 접근 없이 메모리에서 바로 가져옵니다.

```bash
# 페이지 캐시 확인
free -h
# 출력의 'buff/cache' 부분이 페이지 캐시

# 캐시 강제 삭제 (측정 목적)
sync && echo 3 | sudo tee /proc/sys/vm/drop_caches

# 처음 읽기 (느림 - 디스크 접근)
time cat /usr/share/doc/bash/changelog.gz > /dev/null

# 두 번째 읽기 (빠름 - 캐시 사용)
time cat /usr/share/doc/bash/changelog.gz > /dev/null
```

---

## 10. 실습: 파일시스템 직접 탐험

```bash
# ── 기본 탐험 ──────────────────────────────────────────

# 내 파일의 inode 번호
ls -i ~/  

# 특정 inode가 어떤 파일인지 찾기
find / -inum 1572870 2>/dev/null

# 파일시스템 타입 확인
stat -f /home
# 또는
df -T /home

# ── 링크 실험 ──────────────────────────────────────────

cd /tmp
echo "test content" > original.txt
ln original.txt hard_link.txt        # 하드링크
ln -s original.txt soft_link.txt     # 심볼릭 링크

ls -li *.txt
# 4823 -rw-r--r-- 2 honux honux 13 ... hard_link.txt   ← nlink=2
# 4823 -rw-r--r-- 2 honux honux 13 ... original.txt    ← 같은 inode!
# 4901 lrwxrwxrwx 1 honux honux 12 ... soft_link.txt -> original.txt

rm original.txt
cat hard_link.txt   # 읽힘 (inode 살아있음)
cat soft_link.txt   # 에러! (dangling symlink - 대상 없음)

# ── 가상 파일시스템 탐험 ────────────────────────────────

# 프로세스 정보 직접 읽기
cat /proc/$$/cmdline | tr '\0' ' '   # 현재 프로세스 명령어
ls -la /proc/$$/fd                    # 열린 파일 디스크립터
cat /proc/$$/net/dev                  # 네트워크 인터페이스 통계

# 커널 파라미터 조회/설정
cat /proc/sys/net/ipv4/ip_forward     # IP 포워딩 여부
cat /proc/sys/vm/swappiness           # 스왑 사용 경향 (기본 60)
```

---

## 정리

```
┌─────────────────────────────────────────────────────────┐
│                   리눅스 파일시스템 핵심                 │
├─────────────────────────────────────────────────────────┤
│ • 파일 = inode(메타데이터) + 데이터 블록                │
│ • 파일명은 디렉토리(특수 파일)에 저장됨                 │
│ • 단일 루트(/)에 다양한 파일시스템을 마운트             │
│ • 모든 것이 파일: 장치, 프로세스 정보, 소켓도 파일     │
│ • 커널 페이지 캐시가 반복 읽기를 빠르게 만듦           │
└─────────────────────────────────────────────────────────┘
```

## 다음 단계

→ **[06-vfs-layer.md](06-vfs-layer.md)**: VFS가 이 모든 파일시스템 타입을 어떻게 통합하는지
