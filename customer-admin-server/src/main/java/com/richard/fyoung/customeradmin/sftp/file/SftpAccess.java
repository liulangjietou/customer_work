package com.richard.fyoung.customeradmin.sftp.file;

import com.richard.fyoung.customeradmin.sftp.connection.SftpConnectionService;
import com.richard.fyoung.customeradmin.sftp.connection.SftpPermission;
import com.richard.fyoung.customertools.sftp.SftpClient;
import com.richard.fyoung.customertools.sftp.SftpFailure;
import com.richard.fyoung.customertools.sftp.SftpPaths;
import com.richard.fyoung.customertools.sftp.SftpSession;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import org.springframework.stereotype.Component;

import java.io.IOException;

/** 统一校验连接权限、隔离列表缓存并记录成功和失败；审计不带请求体。 */
@Component
class SftpAccess {
    private final SftpConnectionService connections;
    private final SftpClient client;

    SftpAccess(SftpConnectionService connections, SftpClient client) {
        this.connections = connections;
        this.client = client;
    }

    @FunctionalInterface
    interface Operation<T> {
        T apply(SftpSession session) throws IOException;
    }

    static String path(String path) {
        String canonical = SftpPaths.path(path);
        if (!canonical.equals(path) || path.toLowerCase(java.util.Locale.ROOT).contains("/" + SftpPaths.TEMP_PREFIX)) {
            throw new SftpFailure("请使用规范路径，不能访问传输中的临时文件");
        }
        return canonical;
    }

    static String file(String path) {
        if ("/".equals(path(path))) {
            throw new SftpFailure("不能对根目录执行此操作");
        }
        return path;
    }

    void check(long id, SftpPermission... required) {
        connections.require(id, required);
    }

    <T> T execute(long id, String path, String action, Operation<T> operation, SftpPermission... permissions) {
        path(path);
        var config = connections.require(id, permissions);
        boolean success = false;
        try (SftpSession session = client.open(config, TenantContext.require() + ":" + id)) {
            T result = operation.apply(session);
            success = true;
            return result;
        } catch (IOException e) {
            throw new SftpFailure("文件传输中断，请检查连接后重试", e);
        } finally {
            connections.audit(id, action, path, success);
        }
    }

    void audit(long id, String path, String action, boolean success) {
        connections.audit(id, action, path, success);
    }

    void recent(long id, String path) {
        connections.recent(id, path);
    }
}
