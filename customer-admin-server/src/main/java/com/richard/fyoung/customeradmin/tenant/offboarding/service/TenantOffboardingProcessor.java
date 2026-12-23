package com.richard.fyoung.customeradmin.tenant.offboarding.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customeradmin.tenant.offboarding.TenantDataDisposition;
import com.richard.fyoung.customeradmin.tenant.offboarding.TenantDataStores;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.ArchivedLineVerifier;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.ObjectTenantDataStore;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.TenantArchiveSink;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.TenantDataItem;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.TenantDataResidual;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.TenantDataStore;
import com.richard.fyoung.customeradmin.tenant.offboarding.entity.TenantOffboardingItem;
import com.richard.fyoung.customeradmin.tenant.offboarding.entity.TenantOffboardingTask;
import com.richard.fyoung.customeradmin.tenant.offboarding.storage.TenantArchiveStorage;
import com.richard.fyoung.customerwork.infra.config.RuntimeWorkDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.ZipOutputStream;

/** 执行一次归档或擦除；调用方已持有任务租约，{@code checkpoint} 在租约丢失时抛异常。 */
@Component
public class TenantOffboardingProcessor {

    private static final Logger log = LoggerFactory.getLogger(TenantOffboardingProcessor.class);

    static final int FORMAT_VERSION = 1;
    private static final String WORK_DIR = "tenant-offboarding";
    private static final String MANIFEST = "manifest.json";
    /** 业务库与 Redis 的条目名为「存储/名称.jsonl」。 */
    private static final String LINES_SUFFIX = ".jsonl";

    private final TenantDataStores dataStores;
    private final TenantArchiveStorage archiveStorage;
    private final TenantOffboardingTaskService taskService;
    private final ObjectMapper objectMapper;

    public TenantOffboardingProcessor(TenantDataStores dataStores, TenantArchiveStorage archiveStorage,
                                      TenantOffboardingTaskService taskService, ObjectMapper objectMapper) {
        this.dataStores = dataStores;
        this.archiveStorage = archiveStorage;
        this.taskService = taskService;
        this.objectMapper = objectMapper;
    }

