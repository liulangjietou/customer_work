SET NAMES utf8mb4;

-- 售后处理台：审批结果回写售后单，退换货与发票有处理记录，超时未处理只提醒一次。
-- 三张表各用一条 ALTER 完成（MySQL 8 单条 DDL 原子），以该条里的一列判断是否已执行，可重复运行。
SET @v31_approval := (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'cw_approval' AND COLUMN_NAME = 'refund_no');
SET @v31_sql := IF(@v31_approval = 0,
    'ALTER TABLE `cw_approval`
        ADD COLUMN `refund_no` VARCHAR(64) NULL COMMENT ''关联售后工单号（cw_refund.refund_no）'',
        ADD COLUMN `reminded_at_ms` BIGINT NOT NULL DEFAULT 0 COMMENT ''超时提醒发出时间（0=未提醒）'',
        ADD INDEX `idx_approval_refund` (`tenant_id`, `refund_no`)',
    'SELECT 1');
PREPARE v31_stmt FROM @v31_sql; EXECUTE v31_stmt; DEALLOCATE PREPARE v31_stmt;

SET @v31_refund := (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'cw_refund' AND COLUMN_NAME = 'handled_at_ms');
SET @v31_sql := IF(@v31_refund = 0,
    'ALTER TABLE `cw_refund`
        MODIFY COLUMN `status` VARCHAR(16) NOT NULL COMMENT ''状态：PENDING/APPROVED/DENIED/COMPLETED'',
        ADD COLUMN `operator` VARCHAR(64) NULL COMMENT ''最近处理人'',
        ADD COLUMN `handle_note` VARCHAR(500) NULL COMMENT ''最近处理说明'',
        ADD COLUMN `handled_at_ms` BIGINT NOT NULL DEFAULT 0 COMMENT ''最近处理时间戳（毫秒，0=未处理）'',
        ADD INDEX `idx_refund_desk` (`tenant_id`, `status`, `created_at_ms`)',
    'SELECT 1');
PREPARE v31_stmt FROM @v31_sql; EXECUTE v31_stmt; DEALLOCATE PREPARE v31_stmt;

SET @v31_invoice := (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'cw_invoice_request' AND COLUMN_NAME = 'handled_at_ms');
SET @v31_sql := IF(@v31_invoice = 0,
    'ALTER TABLE `cw_invoice_request`
        MODIFY COLUMN `status` VARCHAR(16) NOT NULL DEFAULT ''PENDING'' COMMENT ''状态：PENDING/ISSUED/REJECTED'',
        ADD COLUMN `invoice_no` VARCHAR(64) NULL COMMENT ''发票号码（开具后登记）'',
        ADD COLUMN `operator` VARCHAR(64) NULL COMMENT ''处理人'',
        ADD COLUMN `handle_note` VARCHAR(500) NULL COMMENT ''处理说明'',
        ADD COLUMN `handled_at_ms` BIGINT NOT NULL DEFAULT 0 COMMENT ''处理时间戳（毫秒，0=未处理）'',
        ADD INDEX `idx_invoice_desk` (`tenant_id`, `status`, `created_at_ms`)',
    'SELECT 1');
PREPARE v31_stmt FROM @v31_sql; EXECUTE v31_stmt; DEALLOCATE PREPARE v31_stmt;

-- 存量关联：同租户同订单恰好各有一条退款单与一条退款审批时才认定是同一笔，其余保持未关联由人工处理。
UPDATE `cw_approval` a
JOIN (SELECT `tenant_id`, `order_id`, MIN(`refund_no`) AS `refund_no` FROM `cw_refund`
      WHERE `type` = 'REFUND' GROUP BY `tenant_id`, `order_id` HAVING COUNT(*) = 1) r
  ON r.`tenant_id` = a.`tenant_id` AND r.`order_id` = a.`order_id`
JOIN (SELECT `tenant_id`, `order_id` FROM `cw_approval`
      WHERE `type` = 'REFUND' GROUP BY `tenant_id`, `order_id` HAVING COUNT(*) = 1) single
  ON single.`tenant_id` = a.`tenant_id` AND single.`order_id` = a.`order_id`
SET a.`refund_no` = r.`refund_no`
WHERE a.`type` = 'REFUND' AND a.`refund_no` IS NULL;

-- 已经审批过的单据补回结论，否则客户查询进度会一直是“待人工复核”。
UPDATE `cw_refund` r
JOIN `cw_approval` a ON a.`tenant_id` = r.`tenant_id` AND a.`refund_no` = r.`refund_no`
SET r.`status` = IF(a.`execution_status` = 'EXECUTED', 'COMPLETED', a.`status`),
    r.`operator` = a.`operator`,
    r.`handle_note` = LEFT(a.`decision_note`, 500),
    r.`handled_at_ms` = COALESCE(a.`decided_at_ms`, 0)
WHERE r.`status` = 'PENDING' AND a.`status` IN ('APPROVED', 'DENIED');
