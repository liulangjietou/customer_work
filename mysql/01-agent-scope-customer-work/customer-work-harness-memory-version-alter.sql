SET NAMES utf8mb4;

-- 分层记忆增加存储版本：多副本按版本条件写入，清除后旧副本不能把内容写回。单条 ALTER，可重复运行。
SET @v33_memory := (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'cw_harness_memory' AND COLUMN_NAME = 'version');
SET @v33_sql := IF(@v33_memory = 0,
    'ALTER TABLE `cw_harness_memory`
        MODIFY COLUMN `scope_id` VARCHAR(512) NOT NULL COMMENT ''记忆主体标识'',
        MODIFY COLUMN `content` MEDIUMTEXT NOT NULL COMMENT ''整组记忆文件（相对路径到内容的 JSON）'',
        ADD COLUMN `version` BIGINT NOT NULL DEFAULT 1 COMMENT ''存储版本，每次写入或清除都变大'',
        ADD COLUMN `erased_version` BIGINT NOT NULL DEFAULT 0 COMMENT ''最近一次清除时的版本（0=从未清除）'',
        ADD COLUMN `conflicts_json` MEDIUMTEXT NULL COMMENT ''同文件冲突中未采用的内容，供人工恢复''',
    'SELECT 1');
PREPARE v33_stmt FROM @v33_sql; EXECUTE v33_stmt; DEALLOCATE PREPARE v33_stmt;
