package com.richard.fyoung.customertools.sftp;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.SftpATTRS;

import java.util.ArrayList;
import java.util.List;

/** 浏览列表可过滤不可操作的条目，删除预检必须拒绝整棵含此类条目的目录树。 */
final class DirectoryScan {
    private static final int MAX_ITEMS = 200_000;
    private static final int MAX_LIST_CHARS = 24_000_000;
    private final boolean deleting;
    private final List<SftpEntry> entries = new ArrayList<>();
    private int characters;
    private SftpFailure failure;

    DirectoryScan(boolean deleting) {
        this.deleting = deleting;
    }

    int visit(String path, ChannelSftp.LsEntry item) {
        String name = item.getFilename();
        if (".".equals(name) || "..".equals(name)) {
            return ChannelSftp.LsEntrySelector.CONTINUE;
        }
        SftpATTRS attrs = item.getAttrs();
        if (!SftpPaths.safeName(name) || SftpPaths.temporary(name) || (!attrs.isDir() && !attrs.isReg())) {
            if (deleting) {
                failure = new SftpFailure("目录含软链接、特殊文件、传输临时文件或不支持的文件名，未执行删除");
                return ChannelSftp.LsEntrySelector.BREAK;
            }
            return ChannelSftp.LsEntrySelector.CONTINUE;
        }
        try {
            String child = SftpPaths.child(path, name);
            if (deleting) {
                // 预先校验每条虚拟路径的字节数和最大层数，不能等到倒序删除时才发现非法路径。
                SftpPaths.path(child);
            }
            add(SftpEntry.of(child, attrs));
            return ChannelSftp.LsEntrySelector.CONTINUE;
        } catch (SftpFailure e) {
            // 让 JSch 正常关闭目录句柄后再抛错。
            failure = e;
            return ChannelSftp.LsEntrySelector.BREAK;
        }
    }

    void add(SftpEntry entry) {
        characters += entry.path().length() + entry.name().length();
        if (entries.size() >= MAX_ITEMS || characters > MAX_LIST_CHARS) {
            throw new SftpFailure(deleting ? "目录树过大，请分批删除" : "目录过大，请用日期目录模板定位至子目录");
        }
        entries.add(entry);
    }

    void check() {
        if (failure != null) {
            throw failure;
        }
    }

    int size() {
        return entries.size();
    }

    SftpEntry get(int index) {
        return entries.get(index);
    }

    List<SftpEntry> entries() {
        return List.copyOf(entries);
    }
}
