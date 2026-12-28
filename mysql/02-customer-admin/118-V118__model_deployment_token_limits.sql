SET NAMES utf8mb4;

-- 同一资产可供多个部署或租户复用。部署未单独配置时沿用资产声明。
ALTER TABLE `ai_model_config`
    ADD COLUMN `context_window_override` INT DEFAULT NULL COMMENT '部署上下文窗口，空值沿用资产' AFTER `asset_id`,
    ADD COLUMN `max_output_tokens_override` INT DEFAULT NULL COMMENT '部署最大输出 Token，空值沿用资产' AFTER `context_window_override`;
