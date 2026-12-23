package com.richard.fyoung.customeradmin.tenant.offboarding.storage;

import com.richard.fyoung.customeradmin.tenant.offboarding.TenantOffboardingProperties;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.TenantArchiveSink;
import com.richard.fyoung.customerwork.data.attachment.AttachmentProperties;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.RemoveObjectArgs;
import io.minio.UploadObjectArgs;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.HexFormat;

/** 归档包的对象存储；独立桶，便于单独设置访问策略与生命周期。 */
@Component
public class TenantArchiveStorage {

    private static final String CONTENT_TYPE = "application/zip";

    private final MinioClient client;
    private final String bucket;

    public TenantArchiveStorage(AttachmentProperties attachmentProperties, TenantOffboardingProperties properties) {
        AttachmentProperties.Minio minio = attachmentProperties.getStorage().getMinio();
        this.client = MinioClient.builder().endpoint(minio.getEndpoint())
            .credentials(minio.getAccessKey(), minio.getSecretKey()).build();
        this.bucket = properties.getArchiveBucket();
    }

    public void upload(String key, Path file) throws Exception {
        if (!client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
            client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
        }
        client.uploadObject(UploadObjectArgs.builder().bucket(bucket).object(key)
            .filename(file.toString()).contentType(CONTENT_TYPE).build());
    }

    /** 调用方负责关闭。 */
    public InputStream open(String key) throws Exception {
        return client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build());
    }

    /** 读回已存对象计算摘要，确认上传内容完整。 */
    public String sha256(String key) throws Exception {
        MessageDigest digest = TenantArchiveSink.sha256();
        try (InputStream in = new DigestInputStream(open(key), digest)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /** 对象不存在时同样成功。 */
    public void delete(String key) throws Exception {
        client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
    }
}
