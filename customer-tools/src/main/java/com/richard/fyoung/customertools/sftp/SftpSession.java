package com.richard.fyoung.customertools.sftp;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;

import java.io.InputStream;
import java.util.List;

/**
 * 单请求单通道。流关闭前不能在同一通道执行其他操作，跨目录流式复制也应使用两条连接。
 * 逐段 lstat，拒绝软链及特殊设备；有外部并发写权限时还需服务端 chroot 隔离。
 */
public final class SftpSession implements AutoCloseable {
    private final Session session;
    private final ChannelSftp channel;
    private final String root;
    private final String fingerprint;
    private final DirectoryCache cache;
    private final String scope;

    SftpSession(Session session, ChannelSftp channel, SftpConfig config, DirectoryCache cache, String scope) {
        this.session = session;
        this.channel = channel;
        this.cache = cache;
        this.scope = scope;
        this.fingerprint = config.fingerprint();
        this.root = config.root().equals(".") ? SftpPaths.path(run(channel::getHome)) : config.root();
        require("/", true);
    }

    /** 返回当前远端状态，路径不存在时返回 null。 */
    public SftpEntry stat(String path) {
        String normalized = SftpPaths.path(path);
        String remote = remote(normalized);
        int start = 1;
        while (true) {
            int slash = remote.indexOf('/', start);
            String current = slash < 0 ? remote : remote.substring(0, slash);
            SftpATTRS attrs;
            try {
                attrs = channel.lstat(current);
            } catch (SftpException e) {
                if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) {
                    return null;
                }
                throw failure(e);
            }
            if (!attrs.isDir() && !attrs.isReg()) {
                throw new SftpFailure("禁止访问软链接或特殊文件");
            }
            if (slash < 0) {
                return SftpEntry.of(normalized, attrs);
            }
            if (!attrs.isDir()) {
                throw new SftpFailure("路径中包含非目录项");
            }
            start = slash + 1;
        }
    }

    /** 真实读取不分页的目录，供递归操作使用。跳过软链、伪目录和传输中的临时文件。 */
    public List<SftpEntry> list(String path) {
        return scan(require(path, true).path());
    }

    /** 元数据快照在远端目录校验通过后才可用，分页之间不会复用已经撤销的连接权限。 */
    public SftpPage list(String path, SftpQuery query) {
        String normalized = require(path, true).path();
        DirectoryCache.Key key = new DirectoryCache.Key(scope, session.getHost(), session.getPort(),
                fingerprint, session.getUserName(), root, normalized);
        return query.filter(cache.list(key, query.refresh(), () -> scan(normalized)));
    }

    private List<SftpEntry> scan(String path) {
        DirectoryScan scan = new DirectoryScan(false);
        scanDirectory(path, scan);
        return scan.entries();
    }

    private void scanDirectory(String path, DirectoryScan scan) {
        try {
            channel.ls(remote(path), item -> scan.visit(path, item));
        } catch (SftpException e) {
            throw failure(e);
        }
        scan.check();
    }

    /** 从指定字节位置流式读取。由调用者在使用完毕后关闭输入流。 */
    public InputStream read(String path, long offset) {
        SftpEntry entry = require(path, false);
        if (offset < 0 || offset > entry.size()) {
            throw new SftpFailure("读取偏移量超出文件范围，请刷新后重试");
        }
        return run(() -> channel.get(remote(entry.path()), null, offset));
    }

    /** 首段只写入新文件。续传传入剩余片段，APPEND 按远端长度定位，不跳过片段中的字节。 */
    public void write(String path, InputStream source, long offset) {
        String target = writable(path);
        SftpEntry current = stat(target);
        // 首段在服务端建好空文件后也可能中断。仅保留名下的暂存文件允许从零续传。
        boolean create = current == null && offset == 0;
        boolean resume = current != null && !current.directory() && current.size() == offset
                && (offset > 0 || current.name().startsWith(SftpPaths.TEMP_PREFIX));
        if (offset < 0 || (!create && !resume)) {
            throw new SftpFailure("目标已存在或续传偏移不一致，请重新获取上传进度");
        }
        mutate(() -> channel.put(source, remote(target), create ? ChannelSftp.OVERWRITE : ChannelSftp.APPEND));
    }

    /** 只用同目录重命名提交，绝不通过先删除旧文件再改名的方式降级。 */
    public void replace(String temp, String target) {
        String source = require(temp, false).path();
        String destination = writable(target);
        if (source.equals(destination) || !parent(source).equals(parent(destination))) {
            throw new SftpFailure("仅可使用同目录中的另一个文件替换目标");
        }
        SftpEntry existing = stat(destination);
        if (existing != null) {
            if (existing.directory()) {
                throw new SftpFailure("不能用文件替换目录");
            }
            if (!"1".equals(channel.getExtension("posix-rename@openssh.com"))) {
                throw new SftpFailure("当前服务器未提供原子替换能力，请另存为新文件");
            }
            chmod(source, Integer.parseInt(existing.permissions(), 8));
        }
        mutate(() -> channel.rename(remote(source), remote(destination)));
    }

    /** 普通改名和移动拒绝覆盖已有条目。 */
    public void rename(String from, String to) {
        String source = writable(from);
        String destination = writable(to);
        if (stat(source) == null) {
            throw new SftpFailure("源文件或目录不存在");
        }
        if (stat(destination) != null || destination.startsWith(source + "/")) {
            throw new SftpFailure("目标已存在或位于源目录内部");
        }
        mutate(() -> channel.rename(remote(source), remote(destination)));
    }

    /** 创建一级目录。 */
    public void mkdir(String path) {
        String target = writable(path);
        if (stat(target) != null) {
            throw new SftpFailure("同名文件或目录已存在");
        }
        mutate(() -> channel.mkdir(remote(target)));
    }

    /** SFTP v3 修改时间是无符号的秒数。只给复制的文件设置源时间，避免重复同步。 */
    public void setModifiedAt(String path, long millis) {
        long seconds = millis / 1000;
        if (millis < 0 || seconds > 0xffff_ffffL) {
            throw new SftpFailure("文件修改时间超出 SFTP 支持范围");
        }
        String file = require(path, false).path();
        mutate(() -> channel.setMtime(remote(file), (int) seconds));
    }

    /** 先完整遍历，不用缓存。预检失败时不做任何删除；通过后按子项在前的顺序删除。 */
    public void deleteTree(String path) {
        String target = writable(path);
        for (String segment : target.split("/")) {
            if (SftpPaths.temporary(segment)) {
                throw new SftpFailure("不能删除传输中的临时文件");
            }
        }
        SftpEntry first = stat(target);
        if (first == null) {
            throw new SftpFailure("文件或目录不存在");
        }
        DirectoryScan plan = new DirectoryScan(true);
        plan.add(first);
        // 仅遍历前面发现的目录，追加到同一个列表，避免递归开销和多目录绕过总量限制。
        for (int i = 0; i < plan.size(); i++) {
            SftpEntry entry = plan.get(i);
            if (entry.directory()) {
                scanDirectory(require(entry.path(), true).path(), plan);
            }
        }
        for (int i = plan.size() - 1; i >= 0; i--) {
            SftpEntry entry = plan.get(i);
            SftpEntry current = stat(entry.path());
            // 删除子项会改变父目录时间和大小，只有普通文件才能完整比较属性。
            if (current == null || (entry.directory() ? !current.directory() : !entry.equals(current))) {
                throw new SftpFailure("目录内容已变化，已停止删除，请刷新后核对");
            }
            remove(current);
        }
    }

    /** 仅删除文件或空目录。 */
    public void delete(String path) {
        String target = writable(path);
        SftpEntry existing = stat(target);
        if (existing == null) {
            throw new SftpFailure("文件或目录不存在");
        }
        remove(existing);
    }

    private void remove(SftpEntry entry) {
        if (entry.directory()) {
            mutate(() -> channel.rmdir(remote(entry.path())));
        } else {
            mutate(() -> channel.rm(remote(entry.path())));
        }
    }

    /** 只允许普通读写执行权限，拒绝特权位。 */
    public void chmod(String path, int mode) {
        String target = writable(path);
        if (mode < 0 || mode > 0777) {
            throw new SftpFailure("权限范围为八进制 000 至 777");
        }
        if (stat(target) == null) {
            throw new SftpFailure("文件或目录不存在");
        }
        mutate(() -> channel.chmod(mode, remote(target)));
    }

    private SftpEntry require(String path, boolean directory) {
        SftpEntry entry = stat(path);
        if (entry == null || entry.directory() != directory) {
            throw new SftpFailure(directory ? "远端目录不存在或路径不是目录" : "远端文件不存在或路径不是文件");
        }
        return entry;
    }

    private static String parent(String path) {
        return path.substring(0, path.lastIndexOf('/'));
    }

    private static String writable(String path) {
        String normalized = SftpPaths.path(path);
        if (normalized.equals("/")) {
            throw new SftpFailure("不能修改根目录");
        }
        return normalized;
    }

    private String remote(String path) {
        return root.equals("/") ? path : path.equals("/") ? root : root + path;
    }

    private void mutate(RemoteChange change) {
        try {
            change.apply();
        } catch (SftpException e) {
            throw failure(e);
        } finally {
            // 中断时远端也可能已接收若干字节。
            cache.invalidate(fingerprint);
        }
    }

    private static <T> T run(RemoteRead<T> read) {
        try {
            return read.get();
        } catch (SftpException e) {
            throw failure(e);
        }
    }

    private static SftpFailure failure(SftpException e) {
        String message = switch (e.id) {
            case ChannelSftp.SSH_FX_PERMISSION_DENIED -> "远端拒绝访问，请检查文件权限";
            case ChannelSftp.SSH_FX_NO_SUCH_FILE -> "远端文件或目录不存在";
            case ChannelSftp.SSH_FX_NO_CONNECTION, ChannelSftp.SSH_FX_CONNECTION_LOST -> "连接中断，请重试";
            default -> "远端操作失败，请检查路径、权限、目录是否为空及服务器可用空间";
        };
        return new SftpFailure(message, e);
    }

    @FunctionalInterface
    private interface RemoteRead<T> {
        T get() throws SftpException;
    }

    @FunctionalInterface
    private interface RemoteChange {
        void apply() throws SftpException;
    }

    @Override
    public void close() {
        try {
            channel.disconnect();
        } finally {
            session.disconnect();
        }
    }
}
