package com.richard.fyoung.customeradmin.sftp.file;

import com.richard.fyoung.customertools.sftp.SftpEntry;
import com.richard.fyoung.customertools.sftp.SftpFailure;
import com.richard.fyoung.customertools.sftp.SftpPage;
import com.richard.fyoung.customertools.sftp.SftpQuery;
import com.richard.fyoung.customertools.sftp.SftpSession;
import com.richard.fyoung.customertools.sftp.preview.TextDocument;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestInputStream;
import java.util.HexFormat;

import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.DELETE;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.DOWNLOAD;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.EDIT;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.MANAGE;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.READ;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.UPLOAD;

@Service
@RequiredArgsConstructor
class SftpOperations {
    private final SftpAccess access;
    private final VersionedFiles files;

    record Change(long connectionId, String path, String action, String target, String mode) {}
    record Transfer(long connectionId, String path, long targetConnectionId, String target,
                    boolean move, String conflict) {}

    SftpPage list(long id, String path, SftpQuery query) {
        var result = access.execute(id, path, "list", session -> session.list(path, query), READ);
        if (query.page() == 1) {
            access.recent(id, path);
        }
        return result;
    }

    void change(Change request) {
        String path = SftpAccess.file(request.path());
        if (request.action() == null) {
            throw new SftpFailure("请选择文件操作");
        }
        var permission = switch (request.action()) {
            case "mkdir", "rename" -> EDIT;
            case "delete" -> DELETE;
            case "chmod" -> MANAGE;
            default -> throw new SftpFailure("不支持此文件操作");
        };
        access.execute(request.connectionId(), path, request.action(), session -> {
            switch (request.action()) {
                case "mkdir" -> {
                    var entry = session.stat(path);
                    if (entry == null) {
                        session.mkdir(path);
                    } else if (!entry.directory()) {
                        throw new SftpFailure("已存在同名文件");
                    }
                }
                case "rename" -> {
                    String target = SftpAccess.file(request.target());
                    if (!path.substring(0, path.lastIndexOf('/')).equals(target.substring(0, target.lastIndexOf('/')))) {
                        throw new SftpFailure("重命名不能更换目录，请使用移动操作");
                    }
                    session.rename(path, target);
                }
                case "delete" -> session.deleteTree(path);
                case "chmod" -> {
                    if (request.mode() == null || !request.mode().matches("0?[0-7]{3}")) {
                        throw new SftpFailure("请输入三位八进制权限");
                    }
                    session.chmod(path, Integer.parseInt(request.mode(), 8));
                }
            }
            return null;
        }, permission);
    }

    FilePreview save(VersionedFiles.Save request) {
        return access.execute(request.connectionId(), request.path(), "save", session -> {
            files.save(session, request);
            return readBack(session, request.path(), new FilePreview.Options(request.segment() ? request.offset() : 0, request.charset(), 0, 0, false));
        }, EDIT);
    }

    FilePreview restore(VersionedFiles.Restore request) {
        return access.execute(request.connectionId(), request.path(), "restore", session -> {
            files.restore(session, request);
            return readBack(session, request.path(), FilePreview.Options.FIRST);
        }, EDIT);
    }

    private static FilePreview readBack(SftpSession session, String path, FilePreview.Options options) {
        try {
            var current = SftpFileReader.regular(session, path);
            if (current.size() <= TextDocument.EDIT_LIMIT || options.offset() >= current.size()) {
                options = new FilePreview.Options(0, options.charset(), 0, 0, false);
            }
            try (var in = session.read(path, options.offset())) {
                return FilePreview.read(path, current.size(), current.modifiedAt(), options, true, in);
            }
        } catch (IOException | SftpFailure e) {
            throw new SftpFailure("文件已写入，重新打开失败，请刷新后查看", e);
        }
    }

    /** 两个独立通道流式中转。目标归档及内容校验均成功后，移动才允许删除未变动的源文件。 */
    String transfer(Transfer request) {
        String path = SftpAccess.file(request.path());
        String target = SftpAccess.file(request.target());
        SftpUploads.validateConflict(request.conflict());
        if (path.equals(target) && request.connectionId() == request.targetConnectionId()
                && !"rename".equals(request.conflict())) {
            throw new SftpFailure("源和目标不能是同一个文件");
        }
        if (request.move()) {
            if ("overwrite".equals(request.conflict())) {
                throw new SftpFailure("移动不能覆盖同名文件，请跳过或自动重命名");
            }
            access.check(request.connectionId(), DELETE);
        }
        return access.execute(request.connectionId(), path, request.move() ? "move" : "copy", source ->
            access.execute(request.targetConnectionId(), target, "receive", destination ->
                copy(source, destination, request), UPLOAD), DOWNLOAD);
    }

    private String copy(SftpSession source, SftpSession destination, Transfer request) throws IOException {
        var original = SftpFileReader.regular(source, request.path());
        String temp = VersionedFiles.temporary(request.target());
        var digest = TextDocument.digest();
        String result;
        String hash;
        try {
            try (var in = new DigestInputStream(source.read(request.path(), 0), digest)) {
                destination.write(temp, in, 0);
            }
            if (SftpFileReader.regular(destination, temp).size() != original.size()
                    || !original.equals(source.stat(request.path()))) {
                throw new SftpFailure("传输期间源文件有变化，请重试");
            }
            destination.setModifiedAt(temp, original.modifiedAt());
            hash = HexFormat.of().formatHex(digest.digest());
            result = files.commit(destination, request.targetConnectionId(), temp, request.target(),
                request.conflict(), "远程传输", hash);
        } finally {
            VersionedFiles.cleanup(destination, temp);
        }
        if (result != null && request.move()) {
            access.check(request.connectionId(), DELETE);
            verifyCopy(destination, result, hash);
            verifySource(source, original, hash);
            source.delete(request.path());
        }
        return result;
    }

    private static void verifyCopy(SftpSession destination, String path, String hash) throws IOException {
        try (var check = new DigestInputStream(destination.read(path, 0), TextDocument.digest())) {
            check.transferTo(OutputStream.nullOutputStream());
            if (!hash.equals(HexFormat.of().formatHex(check.getMessageDigest().digest()))) {
                throw new SftpFailure("目标文件复核失败，未删除源文件");
            }
        }
    }

    private static void verifySource(SftpSession source, SftpEntry original, String hash) throws IOException {
        try (var check = new DigestInputStream(source.read(original.path(), 0), TextDocument.digest())) {
            check.transferTo(OutputStream.nullOutputStream());
            if (!hash.equals(HexFormat.of().formatHex(check.getMessageDigest().digest()))) {
                throw new SftpFailure("目标已复制，源文件内容发生变化，未删除源文件");
            }
        }
        if (!original.equals(source.stat(original.path()))) {
            throw new SftpFailure("目标已复制，源文件状态变化，未删除源文件");
        }
    }
}
