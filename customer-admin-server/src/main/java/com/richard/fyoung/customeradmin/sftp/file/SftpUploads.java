package com.richard.fyoung.customeradmin.sftp.file;

import cn.dev33.satoken.stp.StpUtil;
import com.richard.fyoung.customertools.sftp.SftpFailure;
import com.richard.fyoung.customertools.sftp.SftpPaths;
import com.richard.fyoung.customertools.sftp.SftpSession;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.UPLOAD;

/** 暂存内容直接写入 SFTP 同目录隐藏文件。数据库只保存进度，续传以服务端实际长度为准。 */
@Service
class SftpUploads {
    static final int CHUNK_BYTES = 4 * 1024 * 1024;
    static final long MAX_BYTES = 1024L * 1024 * 1024;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final SftpAccess access;
    private final VersionedFiles files;

    SftpUploads(JdbcTemplate jdbc, SftpAccess access, VersionedFiles files, TransactionTemplate transactions) {
        this.transactions = transactions;
        this.jdbc = jdbc;
        this.access = access;
        this.files = files;
    }

    record Upload(long connectionId, String path, String uploadId) {
        Upload {
            SftpAccess.file(path);
            if (uploadId == null || !uploadId.matches("[a-fA-F0-9]{32}")) {
                throw new SftpFailure("上传标识无效");
            }
        }

        String temp() {
            String scope = TenantContext.require() + ":" + connectionId + ":" + StpUtil.getLoginIdAsLong()
                + ":" + uploadId + ":" + path;
            return path.substring(0, path.lastIndexOf('/') + 1) + SftpPaths.TEMP_PREFIX + FileHistory.hash(scope);
        }
    }

    record Progress(long offset, String path, boolean done) {}
    private record State(long id, String path, long total, String status) {
        boolean done() {
            return "DONE".equals(status) || "SKIPPED".equals(status);
        }
    }

    private State state(Upload upload) {
        var task = jdbc.query("""
            SELECT id,path,total_bytes,status FROM tool_sftp_transfer_task
            WHERE tenant_id=? AND connection_id=? AND user_id=? AND upload_id=? FOR UPDATE
            """, (rs, i) -> new State(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4)),
            TenantContext.require(), upload.connectionId(), StpUtil.getLoginIdAsLong(), upload.uploadId())
            .stream().findFirst().orElse(null);
        if (task != null && (!upload.path().equals(task.path()) || "CANCELLED".equals(task.status()))) {
            throw new SftpFailure("任务已取消或路径不匹配，请重新上传");
        }
        return task;
    }

    long status(Upload upload) {
        return access.execute(upload.connectionId(), upload.path(), "upload-status", session -> {
            State task = state(upload);
            if (task != null && task.done()) {
                return task.total();
            }
            var part = session.stat(upload.temp());
            return part == null ? 0L : part.size();
        }, UPLOAD);
    }

    public void cancel(Upload upload) {
        access.execute(upload.connectionId(), upload.path(), "upload-cancel", session -> transactions.execute(tx -> {
            State state = state(upload);
            if (state == null || !state.done()) {
                if (session.stat(upload.temp()) != null) {
                    session.delete(upload.temp());
                }
                if (state != null) {
                    update(state.id(), 0, "CANCELLED");
                }
            }
            return null;
        }), UPLOAD);
    }

    public Progress receive(Upload upload, long offset, long total, String conflict, MultipartFile file) {
        validateConflict(conflict);
        if (total < 0 || total > MAX_BYTES || offset < 0 || offset > total || file.getSize() > CHUNK_BYTES
                || offset + file.getSize() > total || (offset != total && file.isEmpty())) {
            throw new SftpFailure("分片范围无效，单片最多 4 MiB，单文件最多 1 GiB");
        }
        return access.execute(upload.connectionId(), upload.path(), "upload", session -> transactions.execute(tx -> {
            State task = state(upload);
            if (task == null) {
                jdbc.update("""
                    INSERT INTO tool_sftp_transfer_task (tenant_id,connection_id,path,upload_id,user_id,total_bytes,status)
                    VALUES (?,?,?,?,?,?,'ACTIVE')
                    """, TenantContext.require(), upload.connectionId(), upload.path(), upload.uploadId(),
                    StpUtil.getLoginIdAsLong(), total);
                task = state(upload);
            }
            if (task == null || total != task.total()) {
                throw new SftpFailure("文件长度发生变化，请重新上传");
            }
            if (task.done()) {
                return new Progress(total, "SKIPPED".equals(task.status()) ? null : upload.path(), true);
            }
            return append(session, upload, task, offset, conflict, file);
        }), UPLOAD);
    }

    private Progress append(SftpSession session, Upload upload, State task, long offset, String conflict,
                            MultipartFile file) {
        String temp = upload.temp();
        var existing = session.stat(temp);
        if ((existing == null ? 0 : existing.size()) != offset) {
            throw new SftpFailure("上传位置已变化，请重试以继续传输");
        }
        if (existing == null || !file.isEmpty()) {
            try (var in = file.getInputStream()) {
                session.write(temp, in, offset);
            } catch (IOException e) {
                throw new SftpFailure("文件分片读取失败，请重试", e);
            }
        }
        long next = offset + file.getSize();
        if (SftpFileReader.regular(session, temp).size() != next) {
            throw new SftpFailure("上传分片不完整，请重试");
        }
        if (next < task.total()) {
            update(task.id(), next, "ACTIVE");
            return new Progress(next, upload.path(), false);
        }
        String target = files.commit(session, upload.connectionId(), temp, upload.path(), conflict, "上传文件", null);
        update(task.id(), next, target == null ? "SKIPPED" : "DONE");
        return new Progress(next, target, true);
    }

    private void update(long id, long offset, String status) {
        jdbc.update("UPDATE tool_sftp_transfer_task SET offset_bytes=?,status=?,updated_at=NOW() WHERE tenant_id=? AND id=?",
            offset, status, TenantContext.require(), id);
    }

    static void validateConflict(String conflict) {
        if (conflict == null || !List.of("skip", "rename", "overwrite").contains(conflict)) {
            throw new SftpFailure("请选择同名文件的处理方式");
        }
    }
}
