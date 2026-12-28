package com.richard.fyoung.customeradmin.sftp.connection;

import com.richard.fyoung.customeradmin.sftp.connection.entity.SftpConnection;

import java.util.List;
import java.util.Set;

/** 公开字段白名单。非管理者只读取本人的有效权限，不能枚举其他授权对象。 */
public record SftpConnectionView(long id, String name, String groupName, String remark,
        String host, int port, String username, SftpConnectionDraft.LoginMode authType,
        String fingerprint, String rootPath, int connectTimeoutMs, int readTimeoutMs,
        SftpConnectionDraft.DateMode dateMode, String dateTemplate,
        boolean owner, Set<SftpPermission> permissions, List<SftpGrant> grants) {
    static SftpConnectionView of(SftpConnection row, boolean owner, Set<SftpPermission> permissions, List<SftpGrant> grants) {
        return new SftpConnectionView(row.getId(), row.getName(), row.getGroupName(), row.getRemark(),
            row.getHost(), row.getPort(), row.getUsername(), row.getLoginMode(), row.getFingerprint(),
            row.getRootPath(), row.getConnectTimeoutMs(), row.getReadTimeoutMs(), row.getDateMode(),
            row.getDateTemplate(), owner, permissions,
            permissions.contains(SftpPermission.MANAGE) ? grants : List.of());
    }
}
