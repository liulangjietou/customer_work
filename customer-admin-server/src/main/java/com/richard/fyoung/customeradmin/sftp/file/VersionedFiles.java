package com.richard.fyoung.customeradmin.sftp.file;

import com.richard.fyoung.customertools.sftp.SftpEntry;
import com.richard.fyoung.customertools.sftp.SftpFailure;
import com.richard.fyoung.customertools.sftp.SftpPaths;
import com.richard.fyoung.customertools.sftp.SftpSession;
import com.richard.fyoung.customertools.sftp.preview.TextDocument;
import com.richard.fyoung.customertools.sftp.preview.TextPatchStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

import static com.richard.fyoung.customeradmin.sftp.file.SftpFileReader.regular;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.EDIT;

/** 写入同目录暂存文件，归档原文和候选文件后才允许替换。 */
@Service
class VersionedFiles {
    private static final Logger log = LoggerFactory.getLogger(VersionedFiles.class);
    private static final String CONFLICT = "远程文件已被修改，请保留本地内容并刷新后对比";
    private final FileHistory history;
    private final VersionStorage storage;
    private final SftpAccess access;

    VersionedFiles(FileHistory history, VersionStorage storage, SftpAccess access) {
        this.access = access;
        this.history = history;
        this.storage = storage;
    }

    @Transactional(rollbackFor = Exception.class)
    public void save(SftpSession session, Save request) throws IOException {
        long id = request.connectionId();
        String path = SftpAccess.file(request.path());
        if (FilePreview.workbook(path) || FilePreview.mediaType(path) != null) {
            throw new SftpFailure("此格式只支持预览，请修改后上传");
        }
        history.lock(id);
        SftpEntry entry = session.stat(path);
        if (request.segment()) {
            saveSegment(session, request, entry);
            return;
        }
        byte[] original = null;
        if (entry != null) {
            if (entry.directory() || entry.size() > TextDocument.EDIT_LIMIT) {
                throw new SftpFailure("只能编辑不超过 2 MiB 的文本文件");
            }
            original = readSmall(session, path);
        }
        String expected = original == null ? "NEW" : TextDocument.sha256(original);
        if (!expected.equals(request.revision())) {
            throw new SftpFailure(CONFLICT);
        }
        byte[] bytes = TextDocument.encode(request.text(), request.charset(), original);
        String temp = temporary(path);
        try {
            session.write(temp, new ByteArrayInputStream(bytes), 0);
            publish(session, id, temp, path, entry, request.remark(), TextDocument.sha256(bytes), expected);
        } finally {
            cleanup(session, temp);
        }
    }

