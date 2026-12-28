package com.richard.fyoung.customeradmin.sftp.connection;

import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.result.ResultCode;

import java.util.EnumSet;
import java.util.Set;

/** 所有授权包含浏览。管理者能再授权，因此在界面和服务端均明确视为具有全部权限。 */
public record SftpGrant(Type type, long subjectId, Set<SftpPermission> permissions) {
    public enum Type { USER, ROLE }

    public SftpGrant {
        if (type == null || subjectId <= 0 || permissions == null || permissions.isEmpty()
                || permissions.stream().anyMatch(java.util.Objects::isNull)) {
            throw new BizException(ResultCode.PARAM_INVALID, "请选择授权用户或角色和允许的操作");
        }
        var rights = EnumSet.copyOf(permissions);
        rights.add(SftpPermission.READ);
        permissions = rights.contains(SftpPermission.MANAGE) ? EnumSet.allOf(SftpPermission.class) : rights;
    }

    boolean applies(long userId, Set<Long> roleIds) {
        return type == Type.USER ? subjectId == userId : roleIds.contains(subjectId);
    }
}
