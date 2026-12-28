package com.richard.fyoung.customertools.sftp;

import java.nio.charset.StandardCharsets;

/** 所有 UI 路径均相对于已授权根目录，且不允许 JSch 把文件名展开成一批文件。 */
public final class SftpPaths {
    public static final String TEMP_PREFIX = ".cw-sftp-";
    private static final int MAX_BYTES = 4096;
    private static final int MAX_DEPTH = 128;

    private SftpPaths() {}

    /** 校验虚拟绝对路径并去除非根目录的尾部分隔符。 */
    public static String path(String value) {
        if (value == null || value.contains("//") || !value.startsWith("/") || value.length() > 2048
                || value.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new SftpFailure("请使用不超过 2048 字符且不超过 4096 字节的绝对路径");
        }
        if (value.equals("/")) {
            return value;
        }
        String path = value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
        String[] parts = path.substring(1).split("/", -1);
        if (parts.length > MAX_DEPTH) {
            throw new SftpFailure("目录层级超过限制");
        }
        for (String part : parts) {
            if (!safeName(part)) {
                throw new SftpFailure("路径不能包含空段、点目录、通配符、反斜杠或控制字符");
            }
        }
        return path;
    }

    static boolean safeName(String name) {
        return !name.isEmpty() && !name.equals(".") && !name.equals("..")
                && name.chars().noneMatch(c -> Character.isISOControl(c) || "/\\*?".indexOf(c) >= 0);
    }

    static boolean temporary(String name) {
        return name.regionMatches(true, 0, TEMP_PREFIX, 0, TEMP_PREFIX.length());
    }

    static String child(String parent, String name) {
        return parent.equals("/") ? "/" + name : parent + "/" + name;
    }
}
