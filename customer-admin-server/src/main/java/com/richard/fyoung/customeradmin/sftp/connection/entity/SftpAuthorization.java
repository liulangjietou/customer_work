package com.richard.fyoung.customeradmin.sftp.connection.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.richard.fyoung.customeradmin.sftp.connection.SftpGrant;
import com.richard.fyoung.customeradmin.sftp.connection.SftpPermission;
import lombok.Getter;
import lombok.Setter;

import java.util.Arrays;
import java.util.stream.Collectors;

/** 单个主体的授权集合。 */
@Getter
@Setter
@TableName("tool_sftp_connection_permission")
public class SftpAuthorization {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantId;
    private Long connectionId;
    private SftpGrant.Type subjectType;
    private Long subjectId;
    private String permissions;

    public static SftpAuthorization from(SftpConnection connection, SftpGrant grant) {
        var row = new SftpAuthorization();
        row.tenantId = connection.getTenantId();
        row.connectionId = connection.getId();
        row.subjectType = grant.type();
        row.subjectId = grant.subjectId();
        row.permissions = grant.permissions().stream().map(Enum::name).collect(Collectors.joining(","));
        return row;
    }

    public SftpGrant grant() {
        return new SftpGrant(subjectType, subjectId, Arrays.stream(permissions.split(","))
            .map(SftpPermission::valueOf).collect(Collectors.toSet()));
    }
}