    public void archive(TenantOffboardingTask task, Runnable checkpoint) throws Exception {
        Path directory = Files.createDirectories(RuntimeWorkDir.resolve(WORK_DIR));
        Path file = Files.createTempFile(directory, task.getId(), ".zip");
        try {
            List<TenantDataItem> items;
            try (ZipOutputStream zip = new ZipOutputStream(
                new BufferedOutputStream(Files.newOutputStream(file)), StandardCharsets.UTF_8)) {
                TenantArchiveSink sink = TenantArchiveSink.zip(zip);
                items = scan(task.getTenantId(), sink, checkpoint);
                sink.write(MANIFEST, out -> out.write(
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest(task, items))));
            }
            checkpoint.run();
            String sha256 = sha256(file);
            String objectKey = task.getTenantId() + "/" + task.getId() + ".zip";
            archiveStorage.upload(objectKey, file);
            if (!sha256.equals(archiveStorage.sha256(objectKey))) {
                throw new IOException("uploaded archive digest mismatch: " + objectKey);
            }
            checkpoint.run();
            taskService.completeArchive(task, objectKey, Files.size(file), sha256, items);
            log.info("tenant archive completed, taskId={}, tenantId={}, bytes={}",
                task.getId(), task.getTenantId(), task.getArchiveBytes());
        } finally {
            Files.deleteIfExists(file);
        }
    }

    public void erase(TenantOffboardingTask task, Runnable checkpoint) throws Exception {
        if (!task.eraseStarted()) {
            requireArchived(task, checkpoint);
            taskService.startErase(task);
        }
        List<TenantDataResidual> residuals = new ArrayList<>();
        for (TenantDataStore store : dataStores.inEraseOrder()) {
            residuals.addAll(store.erase(task.getTenantId(), checkpoint));
        }
        taskService.recordResiduals(task, residuals);
        List<String> remaining = residuals.stream()
            .filter(residual -> residual.residual() != null && residual.residual() > 0)
            .map(residual -> TenantOffboardingTaskService.itemKey(residual.store(), residual.name())
                + "=" + residual.residual())
            .toList();
        if (!remaining.isEmpty()) {
            throw new IllegalStateException("tenant data still present after erase: " + remaining);
        }
        String receipt = objectMapper.writeValueAsString(receipt(task));
        taskService.completeErase(task, receipt, HexFormat.of().formatHex(
            TenantArchiveSink.sha256().digest(receipt.getBytes(StandardCharsets.UTF_8))));
        log.info("tenant erase completed, taskId={}, tenantId={}", task.getId(), task.getTenantId());
    }

    /**
     * 删除前重新扫描，确认现存的每一行都已归档。归档到批准之间可能隔着几天，
     * 期间写入的数据客户没有拿到，直接删除就永远丢了。
     */
    private void requireArchived(TenantOffboardingTask task, Runnable checkpoint) throws Exception {
        Map<String, String> archived = new TreeMap<>();
        for (TenantOffboardingItem item : taskService.items(task.getId())) {
            if (TenantDataDisposition.ERASE.name().equals(item.getDisposition()) && item.getArchivedSha256() != null) {
                archived.put(TenantOffboardingTaskService.itemKey(item.getStoreName(), item.getItemName()),
                    item.getArchivedSha256());
            }
        }
        TreeSet<String> stale = new TreeSet<>();
        TreeSet<String> changedEntries = new TreeSet<>();
        for (TenantDataItem item : scan(task.getTenantId(), TenantArchiveSink.digestOnly(), checkpoint)) {
            if (item.disposition() != TenantDataDisposition.ERASE || item.sha256() == null) {
                continue;
            }
            String key = TenantOffboardingTaskService.itemKey(item.store(), item.name());
            String expected = archived.get(key);
            if (item.sha256().equals(expected)) {
                continue;
            }
            // 对象组的索引行带包内序号，不能逐行比对；它们也不会被保留期清理
            if (expected == null || ObjectTenantDataStore.NAME.equals(item.store())) {
                stale.add(key);
            } else {
                changedEntries.add(key + LINES_SUFFIX);
            }
        }
        if (stale.isEmpty() && !changedEntries.isEmpty()) {
            ArchivedLineVerifier verifier = ArchivedLineVerifier.load(
                archiveStorage.open(task.getArchiveObject()), changedEntries);
            scan(task.getTenantId(), verifier, checkpoint);
            verifier.drifted().forEach(entry ->
                stale.add(entry.substring(0, entry.length() - LINES_SUFFIX.length())));
        }
        if (!stale.isEmpty()) {
            throw new ArchiveStaleException(List.copyOf(stale));
        }
    }

    private List<TenantDataItem> scan(String tenantId, TenantArchiveSink sink, Runnable checkpoint)
        throws Exception {
        List<TenantDataItem> items = new ArrayList<>();
        for (TenantDataStore store : dataStores.inEraseOrder()) {
            items.addAll(store.archive(tenantId, sink, checkpoint));
        }
        return items;
    }

    private Map<String, Object> manifest(TenantOffboardingTask task, List<TenantDataItem> items) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("formatVersion", FORMAT_VERSION);
        manifest.put("taskId", task.getId());
        manifest.put("tenantId", task.getTenantId());
        manifest.put("createdAt", Instant.now().toString());
        manifest.put("notes", List.of(
            "业务库每张表一个 JSONL 文件，每行一条记录；二进制列为 Base64，时间与小数为数据库原始文本",
            "items 中的 sha256 是对应文件内容的 SHA-256；objects 各组的 sha256 是该组 index.jsonl 的摘要",
            "密码、密钥、令牌与请求头已替换为 ***MASKED***，需要时请在新系统重新配置"));
        manifest.put("items", items);
        manifest.put("uncovered", dataStores.uncovered());
        return manifest;
    }

    private Map<String, Object> receipt(TenantOffboardingTask task) {
        Map<String, Object> archive = new LinkedHashMap<>();
        archive.put("sha256", task.getArchiveSha256());
        archive.put("bytes", task.getArchiveBytes());
        archive.put("archivedAt", instant(task.getArchivedAtMs()));
        archive.put("deliveredAt", instant(task.getDeliveredAtMs()));
        archive.put("deliveryConfirmedBy", task.getDeliveredByName());
        archive.put("expiresAt", instant(task.getArchiveExpiresAtMs()));

        List<Map<String, Object>> items = new ArrayList<>();
        for (TenantOffboardingItem item : taskService.items(task.getId())) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("store", item.getStoreName());
            line.put("name", item.getItemName());
            line.put("disposition", item.getDisposition());
            line.put("archivedCount", item.getArchivedCount());
            line.put("archivedSha256", item.getArchivedSha256());
            line.put("residualCount", item.getResidualCount());
            line.put("note", item.getNote());
            items.add(line);
        }

        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("formatVersion", FORMAT_VERSION);
        receipt.put("taskId", task.getId());
        receipt.put("tenantId", task.getTenantId());
        receipt.put("governedRequestId", task.getGovernedRequestId());
        receipt.put("eraseStartedAt", instant(task.getEraseStartedAtMs()));
        receipt.put("erasedAt", Instant.now().toString());
        receipt.put("archive", archive);
        receipt.put("items", items);
        receipt.put("uncovered", dataStores.uncovered());
        return receipt;
    }

    private static String instant(Long epochMs) {
        return epochMs == null ? null : Instant.ofEpochMilli(epochMs).toString();
    }

    private static String sha256(Path file) throws IOException {
        MessageDigest digest = TenantArchiveSink.sha256();
        try (InputStream in = new DigestInputStream(Files.newInputStream(file), digest)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
