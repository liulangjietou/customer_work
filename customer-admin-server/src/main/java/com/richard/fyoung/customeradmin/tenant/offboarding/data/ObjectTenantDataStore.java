package com.richard.fyoung.customeradmin.tenant.offboarding.data;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customeradmin.tenant.offboarding.TenantDataDisposition;
import io.minio.GetObjectArgs;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import io.minio.RemoveObjectArgs;
import io.minio.Result;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.Item;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 对象存储的归档与擦除。每组附带 index.jsonl，记录原始对象键与包内文件、大小、摘要的对应关系，
 * 该组的摘要即索引文件的摘要。
 */
public class ObjectTenantDataStore implements TenantDataStore {

    public static final String NAME = "objects";

    private static final Set<String> MISSING_CODES = Set.of("NoSuchKey", "NoSuchObject", "NoSuchBucket");
    private static final int MAX_FILE_NAME = 120;

    private final List<TenantObjectGroup> groups;
    private final ObjectMapper objectMapper;

    public ObjectTenantDataStore(List<TenantObjectGroup> groups, ObjectMapper objectMapper) {
        this.groups = groups;
        this.objectMapper = objectMapper;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<TenantDataItem> archive(String tenantId, TenantArchiveSink sink, Runnable checkpoint)
        throws Exception {
        List<TenantDataItem> items = new ArrayList<>();
        for (TenantObjectGroup group : groups) {
            items.add(archiveGroup(group, tenantId, sink, checkpoint));
        }
        return items;
    }

    @Override
    public List<TenantDataResidual> erase(String tenantId, Runnable checkpoint) throws Exception {
        List<TenantDataResidual> residuals = new ArrayList<>();
        for (TenantObjectGroup group : groups) {
            long remaining = 0;
            for (String key : sortedKeys(group, tenantId)) {
                checkpoint.run();
                removeQuietlyIfMissing(group, key);
                if (exists(group, key)) {
                    remaining++;
                }
            }
            residuals.add(new TenantDataResidual(NAME, group.name(), TenantDataDisposition.ERASE, remaining, null));
        }
        return residuals;
    }

    private TenantDataItem archiveGroup(TenantObjectGroup group, String tenantId, TenantArchiveSink sink,
                                        Runnable checkpoint) throws Exception {
        List<String> keys = sortedKeys(group, tenantId);
        if (keys.isEmpty()) {
            return TenantDataItem.empty(NAME, group.name(), TenantDataDisposition.ERASE, null);
        }
        String directory = NAME + "/" + group.name() + "/";
        List<Map<String, Object>> index = new ArrayList<>();
        long archived = 0;
        long missing = 0;
        long bytes = 0;
        for (String key : keys) {
            checkpoint.run();
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("key", key);
            try (InputStream content = openIfExists(group, key)) {
                if (content == null) {
                    // 业务表有记录而对象早已不在：如实登记，不让一个历史缺失卡住整次退租
                    line.put("missing", true);
                    missing++;
                } else {
                    String file = "files/%06d-%s".formatted(index.size() + 1, safeFileName(key));
                    TenantArchiveSink.WrittenEntry entry = sink.write(directory + file, content::transferTo);
                    line.put("file", file);
                    line.put("bytes", entry.bytes());
                    line.put("sha256", entry.sha256());
                    archived++;
                    bytes += entry.bytes();
                }
            }
            index.add(line);
        }
        TenantArchiveSink.WrittenEntry indexEntry = sink.write(directory + "index.jsonl", out -> {
            for (Map<String, Object> line : index) {
                out.write(objectMapper.writeValueAsBytes(line));
                out.write('\n');
            }
        });
        return new TenantDataItem(NAME, group.name(), TenantDataDisposition.ERASE, archived, bytes,
            indexEntry.sha256(), missing == 0 ? null : missing + " 个对象在归档前已不存在，见 index.jsonl");
    }

    private List<String> sortedKeys(TenantObjectGroup group, String tenantId) throws Exception {
        return List.copyOf(new TreeSet<>(group.keys().list(tenantId)));
    }

    private InputStream openIfExists(TenantObjectGroup group, String key) throws Exception {
        try {
            return group.client().getObject(
                GetObjectArgs.builder().bucket(group.bucket()).object(key).build());
        } catch (ErrorResponseException e) {
            if (missing(e)) {
                return null;
            }
            throw new IOException("failed to read object, bucket=" + group.bucket() + ", key=" + key, e);
        }
    }

    private void removeQuietlyIfMissing(TenantObjectGroup group, String key) throws Exception {
        try {
            group.client().removeObject(
                RemoveObjectArgs.builder().bucket(group.bucket()).object(key).build());
        } catch (ErrorResponseException e) {
            if (!missing(e)) {
                throw e;
            }
        }
    }

    private boolean exists(TenantObjectGroup group, String key) throws Exception {
        try {
            group.client().statObject(
                StatObjectArgs.builder().bucket(group.bucket()).object(key).build());
            return true;
        } catch (ErrorResponseException e) {
            if (missing(e)) {
                return false;
            }
            throw e;
        }
    }

    /** 按前缀列举；桶不存在说明从未写入过，视为没有对象。 */
    public static List<String> listByPrefix(MinioClient client, String bucket, String prefix) throws Exception {
        List<String> keys = new ArrayList<>();
        try {
            for (Result<Item> result : client.listObjects(
                ListObjectsArgs.builder().bucket(bucket).prefix(prefix).recursive(true).build())) {
                keys.add(result.get().objectName());
            }
        } catch (ErrorResponseException e) {
            if (!missing(e)) {
                throw e;
            }
        }
        return keys;
    }

    private static boolean missing(ErrorResponseException e) {
        return e.errorResponse() != null && MISSING_CODES.contains(e.errorResponse().code());
    }

    /** 包内文件名只留安全字符，避免解压时被当成路径。 */
    private static String safeFileName(String key) {
        String name = key.substring(key.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._-]", "_");
        return name.length() <= MAX_FILE_NAME ? name : name.substring(name.length() - MAX_FILE_NAME);
    }
}
