package com.richard.fyoung.customeradmin.sftp.connection;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customeradmin.sftp.connection.SftpActivity.Subject;
import com.richard.fyoung.customeradmin.sftp.connection.SftpActivity.Subjects;
import com.richard.fyoung.customeradmin.sftp.connection.entity.SftpAuthorization;
import com.richard.fyoung.customeradmin.sftp.connection.entity.SftpConnection;
import com.richard.fyoung.customeradmin.sftp.connection.mapper.SftpAuthorizationMapper;
import com.richard.fyoung.customeradmin.sftp.connection.mapper.SftpConnectionMapper;
import com.richard.fyoung.customeradmin.system.role.entity.SysRole;
import com.richard.fyoung.customeradmin.system.role.service.UserRoleResolver;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.MANAGE;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.READ;

/** 所有 SFTP 操作复用同一份用户和启用角色授权判定，不以超管身份跳过个人连接隔离。 */
@Component
@RequiredArgsConstructor
class SftpAcl {
    private final SftpConnectionMapper connections;
    private final SftpAuthorizationMapper authorizations;
    private final UserRoleResolver roleResolver;

    List<SftpConnectionView> visible() {
        long userId = StpUtil.getLoginIdAsLong();
        String tenant = TenantContext.require();
        Set<Long> roles = roles(userId);
        var grants = authorizations.selectList(scope(tenant)).stream()
            .collect(Collectors.groupingBy(SftpAuthorization::getConnectionId,
                Collectors.mapping(SftpAuthorization::grant, Collectors.toList())));
        // 列表不取密文字段。共享给用户和角色的权限合并后再下发，未授权连接完全不可见。
        return connections.selectList(new LambdaQueryWrapper<SftpConnection>()
                .select(SftpConnection.class, field -> !field.getProperty().endsWith("Cipher"))
                .eq(SftpConnection::getTenantId, tenant)
                .orderByAsc(SftpConnection::getGroupName, SftpConnection::getName, SftpConnection::getId))
            .stream().map(row -> view(row, userId, roles, grants.getOrDefault(row.getId(), List.of())))
            .filter(view -> view.permissions().contains(READ)).toList();
    }

    static SftpConnectionView view(SftpConnection row, long userId, Set<Long> roles, List<SftpGrant> grants) {
        boolean owner = row.getOwnerId() == userId;
        var rights = owner ? EnumSet.allOf(SftpPermission.class) : EnumSet.noneOf(SftpPermission.class);
        for (SftpGrant grant : grants) {
            if (grant.applies(userId, roles)) {
                rights.addAll(grant.permissions());
            }
        }
        return SftpConnectionView.of(row, owner, rights, grants);
    }

    /** 配置和授权写操作先锁定连接行，按最新权限重新检查，防止撤权和再授权并发穿透。 */
    SftpConnection require(long id, boolean lock, SftpPermission... required) {
        String tenant = TenantContext.require();
        SftpConnection row = lock ? connections.lock(tenant, id) : connections.selectOne(
            new LambdaQueryWrapper<SftpConnection>().eq(SftpConnection::getTenantId, tenant)
                .eq(SftpConnection::getId, id));
        if (row == null) {
            throw forbidden();
        }
        long userId = StpUtil.getLoginIdAsLong();
        if (row.getOwnerId() == userId) {
            return row;
        }
        List<SftpGrant> grants = authorizations.selectList(scope(tenant)
            .eq(SftpAuthorization::getConnectionId, id)).stream().map(SftpAuthorization::grant).toList();
        Set<SftpPermission> rights = view(row, userId, roles(userId), grants).permissions();
        if (!rights.contains(READ) || !rights.containsAll(Arrays.asList(required))) {
            throw forbidden();
        }
        return row;
    }

    SftpConnection owned(long id, boolean lock) {
        var row = require(id, lock, MANAGE);
        if (row.getOwnerId() != StpUtil.getLoginIdAsLong()) {
            throw forbidden();
        }
        return row;
    }

    Subjects subjects() {
        String tenant = TenantContext.require();
        return new Subjects(connections.users(tenant), connections.roles(tenant));
    }

    void replace(SftpConnection row, List<SftpGrant> grants) {
        if (grants == null || grants.size() > 200) {
            throw new BizException(ResultCode.PARAM_INVALID, "授权列表必填且最多 200 项");
        }
        if (!grants.isEmpty()) {
            validate(grants, subjects());
        }
        clear(row);
        for (SftpGrant grant : grants) {
            authorizations.insert(SftpAuthorization.from(row, grant));
        }
    }

    static void validate(List<SftpGrant> grants, Subjects choices) {
        var seen = new HashSet<String>();
        for (SftpGrant grant : grants) {
            if (grant == null || !seen.add(grant.type() + ":" + grant.subjectId())) {
                throw new BizException(ResultCode.PARAM_INVALID, "授权对象不能为空或重复");
            }
            List<Subject> subjects = grant.type() == SftpGrant.Type.USER ? choices.users() : choices.roles();
            if (subjects.stream().noneMatch(subject -> subject.id() == grant.subjectId())) {
                throw new BizException(ResultCode.PARAM_INVALID, "授权对象必须是当前租户已启用的用户或角色");
            }
        }
    }

    void clear(SftpConnection row) {
        authorizations.delete(scope(row.getTenantId()).eq(SftpAuthorization::getConnectionId, row.getId()));
    }

    private Set<Long> roles(long userId) {
        return roleResolver.enabledRolesOf(userId).stream().map(SysRole::getId).collect(Collectors.toSet());
    }

    private LambdaQueryWrapper<SftpAuthorization> scope(String tenant) {
        return new LambdaQueryWrapper<SftpAuthorization>().eq(SftpAuthorization::getTenantId, tenant);
    }

    private BizException forbidden() {
        return new BizException(ResultCode.FORBIDDEN, "连接不存在或当前用户无权执行此操作");
    }
}
