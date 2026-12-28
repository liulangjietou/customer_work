-- 平台全局的 SFTP 内网访问策略，仅允许一条配置。初始禁用，首次保存前无更新人及更新时间。
SET NAMES utf8mb4;

CREATE TABLE tool_sftp_allowlist (
    id TINYINT NOT NULL,
    enabled TINYINT NOT NULL DEFAULT 0,
    hosts TEXT NOT NULL COMMENT '每行一个允许访问的主机名或 IP',
    revision BIGINT NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    updated_by BIGINT NULL,
    updated_at DATETIME NULL DEFAULT NULL ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT chk_sftp_allowlist_singleton CHECK (id = 1),
    CONSTRAINT chk_sftp_allowlist_enabled CHECK (enabled IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SFTP 内网访问白名单';

INSERT INTO tool_sftp_allowlist (id, hosts) VALUES (1, '');
