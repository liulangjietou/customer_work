package com.richard.fyoung.customertools.sftp;

import com.jcraft.jsch.SftpATTRS;

/** 虚拟绝对路径、毫秒时间戳与八进制权限，避免前端误把时间当秒或权限当十进制。 */
public record SftpEntry(String path, String name, boolean directory, long size,
                        long modifiedAt, String permissions, int uid, int gid) {
    static SftpEntry of(String path, SftpATTRS attrs) {
        String name = path.equals("/") ? path : path.substring(path.lastIndexOf('/') + 1);
        String mode = Integer.toOctalString(01000 | (attrs.getPermissions() & 0777)).substring(1);
        return new SftpEntry(path, name, attrs.isDir(), attrs.getSize(),
                Integer.toUnsignedLong(attrs.getMTime()) * 1000L, mode, attrs.getUId(), attrs.getGId());
    }
}
