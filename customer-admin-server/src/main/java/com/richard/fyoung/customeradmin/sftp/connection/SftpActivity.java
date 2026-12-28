package com.richard.fyoung.customeradmin.sftp.connection;

import java.time.LocalDateTime;
import java.util.List;

/** 连接相关的只读视图，不携带凭据或原始请求。 */
public final class SftpActivity {
    private SftpActivity() {}

    public enum Kind { BOOKMARK, RECENT }

    public record Location(long id, long connectionId, String path) {}

    public record Locations(List<Location> bookmarks, List<Location> recent) {}

    public record Log(long id, long userId, String action, String path, boolean success, LocalDateTime createdAt) {}

    public record Subject(long id, String label) {}

    public record Subjects(List<Subject> users, List<Subject> roles) {}
}
