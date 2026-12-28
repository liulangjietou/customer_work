package com.richard.fyoung.customeradmin.sftp.file;

import com.richard.fyoung.customeradmin.sftp.connection.SftpPermission;
import com.richard.fyoung.customertools.sftp.SftpEntry;
import com.richard.fyoung.customertools.sftp.SftpFailure;
import com.richard.fyoung.customertools.sftp.SftpSession;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ContentDisposition;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.List;

import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.DOWNLOAD;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.READ;

@Service
class SftpFileReader {
    private final SftpAccess access;
    private final FileHistory history;
    private final VersionStorage storage;

    SftpFileReader(SftpAccess access, FileHistory history, VersionStorage storage) {
        this.access = access;
        this.history = history;
        this.storage = storage;
    }

    List<FileHistory.Version> versions(long id, String path) {
        access.check(id, READ);
        return history.list(id, SftpAccess.file(path));
    }

    FilePreview preview(long id, String path, Long version, FilePreview.Options options) {
        return read(id, path, version, options, READ, "preview",
            (size, time, stream) -> FilePreview.read(path, size, time, options, version == null, stream));
    }

    record Range(long offset, Long length, Long expectedSize, Long expectedModifiedAt) {
        static final Range FULL = new Range(0, null, null, null);

        void check(long size, long modifiedAt) {
            if ((expectedSize != null && expectedSize != size)
                    || (expectedModifiedAt != null && expectedModifiedAt != modifiedAt)) {
                throw new SftpFailure("文件在下载期间已改变，请刷新列表后重新下载");
            }
        }
    }

    /** 分段下载按精确字节数返回，避免客户端把变短的文件当作完整结果。 */
    void download(long id, String path, Long version, Range range, boolean media,
                  HttpServletResponse response) {
        long offset = range.offset();
        Long length = range.length();
        String type = media ? FilePreview.mediaType(path) : "application/octet-stream";
        if (type == null || offset < 0 || (length != null && length <= 0)) {
            throw new SftpFailure("预览格式或下载范围无效");
        }
        read(id, path, version, new FilePreview.Options(offset, null, 0, 0, false), media ? READ : DOWNLOAD, media ? "media" : "download",
            (size, time, stream) -> {
                range.check(size, time);
                if (media && size > FilePreview.MEDIA_LIMIT) {
                    throw new SftpFailure("媒体文件超过 32 MiB，请下载查看");
                }
                long count = length == null ? size - offset : Math.min(length, size - offset);
                response.setHeader("Cache-Control", "private, no-store");
                response.setHeader("X-Content-Type-Options", "nosniff");
                response.setHeader("Content-Security-Policy", "sandbox");
                response.setContentType(type);
                response.setContentLengthLong(count);
                response.setHeader("Content-Disposition", (media ? ContentDisposition.inline() : ContentDisposition.attachment())
                    .filename(path.substring(path.lastIndexOf('/') + 1), StandardCharsets.UTF_8).build().toString());
                byte[] buffer = new byte[64 * 1024];
                while (count > 0) {
                    int n = stream.read(buffer, 0, (int) Math.min(buffer.length, count));
                    if (n < 0) {
                        throw new SftpFailure("下载期间文件已变化，请重新下载");
                    }
                    response.getOutputStream().write(buffer, 0, n);
                    count -= n;
                }
                return null;
            });
    }

    private interface Reader<T> {
        T read(long bytes, long time, InputStream source) throws IOException;
    }

    private <T> T read(long id, String path, Long versionId, FilePreview.Options options, SftpPermission permission,
                       String action, Reader<T> reader) {
        SftpAccess.file(path);
        long offset = options.offset();
        if (offset < 0) {
            throw new SftpFailure("偏移量不能为负数");
        }
        if (versionId == null) {
            return access.execute(id, path, action, session -> {
                SftpEntry entry = regular(session, path);
                try (InputStream stream = session.read(path, FilePreview.seekStart(options, entry.size()))) {
                    return reader.read(entry.size(), entry.modifiedAt(), stream);
                }
            }, permission);
        }
        // 历史版本仅依赖当前授权和对象存储，远程服务器停机仍可查阅。
        access.check(id, permission);
        var version = history.find(id, path, versionId);
        if (offset > version.sizeBytes()) {
            throw new SftpFailure("偏移量超出历史文件大小");
        }
        boolean success = false;
        try (var in = storage.open(version.objectKey(), FilePreview.seekStart(options, version.sizeBytes()))) {
            T result = reader.read(version.sizeBytes(),
                version.createdAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), in);
            success = true;
            return result;
        } catch (IOException e) {
            throw new SftpFailure("历史文件传输中断，请重试", e);
        } finally {
            access.audit(id, path, "history-" + action, success);
        }
    }

    static SftpEntry regular(SftpSession session, String path) {
        var entry = session.stat(path);
        if (entry == null || entry.directory()) {
            throw new SftpFailure("文件不存在或已变成目录");
        }
        return entry;
    }
}
