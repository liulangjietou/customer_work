-- 智能体级模型调用参数：随发布下发到客服端，工作台与草稿试用同样生效。
-- 全部可空：NULL 表示沿用客服端部署配置（工作台为厂商默认），存量智能体行为不变。
ALTER TABLE `ai_agent`
    ADD COLUMN `temperature`            DECIMAL(3, 2) NULL COMMENT '采样温度 0~2（null=沿用部署配置）',
    ADD COLUMN `max_tokens`             INT           NULL COMMENT '单次答复最大 token 数（null=沿用部署配置）',
    ADD COLUMN `top_p`                  DECIMAL(3, 2) NULL COMMENT '核采样 topP 0.01~1（null=沿用部署配置）',
    ADD COLUMN `model_retry_attempts`   INT           NULL COMMENT '模型调用失败后的重试次数（null=沿用部署配置，0=关闭）',
    ADD COLUMN `model_retry_backoff_ms` INT           NULL COMMENT '首次重试前的等待毫秒（null=默认500）';
