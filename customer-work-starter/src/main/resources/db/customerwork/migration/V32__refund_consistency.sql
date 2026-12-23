SET NAMES utf8mb4;

-- 退款受理去重与付款结果同步。两张表各用一条 ALTER 完成（MySQL 8 单条 DDL 原子），可重复运行。
SET @v32_refund := (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'cw_refund' AND COLUMN_NAME = 'request_no');
SET @v32_sql := IF(@v32_refund = 0,
    'ALTER TABLE `cw_refund`
        ADD COLUMN `request_no` CHAR(64) NULL COMMENT ''业务请求号（仅待处理期间有值，识别重试）'' AFTER `new_spec`,
        ADD UNIQUE INDEX `uk_refund_request` (`tenant_id`, `request_no`)',
    'SELECT 1');
PREPARE v32_stmt FROM @v32_sql; EXECUTE v32_stmt; DEALLOCATE PREPARE v32_stmt;

SET @v32_approval := (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'cw_approval' AND COLUMN_NAME = 'write_back_status');
SET @v32_sql := IF(@v32_approval = 0,
    'ALTER TABLE `cw_approval`
        ADD COLUMN `executed_by` VARCHAR(64) NULL COMMENT ''款项付出的登记人（自动执行为 system）'',
        ADD COLUMN `executed_at_ms` BIGINT NOT NULL DEFAULT 0 COMMENT ''款项付出的登记时间（0=未付出）'',
        ADD COLUMN `write_back_status` VARCHAR(16) NOT NULL DEFAULT ''NONE'' COMMENT ''售后工单同步进度：NONE/PENDING/SYNCED'',
        ADD INDEX `idx_approval_write_back` (`write_back_status`, `executed_at_ms`)',
    'SELECT 1');
PREPARE v32_stmt FROM @v32_sql; EXECUTE v32_stmt; DEALLOCATE PREPARE v32_stmt;

-- 升级前已付款但售后工单仍停在“已通过”的，交给巡检补写。
UPDATE `cw_approval` a
JOIN `cw_refund` r ON r.`tenant_id` = a.`tenant_id` AND r.`refund_no` = a.`refund_no`
SET a.`write_back_status` = 'PENDING',
    a.`executed_by` = COALESCE(a.`executed_by`, 'system'),
    a.`executed_at_ms` = IF(a.`executed_at_ms` = 0, COALESCE(a.`decided_at_ms`, 0), a.`executed_at_ms`)
WHERE a.`write_back_status` = 'NONE' AND a.`execution_status` = 'EXECUTED' AND r.`status` = 'APPROVED';
