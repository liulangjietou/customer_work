package com.richard.fyoung.customerwork.core.memory;

import java.util.TreeSet;
import java.util.Set;
import java.util.OptionalLong;
import java.util.Objects;
import com.fasterxml.jackson.core.JsonProcessingException;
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
    /** 上一次同步的版本与内容，合并时以它为基准区分"本地有新内容"与"别的副本更新过"。 */
    private static final String MARKER_FILE = ".synced";
    /** 运维可能放在公共工作区里的共享文件，主体工作区要能继续读到。 */
    private static final List<String> SHARED_ENTRIES = List.of("AGENTS.md", "KNOWLEDGE.md", "knowledge", "skills",
        "subagents");
    private static final int LOCK_STRIPES = 64;
    /** 其它副本抢先写入时重新读取合并的次数；用尽后保留本机改动，留给下一次同步。 */
    private static final int MAX_SAVE_ATTEMPTS = 5;
    /** 每个主体最多保留的冲突记录数，超出时丢弃最早的。 */
    private static final int MAX_CONFLICTS = 20;
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<TreeMap<String, String>> BUNDLE_TYPE = new TypeReference<>() { };
    private static final TypeReference<List<HarnessMemoryMerge.Conflict>> CONFLICTS_TYPE = new TypeReference<>() { };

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
     *   <li>本地与其它副本改的是不同文件：两边都保留；改了同一个文件的处理见 {@link HarnessMemoryMerge}；</li>
     *   <li>写入以读到的版本为条件，期间被其它副本抢先时重新读取再合并，不会整包覆盖；</li>
     *   <li>本机副本基于清除之前的版本，或来历不明而存储已有记录：丢弃本机内容，不能把已清除的记忆写回去。</li>
     * </ul>
     */
    public void sync(MemorySubjectKey subject) {
        String scopeId = subject.scopeId();
        synchronized (lockOf(scopeId)) {
            try {
                Path workspace = workspaceOf(subject);
                for (int attempt = 0; attempt < MAX_SAVE_ATTEMPTS; attempt++) {
                    if (trySync(scopeId, workspace)) {
                        return;
                    }
                }
                log.error("sync harness memory gave up after repeated version conflicts, code={}, scopeId={}",
                    "HARNESS-MEMORY-SYNC-CONTENTION", scopeId);
            } catch (Exception e) {
                log.error("sync harness memory failed, code={}, scopeId={}", "HARNESS-MEMORY-SYNC-FAIL", scopeId, e);
            }
        }
    }

    /** 返回 false 表示写入前存储又变了，需要重来。 */
    private boolean trySync(String scopeId, Path workspace) throws IOException {
        SyncMarker marker = readMarker(workspace);
        HarnessMemorySnapshot stored = memoryStore.load(scopeId);
        Map<String, String> storedFiles = filesOf(stored);
        if (isObsolete(marker, stored)) {
            replaceLocal(workspace, storedFiles);
            writeMarker(workspace, new SyncMarker(stored.version(), storedFiles));
            return true;
        }
        Map<String, String> base = marker == null ? Map.of() : marker.files();
        Map<String, String> local = readLocal(workspace);
        HarnessMemoryMerge merge = HarnessMemoryMerge.merge(base, local, storedFiles);
        long version = stored.version();
        if (!merge.files().equals(storedFiles) || !merge.conflicts().isEmpty()) {
            OptionalLong saved = memoryStore.save(scopeId, version, MAPPER.writeValueAsString(merge.files()),
                appendConflicts(stored.conflicts(), merge.conflicts()));
            if (saved.isEmpty()) {
                return false;
            }
            version = saved.getAsLong();
            if (!merge.conflicts().isEmpty()) {
                log.error("harness memory conflict kept for recovery, code={}, scopeId={}, files={}",
                    "HARNESS-MEMORY-CONFLICT", scopeId, merge.conflicts().size());
            }
        }
        writeMarker(workspace, new SyncMarker(version, applyMerged(workspace, base, local, merge.files())));
        return true;
    }

    /** 本机副本不再有效：来历不明而存储已有记录、记录已被删除，或记忆在它之后被清除过。 */
    private static boolean isObsolete(SyncMarker marker, HarnessMemorySnapshot stored) {
        if (marker == null) {
            return stored.exists();
        }
        return marker == SyncMarker.UNKNOWN
            || marker.version() != 0 && !stored.exists()
            || marker.version() < stored.erasedVersion();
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

    /** 隐私擦除：权威存储与本机工作副本一并清除。存储清除失败必须抛出，不能假装已清除。 */
    public void erase(MemorySubjectKey subject) {
        memoryStore.erase(subject.scopeId());
        discardLocal(subject);
    }

    /** 主体本人查看：整理后的记忆在前，按日要点其次，冲突中未采用的内容在后；没有时返回空串。读取失败照常抛出。 */
    public String view(MemorySubjectKey subject) {
        try {
            HarnessMemorySnapshot stored = memoryStore.load(subject.scopeId());
            Stream<String> current = filesOf(stored).entrySet().stream()
                .filter(entry -> entry.getKey().endsWith(".md") && !entry.getValue().isBlank())
                .sorted(Comparator.comparing((Map.Entry<String, String> entry) ->
                    !entry.getKey().endsWith(AgentFileNames.MEMORY_MD)).thenComparing(Map.Entry::getKey))
                .map(entry -> entry.getValue().strip());
            Stream<String> unused = conflictsOf(stored.conflicts()).stream().map(conflict -> conflict.content().strip());
            return Stream.concat(current, unused).filter(text -> !text.isEmpty()).collect(Collectors.joining("\n\n"));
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

    private static Map<String, String> filesOf(HarnessMemorySnapshot stored) throws IOException {
        return stored.exists() ? MAPPER.readValue(stored.content(), BUNDLE_TYPE) : Map.of();
    }

    private static List<HarnessMemoryMerge.Conflict> conflictsOf(String conflicts) throws IOException {
        return conflicts == null ? List.of() : MAPPER.readValue(conflicts, CONFLICTS_TYPE);
    }

    private static String appendConflicts(String existing, List<HarnessMemoryMerge.Conflict> added) throws IOException {
        if (added.isEmpty()) {
            return existing;
        }
        List<HarnessMemoryMerge.Conflict> all = Stream.concat(conflictsOf(existing).stream(), added.stream()).toList();
        return MAPPER.writeValueAsString(all.subList(Math.max(0, all.size() - MAX_CONFLICTS), all.size()));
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

    /** 无条件改成目标内容，用于本机副本已作废的情况。 */
    private void replaceLocal(Path workspace, Map<String, String> target) throws IOException {
        for (String stale : readLocal(workspace).keySet()) {
            if (!target.containsKey(stale)) {
                Files.deleteIfExists(workspace.resolve(stale));
            }
        }
        for (Map.Entry<String, String> entry : target.entrySet()) {
            writeLocal(workspace, entry.getKey(), entry.getValue());
        }
    }

    /**
     * 把合并结果写到本机，返回各文件新的合并基准。
     *
     * <p>框架的后台任务可能在读取之后又写了某个文件。这样的文件不覆盖，并沿用原来的基准，
     * 下一次同步会把它当作本机改动重新合并。</p>
     */
    private Map<String, String> applyMerged(Path workspace, Map<String, String> base, Map<String, String> local,
                                            Map<String, String> merged) throws IOException {
        Map<String, String> current = readLocal(workspace);
        Map<String, String> applied = new TreeMap<>(merged);
        Set<String> paths = new TreeSet<>(current.keySet());
        paths.addAll(local.keySet());
        paths.addAll(merged.keySet());
        for (String path : paths) {
            String target = merged.get(path);
            if (!Objects.equals(current.get(path), local.get(path))) {
                if (base.containsKey(path)) {
                    applied.put(path, base.get(path));
                } else {
                    applied.remove(path);
                }
            } else if (target == null) {
                Files.deleteIfExists(workspace.resolve(path));
            } else if (!target.equals(current.get(path))) {
                writeLocal(workspace, path, target);
            }
        }
        return applied;
    }

    private static void writeLocal(Path workspace, String path, String content) throws IOException {
        Path file = workspace.resolve(path).normalize();
        if (!file.startsWith(workspace.normalize())) {
            throw new IOException("harness memory path escapes workspace");
        }
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static SyncMarker readMarker(Path workspace) throws IOException {
        Path marker = workspace.resolve(MARKER_FILE);
        if (Files.notExists(marker)) {
            return null;
        }
        try {
            return MAPPER.readValue(Files.readString(marker, StandardCharsets.UTF_8), SyncMarker.class);
        } catch (JsonProcessingException e) {
            // 旧格式只有内容指纹，无从判断基于哪个版本，一律以权威存储为准。
            log.info("harness memory sync marker is not readable, taking the stored version");
            return SyncMarker.UNKNOWN;
        }
    }

    private static void writeMarker(Path workspace, SyncMarker marker) throws IOException {
        Files.createDirectories(workspace);
        Files.writeString(workspace.resolve(MARKER_FILE), MAPPER.writeValueAsString(marker), StandardCharsets.UTF_8);
    }

    /** 上次同步时的存储版本与各文件内容。 */
    private record SyncMarker(long version, Map<String, String> files) {
        private static final SyncMarker UNKNOWN = new SyncMarker(-1, Map.of());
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
