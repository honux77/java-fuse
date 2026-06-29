package kr.codesquad.fuse.persistence;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.jsontype.impl.LaissezFaireSubTypeValidator;
import kr.codesquad.fuse.model.MemoryDirectory;
import kr.codesquad.fuse.model.MemoryFile;
import kr.codesquad.fuse.model.MemoryNode;
import kr.codesquad.fuse.model.MemorySymlink;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * 메모리 파일시스템을 JSON으로 직렬화/역직렬화합니다.
 *
 * 직렬화 전략:
 *   - 파일시스템 트리를 재귀적으로 순회
 *   - 각 노드를 type, mode, uid, gid, timestamps, (content/children) 로 표현
 *   - 파일 내용(bytes)은 Base64로 인코딩
 *
 * JSON 스냅샷 형식:
 * {
 *   "type": "directory",
 *   "mode": 16877,
 *   "children": {
 *     "hello.txt": {
 *       "type": "file",
 *       "mode": 33188,
 *       "content": "SGVsbG8sIEZVU0UgV29ybGQhCg=="
 *     }
 *   }
 * }
 */
public class FsSnapshot {

    private static final Logger log = LoggerFactory.getLogger(FsSnapshot.class);
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    /** 파일시스템 트리를 JSON 파일로 저장합니다 */
    public static void save(MemoryDirectory root, Path file) throws IOException {
        Map<String, Object> snapshot = serializeDir(root);
        MAPPER.writeValue(file.toFile(), snapshot);
        log.info("Snapshot saved to: {}", file);
    }

    /** JSON 파일에서 파일시스템 트리를 복원합니다 */
    @SuppressWarnings("unchecked")
    public static void load(MemoryDirectory root, Path file) throws IOException {
        if (!Files.exists(file)) {
            log.info("No snapshot file found at: {}, starting fresh", file);
            return;
        }
        Map<String, Object> snapshot = MAPPER.readValue(file.toFile(), Map.class);
        deserializeInto(root, snapshot);
        log.info("Snapshot loaded from: {}", file);
    }

    @SuppressWarnings("unchecked")
    private static void deserializeInto(MemoryDirectory dir, Map<String, Object> data) {
        Map<String, Object> children = (Map<String, Object>) data.get("children");
        if (children == null) return;

        applyMeta(dir, data);

        for (Map.Entry<String, Object> entry : children.entrySet()) {
            String name = entry.getKey();
            Map<String, Object> nodeData = (Map<String, Object>) entry.getValue();
            String type = (String) nodeData.get("type");

            if ("directory".equals(type)) {
                MemoryDirectory child = new MemoryDirectory((Integer) nodeData.get("mode"));
                deserializeInto(child, nodeData);
                dir.put(name, child);
            } else if ("file".equals(type)) {
                String b64 = (String) nodeData.get("content");
                byte[] content = b64 != null ? Base64.getDecoder().decode(b64) : new byte[0];
                MemoryFile file = new MemoryFile((Integer) nodeData.get("mode"), content);
                applyMeta(file, nodeData);
                dir.put(name, file);
            } else if ("symlink".equals(type)) {
                String target = (String) nodeData.get("target");
                MemorySymlink link = new MemorySymlink(target);
                applyMeta(link, nodeData);
                dir.put(name, link);
            }
        }
    }

    private static void applyMeta(MemoryNode node, Map<String, Object> data) {
        if (data.containsKey("uid")) node.setUid((Integer) data.get("uid"));
        if (data.containsKey("gid")) node.setGid((Integer) data.get("gid"));
        if (data.containsKey("atime") && data.containsKey("mtime")) {
            node.setTimes(
                ((Number) data.get("atime")).longValue(),
                ((Number) data.get("mtime")).longValue()
            );
        }
    }

    private static Map<String, Object> serializeDir(MemoryDirectory dir) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("type", "directory");
        result.put("mode", dir.getMode());
        result.put("uid", dir.getUid());
        result.put("gid", dir.getGid());
        result.put("atime", dir.getAtime());
        result.put("mtime", dir.getMtime());

        Map<String, Object> children = new LinkedHashMap<>();
        dir.getChildren().forEach((name, node) -> children.put(name, serializeNode(node)));
        result.put("children", children);
        return result;
    }

    private static Map<String, Object> serializeNode(MemoryNode node) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("uid", node.getUid());
        result.put("gid", node.getGid());
        result.put("atime", node.getAtime());
        result.put("mtime", node.getMtime());

        if (node instanceof MemoryDirectory dir) {
            result.put("type", "directory");
            result.put("mode", dir.getMode());
            Map<String, Object> children = new LinkedHashMap<>();
            dir.getChildren().forEach((name, child) -> children.put(name, serializeNode(child)));
            result.put("children", children);
        } else if (node instanceof MemoryFile file) {
            result.put("type", "file");
            result.put("mode", file.getMode());
            result.put("content", Base64.getEncoder().encodeToString(file.getContent()));
        } else if (node instanceof MemorySymlink link) {
            result.put("type", "symlink");
            result.put("mode", link.getMode());
            result.put("target", link.getTarget());
        }
        return result;
    }
}
