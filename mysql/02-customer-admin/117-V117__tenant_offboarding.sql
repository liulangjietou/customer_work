-- 退租数据的归档、交付、擦除与回执。
-- 两张任务表是平台侧的退租证据，擦除租户数据时必须保留，不参与归档。
CREATE TABLE `sys_tenant_offboarding_task` (
    `id`                    VARCHAR(36)   NOT NULL,
    `seq`                   BIGINT        NOT NULL AUTO_INCREMENT COMMENT '严格写入顺序',
    `tenant_id`             VARCHAR(64)   NOT NULL COMMENT '退租租户编码',
    `active_key`            VARCHAR(64)   NULL COMMENT '当前有效任务写租户编码，被新归档取代后置空；唯一键保证同租户只有一个有效任务',
    `status`                VARCHAR(24)   NOT NULL COMMENT 'ARCHIVING/ARCHIVE_FAILED/ARCHIVED/ARCHIVE_STALE/ARCHIVE_EXPIRED/SUPERSEDED/ERASING/ERASE_FAILED/ERASED',
    `requested_by`          BIGINT        NULL COMMENT '发起人ID',
    `requested_by_name`     VARCHAR(64)   NULL COMMENT '发起人账号快照',
    `archive_object`        VARCHAR(255)  NULL COMMENT '归档包对象键',
    `archive_bytes`         BIGINT        NULL COMMENT '归档包字节数',
    `archive_sha256`        CHAR(64)      NULL COMMENT '归档包 SHA-256',
    `archived_at_ms`        BIGINT        NULL COMMENT '归档完成时间',
    `archive_expires_at_ms` BIGINT        NULL COMMENT '归档包到期时间，到期后不可下载并被删除',
    `archive_purged_at_ms`  BIGINT        NULL COMMENT '归档包实际删除时间',
    `download_count`        INT           NOT NULL DEFAULT 0 COMMENT '下载次数',
    `last_downloaded_at_ms` BIGINT        NULL COMMENT '最近下载时间',
    `delivered_at_ms`       BIGINT        NULL COMMENT '确认客户已收到完整归档的时间',
    `delivered_by_name`     VARCHAR(64)   NULL COMMENT '确认交付的账号快照',
    `governed_request_id`   VARCHAR(36)   NULL COMMENT '批准擦除的双人复核请求ID',
    `governed_tenant_id`    VARCHAR(64)   NULL COMMENT '复核请求所在租户',
    `erase_started_at_ms`   BIGINT        NULL COMMENT '核对通过、开始删除的时间；非空表示已有数据被删除',
    `erased_at_ms`          BIGINT        NULL COMMENT '擦除完成时间',
    `receipt_json`          MEDIUMTEXT    NULL COMMENT '擦除回执',
    `receipt_sha256`        CHAR(64)      NULL COMMENT '擦除回执 SHA-256，同时写入治理审计链',
    `attempts`              INT           NOT NULL DEFAULT 0 COMMENT '当前阶段失败次数',
    `next_attempt_at_ms`    BIGINT        NOT NULL DEFAULT 0,
    `lease_owner`           VARCHAR(128)  NULL,
    `lease_until_ms`        BIGINT        NOT NULL DEFAULT 0,
    `last_error`            VARCHAR(1000) NULL,
    `created_at_ms`         BIGINT        NOT NULL,
    `updated_at_ms`         BIGINT        NOT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_tenant_offboarding_seq` (`seq`),
    UNIQUE KEY `uk_tenant_offboarding_active` (`active_key`),
    KEY `idx_tenant_offboarding_tenant` (`tenant_id`, `seq`),
    KEY `idx_tenant_offboarding_due` (`status`, `next_attempt_at_ms`, `lease_until_ms`),
    KEY `idx_tenant_offboarding_expiry` (`archive_purged_at_ms`, `archive_expires_at_ms`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '租户退租归档与擦除任务';

CREATE TABLE `sys_tenant_offboarding_item` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT,
    `tenant_id`       VARCHAR(64)  NOT NULL COMMENT '退租租户编码',
    `task_id`         VARCHAR(36)  NOT NULL COMMENT 'sys_tenant_offboarding_task.id',
    `store_name`      VARCHAR(32)  NOT NULL COMMENT '存储位置',
    `item_name`       VARCHAR(128) NOT NULL COMMENT '表名或对象分组名',
    `disposition`     VARCHAR(16)  NOT NULL COMMENT 'ERASE 归档后擦除 / RETAIN 归档但保留 / ERASE_ONLY 只擦除',
    `archived_count`  BIGINT       NOT NULL DEFAULT 0 COMMENT '归档的行数或对象数',
    `archived_bytes`  BIGINT       NOT NULL DEFAULT 0 COMMENT '归档内容字节数',
    `archived_sha256` CHAR(64)     NULL COMMENT '归档内容 SHA-256，擦除前据此核对数据没有变化',
    `residual_count`  BIGINT       NULL COMMENT '擦除后复查仍存在的数量；空表示未擦除',
    `note`            VARCHAR(500) NULL COMMENT '保留理由或补充说明',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_tenant_offboarding_item` (`task_id`, `store_name`, `item_name`),
    KEY `idx_tenant_offboarding_item_tenant` (`tenant_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '租户退租数据清单';

ALTER TABLE `sys_tenant`
    ADD COLUMN `data_erase_started_at_ms` BIGINT NULL COMMENT '开始擦除业务数据的时间；非空后日账单不再重建该租户，避免按已删除的调用记录清空历史账单';

-- 下载归档会带走租户全部业务数据，是独立的数据出口，与发起归档分开授权；两者都不隐式授予任何角色。
INSERT INTO `sys_permission` (`parent_id`, `perm_name`, `perm_code`, `type`, `sort`)
SELECT `p`.`id`, '退租归档与擦除', 'tenant:offboard', 2, 4
FROM `sys_permission` `p`
WHERE `p`.`perm_code` = 'tenant:view'
  AND NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `perm_code` = 'tenant:offboard');

INSERT INTO `sys_permission` (`parent_id`, `perm_name`, `perm_code`, `type`, `sort`)
SELECT `p`.`id`, '下载退租归档', 'tenant:archive-download', 2, 5
FROM `sys_permission` `p`
WHERE `p`.`perm_code` = 'tenant:view'
  AND NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `perm_code` = 'tenant:archive-download');
