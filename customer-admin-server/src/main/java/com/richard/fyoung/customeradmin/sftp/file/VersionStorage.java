package com.richard.fyoung.customeradmin.sftp.file;

import com.richard.fyoung.customertools.sftp.SftpFailure;
import com.richard.fyoung.customertools.sftp.preview.TextDocument;
import com.richard.fyoung.customerwork.data.attachment.AttachmentProperties;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.util.HexFormat;
import java.util.UUID;

/** 版本正文只在服务端按租户访问，键中没有明文服务器或文件名。 */
@Component
public class VersionStorage {
    private static final Logger log = LoggerFactory.getLogger(VersionStorage.class);
    private static final int PART_BYTES = 8 * 1024 * 1024;
    private final MinioClient client;
    private final String bucket;
    private final boolean autoCreate;

    public VersionStorage(AttachmentProperties properties) {
        var minio = properties.getStorage().getMinio();
        client = MinioClient.builder().endpoint(minio.getEndpoint())
            .credentials(minio.getAccessKey(), minio.getSecretKey()).build();
        bucket = minio.getBucket();
        autoCreate = minio.isAutoCreateBucket();
    }

    /** 退租擦除与运行期使用同一前缀，避免大小写不敏感的对象存储混淆租户。 */
    public static String prefix(String tenant) {
        return "sftp-versions/" + TextDocument.sha256(tenant.getBytes(StandardCharsets.UTF_8)) + "/";
    }

    record Snapshot(String key, String digest, long size) {}

    Snapshot save(InputStream source, long size) {
        String key = prefix(TenantContext.require()) + UUID.randomUUID();
        try (var in = new DigestInputStream(source, TextDocument.digest())) {
            if (autoCreate && !client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
                client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
            }
            client.putObject(PutObjectArgs.builder().bucket(bucket).object(key)
                .stream(in, size, PART_BYTES).contentType("application/octet-stream").build());
            return new Snapshot(key, HexFormat.of().formatHex(in.getMessageDigest().digest()), size);
        } catch (Exception e) {
            throw new SftpFailure("历史版本存储失败，请检查 MinIO 服务和存储桶权限", e);
        }
    }

    InputStream open(String key, long offset) {
        if (!key.startsWith(prefix(TenantContext.require()))) {
            throw new SftpFailure("历史版本不属于当前租户");
        }
        try {
            var request = GetObjectArgs.builder().bucket(bucket).object(key);
            if (offset != 0) {
                request.offset(offset);
            }
            return client.getObject(request.build());
        } catch (Exception e) {
            throw new SftpFailure("历史文件读取失败，请检查 MinIO 服务", e);
        }
    }

    void discard(Snapshot snapshot) {
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(snapshot.key()).build());
        } catch (Exception e) {
            log.error("SFTP snapshot cleanup failed, errorCode={}, object={}", "SFTP_CLEANUP", snapshot.key(), e);
        }
    }
}
