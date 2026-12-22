package com.richard.fyoung.customerwork.core.memory;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customerwork.core.constant.AgentFileNames;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.infra.config.RuntimeWorkDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Harness 分层记忆同步：权威存储（{@link HarnessMemoryStore}）与框架工作副本之间的双向同步，
 * 归属单位是<b>记忆主体</b>（{@link MemorySubjectKey}），与长期记忆 L2 / L3 同一口径。
 *
 * <p><b>每个主体一个独立工作区</b>：框架按 {@code RuntimeContext} 的 userId 分目录，而客服链路的 userId
 * 是租户（或会话号里客户端可控的前缀），不是已验签的用户。共用一个工作区时，同租户的所有用户会读写同一份
 * {@code MEMORY.md}。因此工作区与存储键都取自主体，不取自会话号。</p>
 *
 * <p><b>同步的是整组记忆文件</b>：框架每轮先把要点写进 {@code memory/日期.md}，隔一段时间（默认 30 分钟）
 * 才合并进 {@code MEMORY.md}。只存后者的话，合并之前实例重建，这段对话的记忆就丢了。</p>
 *
 * <p>框架没有"记忆已更新"的回调，写入又发生在答复之后的后台任务里，所以由调用方在每轮开始前、结束后
 * 与实例释放时各触发一次 {@link #sync}。它不抛异常（同步失败不该打断对话），失败只记 error。</p>
 * @author owlzhangfq@gmail.com
 */
@Service
public class HarnessMemorySyncService {

    private static final Logger log = LoggerFactory.getLogger(HarnessMemorySyncService.class);

    /** 主体工作区的父目录名。 */
    private static final String SUBJECTS_DIR = "memory-subjects";
    /** 框架存放按日要点的目录名，与 {@code WorkspaceManager#getMemoryDir} 一致。 */
    private static final String LEDGER_DIR = "memory";
    /** 上一次同步内容的指纹，用来区分"本地有新内容"与"别的副本更新过"。 */
    private static final String MARKER_FILE = ".synced";
    /** 运维可能放在公共工作区里的共享文件，主体工作区要能继续读到。 */
    private static final List<String> SHARED_ENTRIES = List.of("AGENTS.md", "KNOWLEDGE.md", "knowledge", "skills",
        "subagents");
    private static final int LOCK_STRIPES = 64;
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<TreeMap<String, String>> BUNDLE_TYPE = new TypeReference<>() { };

    private final HarnessMemoryStore memoryStore;
    private final CustomerWorkProperties properties;
    /** 同一主体的多个会话会并发同步同一个目录，按主体分段加锁。 */
    private final Object[] locks = Stream.generate(Object::new).limit(LOCK_STRIPES).toArray();

    public HarnessMemorySyncService(HarnessMemoryStore memoryStore, CustomerWorkProperties properties) {
        this.memoryStore = memoryStore;
        this.properties = properties;
    }

    /** 主体的独立工作区。目录名取主体摘要，不含真实用户标识。 */
    public Path workspaceOf(MemorySubjectKey subject) {
        return baseWorkspace().resolve(SUBJECTS_DIR).resolve(sha256(subject.scopeId()));
    }

    /** 准备主体工作区：建目录，并把公共工作区里的共享文件链接进来。 */
    public Path prepareWorkspace(MemorySubjectKey subject) {
        Path workspace = workspaceOf(subject);
        try {
            Files.createDirectories(workspace);
            for (String name : sharedEntries()) {
                Path shared = baseWorkspace().resolve(name);
                Path link = workspace.resolve(name);
                if (Files.exists(shared) && Files.notExists(link)) {
                    Files.createDirectories(link.getParent());
                    Files.createSymbolicLink(link, shared.toAbsolutePath());
                }
            }
        } catch (IOException e) {
            log.error("prepare harness memory workspace failed, code={}, scopeId={}",
                "HARNESS-MEMORY-WORKSPACE-FAIL", subject.scopeId(), e);
        }
        return workspace;
    }

    /**
     * 双向同步一次。
     *
     * <ul>
     *   <li>本地自上次同步后有变化：回写权威存储（同一主体多处并发时后写覆盖）；</li>
     *   <li>本地没变而权威侧不同：用权威侧覆盖本地，换机、重启与其它副本的更新由此生效；</li>
     *   <li>同步过、但权威侧已不存在：说明记忆在别处被清除，本地一并删除，不能再写回去。</li>
     * </ul>
     */
    public void sync(MemorySubjectKey subject) {
        String scopeId = subject.scopeId();
        synchronized (lockOf(scopeId)) {
            try {
                Path workspace = workspaceOf(subject);
                Map<String, String> local = readLocal(workspace);
                Optional<Map<String, String>> stored = loadStored(scopeId);
                String synced = readMarker(workspace);

                if (stored.isEmpty() && synced != null) {
                    replaceLocal(workspace, Map.of());
                    Files.deleteIfExists(workspace.resolve(MARKER_FILE));
                    return;
                }
                boolean localChanged = !local.isEmpty()
                    && (synced == null ? stored.isEmpty() : !fingerprint(local).equals(synced));
                if (localChanged) {
                    memoryStore.save(scopeId, MAPPER.writeValueAsString(local));
                    writeMarker(workspace, local);
                } else if (stored.isPresent() && !stored.get().equals(local)) {
                    replaceLocal(workspace, stored.get());
                    writeMarker(workspace, stored.get());
                }
            } catch (Exception e) {
                log.error("sync harness memory failed, code={}, scopeId={}", "HARNESS-MEMORY-SYNC-FAIL", scopeId, e);
            }
        }
    }

    /** 只清除本机工作副本：主体已撤回授权时，把后台任务可能又写出来的文件删掉。 */
    public void discardLocal(MemorySubjectKey subject) {
        synchronized (lockOf(subject.scopeId())) {
            try {
                FileSystemUtils.deleteRecursively(workspaceOf(subject));
            } catch (IOException e) {
                log.error("discard harness memory workspace failed, code={}, scopeId={}",
                    "HARNESS-MEMORY-DISCARD-FAIL", subject.scopeId(), e);
            }
        }
    }

    /** 隐私擦除：权威存储与本机工作副本一并删除。存储删除失败必须抛出，不能假装已删除。 */
    public void erase(MemorySubjectKey subject) {
        memoryStore.delete(subject.scopeId());
        discardLocal(subject);
    }

    /** 主体本人查看：整理后的记忆在前，尚未合并的按日要点在后；没有记忆时返回空串。读取失败照常抛出。 */
    public String view(MemorySubjectKey subject) {
        try {
            Map<String, String> bundle = loadStored(subject.scopeId()).orElse(Map.of());
            return bundle.entrySet().stream()
                .filter(entry -> entry.getKey().endsWith(".md") && !entry.getValue().isBlank())
                .sorted(Comparator.comparing((Map.Entry<String, String> entry) ->
                    !entry.getKey().endsWith(AgentFileNames.MEMORY_MD)).thenComparing(Map.Entry::getKey))
                .map(entry -> entry.getValue().strip())
                .collect(Collectors.joining("\n\n"));
        } catch (IOException e) {
            throw new IllegalStateException("harness memory content is not readable", e);
        }
    }

    private List<String> sharedEntries() {
        String additional = properties.getHarness().getAdditionalContextFile();
        if (additional == null || additional.isBlank() || Path.of(additional).isAbsolute()) {
            return SHARED_ENTRIES;
        }
        return Stream.concat(SHARED_ENTRIES.stream(), Stream.of(additional.trim())).toList();
    }

    private Path baseWorkspace() {
        String dir = properties.getHarness().getWorkspaceDir();
        return Path.of(dir == null || dir.isBlank() ? RuntimeWorkDir.of("workspace") : dir);
    }

    private Optional<Map<String, String>> loadStored(String scopeId) throws IOException {
        Optional<String> content = memoryStore.load(scopeId);
        return content.isEmpty() ? Optional.empty() : Optional.of(MAPPER.readValue(content.get(), BUNDLE_TYPE));
    }

    /** 相对路径 → 内容。不跟随符号链接，共享文件不会被当成记忆存走。 */
    private Map<String, String> readLocal(Path workspace) throws IOException {
        Map<String, String> files = new TreeMap<>();
        if (!Files.isDirectory(workspace)) {
            return files;
        }
        try (Stream<Path> paths = Files.walk(workspace)) {
            for (Path file : paths.filter(Files::isRegularFile).toList()) {
                Path relative = workspace.relativize(file);
                if (isMemoryFile(relative)) {
                    files.put(relative.toString().replace('\\', '/'), Files.readString(file, StandardCharsets.UTF_8));
                }
            }
        }
        return files;
    }

    /** {@code [命名空间/]MEMORY.md} 与 {@code [命名空间/]memory/*}；归档子目录、会话日志、计划文件等不同步。 */
    private static boolean isMemoryFile(Path relative) {
        Path parent = relative.getParent();
        String fileName = relative.getFileName().toString();
        if (AgentFileNames.MEMORY_MD.equals(fileName)) {
            return parent == null || parent.getNameCount() == 1;
        }
        return parent != null && parent.getNameCount() <= 2 && !fileName.endsWith(".lock")
            && LEDGER_DIR.equals(parent.getFileName().toString());
    }

    private void replaceLocal(Path workspace, Map<String, String> target) throws IOException {
        for (String stale : readLocal(workspace).keySet()) {
            if (!target.containsKey(stale)) {
                Files.deleteIfExists(workspace.resolve(stale));
            }
        }
        for (Map.Entry<String, String> entry : target.entrySet()) {
            Path file = workspace.resolve(entry.getKey()).normalize();
            if (!file.startsWith(workspace.normalize())) {
                throw new IOException("harness memory path escapes workspace");
            }
            Files.createDirectories(file.getParent());
            Files.writeString(file, entry.getValue(), StandardCharsets.UTF_8);
        }
    }

    private static String readMarker(Path workspace) throws IOException {
        Path marker = workspace.resolve(MARKER_FILE);
        return Files.exists(marker) ? Files.readString(marker, StandardCharsets.UTF_8) : null;
    }

    private static void writeMarker(Path workspace, Map<String, String> bundle) throws IOException {
        Files.createDirectories(workspace);
        Files.writeString(workspace.resolve(MARKER_FILE), fingerprint(bundle), StandardCharsets.UTF_8);
    }

    private static String fingerprint(Map<String, String> bundle) throws IOException {
        return sha256(MAPPER.writeValueAsString(new TreeMap<>(bundle)));
    }

    private Object lockOf(String scopeId) {
        return locks[Math.floorMod(scopeId.hashCode(), LOCK_STRIPES)];
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
