package com.richard.fyoung.customeradmin.sftp.connection;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customeradmin.tenant.CrossTenantAuthority;
import com.richard.fyoung.customertools.sftp.SftpAllowlist;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 白名单限制整个平台的出站连接。管理接口校验控制面身份，普通用户使用已授权连接时只在服务端执行策略。 */
@Service
@RequiredArgsConstructor
public class SftpAllowlistService {
    private static final SftpAllowlist DISABLED = new SftpAllowlist(false, Set.of());
    private final JdbcTemplate jdbc;
    private final CrossTenantAuthority authority;

    public record Settings(boolean enabled, List<String> hosts, long revision) {}

    /** 请求与响应分开，防止操作日志记录完整内网地址列表。 */
    public record Update(@NotNull Boolean enabled,
                         @NotNull @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) List<String> hosts,
                         @NotNull @PositiveOrZero Long revision) {}

    Settings settings() {
        authority.requireCurrentUserAuthority();
        return load();
    }

    Settings save(Update request) {
        authority.requireCurrentUserAuthority();
        var policy = new SftpAllowlist(request.enabled(), new LinkedHashSet<>(request.hosts()));
        int changed = jdbc.update("""
            UPDATE tool_sftp_allowlist SET enabled=?, hosts=?, updated_by=?, revision=revision+1
            WHERE id=1 AND revision=?
            """, policy.enabled(), String.join("\n", policy.hosts()), StpUtil.getLoginIdAsLong(), request.revision());
        if (changed != 1) {
            throw new BizException(ResultCode.CONFIG_EDIT_CONFLICT, "白名单已被其他管理员修改，请重新加载后再保存");
        }
        return new Settings(policy.enabled(), List.copyOf(policy.hosts()), request.revision() + 1);
    }

    /** 每次建链读取已提交配置，避免文件事务的旧快照延迟生效。缺行或读库失败时不得按关闭放行。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SftpAllowlist currentPolicy() {
        var settings = load();
        return settings.enabled() ? new SftpAllowlist(true, new LinkedHashSet<>(settings.hosts())) : DISABLED;
    }

    private Settings load() {
        return jdbc.queryForObject("SELECT enabled, hosts, revision FROM tool_sftp_allowlist WHERE id=1",
            (rs, row) -> new Settings(rs.getBoolean("enabled"), rs.getString("hosts").lines().toList(), rs.getLong("revision")));
    }
}
