-- SFTP 只在内网后台提供。网络配置权限专属控制面，文件访问还必须有当前连接的授权。
SET NAMES utf8mb4;

INSERT INTO sys_permission (parent_id, perm_name, perm_code, type, path, icon, icon_type, sort)
VALUES (0, '工具中心', 'tools', 1, '', 'Tools', 'library', 10);

INSERT INTO sys_permission (parent_id, perm_name, perm_code, type, path, icon, icon_type, sort)
SELECT id, 'SFTP 文件管理', 'sftp:view', 1, '/tools/sftp', 'FolderOpened', 'library', 1
FROM sys_permission WHERE perm_code='tools';

INSERT INTO sys_permission (parent_id, perm_name, perm_code, type, sort)
SELECT id, '配置 SFTP 服务器', 'sftp-admin:create', 2, 1
FROM sys_permission WHERE perm_code='sftp:view';

-- 表默认使用统一排序规则。租户、远端路径、用户及密钥等身份列单独区分大小写。
-- 分组名跟随连接。没有成员的分组不保留，分享后仍展示连接原分组。
CREATE TABLE tool_sftp_connection (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    owner_id BIGINT NOT NULL,
    name VARCHAR(128) NOT NULL,
    group_name VARCHAR(128) NOT NULL DEFAULT '',
    remark VARCHAR(500) NOT NULL DEFAULT '',
    host VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    port INT NOT NULL,
    username VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    login_mode VARCHAR(16) NOT NULL,
    password_cipher TEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
    private_key_cipher MEDIUMTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
    passphrase_cipher TEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
    fingerprint VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    root_path VARCHAR(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    connect_timeout_ms INT NOT NULL,
    read_timeout_ms INT NOT NULL,
    date_mode VARCHAR(16) NOT NULL,
    date_template VARCHAR(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_sftp_owner (tenant_id, owner_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SFTP 私有连接';

CREATE TABLE tool_sftp_connection_permission (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    connection_id BIGINT NOT NULL,
    subject_type VARCHAR(8) NOT NULL,
    subject_id BIGINT NOT NULL,
    permissions VARCHAR(128) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sftp_subject (tenant_id, connection_id, subject_type, subject_id),
    KEY idx_sftp_subject (tenant_id, subject_type, subject_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SFTP 连接用户及角色授权';

CREATE TABLE tool_sftp_location (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    user_id BIGINT NOT NULL,
    connection_id BIGINT NOT NULL,
    kind VARCHAR(16) NOT NULL,
    path VARCHAR(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    path_hash CHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    visited_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_sftp_location (tenant_id, user_id, connection_id, kind, path_hash),
    KEY idx_sftp_recent (tenant_id, user_id, kind, visited_at),
    KEY idx_sftp_location_connection (tenant_id, connection_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SFTP 个人收藏与最近访问目录';

CREATE TABLE tool_sftp_operation_log (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    connection_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    action VARCHAR(64) NOT NULL,
    path VARCHAR(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    success BOOLEAN NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_sftp_audit (tenant_id, connection_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SFTP 操作审计';

CREATE TABLE tool_sftp_file_version (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    connection_id BIGINT NOT NULL,
    path VARCHAR(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    path_hash CHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    version_no INT NOT NULL,
    object_key VARCHAR(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    size_bytes BIGINT NOT NULL,
    digest CHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    user_id BIGINT NOT NULL,
    username VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
    publish_status VARCHAR(16) NOT NULL DEFAULT 'SAVED' COMMENT 'SAVED 已确认写入，UNCERTAIN 结果待核实',
    remark VARCHAR(500),
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sftp_version (tenant_id, connection_id, path_hash, version_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SFTP 文件历史版本，正文由对象存储保管';

CREATE TABLE tool_sftp_transfer_task (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    connection_id BIGINT NOT NULL,
    path VARCHAR(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    upload_id CHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    user_id BIGINT NOT NULL,
    total_bytes BIGINT NOT NULL,
    offset_bytes BIGINT NOT NULL DEFAULT 0,
    status VARCHAR(32) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sftp_upload (tenant_id, connection_id, user_id, upload_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SFTP 分片上传断点';