    /** 双通道流式拼接，同时计算原始及新文件摘要。归档时再核对，拒绝中途发生的远端变动。 */
    private void saveSegment(SftpSession writer, Save request, SftpEntry entry) {
        if (entry == null || entry.directory() || entry.size() > SftpUploads.MAX_BYTES
                || !Objects.equals(request.expectedSize(), entry.size())
                || !Objects.equals(request.expectedModifiedAt(), entry.modifiedAt())
                || request.nextOffset() > entry.size()) {
            throw new SftpFailure(CONFLICT);
        }
        String temp = temporary(entry.path());
        var oldDigest = TextDocument.digest();
        var newDigest = TextDocument.digest();
        try {
            access.execute(request.connectionId(), entry.path(), "read-segment", reader -> {
                try (var source = new DigestInputStream(reader.read(entry.path(), 0), oldDigest);
                     var patch = new TextPatchStream(source, request.offset(), request.nextOffset(),
                         request.revision(), request.text(), request.charset());
                     var content = new DigestInputStream(patch, newDigest)) {
                    writer.write(temp, content, 0);
                }
                return null;
            }, EDIT);
            if (regular(writer, temp).size() > SftpUploads.MAX_BYTES) {
                throw new SftpFailure("修改后超过 1 GiB，请缩小内容");
            }
            publish(writer, request.connectionId(), temp, entry.path(), entry, request.remark(),
                HexFormat.of().formatHex(newDigest.digest()), HexFormat.of().formatHex(oldDigest.digest()));
        } finally {
            cleanup(writer, temp);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void restore(SftpSession session, Restore request) {
        long id = request.connectionId();
        String path = SftpAccess.file(request.path());
        history.lock(id);
        var version = history.find(id, path, request.versionId());
        var original = session.stat(path);
        String temp = temporary(path);
        try (InputStream in = storage.open(version.objectKey(), 0)) {
            session.write(temp, in, 0);
            String remark = request.remark() == null || request.remark().isBlank()
                ? "恢复至 V" + version.versionNo() : request.remark();
            publish(session, id, temp, path, original, remark, version.digest(), null);
        } catch (IOException e) {
            throw new SftpFailure("读取历史版本失败", e);
        } finally {
            cleanup(session, temp);
        }
    }

    /** 上传和远程复制也走相同的版本提交路径，避免绕过覆盖备份。 */
    @Transactional
    public String commit(SftpSession session, long id, String temp, String requested, String conflict,
                         String remark, String expectedDigest) {
        history.lock(id);
        String target = SftpAccess.file(requested);
        var existing = session.stat(target);
        if (existing != null && "skip".equals(conflict)) {
            session.delete(temp);
            return null;
        }
        if (existing != null && "rename".equals(conflict)) {
            target = unused(session, target);
            existing = null;
        }
        if (existing != null && !"overwrite".equals(conflict)) {
            throw new SftpFailure("目标已存在，请选择同名文件处理方式");
        }
        if (existing != null) {
            access.check(id, EDIT);
        }
        publish(session, id, temp, target, existing, remark, expectedDigest, null);
        return target;
    }

    private static String unused(SftpSession session, String path) {
        int dot = path.lastIndexOf('.');
        int split = dot > path.lastIndexOf('/') + 1 ? dot : path.length();
        for (int i = 1; i <= 100; i++) {
            String candidate = path.substring(0, split) + " (" + i + ")" + path.substring(split);
            if (session.stat(candidate) == null) {
                return candidate;
            }
        }
        throw new SftpFailure("同名文件过多，请指定其他文件名");
    }

    /** 服务端不支持跨资源事务，先完成可撤销的准备工作，最后一步才切换远程可见文件。 */
    private void publish(SftpSession session, long id, String temp, String path, SftpEntry before,
                         String remark, String expectedDigest, String revision) {
        if (before != null && before.directory()) {
            throw new SftpFailure("不能覆盖目录");
        }
        if (remark != null && remark.length() > 500) {
            throw new SftpFailure("版本备注不能超过 500 字");
        }
        long size = regular(session, temp).size();
        var candidate = storage.save(session.read(temp, 0), size);
        VersionStorage.Snapshot backup = null;
        boolean reserved = false;
        try {
            if (expectedDigest != null && !candidate.digest().equals(expectedDigest)) {
                throw new SftpFailure("暂存文件内容校验失败，原文件未修改");
            }
            if (before != null) {
                backup = storage.save(session.read(path, 0), before.size());
                if (revision != null && !revision.equals(backup.digest())) {
                    throw new SftpFailure(CONFLICT);
                }
            }
            if (!Objects.equals(before, session.stat(path))) {
                throw new SftpFailure(CONFLICT);
            }
            var version = history.prepare(id, path, backup, candidate, remark);
            reserved = true;
            if (backup != null && !version.keepBackup()) {
                storage.discard(backup);
            }
            // 此后断线无法推断远端是否已完成改名，保留两个版本供操作者核对。
            if (before == null) {
                session.rename(temp, path);
            } else {
                session.replace(temp, path);
            }
            history.confirm(id, path, version.number());
        } finally {
            if (!reserved) {
                storage.discard(candidate);
                if (backup != null) {
                    storage.discard(backup);
                }
            }
        }
    }

    private static byte[] readSmall(SftpSession session, String path) throws IOException {
        try (InputStream in = session.read(path, 0)) {
            return in.readNBytes(TextDocument.EDIT_LIMIT + 1);
        }
    }

    static String temporary(String path) {
        return path.substring(0, path.lastIndexOf('/') + 1) + SftpPaths.TEMP_PREFIX + UUID.randomUUID();
    }

    static void cleanup(SftpSession session, String path) {
        try {
            if (session.stat(path) != null) {
                session.delete(path);
            }
        } catch (SftpFailure e) {
            log.error("SFTP temporary file cleanup failed, errorCode={}", "SFTP_TEMP_CLEANUP", e);
        }
    }

    record Save(long connectionId, String path, String text, String charset, String revision, String remark,
                Long offset, Long nextOffset, Long expectedSize, Long expectedModifiedAt) {
        boolean segment() {
            return offset != null && nextOffset != null && expectedSize != null && expectedSize > TextDocument.EDIT_LIMIT;
        }
    }
    record Restore(long connectionId, String path, long versionId, String remark) {}
}
