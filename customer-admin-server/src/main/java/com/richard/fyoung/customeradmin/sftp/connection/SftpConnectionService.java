package com.richard.fyoung.customeradmin.sftp.connection;

import cn.dev33.satoken.stp.StpUtil;
import com.richard.fyoung.customeradmin.common.crypto.AesGcmCryptoUtil;
import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customeradmin.sftp.connection.SftpActivity.Kind;
import com.richard.fyoung.customeradmin.sftp.connection.SftpActivity.Locations;
import com.richard.fyoung.customeradmin.sftp.connection.SftpActivity.Log;
import com.richard.fyoung.customeradmin.sftp.connection.SftpActivity.Subjects;
import com.richard.fyoung.customeradmin.sftp.connection.entity.SftpConnection;
import com.richard.fyoung.customeradmin.sftp.connection.mapper.SftpConnectionMapper;
import com.richard.fyoung.customeradmin.tenant.CrossTenantAuthority;
import com.richard.fyoung.customertools.sftp.SftpClient;
import com.richard.fyoung.customertools.sftp.SftpConfig;
import com.richard.fyoung.customertools.sftp.SftpPaths;
import com.richard.fyoung.customertools.sftp.SftpQuery;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;

import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.MANAGE;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.READ;

/** 编排连接配置、凭据加密、授权和审计。只有已授权操作可获取解密后的配置。 */
@Service
@RequiredArgsConstructor
public class SftpConnectionService {
    static final String CONFIGURE = "sftp-admin:create";
    private static final int PROBE_TIMEOUT_MS = 10_000;
    private final SftpConnectionMapper connections;
    private final SftpAcl acl;
    private final AesGcmCryptoUtil crypto;
    private final CrossTenantAuthority authority;
    private final SftpClient client;

    /** 每次文件操作按会话和当前角色重新检查，避免缓存撤销前的权限。 */
    public SftpConfig require(long id, SftpPermission... permissions) {
        return acl.require(id, false, permissions).config(crypto::decrypt);
    }

    List<SftpConnectionView> list() {
        return acl.visible();
    }

    Subjects subjects() {
        boolean canConfigure = StpUtil.hasPermission(CONFIGURE) && authority.hasCurrentUserAuthority();
        if (!canConfigure && list().stream().noneMatch(view -> view.permissions().contains(MANAGE))) {
            throw new BizException(ResultCode.FORBIDDEN);
        }
        return acl.subjects();
    }

    String fingerprint(String host, int port) {
        authority.requireCurrentUserAuthority();
        return client.fingerprint(host, port, PROBE_TIMEOUT_MS);
    }

    /** 候选连接必须显式确认主机指纹才发送凭据；测试不修改已保存的配置。 */
    void test(SftpConnectionDraft draft) {
        authority.requireCurrentUserAuthority();
        var original = draft.id() == null ? null : acl.owned(draft.id(), false);
        var config = draft.config(original, crypto::decrypt);
        boolean success = false;
        try (var ignored = client.open(config)) {
            success = true;
        } finally {
            audit(original == null ? 0 : original.getId(), "TEST", "/", success);
        }
    }

    /** 配置与授权同事务写入，任何无效主体都不允许产生部分生效的连接。 */
    @Transactional
    public SftpConnectionView save(Long id, SftpConnectionDraft draft) {
        authority.requireCurrentUserAuthority();
        if (!StringUtils.hasText(draft.name())) {
            throw new BizException(ResultCode.PARAM_INVALID, "请输入连接名称");
        }
        if (draft.dateMode() == SftpConnectionDraft.DateMode.DIRECTORY || StringUtils.hasText(draft.dateTemplate())) {
            SftpQuery.directory(draft.dateTemplate(), LocalDate.now());
        }
        var original = id == null ? null : acl.owned(id, true);
        var config = draft.config(original, crypto::decrypt);
        var row = original == null ? new SftpConnection() : original;
        row.apply(draft, config, crypto::encrypt);
        if (original == null) {
            row.setTenantId(TenantContext.require());
            row.setOwnerId(StpUtil.getLoginIdAsLong());
            connections.insert(row);
        } else {
            connections.updateById(row);
        }
        var grants = draft.grants() == null ? List.<SftpGrant>of() : draft.grants();
        acl.replace(row, grants);
        audit(row.getId(), id == null ? "CREATE_CONNECTION" : "UPDATE_CONNECTION", "/", true);
        return SftpConnectionView.of(row, true, EnumSet.allOf(SftpPermission.class), grants);
    }

    /** 授权管理员可调整共享范围，不能更换目标服务器或用户的认证材料。 */
    @Transactional
    public void share(long id, List<SftpGrant> grants) {
        acl.replace(acl.require(id, true, MANAGE), grants);
        audit(id, "CHANGE_GRANTS", "/", true);
    }

    /** 删除连接时销毁凭据并清理共享和快捷入口；不操作远端文件，也不重用其版本记录。 */
    @Transactional
    public void delete(long id) {
        authority.requireCurrentUserAuthority();
        var row = acl.owned(id, true);
        acl.clear(row);
        connections.removeLocations(row.getTenantId(), id);
        connections.deleteById(id);
        audit(id, "DELETE_CONNECTION", "/", true);
    }

    Locations locations() {
        List<Long> ids = list().stream().map(SftpConnectionView::id).toList();
        if (ids.isEmpty()) {
            return new Locations(List.of(), List.of());
        }
        String tenant = TenantContext.require();
        long userId = StpUtil.getLoginIdAsLong();
        return new Locations(connections.locations(tenant, userId, Kind.BOOKMARK, ids),
            connections.locations(tenant, userId, Kind.RECENT, ids));
    }

    void bookmark(long id, String path) {
        acl.require(id, false, READ);
        connections.visit(TenantContext.require(), StpUtil.getLoginIdAsLong(), id, Kind.BOOKMARK, SftpPaths.path(path));
    }

    void unbookmark(long id) {
        connections.removeBookmark(TenantContext.require(), StpUtil.getLoginIdAsLong(), id);
    }

    /** 仅在目录读取成功后记录，实际目录权限仍由每次文件操作独立校验。 */
    public void recent(long id, String path) {
        connections.visit(TenantContext.require(), StpUtil.getLoginIdAsLong(), id, Kind.RECENT, path);
    }

    /** 审计只接受操作标识、路径与结果，不存储请求体和远端错误内容。 */
    public void audit(long id, String action, String path, boolean success) {
        connections.audit(TenantContext.require(), StpUtil.getLoginIdAsLong(), id, action, path, success);
    }

    List<Log> logs(long id) {
        acl.require(id, false, MANAGE);
        return connections.logs(TenantContext.require(), id);
    }
}
