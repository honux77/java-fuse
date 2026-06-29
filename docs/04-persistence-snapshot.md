# Step 4: 파일시스템 영속성 (JSON 스냅샷)

## 학습 목표

- 메모리 파일시스템을 디스크에 저장하는 방법을 이해한다
- 직렬화/역직렬화에서 트리 구조 처리 방법을 익힌다
- JVM shutdown hook으로 종료 시 저장하는 패턴을 배운다

---

## 왜 영속성이 필요한가?

메모리 파일시스템은 프로세스가 종료되면 모든 데이터가 사라집니다.
영속성(persistence)을 추가하면:

1. 마운트 해제 후 재마운트 시 이전 상태 복원
2. 파일시스템 내용을 백업
3. 파일시스템 상태를 디버깅 목적으로 검사

---

## 직렬화 전략

### 트리 → JSON

파일시스템 트리를 재귀적으로 순회하여 중첩 JSON 객체로 변환합니다:

```
MemoryDirectory (root)
├── hello.txt (MemoryFile)
└── docs/ (MemoryDirectory)
    └── readme.txt (MemoryFile)

↓ 직렬화

{
  "type": "directory",
  "mode": 16877,         ← 0040755 in decimal
  "children": {
    "hello.txt": {
      "type": "file",
      "mode": 33188,     ← 0100644 in decimal
      "content": "SGVsbG8..."  ← Base64 인코딩
    },
    "docs": {
      "type": "directory",
      "children": { ... }
    }
  }
}
```

### 파일 내용의 Base64 인코딩

파일 내용은 임의의 바이너리 데이터일 수 있으므로 Base64로 인코딩합니다:

```java
// 직렬화: byte[] → Base64 문자열
result.put("content", Base64.getEncoder().encodeToString(file.getContent()));

// 역직렬화: Base64 문자열 → byte[]
byte[] content = Base64.getDecoder().decode(b64);
```

Base64 인코딩은 3바이트당 4문자를 사용하므로 약 33% 크기가 증가합니다.
텍스트 파일이 대부분인 경우 압축을 추가하면 크기를 줄일 수 있습니다.

### 다형성(Polymorphism) 처리

`MemoryNode`의 세 가지 구체 타입을 JSON으로 구분하기 위해
`"type"` 필드를 명시적으로 포함합니다:

```java
if (node instanceof MemoryDirectory dir) {
    result.put("type", "directory");
    // ...
} else if (node instanceof MemoryFile file) {
    result.put("type", "file");
    // ...
} else if (node instanceof MemorySymlink link) {
    result.put("type", "symlink");
    result.put("target", link.getTarget());
}
```

Java 16+의 `instanceof` 패턴 매칭을 활용합니다.

---

## Shutdown Hook

JVM이 종료될 때 자동으로 스냅샷을 저장합니다:

```java
Runtime.getRuntime().addShutdownHook(new Thread(() -> {
    FsSnapshot.save(memoryFs.getRoot(), snapshotFile);
}, "snapshot-saver"));
```

Shutdown hook은 다음 상황에서 실행됩니다:
- 정상 종료 (`System.exit()`)
- Ctrl+C (SIGINT)
- `fusermount -u` 후 프로세스 종료

**주의**: `kill -9` (SIGKILL)에서는 실행되지 않습니다.

---

## 사용법

```bash
# 스냅샷 없이 시작 (기존 방식)
./gradlew run --args="/tmp/mnt"

# 스냅샷 파일 지정 (복원 + 자동 저장)
./gradlew run --args="/tmp/mnt /tmp/fs.json"

# 내용 만들기
echo "Hello" > /tmp/mnt/test.txt
mkdir /tmp/mnt/mydir

# 마운트 해제 (→ 자동으로 /tmp/fs.json 저장)
fusermount -u /tmp/mnt

# 스냅샷 내용 확인
cat /tmp/fs.json

# 다시 마운트하면 이전 상태 복원
./gradlew run --args="/tmp/mnt /tmp/fs.json"
ls /tmp/mnt   # test.txt, mydir 복원됨!
```

---

## JSON 스냅샷 예시

```json
{
  "type" : "directory",
  "mode" : 16877,
  "uid" : 0,
  "gid" : 0,
  "children" : {
    "hello.txt" : {
      "type" : "file",
      "mode" : 33188,
      "content" : "SGVsbG8sIEZVU0UgV29ybGQhCg=="
    },
    "docs" : {
      "type" : "directory",
      "mode" : 16877,
      "children" : {
        "readme.txt" : {
          "type" : "file",
          "mode" : 33188,
          "content" : "VGhpcyBpcyBhbiBpbi1tZW1vcnk..."
        }
      }
    }
  }
}
```

mode 값 해석:
- `16877` = `0040755` (8진수) = S_IFDIR | rwxr-xr-x
- `33188` = `0100644` (8진수) = S_IFREG | rw-r--r--

---

## 확장 아이디어

1. **압축**: `GZIPOutputStream`으로 스냅샷을 압축 저장
2. **자동 백업**: 일정 시간마다 스냅샷 저장 (ScheduledExecutorService 활용)
3. **증분 저장**: 변경된 노드만 저장
4. **WAL(Write-Ahead Log)**: 변경 사항을 로그에 먼저 기록 → 장애 복구 가능

---

## 다음 단계

Step 5에서는 파일시스템 연산의 성능을 측정하고 최적화를 학습합니다.
