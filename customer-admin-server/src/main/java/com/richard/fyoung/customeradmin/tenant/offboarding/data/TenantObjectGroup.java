package com.richard.fyoung.customeradmin.tenant.offboarding.data;

import io.minio.MinioClient;

import java.util.List;

/**
 * 一组属于租户的对象。
 *
 * @param client 对象所在端点的客户端；不同组可能使用不同凭据
 * @param keys   按租户列出对象键；键来自业务表或按租户前缀列举，绝不扫描整个桶
 */
public record TenantObjectGroup(String name, MinioClient client, String bucket, KeyLister keys) {

    @FunctionalInterface
    public interface KeyLister {
        List<String> list(String tenantId) throws Exception;
    }
}
