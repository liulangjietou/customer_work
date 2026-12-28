package com.richard.fyoung.customeradmin.sftp.file;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.richard.fyoung.customertools.sftp.SftpFailure;
import com.richard.fyoung.customertools.sftp.preview.TextDocument;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

/** 版本归属于租户、连接、规范路径三元组。路径按字节区分大小写。 */
@Repository
class FileHistory {
    private static final String SELECT = """
        SELECT id,version_no,size_bytes,digest,username,remark,created_at,object_key,publish_status
        FROM tool_sftp_file_version WHERE tenant_id=? AND connection_id=? AND path_hash=? AND path=?
        """;
    private final JdbcTemplate jdbc;

    FileHistory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    record Version(long id, int versionNo, long sizeBytes, String digest, String username, String remark,
                   LocalDateTime createdAt, @JsonIgnore String objectKey, String publishStatus) {}

    private static final RowMapper<Version> ROW = (rs, i) -> new Version(rs.getLong(1), rs.getInt(2),
        rs.getLong(3), rs.getString(4), rs.getString(5), rs.getString(6),
        rs.getTimestamp(7).toLocalDateTime(), rs.getString(8), rs.getString(9));

    /** 持有到替换完成，避免多个后台实例为同一连接并发分配版本号。 */
    void lock(long id) {
        if (jdbc.queryForList("SELECT id FROM tool_sftp_connection WHERE tenant_id=? AND id=? FOR UPDATE",
                Long.class, TenantContext.require(), id).isEmpty()) {
            throw new SftpFailure("连接已删除");
        }
    }

    List<Version> list(long id, String path) {
        return jdbc.query(SELECT + " ORDER BY version_no DESC", ROW, TenantContext.require(), id, hash(path), path);
    }

    Version find(long id, String path, long versionId) {
        return jdbc.query(SELECT + " AND id=?", ROW, TenantContext.require(), id, hash(path), path, versionId)
            .stream().findFirst().orElseThrow(() -> new SftpFailure("当前文件没有此版本"));
    }

    /** 单独提交版本索引。远端改名已执行但应答丢失时，原文和待核对的候选都必须可找回。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Prepared prepare(long id, String path, VersionStorage.Snapshot backup,
                       VersionStorage.Snapshot candidate, String remark) {
        var previous = latest(id, path);
        int number = previous == null ? 0 : previous.versionNo();
        boolean keepBackup = backup != null && (previous == null || !previous.digest().equals(backup.digest())
                || !"SAVED".equals(previous.publishStatus()));
        if (keepBackup) {
            append(id, path, ++number, backup, previous == null ? "首次修改前备份" : "远端变更备份", "SAVED");
        }
        append(id, path, number + 1, candidate, remark, "UNCERTAIN");
        return new Prepared(number + 1, keepBackup);
    }

    record Prepared(int number, boolean keepBackup) {}

    void confirm(long id, String path, int number) {
        int updated = jdbc.update("""
            UPDATE tool_sftp_file_version SET publish_status='SAVED'
            WHERE tenant_id=? AND connection_id=? AND path_hash=? AND version_no=?
            """, TenantContext.require(), id, hash(path), number);
        if (updated != 1) {
            throw new SftpFailure("文件已写入，历史版本状态待核对");
        }
    }

    private Version latest(long id, String path) {
        return jdbc.query(SELECT + " ORDER BY version_no DESC LIMIT 1 FOR UPDATE", ROW,
            TenantContext.require(), id, hash(path), path).stream().findFirst().orElse(null);
    }

    private void append(long id, String path, int number, VersionStorage.Snapshot snapshot, String remark, String status) {
        jdbc.update("""
            INSERT INTO tool_sftp_file_version
            (tenant_id,connection_id,path,path_hash,version_no,object_key,size_bytes,digest,user_id,username,remark,publish_status)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
            """, TenantContext.require(), id, path, hash(path), number, snapshot.key(), snapshot.size(),
            snapshot.digest(), StpUtil.getLoginIdAsLong(), StpUtil.getTokenSession().getString("username"), remark, status);
    }

    static String hash(String value) {
        return TextDocument.sha256(value.getBytes(StandardCharsets.UTF_8));
    }
}
