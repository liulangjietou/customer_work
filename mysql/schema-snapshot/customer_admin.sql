-- ----------------------------------------------------------------------------
-- customer_admin 全量表结构快照（自动生成，请勿手工编辑）
-- ----------------------------------------------------------------------------
-- 生成方式：scripts/export-schema-snapshot.sh
--           新建临时空库执行 classpath:db/migration 的全部迁移后逐表导出，
--           自增当前值已抹除。
-- 对应版本：Flyway V120
-- 真源：customer-admin-server/src/main/resources/db/migration/
--       改结构一律新增迁移，改本文件不会生效。
-- 内容：全部表结构 + 迁移写入的系统种子数据（菜单权限树、角色、默认租户、admin 账号等）。
--       种子行里的 create_time/update_time 不进 INSERT，由建库时的默认值现场填充——
--       那两列的值是迁移执行那一秒，写死会让快照每次重新生成都不一样。
-- 用途：结构查阅与全新建库。执行完即可用 admin / admin 登录（超级管理员，
--       AuthService 检测到仍是初始密码会强制改密）。**不要对已有库执行**，
--       这里既没有 IF NOT EXISTS 保护，种子数据也会撞主键。
--       生产手工初始化仍按 mysql/02-customer-admin/ 的迁移副本顺序执行，
--       那条路径会留下 flyway_schema_history，之后能继续增量升级；本文件没有它，
--       建出来的库无法再走 Flyway 增量升级。
--       随迁移带出的示例配置（SQL 查询功能等）用 scripts/clear-demo-data.sh --public 清理。
-- 建库：CREATE DATABASE `customer_admin`
--         DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
-- COLLATE 说明：V100 全量对齐之后，本快照应只出现 utf8mb4_unicode_ci 一种排序规则；
--               再冒出 utf8mb4_0900_ai_ci 就是有人建表漏写了 COLLATE。MySQL 8 的规则：
--               建表语句写了 DEFAULT CHARSET=utf8mb4 却没写 COLLATE 时，用的是该字符集
--               的默认 collation(utf8mb4_0900_ai_ci) 而非库的；显式写了 COLLATE 的按其
--               声明；只有既不写 CHARSET 也不写 COLLATE 的表才继承上面的建库参数——
--               所以导出必须固定按上面的参数建库，换一套参数会让那几张表的输出跟着变。
-- ----------------------------------------------------------------------------

SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- ai_agent
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_agent` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `agent_name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '智能体名称',
  `agent_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '智能体编码（用于动态菜单路由，[a-z0-9-]+）',
  `model_id` bigint NOT NULL COMMENT '关联模型ID（必填）',
  `model_route_policy_id` bigint DEFAULT NULL COMMENT '绑定的 ai_model_route_policy.id；空=沿用主备模型链',
  `system_prompt` text COLLATE utf8mb4_unicode_ci COMMENT '系统提示词',
  `capabilities` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'chat' COMMENT '能力标识（逗号分隔：chat,vibecoding）',
  `icon` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '菜单图标',
  `status` tinyint NOT NULL DEFAULT '1' COMMENT '状态：0停用 / 1启用',
  `runtime_revision` bigint NOT NULL DEFAULT '0' COMMENT '运行时实例配置修订号',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除（会话历史归档保留）',
  `max_iters` int DEFAULT NULL COMMENT 'ReAct 最大迭代轮数（null=默认10）',
  `tool_timeout_seconds` int DEFAULT NULL COMMENT '工具执行超时秒数（null=框架默认5分钟）',
  `tool_max_attempts` int DEFAULT NULL COMMENT '工具执行最大尝试次数（null=框架默认1次）',
  `compress_trigger_msgs` int DEFAULT NULL COMMENT '上下文压缩触发消息数（null=使用系统默认压缩策略，仅当智能体具备长任务能力时生效）',
  `compress_keep_msgs` int DEFAULT NULL COMMENT '压缩后保留最近消息数（null=默认10）',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  `temperature` decimal(3,2) DEFAULT NULL COMMENT '采样温度 0~2（null=沿用部署配置）',
  `max_tokens` int DEFAULT NULL COMMENT '单次答复最大 token 数（null=沿用部署配置）',
  `top_p` decimal(3,2) DEFAULT NULL COMMENT '核采样 topP 0.01~1（null=沿用部署配置）',
  `model_retry_attempts` int DEFAULT NULL COMMENT '模型调用失败后的重试次数（null=沿用部署配置，0=关闭）',
  `model_retry_backoff_ms` int DEFAULT NULL COMMENT '首次重试前的等待毫秒（null=默认500）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_agent_code` (`agent_code`),
  KEY `idx_ai_agent_model` (`model_id`),
  KEY `idx_ai_agent_tenant` (`tenant_id`),
  KEY `idx_ai_agent_route_policy` (`tenant_id`,`model_route_policy_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='智能体配置';

-- ----------------------------------------------------------------------------
-- ai_agent_backup_model
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_agent_backup_model` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `agent_id` bigint NOT NULL COMMENT '智能体ID',
  `model_id` bigint NOT NULL COMMENT '备用模型ID',
  `sort_order` int NOT NULL DEFAULT '0' COMMENT '容错切换顺序（升序，越小越先尝试）',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_backup` (`agent_id`,`model_id`),
  KEY `idx_backup_model` (`model_id`),
  KEY `idx_ai_agent_backup_model_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='智能体-备用模型关联';

-- ----------------------------------------------------------------------------
-- ai_agent_draft
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_agent_draft` (
  `id` char(36) COLLATE utf8mb4_unicode_ci NOT NULL,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default',
  `owner_user_id` bigint NOT NULL,
  `agent_id` bigint DEFAULT NULL COMMENT '为空表示新建智能体草稿',
  `base_revision` bigint DEFAULT NULL COMMENT '开始编辑时的运行配置修订号',
  `title` varchar(200) COLLATE utf8mb4_unicode_ci NOT NULL,
  `configuration` json NOT NULL COMMENT '未完成的配置，不包含模型或工具凭据',
  `version` bigint NOT NULL DEFAULT '1' COMMENT '草稿并发编辑版本',
  `updated_at_ms` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_agent_draft_owner` (`tenant_id`,`owner_user_id`,`updated_at_ms`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='智能体个人配置草稿';

-- ----------------------------------------------------------------------------
-- ai_agent_draft_trial
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_agent_draft_trial` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `tenant_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `owner_user_id` bigint NOT NULL,
  `draft_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `draft_version` bigint NOT NULL,
  `input` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `request_fingerprint` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `configuration_fingerprint` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `frozen_configuration` json NOT NULL COMMENT '不包含凭据的服务器冻结配置与资源版本',
  `phase` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `result_json` json DEFAULT NULL,
  `error_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `accepted_at_ms` bigint NOT NULL,
  `deadline_at_ms` bigint NOT NULL,
  `finished_at_ms` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_draft_trial_owner` (`tenant_id`,`owner_user_id`,`draft_id`,`accepted_at_ms`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='智能体个人草稿试用回执';

-- ----------------------------------------------------------------------------
-- ai_agent_improvement_case
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_agent_improvement_case` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `source_type` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'KNOWLEDGE_GAP/BADCASE',
  `source_key` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'questionHash或badcaseId',
  `signal_hash` char(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '同类问题复发观测键',
  `source_signal_count` bigint NOT NULL DEFAULT '0' COMMENT '认领时累计信号数',
  `owner_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `sla_due_at_ms` bigint NOT NULL,
  `status` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL,
  `agent_id` bigint DEFAULT NULL,
  `agent_code` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `artifact_type` varchar(32) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `artifact_version` char(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '精确候选版本指纹',
  `candidate_versions_json` json DEFAULT NULL COMMENT '非密钥九维版本绑定',
  `eval_type` varchar(16) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `eval_case_id` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `eval_run_id` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `reevaluation_status` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'NOT_RUN',
  `reevaluation_verdict` varchar(24) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `reevaluation_error` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `publish_task_id` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `publish_revision` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `publish_status` varchar(24) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `published_at_ms` bigint DEFAULT NULL COMMENT 'Worker观测到全目标APPLIED的时间',
  `baseline_signal_count` bigint DEFAULT NULL,
  `observation_started_at_ms` bigint DEFAULT NULL,
  `observation_ends_at_ms` bigint DEFAULT NULL,
  `min_exposure_calls` int DEFAULT NULL,
  `max_recurrence_signals` int DEFAULT NULL,
  `observed_calls` bigint NOT NULL DEFAULT '0',
  `observed_signals` bigint NOT NULL DEFAULT '0',
  `effect_status` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'NOT_STARTED',
  `last_observed_at_ms` bigint DEFAULT NULL,
  `next_action_at_ms` bigint NOT NULL,
  `lease_owner` varchar(160) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `lease_until_ms` bigint NOT NULL DEFAULT '0',
  `automation_failures` int NOT NULL DEFAULT '0',
  `last_error` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `created_at_ms` bigint NOT NULL,
  `updated_at_ms` bigint NOT NULL,
  `publish_requested_by` bigint DEFAULT NULL COMMENT '知识发布实际发起人',
  `reevaluation_attempt_id` char(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL COMMENT '本次复评唯一执行编号',
  `reevaluation_deadline_at_ms` bigint DEFAULT NULL COMMENT '本次复评最晚完成时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_improvement_source` (`tenant_id`,`source_type`,`source_key`),
  KEY `idx_improvement_owner_sla` (`tenant_id`,`owner_id`,`status`,`sla_due_at_ms`),
  KEY `idx_improvement_due` (`status`,`next_action_at_ms`,`lease_until_ms`),
  KEY `idx_improvement_publish` (`tenant_id`,`publish_task_id`),
  CONSTRAINT `chk_improvement_reevaluation_attempt` CHECK (((`status` <> _utf8mb4'REEVALUATING') or ((`reevaluation_attempt_id` is not null) and (`reevaluation_deadline_at_ms` is not null) and (`reevaluation_deadline_at_ms` > 0)))),
  CONSTRAINT `chk_improvement_source_type` CHECK ((`source_type` in (_utf8mb4'KNOWLEDGE_GAP',_utf8mb4'BADCASE'))),
  CONSTRAINT `chk_improvement_status` CHECK ((`status` in (_utf8mb4'OWNED',_utf8mb4'READY_FOR_REEVALUATION',_utf8mb4'REEVALUATING',_utf8mb4'REEVALUATION_FAILED',_utf8mb4'READY_TO_PUBLISH',_utf8mb4'PUBLISHING',_utf8mb4'PUBLISHED',_utf8mb4'PUBLISH_FAILED',_utf8mb4'OBSERVING',_utf8mb4'VERIFIED',_utf8mb4'INEFFECTIVE',_utf8mb4'INCONCLUSIVE',_utf8mb4'CANCELLED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='智能体问题从认领到线上效果验证的治理闭环';

-- ----------------------------------------------------------------------------
-- ai_agent_knowledge_base
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_agent_knowledge_base` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `agent_id` bigint NOT NULL COMMENT '智能体ID',
  `knowledge_base_id` bigint NOT NULL COMMENT '知识库ID',
  `knowledge_base_version_id` bigint NOT NULL COMMENT 'Agent 冻结的知识库版本ID',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_agent_kb` (`agent_id`,`knowledge_base_id`),
  KEY `idx_ai_agent_kb_base` (`knowledge_base_id`),
  KEY `idx_ai_agent_knowledge_base_tenant` (`tenant_id`),
  KEY `idx_ai_agent_kb_version` (`tenant_id`,`knowledge_base_version_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='智能体-知识库关联';

-- ----------------------------------------------------------------------------
-- ai_agent_mcp
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_agent_mcp` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `agent_id` bigint NOT NULL COMMENT '智能体ID',
  `mcp_id` bigint NOT NULL COMMENT 'MCP ID',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_agent_mcp` (`agent_id`,`mcp_id`),
  KEY `idx_ai_agent_mcp_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='智能体-MCP关联';

-- ----------------------------------------------------------------------------
-- ai_agent_memory
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_agent_memory` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `agent_code` varchar(191) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '智能体与可信调用主体分区键',
  `content` longtext COLLATE utf8mb4_unicode_ci COMMENT '长期记忆内容（MEMORY.md 全文）',
  `version` bigint NOT NULL DEFAULT '1' COMMENT '乐观锁版本',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_code` (`agent_code`),
  KEY `idx_ai_agent_memory_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='智能体跨会话长期记忆（MEMORY.md 权威存储）';

-- ----------------------------------------------------------------------------
-- ai_agent_skill
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_agent_skill` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `agent_id` bigint NOT NULL COMMENT '智能体ID',
  `skill_id` bigint NOT NULL COMMENT 'Skill ID',
  `skill_version_id` bigint NOT NULL COMMENT 'Agent 冻结的 Skill 版本ID',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_agent_skill` (`agent_id`,`skill_id`),
  KEY `idx_ai_agent_skill_tenant` (`tenant_id`),
  KEY `idx_ai_agent_skill_version` (`tenant_id`,`skill_version_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='智能体-Skill关联';

-- ----------------------------------------------------------------------------
-- ai_agent_sub_agent
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_agent_sub_agent` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `agent_id` bigint NOT NULL COMMENT '父智能体ID',
  `sub_agent_id` bigint NOT NULL COMMENT '子智能体ID',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_agent_sub_agent` (`agent_id`,`sub_agent_id`),
  KEY `idx_ai_agent_sub_agent_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='智能体-子智能体关联';

-- ----------------------------------------------------------------------------
-- ai_agent_system_tool
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_agent_system_tool` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `agent_id` bigint NOT NULL COMMENT '智能体ID',
  `system_tool_id` bigint NOT NULL COMMENT '系统工具ID',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  PRIMARY KEY (`id`),
  KEY `idx_ai_agent_system_tool_agent` (`agent_id`),
  KEY `idx_ai_agent_system_tool_tool` (`system_tool_id`),
  KEY `idx_ai_agent_system_tool_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='智能体-系统工具关联（纯关系表）';

-- ----------------------------------------------------------------------------
-- ai_agent_task
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_agent_task` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `task_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '框架任务ID（agent_spawn 返回给模型的那个，全局唯一）',
  `parent_agent_code` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '发起任务的父智能体编码',
  `sub_agent_id` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '执行任务的子智能体标识',
  `parent_session_id` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '父会话ID（任务归属的对话）',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '状态：PENDING/RUNNING/COMPLETED/FAILED/CANCELLED',
  `result` mediumtext COLLATE utf8mb4_unicode_ci COMMENT '任务成功时的结果文本',
  `error_message` text COLLATE utf8mb4_unicode_ci COMMENT '任务失败时的错误信息',
  `cancel_requested` tinyint(1) NOT NULL DEFAULT '0' COMMENT '是否已请求取消（1=是）',
  `owner_id` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '当前执行所有者（Pod/进程唯一ID）',
  `lease_until` datetime(3) DEFAULT NULL COMMENT '所有权租约到期时间',
  `heartbeat_at` datetime(3) DEFAULT NULL COMMENT '当前所有者最近心跳',
  `attempt_count` int NOT NULL DEFAULT '0' COMMENT '领取执行次数',
  `replayable` tinyint(1) NOT NULL DEFAULT '0' COMMENT '是否具备可重放执行输入',
  `task_input` mediumtext COLLATE utf8mb4_unicode_ci COMMENT '子智能体原始任务提示词',
  `child_session_id` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '恢复执行的稳定子会话ID',
  `runtime_user_id` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'RuntimeContext userId',
  `subject_type` varchar(32) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '可信调用主体类型',
  `subject_id` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '可信调用主体ID或指纹',
  `subject_authenticated` tinyint(1) DEFAULT NULL COMMENT '主体是否已认证',
  `access_epoch` bigint DEFAULT NULL COMMENT '租户访问版本快照',
  `channel_code` varchar(32) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '服务端确认的调用渠道',
  `created_at` datetime NOT NULL COMMENT '任务创建时间',
  `started_at` datetime DEFAULT NULL COMMENT '开始执行时间（进入 RUNNING）',
  `finished_at` datetime DEFAULT NULL COMMENT '结束时间（进入任一终态）',
  `updated_at` datetime NOT NULL COMMENT '最后更新时间',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_task_id` (`task_id`),
  KEY `idx_session` (`parent_session_id`),
  KEY `idx_agent_status` (`parent_agent_code`,`status`),
  KEY `idx_created` (`created_at`),
  KEY `idx_ai_agent_task_tenant` (`tenant_id`),
  KEY `idx_task_lease_recovery` (`status`,`replayable`,`lease_until`,`attempt_count`),
  KEY `idx_task_owner_status` (`owner_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='智能体后台委派任务';

-- ----------------------------------------------------------------------------
-- ai_channel_binding
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_channel_binding` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `channel_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '渠道编码（唯一，如 default/wechat/web）',
  `agent_id` bigint NOT NULL COMMENT '绑定的智能体ID（其配置作为客服机器人运行时配置）',
  `status` int NOT NULL DEFAULT '1' COMMENT '0停用 / 1启用（停用则不参与自动发布）',
  `create_by` bigint DEFAULT NULL COMMENT '创建人',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '逻辑删除 0否/1是',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_channel_code` (`channel_code`,`deleted`),
  KEY `idx_agent_id` (`agent_id`),
  KEY `idx_ai_channel_binding_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='渠道-客服机器人运行配置绑定';

-- ----------------------------------------------------------------------------
-- ai_channel_robot
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_channel_robot` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `channel_type` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '渠道类型：dingtalk（预留 wecom/wechat）',
  `robot_name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '机器人名称',
  `app_key` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '渠道 AppKey / ClientId',
  `app_secret_cipher` varchar(512) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'AppSecret（AES-GCM 密文，永不明文返回列表）',
  `robot_code` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '机器人编码（钉钉 robotCode 等，选填）',
  `callback_mode` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'plaintext' COMMENT '微信回调模式：plaintext 明文 / safe AES 安全模式',
  `encoding_aes_key_cipher` varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '微信 EncodingAESKey（AES-GCM 密文）',
  `agent_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '绑定的智能体编码（ai_agent.agent_code）',
  `session_mode` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'continuous' COMMENT '会话模式：continuous 持续会话 / per_message 单次问答',
  `status` tinyint NOT NULL DEFAULT '1' COMMENT '状态：0停用 / 1启用',
  `remark` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_channel_appkey` (`channel_type`,`app_key`),
  KEY `idx_ai_channel_robot_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='渠道机器人';

-- ----------------------------------------------------------------------------
-- ai_channel_session
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_channel_session` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `channel_type` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '渠道类型：dingtalk（预留 wecom/wechat）',
  `app_key` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '渠道 AppKey / ClientId',
  `external_user_id` varchar(191) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '渠道侧外部用户唯一标识（钉钉 senderStaffId 等）',
  `session_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '映射到的工作区会话 ID（ch-<uuid>）',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_channel_user` (`channel_type`,`app_key`,`external_user_id`),
  KEY `idx_ai_channel_session_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='渠道外部用户与工作区会话映射';

-- ----------------------------------------------------------------------------
-- ai_chat_attachment
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_chat_attachment` (
  `id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '附件ID(UUID)',
  `session_id` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '会话ID',
  `message_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '绑定的用户消息ID（框架Msg.id，空=未绑定）',
  `agent_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '智能体编码（一次上传归属的智能体）',
  `uploader` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '上传者标识（当前登录管理员ID）',
  `channel` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '来源渠道：admin_chat/vibecoding',
  `file_name` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '原始文件名',
  `extension` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '扩展名',
  `mime_type` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT 'MIME类型',
  `file_size` bigint NOT NULL DEFAULT '0' COMMENT '文件字节数',
  `storage_path` varchar(512) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '落盘相对路径',
  `parse_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'SUCCESS' COMMENT '解析状态：SUCCESS/FAILED',
  `parsed_text` mediumtext COLLATE utf8mb4_unicode_ci COMMENT '解析出的文本（FAILED 为空）',
  `error_message` varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '解析失败原因（SUCCESS 为空）',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  `create_by` bigint DEFAULT NULL COMMENT '上传人（后台用户ID）；NULL=存量数据，租户内共享',
  PRIMARY KEY (`id`),
  KEY `idx_ai_attachment_session` (`session_id`),
  KEY `idx_ai_attachment_agent` (`agent_code`),
  KEY `idx_ai_attachment_created` (`created_at`),
  KEY `idx_ai_chat_attachment_tenant` (`tenant_id`),
  KEY `idx_ai_chat_attachment_create_by` (`create_by`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='对话附件（多格式解析落库）';

-- ----------------------------------------------------------------------------
-- ai_chat_knowledge_evidence
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_chat_knowledge_evidence` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '来源记录主键',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户标识',
  `state_user_id` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '权威会话存储的主体分区',
  `agent_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '主智能体编码',
  `session_id` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '工作区会话标识',
  `turn_id` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '本轮用户消息标识',
  `message_id` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '已确认保存的助手消息标识',
  `retrievals` json NOT NULL COMMENT '实际检索状态与来源元数据，不含正文',
  `created_at_ms` bigint NOT NULL COMMENT '保存时间毫秒',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_chat_knowledge_message` (`tenant_id`,`state_user_id`,`session_id`,`message_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='工作区消息检索依据';

-- ----------------------------------------------------------------------------
-- ai_chat_session_state
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_chat_session_state` (
  `session_id` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL,
  `state_key` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL,
  `item_index` int NOT NULL DEFAULT '0',
  `state_data` longtext COLLATE utf8mb4_unicode_ci NOT NULL,
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号（AgentScope 2.0.3 saveIfVersion 的 CAS 依据）',
  PRIMARY KEY (`session_id`,`state_key`,`item_index`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='智能体对话状态持久化（AgentStateStore，含短期记忆/对话历史）';

-- ----------------------------------------------------------------------------
-- ai_code_knowledge_chunk
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_code_knowledge_chunk` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `index_id` bigint NOT NULL COMMENT '所属索引ID',
  `source_path` varchar(1024) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '来源文件相对路径',
  `chunk_index` int NOT NULL COMMENT '同一文件内的分块序号（0起）',
  `symbol` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '分块对应的符号（类/方法名等，可空）',
  `lang` varchar(32) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '语言标识（java/xml/...）',
  `content` mediumtext COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '分块文本内容',
  `embedding` mediumtext COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '向量（JSON 浮点数组）',
  `dimensions` int NOT NULL COMMENT '向量维度',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  KEY `idx_ai_code_knowledge_chunk_index` (`index_id`),
  KEY `idx_ai_code_knowledge_chunk_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='代码知识库分块与向量';

-- ----------------------------------------------------------------------------
-- ai_code_knowledge_index
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_code_knowledge_index` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `index_name` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '索引名（唯一，用户可读标识）',
  `source_path` varchar(1024) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '被索引的源码目录/文件路径',
  `embedding_model` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'Embedding 模型名（如 text-embedding-v3）',
  `dimensions` int DEFAULT NULL COMMENT '向量维度',
  `chunk_count` int NOT NULL DEFAULT '0' COMMENT '已入库分块数（构建进度）',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '状态：BUILDING 构建中 / READY 就绪 / FAILED 失败',
  `message` varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '状态说明（失败原因等）',
  `create_by` bigint DEFAULT NULL COMMENT '创建人用户ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人用户ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_code_knowledge_index_name` (`index_name`),
  KEY `idx_ai_code_knowledge_index_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='代码知识库索引';

-- ----------------------------------------------------------------------------
-- ai_code_review_task
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_code_review_task` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `agent_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '智能体编码',
  `session_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '会话 id',
  `user_id` bigint NOT NULL COMMENT '提交人（admin 用户 id）',
  `status` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '状态：RUNNING/SUCCESS/FAILED',
  `result_json` mediumtext COLLATE utf8mb4_unicode_ci COMMENT '审查结果 JSON（SUCCESS 才有）',
  `error_msg` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '失败原因（FAILED 才有）',
  `create_time` datetime NOT NULL COMMENT '创建时间',
  `update_time` datetime NOT NULL COMMENT '更新时间',
  `finish_time` datetime DEFAULT NULL COMMENT '完成时间（SUCCESS/FAILED 时写入）',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  KEY `idx_user` (`user_id`),
  KEY `idx_session` (`session_id`),
  KEY `idx_ai_code_review_task_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 代码审查异步任务';

-- ----------------------------------------------------------------------------
-- ai_coding_audit_log
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_coding_audit_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint DEFAULT NULL COMMENT '操作人用户ID',
  `username` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '操作人账号（冗余存储，用户改名/删除后历史仍可读）',
  `agent_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '智能体编码',
  `session_id` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '会话ID',
  `operation` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '操作类型：CHAT_STREAM/FILE_SAVE/GIT_DIFF_SUMMARY/COMMIT_MESSAGE/PR_DESCRIPTION',
  `changed_files` text COLLATE utf8mb4_unicode_ci COMMENT '本次操作产生变更的文件清单（JSON数组），只读操作/无变更为空',
  `input_tokens` int DEFAULT NULL COMMENT '模型输入token数（未发生模型调用或框架未返回用量时为空）',
  `output_tokens` int DEFAULT NULL COMMENT '模型输出token数',
  `total_tokens` int DEFAULT NULL COMMENT '模型总token数',
  `cached_tokens` bigint DEFAULT NULL COMMENT '命中缓存的输入token（input_tokens的子集，不计入total_tokens）',
  `duration_ms` bigint DEFAULT NULL COMMENT '操作耗时（毫秒）',
  `result` tinyint NOT NULL COMMENT '结果：1成功 / 0失败',
  `error_code` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '失败错误码（ResultCode枚举名或流终止信号），成功为空',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '操作时间',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  KEY `idx_ai_coding_audit_agent_session` (`agent_code`,`session_id`),
  KEY `idx_ai_coding_audit_user` (`user_id`),
  KEY `idx_ai_coding_audit_time` (`create_time`),
  KEY `idx_ai_coding_audit_log_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI编码操作审计日志';

-- ----------------------------------------------------------------------------
-- ai_config_version
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_config_version` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `config_type` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '配置类型：AGENT 智能体运行时配置 / MODEL 模型配置',
  `target_code` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '目标业务编码（如 agentCode / channelCode），人可读、跨环境稳定',
  `target_id` bigint DEFAULT NULL COMMENT '目标主键（可空：跨环境迁移后主键会变，故以 target_code 为准）',
  `version` int NOT NULL COMMENT '该目标下的版本序号，从 1 开始',
  `content` mediumtext COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '下发内容的完整快照（JSON），回滚即取此内容重发',
  `content_hash` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '内容摘要，用于跳过"内容没变却重复发布"',
  `publish_scope` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'FULL' COMMENT '发布范围：FULL 全量 / GRAY 灰度',
  `gray_tenants` varchar(1024) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '灰度租户编码列表（JSON 数组），publish_scope=GRAY 时有效',
  `data_id` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '实际发布到的 Nacos dataId',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'PUBLISHED' COMMENT '状态：PUBLISHED 已发布 / SUPERSEDED 已被后续版本取代 / FAILED 发布失败',
  `source_version` int DEFAULT NULL COMMENT '回滚来源版本号；非回滚产生的版本为空',
  `remark` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '发布说明',
  `create_by` bigint DEFAULT NULL COMMENT '发布人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发布时间',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_config_version_tenant` (`tenant_id`,`config_type`,`target_code`,`version`),
  KEY `idx_config_version_target` (`config_type`,`target_code`,`create_time`),
  KEY `idx_config_version_status` (`status`),
  KEY `idx_ai_config_version_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='配置发布版本快照（支持对比与回滚）';

-- ----------------------------------------------------------------------------
-- ai_cost_alert
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_cost_alert` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `period` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '周期：DAILY/MONTHLY',
  `period_key` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '自然周期键，如 2026-08 或 2026-08-21',
  `alert_type` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'BUDGET_WARNING/BUDGET_EXCEEDED/FORECAST_EXCEEDED',
  `used_amount` decimal(16,4) NOT NULL DEFAULT '0.0000' COMMENT '首次触发时已结算金额（元）',
  `limit_amount` decimal(16,4) NOT NULL DEFAULT '0.0000' COMMENT '触发时金额预算（元）',
  `forecast_amount` decimal(16,4) NOT NULL DEFAULT '0.0000' COMMENT '触发时周期预测金额（元）',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/ACKED',
  `first_seen_at` datetime(3) NOT NULL COMMENT '首次触发时间',
  `ack_by` bigint DEFAULT NULL COMMENT '确认人ID',
  `ack_at` datetime(3) DEFAULT NULL COMMENT '确认时间',
  `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `update_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_cost_alert_business` (`tenant_id`,`period`,`period_key`,`alert_type`),
  KEY `idx_cost_alert_tenant_status` (`tenant_id`,`status`,`first_seen_at`),
  KEY `idx_cost_alert_status_time` (`status`,`first_seen_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='金额预算告警事实';

-- ----------------------------------------------------------------------------
-- ai_eval_release_gate_override
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_eval_release_gate_override` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `task_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '可靠发布任务ID',
  `candidate_content_hash` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '豁免对应的候选内容哈希',
  `operator_id` bigint NOT NULL COMMENT '豁免操作人',
  `reason` varchar(500) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '紧急豁免原因',
  `previous_decision_json` longtext COLLATE utf8mb4_unicode_ci COMMENT '豁免前的完整门禁判定',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_eval_gate_override_task` (`tenant_id`,`task_id`),
  KEY `idx_eval_gate_override_operator` (`tenant_id`,`operator_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='评测发布门禁紧急豁免审计';

-- ----------------------------------------------------------------------------
-- ai_eval_release_gate_policy
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_eval_release_gate_policy` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `eval_type` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'INTENT/QUALITY',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '是否参与发布门禁',
  `min_primary_metric` double DEFAULT NULL COMMENT '主指标绝对下限',
  `min_secondary_metric` double DEFAULT NULL COMMENT '次指标绝对下限',
  `max_primary_regression` double DEFAULT NULL COMMENT '相对基线允许的主指标最大下降',
  `max_secondary_regression` double DEFAULT NULL COMMENT '相对基线允许的次指标最大下降',
  `critical_case_ids_json` text COLLATE utf8mb4_unicode_ci COMMENT '零容忍关键用例ID数组',
  `judge_error_policy` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'BLOCK' COMMENT 'BLOCK/ALLOW',
  `require_artifact_match` tinyint NOT NULL DEFAULT '1' COMMENT '评测版本是否必须匹配发布候选',
  `create_by` bigint DEFAULT NULL,
  `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `update_by` bigint DEFAULT NULL,
  `update_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_eval_gate_policy_tenant_type` (`tenant_id`,`eval_type`),
  KEY `idx_eval_gate_policy_enabled` (`tenant_id`,`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='评测发布门禁策略';

-- ----------------------------------------------------------------------------
-- ai_governance_audit_event
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_governance_audit_event` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `request_id` varchar(36) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '审批请求ID',
  `sequence_no` int NOT NULL COMMENT '请求内单调事件序号',
  `event_type` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'SUBMITTED/APPROVED/EXECUTED/REJECTED/FAILED/EXPIRED',
  `actor_id` bigint DEFAULT NULL COMMENT '操作人；系统事件为空',
  `actor_name` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '操作人账号快照',
  `payload_hash` char(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '审批载荷 SHA-256',
  `detail` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '不含敏感数据的审计摘要',
  `previous_hash` char(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '前一事件哈希',
  `event_hash` char(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '当前事件哈希',
  `retention_until` datetime NOT NULL COMMENT '最短留存截止时间',
  `create_time` datetime(3) NOT NULL COMMENT '事件时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_governance_audit_request_seq` (`tenant_id`,`request_id`,`sequence_no`),
  UNIQUE KEY `uk_governance_audit_event_hash` (`event_hash`),
  KEY `idx_governance_audit_retention` (`retention_until`),
  KEY `idx_governance_audit_request` (`tenant_id`,`request_id`,`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='追加写治理审计哈希链';

-- ----------------------------------------------------------------------------
-- ai_governed_change_request
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_governed_change_request` (
  `id` varchar(36) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '审批请求ID',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `change_type` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '类型化高风险变更',
  `target_key` varchar(160) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '稳定目标键',
  `payload_json` mediumtext COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '服务端类型化执行载荷，不含凭据',
  `payload_hash` char(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '执行载荷 SHA-256',
  `maker_id` bigint NOT NULL COMMENT '发起人',
  `maker_name` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '发起人账号快照',
  `checker_id` bigint DEFAULT NULL COMMENT '复核人',
  `checker_name` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '复核人账号快照',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'PENDING/EXECUTING/EXECUTED/REJECTED/FAILED/EXPIRED',
  `decision_reason` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '复核理由',
  `result_json` mediumtext COLLATE utf8mb4_unicode_ci COMMENT '脱敏执行结果',
  `failure_code` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '稳定失败码，不保存异常明文',
  `expires_at` datetime(3) NOT NULL COMMENT '审批到期时间',
  `decided_at` datetime(3) DEFAULT NULL COMMENT '复核时间',
  `executed_at` datetime(3) DEFAULT NULL COMMENT '执行终止时间',
  `create_time` datetime(3) NOT NULL COMMENT '创建时间',
  `update_time` datetime(3) NOT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_governed_change_tenant_status` (`tenant_id`,`status`,`create_time` DESC),
  KEY `idx_governed_change_expiry` (`status`,`expires_at`),
  KEY `idx_governed_change_execution_recovery` (`status`,`update_time`),
  KEY `idx_governed_change_target` (`tenant_id`,`change_type`,`target_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='maker-checker 高风险变更请求';

-- ----------------------------------------------------------------------------
-- ai_knowledge_base
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_knowledge_base` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `kb_name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '知识库名称（唯一标识，供智能体表单展示）',
  `base_url` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'RAG 服务基址（不含 /api/v1/knowledge/search 路径）',
  `app_id` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '知识库应用ID（请求体 app_id）',
  `api_key` varchar(512) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'AppKey（AES/GCM 加密存储，请求头 Authorization: Bearer）',
  `content_type` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'application/json' COMMENT '请求 Content-Type',
  `extra_headers` varchar(1024) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '自定义请求头（JSON 对象字符串，空=无）',
  `top_n` int NOT NULL DEFAULT '5' COMMENT '单次检索返回条数（请求体 top_n）',
  `score_threshold` decimal(6,4) NOT NULL DEFAULT '0.0000' COMMENT '相关度阈值：低于该值的召回丢弃，0=不过滤（rerank 分数量级仅 0.1x）',
  `status` tinyint NOT NULL DEFAULT '1' COMMENT '状态：0禁用 / 1启用',
  `test_status` tinyint NOT NULL DEFAULT '0' COMMENT '最近测试结果：0未测试 / 1成功 / 2失败',
  `test_time` datetime DEFAULT NULL COMMENT '最近测试时间',
  `remark` varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `current_version_id` bigint DEFAULT NULL COMMENT '当前不可变版本ID',
  `latest_version_no` int NOT NULL DEFAULT '0' COMMENT '最新版本号',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_kb_name` (`kb_name`),
  KEY `idx_ai_knowledge_base_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='RAG 知识库配置';

-- ----------------------------------------------------------------------------
-- ai_knowledge_base_version
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_knowledge_base_version` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID',
  `knowledge_base_id` bigint NOT NULL COMMENT '稳定知识库ID',
  `version_no` int NOT NULL COMMENT '版本号',
  `base_url` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '版本冻结 RAG 服务基址',
  `app_id` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '版本冻结应用ID',
  `api_key` varchar(512) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '版本冻结密文 AppKey',
  `content_type` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'application/json' COMMENT '版本冻结 Content-Type',
  `extra_headers` varchar(1024) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '版本冻结请求头',
  `top_n` int NOT NULL DEFAULT '5' COMMENT '版本冻结召回数',
  `score_threshold` decimal(8,6) NOT NULL DEFAULT '0.000000' COMMENT '版本冻结相关度阈值',
  `checkpoint` varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '文档快照 checkpoint',
  `snapshot_hash` char(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '配置与文档成员指纹',
  `document_count` int NOT NULL DEFAULT '0' COMMENT '快照文档数',
  `quality_score` decimal(8,6) NOT NULL DEFAULT '1.000000' COMMENT '快照质量分',
  `quality_status` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'PASSED' COMMENT 'UNKNOWN/PASSED/FAILED',
  `change_note` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '变更说明',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_kb_version_no` (`tenant_id`,`knowledge_base_id`,`version_no`),
  KEY `idx_ai_kb_version_base` (`tenant_id`,`knowledge_base_id`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识库不可变版本';

-- ----------------------------------------------------------------------------
-- ai_knowledge_base_version_document
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_knowledge_base_version_document` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID',
  `knowledge_base_version_id` bigint NOT NULL COMMENT '知识库版本ID',
  `document_revision_id` bigint NOT NULL COMMENT '文档修订ID',
  `source_id` bigint NOT NULL COMMENT '文档源ID',
  `external_id` varchar(512) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '文档稳定外部ID',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_kb_version_document` (`knowledge_base_version_id`,`source_id`,`external_id`),
  KEY `idx_ai_kb_version_revision` (`tenant_id`,`document_revision_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识库版本文档成员';

-- ----------------------------------------------------------------------------
-- ai_knowledge_candidate
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_knowledge_candidate` (
  `tenant_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `question_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `revision` bigint NOT NULL,
  `status` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '当前候选处理状态',
  PRIMARY KEY (`tenant_id`,`id`),
  UNIQUE KEY `uk_knowledge_candidate_source` (`tenant_id`,`question_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识缺口候选';

-- ----------------------------------------------------------------------------
-- ai_knowledge_candidate_binding
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_knowledge_candidate_binding` (
  `tenant_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `improvement_id` bigint NOT NULL,
  `artifact_fingerprint` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `candidate_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `candidate_revision` bigint NOT NULL,
  `input_json` longtext COLLATE utf8mb4_unicode_ci NOT NULL,
  `created_by` bigint NOT NULL,
  `created_at_ms` bigint NOT NULL,
  PRIMARY KEY (`tenant_id`,`improvement_id`,`artifact_fingerprint`),
  KEY `idx_candidate_binding_revision` (`tenant_id`,`candidate_id`,`candidate_revision`),
  CONSTRAINT `chk_knowledge_binding_json` CHECK (json_valid(`input_json`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='改进记录引用的知识候选输入';

-- ----------------------------------------------------------------------------
-- ai_knowledge_candidate_evaluation
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_knowledge_candidate_evaluation` (
  `tenant_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `run_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `improvement_id` bigint NOT NULL,
  `artifact_fingerprint` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `evaluation_json` longtext COLLATE utf8mb4_unicode_ci NOT NULL,
  `content_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `created_at_ms` bigint NOT NULL,
  PRIMARY KEY (`tenant_id`,`run_id`),
  KEY `idx_candidate_eval_binding` (`tenant_id`,`improvement_id`,`artifact_fingerprint`,`created_at_ms`),
  CONSTRAINT `chk_knowledge_evaluation_json` CHECK (json_valid(`evaluation_json`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识候选基线与实际评测事实';

-- ----------------------------------------------------------------------------
-- ai_knowledge_candidate_revision
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_knowledge_candidate_revision` (
  `tenant_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `candidate_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `revision` bigint NOT NULL,
  `source_review_revision` bigint NOT NULL COMMENT '保存时已核对的人工分类修订',
  `title` varchar(200) COLLATE utf8mb4_unicode_ci NOT NULL,
  `content` text COLLATE utf8mb4_unicode_ci NOT NULL,
  `keyword` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL,
  `content_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `edited_by` bigint NOT NULL COMMENT '实际登录操作人',
  `edited_at_ms` bigint NOT NULL,
  PRIMARY KEY (`tenant_id`,`candidate_id`,`revision`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识候选不可变修订';

-- ----------------------------------------------------------------------------
-- ai_knowledge_document
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_knowledge_document` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID',
  `knowledge_base_id` bigint NOT NULL COMMENT '知识库ID',
  `source_id` bigint NOT NULL COMMENT '文档源ID',
  `external_id` varchar(512) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '上游文档稳定ID',
  `current_revision_id` bigint DEFAULT NULL COMMENT '当前修订ID',
  `source_version` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '上游版本',
  `content_hash` char(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '当前正文指纹',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '同步删除标记',
  `source_updated_at` datetime(6) DEFAULT NULL COMMENT '上游更新时间',
  `create_time` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
  `update_time` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6) COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_kb_document_external` (`tenant_id`,`source_id`,`external_id`),
  KEY `idx_ai_kb_document_active` (`tenant_id`,`knowledge_base_id`,`deleted`,`source_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识文档稳定身份';

-- ----------------------------------------------------------------------------
-- ai_knowledge_document_chunk
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_knowledge_document_chunk` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID',
  `document_revision_id` bigint NOT NULL COMMENT '文档修订ID',
  `chunk_index` int NOT NULL COMMENT '分块序号',
  `content` longtext COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '分块正文',
  `embedding` longtext COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '向量 JSON',
  `dimensions` int NOT NULL COMMENT '向量维度',
  `create_time` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_kb_chunk_index` (`document_revision_id`,`chunk_index`),
  KEY `idx_ai_kb_chunk_tenant_revision` (`tenant_id`,`document_revision_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识文档向量分块';

-- ----------------------------------------------------------------------------
-- ai_knowledge_document_revision
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_knowledge_document_revision` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID',
  `document_id` bigint NOT NULL COMMENT '文档稳定ID',
  `source_id` bigint NOT NULL COMMENT '文档源ID',
  `parent_revision_id` bigint DEFAULT NULL COMMENT '父修订ID',
  `operation` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'UPSERT/DELETE',
  `source_version` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '上游版本',
  `title` varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '标题',
  `source_uri` varchar(2048) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '来源地址',
  `content` longtext COLLATE utf8mb4_unicode_ci COMMENT '不可变正文；DELETE 修订为空',
  `content_hash` char(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '正文指纹',
  `acl_mode` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'PUBLIC' COMMENT 'PUBLIC/RESTRICTED',
  `allowed_subject_types` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '允许主体类型',
  `allowed_subject_ids` text COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '允许主体ID JSON数组',
  `allowed_channels` text COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '允许渠道 JSON数组',
  `source_updated_at` datetime(6) DEFAULT NULL COMMENT '上游更新时间',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_ai_kb_revision_document` (`tenant_id`,`document_id`,`id`),
  KEY `idx_ai_kb_revision_source` (`tenant_id`,`source_id`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识文档不可变修订';

-- ----------------------------------------------------------------------------
-- ai_knowledge_source
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_knowledge_source` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID',
  `knowledge_base_id` bigint NOT NULL COMMENT '知识库ID',
  `source_code` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '文档源稳定编码',
  `source_name` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '文档源名称',
  `source_type` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'PUSH' COMMENT '接入类型',
  `status` tinyint NOT NULL DEFAULT '1' COMMENT '0禁用/1启用',
  `freshness_sla_minutes` int NOT NULL DEFAULT '1440' COMMENT '新鲜度 SLA 分钟',
  `quality_threshold` decimal(8,6) NOT NULL DEFAULT '0.800000' COMMENT '最低质量分',
  `default_acl_json` text COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '默认文档 ACL',
  `current_checkpoint` varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '最近成功 checkpoint',
  `last_sync_at` datetime(6) DEFAULT NULL COMMENT '最近同步时间',
  `last_successful_sync_at` datetime(6) DEFAULT NULL COMMENT '最近成功同步时间',
  `last_sync_status` varchar(24) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'PROCESSING/SUCCEEDED/FAILED/QUALITY_FAILED',
  `last_sync_error` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '最近同步错误',
  `active_document_count` int NOT NULL DEFAULT '0' COMMENT '有效文档数',
  `quality_score` decimal(8,6) DEFAULT NULL COMMENT '最近质量分',
  `quality_status` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'UNKNOWN' COMMENT 'UNKNOWN/PASSED/FAILED',
  `revision` int NOT NULL DEFAULT '1' COMMENT '配置修订号',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6) COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_kb_source_code` (`tenant_id`,`knowledge_base_id`,`source_code`),
  KEY `idx_ai_kb_source_base` (`tenant_id`,`knowledge_base_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识库文档源';

-- ----------------------------------------------------------------------------
-- ai_knowledge_sync_run
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_knowledge_sync_run` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID',
  `knowledge_base_id` bigint NOT NULL COMMENT '知识库ID',
  `source_id` bigint NOT NULL COMMENT '文档源ID',
  `request_id` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '上游幂等请求ID',
  `request_hash` char(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '请求内容指纹',
  `sync_mode` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'FULL/INCREMENTAL',
  `checkpoint_before` varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '提交前 checkpoint',
  `checkpoint_after` varchar(512) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '目标 checkpoint',
  `status` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'PROCESSING/SUCCEEDED/FAILED/QUALITY_FAILED',
  `received_count` int NOT NULL DEFAULT '0' COMMENT '接收变更数',
  `upserted_count` int DEFAULT NULL COMMENT '写入数',
  `deleted_count` int DEFAULT NULL COMMENT '删除数',
  `unchanged_count` int DEFAULT NULL COMMENT '未变化数',
  `active_document_count` int DEFAULT NULL COMMENT '提交后有效文档数',
  `duplicate_content_count` int DEFAULT NULL COMMENT '重复正文数',
  `quality_score` decimal(8,6) DEFAULT NULL COMMENT '质量分',
  `quality_status` varchar(24) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'UNKNOWN/PASSED/FAILED',
  `knowledge_base_version_id` bigint DEFAULT NULL COMMENT '成功发布的知识库版本ID',
  `snapshot_hash` char(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '成功快照指纹',
  `error_message` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '失败摘要',
  `started_at` datetime(6) NOT NULL COMMENT '开始时间',
  `finished_at` datetime(6) DEFAULT NULL COMMENT '结束时间',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_kb_sync_request` (`tenant_id`,`source_id`,`request_id`),
  KEY `idx_ai_kb_sync_runs` (`tenant_id`,`source_id`,`id`),
  KEY `idx_ai_kb_sync_status` (`tenant_id`,`status`,`started_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识文档源同步运行';

-- ----------------------------------------------------------------------------
-- ai_mcp
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_mcp` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `mcp_name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'MCP 名称',
  `mcp_type` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '类型（stdio / sse）',
  `config` text COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'MCP 连接配置（命令/URL/参数等，JSON）',
  `secret_ref_id` bigint DEFAULT NULL COMMENT 'MCP 敏感配置 SecretRef',
  `description` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '描述',
  `status` tinyint NOT NULL DEFAULT '1' COMMENT '状态：0禁用 / 1启用',
  `test_status` tinyint NOT NULL DEFAULT '0' COMMENT '连通性测试：0未测试 / 1成功 / 2失败',
  `test_time` datetime DEFAULT NULL COMMENT '最近一次测试时间',
  `allowed_subject_types` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'USER,ADMIN_USER,API_KEY' COMMENT '允许调用主体类型，逗号分隔：USER/ADMIN_USER/IP/API_KEY',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  KEY `idx_ai_mcp_tenant` (`tenant_id`),
  KEY `idx_ai_mcp_secret_ref` (`secret_ref_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='MCP 配置';

-- ----------------------------------------------------------------------------
-- ai_mcp_tool_contract
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_mcp_tool_contract` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户编码',
  `mcp_id` bigint NOT NULL COMMENT 'ai_mcp.id',
  `contract_hash` char(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '规范化契约的 SHA-256（工具名/描述/字段类型/必填项）',
  `tool_count` int NOT NULL DEFAULT '0' COMMENT '本次快照的工具数量',
  `contract_json` longtext COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '规范化后的完整契约，供回溯与 diff 展示',
  `drift_severity` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'NONE' COMMENT '相对上一条快照：NONE/COMPATIBLE/BREAKING',
  `drift_detail` longtext COLLATE utf8mb4_unicode_ci COMMENT '逐条变更明细（JSON 数组）；无漂移时为空',
  `captured_at` datetime NOT NULL COMMENT '采集时刻',
  `captured_by` bigint DEFAULT NULL COMMENT '触发采集的用户；调度采集为空',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_mcp_captured` (`tenant_id`,`mcp_id`,`id` DESC),
  KEY `idx_drift` (`tenant_id`,`drift_severity`,`captured_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='MCP 工具契约快照与漂移记录';

-- ----------------------------------------------------------------------------
-- ai_model_asset
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_model_asset` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `asset_code` varchar(96) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户内稳定资产编码',
  `asset_name` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '资产名称',
  `vendor` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'CUSTOM' COMMENT '模型厂商，不等同于接入协议',
  `model_key` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '厂商模型标识',
  `family` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '模型家族',
  `asset_version` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '模型版本',
  `modality` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'TEXT' COMMENT '能力模态，逗号分隔',
  `context_window` int DEFAULT NULL COMMENT '上下文窗口 token 数',
  `max_output_tokens` int DEFAULT NULL COMMENT '最大输出 token 数',
  `supports_stream` tinyint NOT NULL DEFAULT '1' COMMENT '是否支持流式输出',
  `supports_tool` tinyint NOT NULL DEFAULT '1' COMMENT '是否支持工具调用',
  `supports_json_schema` tinyint NOT NULL DEFAULT '0' COMMENT '是否支持 JSON Schema',
  `supports_multimodal` tinyint NOT NULL DEFAULT '0' COMMENT '是否支持多模态',
  `capability_hash` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '能力声明摘要',
  `lifecycle_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'ACTIVE' COMMENT 'DRAFT/ACTIVE/DEPRECATED/RETIRED',
  `create_by` bigint DEFAULT NULL COMMENT '创建人',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '修改人',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_model_asset_tenant_code` (`tenant_id`,`asset_code`,`deleted`),
  KEY `idx_model_asset_tenant_model` (`tenant_id`,`vendor`,`model_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模型目录资产';

-- ----------------------------------------------------------------------------
-- ai_model_certification
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_model_certification` (
  `model_config_id` bigint NOT NULL COMMENT '模型部署ID',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'UNKNOWN' COMMENT 'UNKNOWN/PASSED/FAILED',
  `current_run_id` bigint DEFAULT NULL COMMENT '当前认证运行ID',
  `certified_endpoint_revision` int DEFAULT NULL COMMENT '通过认证的端点修订号',
  `certified_secret_version` int DEFAULT NULL COMMENT '通过认证的 SecretRef 版本',
  `valid_until` datetime DEFAULT NULL COMMENT '认证到期时间',
  `completed_at` datetime DEFAULT NULL COMMENT '最近完成时间',
  `passed_checks` int NOT NULL DEFAULT '0' COMMENT '通过检查数',
  `failed_checks` int NOT NULL DEFAULT '0' COMMENT '失败检查数',
  `latency_p95_ms` bigint DEFAULT NULL COMMENT '最近基础 P95 延迟',
  `verified_context_tokens` int DEFAULT NULL COMMENT '最近确认上下文窗口',
  `failure_code` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '最近失败编码',
  `failure_message` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '最近脱敏失败摘要',
  `revision` int NOT NULL DEFAULT '1' COMMENT '快照修订号',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  PRIMARY KEY (`model_config_id`),
  KEY `idx_model_certification_tenant_status` (`tenant_id`,`status`,`valid_until`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模型部署认证快照';

-- ----------------------------------------------------------------------------
-- ai_model_certification_run
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_model_certification_run` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `model_config_id` bigint NOT NULL COMMENT '模型部署ID',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'PASSED/FAILED',
  `endpoint_revision` int NOT NULL COMMENT '认证时端点修订号',
  `secret_version` int DEFAULT NULL COMMENT '认证时 SecretRef 版本；不保存凭据',
  `required_context_tokens` int NOT NULL COMMENT '要求的上下文窗口 token 数',
  `max_latency_ms` bigint NOT NULL COMMENT '基础延迟门槛',
  `max_input_price` decimal(16,6) NOT NULL COMMENT '输入单价上限/百万 token',
  `max_output_price` decimal(16,6) NOT NULL COMMENT '输出单价上限/百万 token',
  `latency_p95_ms` bigint DEFAULT NULL COMMENT '基础探测 P95 延迟',
  `verified_context_tokens` int DEFAULT NULL COMMENT '运行时与资产声明共同确认的窗口',
  `input_price` decimal(16,6) DEFAULT NULL COMMENT '认证时生效输入单价',
  `output_price` decimal(16,6) DEFAULT NULL COMMENT '认证时生效输出单价',
  `currency` varchar(8) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '单价币种',
  `checks_json` mediumtext COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '完整检查项与证据 JSON，不含凭据',
  `failure_code` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '首个失败检查编码',
  `failure_message` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '脱敏失败摘要',
  `triggered_by` bigint DEFAULT NULL COMMENT '触发人',
  `started_at` datetime NOT NULL COMMENT '开始时间',
  `completed_at` datetime NOT NULL COMMENT '完成时间',
  `valid_until` datetime DEFAULT NULL COMMENT 'PASSED 认证有效期',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '写入时间',
  PRIMARY KEY (`id`),
  KEY `idx_model_cert_run_tenant_model` (`tenant_id`,`model_config_id`,`completed_at` DESC),
  KEY `idx_model_cert_run_status` (`tenant_id`,`status`,`valid_until`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模型部署认证不可变运行记录';

-- ----------------------------------------------------------------------------
-- ai_model_config
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_model_config` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `model_name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '模型名称（自定义标识）',
  `deployment_code` varchar(96) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '租户内稳定部署编码',
  `provider` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'openai' COMMENT '提供方（当前固定 openai，预留扩展）',
  `protocol_adapter` varchar(32) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '运行时接入协议',
  `api_key` varchar(512) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'AppKey（AES/GCM 加密存储）',
  `secret_ref_id` bigint DEFAULT NULL COMMENT '凭据引用ID',
  `base_url` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '接口 URL',
  `region` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '部署地域',
  `environment` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'PRODUCTION' COMMENT '部署环境',
  `endpoint_revision` int NOT NULL DEFAULT '1' COMMENT '端点配置修订号',
  `lifecycle_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/DEPRECATED/RETIRED',
  `certification_required` tinyint NOT NULL DEFAULT '0' COMMENT '0=存量兼容免认证/1=上线前必须通过认证',
  `model` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '模型名（如 gpt-4o）',
  `is_default` tinyint NOT NULL DEFAULT '0' COMMENT '是否默认模型：0否 / 1是',
  `status` tinyint NOT NULL DEFAULT '1' COMMENT '状态：0禁用 / 1启用',
  `test_status` tinyint NOT NULL DEFAULT '0' COMMENT '最近测试结果：0未测试 / 1成功 / 2失败',
  `test_time` datetime DEFAULT NULL COMMENT '最近测试时间',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  `asset_id` bigint DEFAULT NULL COMMENT '模型目录资产ID',
  `context_window_override` int DEFAULT NULL COMMENT '部署上下文窗口，空值沿用资产',
  `max_output_tokens_override` int DEFAULT NULL COMMENT '部署最大输出 Token，空值沿用资产',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_model_deployment_tenant_code` (`tenant_id`,`deployment_code`,`deleted`),
  KEY `idx_ai_model_config_tenant` (`tenant_id`),
  KEY `idx_model_config_asset` (`tenant_id`,`asset_id`),
  KEY `idx_model_config_secret` (`tenant_id`,`secret_ref_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 模型配置';

-- ----------------------------------------------------------------------------
-- ai_model_experiment
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_model_experiment` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `experiment_code` varchar(96) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户内稳定实验编码',
  `experiment_name` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '实验名称',
  `agent_id` bigint NOT NULL COMMENT '实验智能体ID',
  `control_deployment_id` bigint NOT NULL COMMENT '对照组模型部署ID',
  `control_model_ref` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '创建时对照组模型标识快照',
  `control_endpoint_revision` int NOT NULL COMMENT '创建时对照组端点修订号',
  `treatment_deployment_id` bigint NOT NULL COMMENT '实验组模型部署ID',
  `treatment_model_ref` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '创建时实验组模型标识快照',
  `treatment_endpoint_revision` int NOT NULL COMMENT '创建时实验组端点修订号',
  `dataset_release_id` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '审核通过的数据集命名版本ID',
  `dataset_version_name` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '创建时的数据集版本名快照',
  `dataset_snapshot_version_id` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '不可变数据集内容快照ID',
  `dataset_content_hash` char(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '数据集内容SHA-256',
  `judge_deployment_id` bigint DEFAULT NULL COMMENT '创建时冻结的Judge部署ID',
  `judge_model_ref` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '创建时Judge模型标识快照',
  `judge_endpoint_revision` int DEFAULT NULL COMMENT '创建时Judge端点修订号',
  `offline_eval_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'NOT_STARTED' COMMENT 'NOT_STARTED/RUNNING/PASSED/FAILED',
  `offline_eval_started_at` datetime(6) DEFAULT NULL COMMENT '离线评测开始时间',
  `offline_eval_completed_at` datetime(6) DEFAULT NULL COMMENT '离线评测完成时间',
  `offline_eval_error` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '门禁失败摘要',
  `revision` int NOT NULL DEFAULT '1' COMMENT '不可变实验修订号',
  `assignment_salt` char(32) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '不可变确定性分桶盐值',
  `treatment_bps` int NOT NULL COMMENT '实验组流量，基点制1..9999',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/RUNNING/STOPPED/COMPLETED',
  `activation_task_id` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'ACTIVATE可靠发布任务ID',
  `deactivation_task_id` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'DEACTIVATE可靠发布任务ID',
  `min_sample` bigint NOT NULL COMMENT '触发护栏判断的最小样本数',
  `max_error_rate` decimal(8,7) NOT NULL COMMENT '错误率护栏0..1',
  `max_p95_latency_ms` bigint NOT NULL COMMENT 'P95延迟护栏毫秒',
  `expires_at` datetime NOT NULL COMMENT '实验硬截止时间',
  `started_at` datetime DEFAULT NULL COMMENT '启动时间',
  `stopped_at` datetime DEFAULT NULL COMMENT '停止时间',
  `completed_at` datetime DEFAULT NULL COMMENT '正常到期完成时间',
  `stop_reason` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '停止、自动停止或到期原因',
  `create_by` bigint DEFAULT NULL COMMENT '创建人',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '修改人',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  `running_agent_id` bigint GENERATED ALWAYS AS ((case when (`status` = _utf8mb4'RUNNING') then `agent_id` else NULL end)) STORED COMMENT '仅RUNNING态参与唯一约束',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_model_experiment_tenant_code` (`tenant_id`,`experiment_code`),
  UNIQUE KEY `uk_model_experiment_one_running_agent` (`tenant_id`,`running_agent_id`),
  KEY `idx_model_experiment_tenant_status` (`tenant_id`,`status`,`create_time` DESC),
  KEY `idx_model_experiment_expiry` (`status`,`expires_at`),
  KEY `idx_model_experiment_activation_task` (`tenant_id`,`activation_task_id`),
  KEY `idx_model_experiment_deactivation_task` (`tenant_id`,`deactivation_task_id`),
  CONSTRAINT `chk_model_experiment_distinct_arms` CHECK ((`control_deployment_id` <> `treatment_deployment_id`)),
  CONSTRAINT `chk_model_experiment_error_rate` CHECK ((`max_error_rate` between 0 and 1)),
  CONSTRAINT `chk_model_experiment_min_sample` CHECK ((`min_sample` >= 1)),
  CONSTRAINT `chk_model_experiment_p95` CHECK ((`max_p95_latency_ms` >= 1)),
  CONSTRAINT `chk_model_experiment_revision` CHECK ((`revision` >= 1)),
  CONSTRAINT `chk_model_experiment_status` CHECK ((`status` in (_utf8mb4'DRAFT',_utf8mb4'RUNNING',_utf8mb4'STOPPED',_utf8mb4'COMPLETED'))),
  CONSTRAINT `chk_model_experiment_treatment_bps` CHECK ((`treatment_bps` between 1 and 9999))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='在线模型双臂实验定义';

-- ----------------------------------------------------------------------------
-- ai_model_experiment_arm_eval
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_model_experiment_arm_eval` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `experiment_id` bigint NOT NULL COMMENT '模型实验ID',
  `arm` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'CONTROL/TREATMENT',
  `attempt_no` int NOT NULL COMMENT '该臂评测尝试序号',
  `deployment_id` bigint NOT NULL COMMENT '被测部署ID',
  `endpoint_revision` int NOT NULL COMMENT '被测端点修订号',
  `dataset_release_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '数据集命名版本ID',
  `dataset_snapshot_version_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '不可变数据集快照ID',
  `dataset_content_hash` char(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '数据集内容SHA-256',
  `judge_deployment_id` bigint NOT NULL COMMENT 'Judge部署ID',
  `judge_endpoint_revision` int NOT NULL COMMENT 'Judge端点修订号',
  `rubric_version` char(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '评分rubric指纹',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'RUNNING/PASSED/FAILED/ERROR',
  `total` int DEFAULT NULL COMMENT '用例总数',
  `judged` int DEFAULT NULL COMMENT '成功评分数',
  `passed` int DEFAULT NULL COMMENT '通过用例数',
  `avg_score` decimal(8,6) DEFAULT NULL COMMENT '平均分1到5',
  `pass_rate` decimal(8,6) DEFAULT NULL COMMENT '通过率0到1',
  `failed_case_ids_json` text COLLATE utf8mb4_unicode_ci COMMENT '低分用例ID数组',
  `error_case_ids_json` text COLLATE utf8mb4_unicode_ci COMMENT '评分错误用例ID数组',
  `error_message` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '执行错误摘要',
  `started_at` datetime(6) NOT NULL COMMENT '开始时间',
  `completed_at` datetime(6) DEFAULT NULL COMMENT '完成时间',
  `create_time` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '写入时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_model_experiment_arm_attempt` (`tenant_id`,`experiment_id`,`arm`,`attempt_no`),
  KEY `idx_model_experiment_arm_eval` (`tenant_id`,`experiment_id`,`attempt_no` DESC),
  CONSTRAINT `chk_model_experiment_arm` CHECK ((`arm` in (_utf8mb4'CONTROL',_utf8mb4'TREATMENT'))),
  CONSTRAINT `chk_model_experiment_arm_eval_status` CHECK ((`status` in (_utf8mb4'RUNNING',_utf8mb4'PASSED',_utf8mb4'FAILED',_utf8mb4'ERROR')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模型实验control/treatment离线评测事实';

-- ----------------------------------------------------------------------------
-- ai_model_experiment_event
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_model_experiment_event` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `experiment_id` bigint NOT NULL COMMENT '实验ID',
  `event_type` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'START/STOP/AUTO_STOP/EXPIRED',
  `from_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '变更前状态',
  `to_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '变更后状态',
  `reason` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '停止或系统判断原因',
  `actor_id` bigint DEFAULT NULL COMMENT '人工操作人；系统事件为空',
  `occurred_at` datetime NOT NULL COMMENT '事件发生时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '写入时间',
  PRIMARY KEY (`id`),
  KEY `idx_model_experiment_event_tenant_experiment` (`tenant_id`,`experiment_id`,`occurred_at` DESC),
  CONSTRAINT `chk_model_experiment_event_from_status` CHECK ((`from_status` in (_utf8mb4'DRAFT',_utf8mb4'RUNNING',_utf8mb4'STOPPED',_utf8mb4'COMPLETED'))),
  CONSTRAINT `chk_model_experiment_event_to_status` CHECK ((`to_status` in (_utf8mb4'DRAFT',_utf8mb4'RUNNING',_utf8mb4'STOPPED',_utf8mb4'COMPLETED'))),
  CONSTRAINT `chk_model_experiment_event_type` CHECK ((`event_type` in (_utf8mb4'START',_utf8mb4'STOP',_utf8mb4'AUTO_STOP',_utf8mb4'EXPIRED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='在线模型实验追加式生命周期事件';

-- ----------------------------------------------------------------------------
-- ai_model_health_event
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_model_health_event` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `model_config_id` bigint NOT NULL COMMENT '模型部署ID',
  `event_type` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'PROBE' COMMENT 'PROBE/STATE_TRANSITION/STALE_PROBE/OVERRIDE_*',
  `source` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'MANUAL/SCHEDULED/RUNTIME/MIGRATION',
  `probe_kind` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'CONNECTIVITY' COMMENT 'CONNECTIVITY/AUTH/CAPABILITY',
  `previous_health_status` varchar(16) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '事件前原始健康状态',
  `health_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '本次探测后的健康状态',
  `effective_health_status` varchar(16) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '覆盖后的有效健康状态',
  `override_mode` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'AUTO' COMMENT '事件对应覆盖模式',
  `operator_id` bigint DEFAULT NULL COMMENT '人工覆盖操作人',
  `operator_name` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '人工覆盖账号快照',
  `test_status` tinyint DEFAULT NULL COMMENT '探测事件为0/1/2，覆盖事件为空',
  `latency_ms` bigint DEFAULT NULL COMMENT '探测耗时',
  `error_category` varchar(32) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'AUTH/RATE_LIMIT/TIMEOUT/CONTRACT/UNKNOWN',
  `message` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '脱敏后的结果摘要',
  `occurred_at` datetime(6) NOT NULL COMMENT '探测实际开始时间（微秒）',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '写入时间',
  PRIMARY KEY (`id`),
  KEY `idx_model_health_event_tenant_model` (`tenant_id`,`model_config_id`,`occurred_at` DESC),
  KEY `idx_model_health_event_category` (`tenant_id`,`error_category`,`occurred_at` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模型部署健康事件';

-- ----------------------------------------------------------------------------
-- ai_model_health_snapshot
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_model_health_snapshot` (
  `model_config_id` bigint NOT NULL COMMENT '模型部署ID',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `health_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'UNKNOWN' COMMENT 'UNKNOWN/HEALTHY/DEGRADED/UNHEALTHY/RECOVERING',
  `auth_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'UNKNOWN' COMMENT 'UNKNOWN/PASSED/FAILED',
  `capability_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'UNKNOWN' COMMENT 'UNKNOWN/PASSED/FAILED',
  `consecutive_failures` int NOT NULL DEFAULT '0' COMMENT '连续失败次数',
  `consecutive_successes` int NOT NULL DEFAULT '0' COMMENT '连续成功次数',
  `last_latency_ms` bigint DEFAULT NULL COMMENT '最近探测耗时',
  `last_error_category` varchar(32) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'AUTH/RATE_LIMIT/TIMEOUT/CONTRACT/UNKNOWN',
  `last_message` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '脱敏后的最近结果摘要',
  `last_probe_at` datetime(6) DEFAULT NULL COMMENT '最近探测实际开始时间（微秒）',
  `last_success_at` datetime DEFAULT NULL COMMENT '最近成功时间',
  `last_failure_at` datetime DEFAULT NULL COMMENT '最近失败时间',
  `next_probe_at` datetime DEFAULT NULL COMMENT '下次计划探测时间',
  `cooldown_until` datetime(6) DEFAULT NULL COMMENT 'UNHEALTHY 冷却截止时间',
  `override_mode` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'AUTO' COMMENT 'AUTO/FORCE_HEALTHY/FORCE_UNHEALTHY',
  `override_reason` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '人工覆盖理由',
  `override_operator_id` bigint DEFAULT NULL COMMENT '覆盖操作人',
  `override_operator_name` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '覆盖操作人账号快照',
  `override_until` datetime(6) DEFAULT NULL COMMENT '人工覆盖到期时间',
  `revision` int NOT NULL DEFAULT '1' COMMENT '快照修订号',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  PRIMARY KEY (`model_config_id`),
  KEY `idx_model_health_tenant_status` (`tenant_id`,`health_status`,`next_probe_at`),
  KEY `idx_model_health_override_expiry` (`override_mode`,`override_until`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模型部署健康快照';

-- ----------------------------------------------------------------------------
-- ai_model_price
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_model_price` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `provider` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '模型厂商，如 dashscope/openai',
  `model_name` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '模型名，如 qwen-max',
  `input_price` decimal(16,6) NOT NULL DEFAULT '0.000000' COMMENT '输入单价（元/百万 token）',
  `output_price` decimal(16,6) NOT NULL DEFAULT '0.000000' COMMENT '输出单价（元/百万 token）',
  `cached_price` decimal(16,6) NOT NULL DEFAULT '0.000000' COMMENT '缓存命中输入单价（元/百万 token）',
  `currency` varchar(8) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'CNY' COMMENT '币种',
  `effective_from` datetime NOT NULL COMMENT '生效时间；调价不改旧行而是插新行，历史账单才算得回去',
  `remark` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  PRIMARY KEY (`id`),
  KEY `idx_model_price_lookup` (`provider`,`model_name`,`effective_from`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模型单价（按生效时间留历史，供账单回溯）';

-- ----------------------------------------------------------------------------
-- ai_model_route_policy
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_model_route_policy` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `policy_code` varchar(96) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户内稳定策略编码',
  `policy_name` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '策略名称',
  `description` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '策略说明',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/ACTIVE/DISABLED',
  `current_version_id` bigint DEFAULT NULL COMMENT '当前生效的不可变版本ID',
  `current_version_no` int DEFAULT NULL COMMENT '当前生效版本号',
  `latest_version_no` int NOT NULL DEFAULT '0' COMMENT '已创建的最新版本号',
  `create_by` bigint DEFAULT NULL COMMENT '创建人',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '修改人',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_model_route_policy_tenant_code` (`tenant_id`,`policy_code`,`deleted`),
  KEY `idx_model_route_policy_tenant_status` (`tenant_id`,`status`,`update_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模型路由策略身份';

-- ----------------------------------------------------------------------------
-- ai_model_route_policy_version
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_model_route_policy_version` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `policy_id` bigint NOT NULL COMMENT '路由策略ID',
  `version_no` int NOT NULL COMMENT '租户策略内单调递增版本号',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/ACTIVE/RETIRED',
  `content_hash` char(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '规则规范化内容 SHA-256',
  `change_note` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '版本变更说明',
  `activated_by` bigint DEFAULT NULL COMMENT '激活人',
  `activated_at` datetime DEFAULT NULL COMMENT '激活时间',
  `create_by` bigint DEFAULT NULL COMMENT '创建人',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_model_route_policy_version` (`tenant_id`,`policy_id`,`version_no`),
  KEY `idx_model_route_version_policy_status` (`tenant_id`,`policy_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模型路由策略不可变版本';

-- ----------------------------------------------------------------------------
-- ai_model_route_rule
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_model_route_rule` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `policy_version_id` bigint NOT NULL COMMENT '不可变策略版本ID',
  `purpose` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'DEFAULT/ECONOMY/COMPLEX_REASONING/FALLBACK',
  `deployment_id` bigint NOT NULL COMMENT 'ai_model_config.id，仅引用部署，不复制凭据',
  `priority` int NOT NULL COMMENT '数值越小优先级越高',
  `condition_json` text COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '类型化条件 JSON；空对象表示无条件',
  `condition_summary` varchar(500) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '供审计和命中解释的条件摘要',
  `create_by` bigint DEFAULT NULL COMMENT '创建人',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_model_route_rule_version_priority` (`tenant_id`,`policy_version_id`,`priority`),
  KEY `idx_model_route_rule_deployment` (`tenant_id`,`deployment_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模型路由版本规则';

-- ----------------------------------------------------------------------------
-- ai_plan_confirmation
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_plan_confirmation` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `agent_code` varchar(191) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '智能体编码',
  `session_id` varchar(191) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '会话ID',
  `plan_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '计划ID',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'PENDING/APPROVED/REJECTED/TIMEOUT/CANCELLED',
  `expire_at` datetime NOT NULL COMMENT '确认截止时间',
  `resolved_at` datetime DEFAULT NULL COMMENT '终态时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_plan_confirmation_scope` (`tenant_id`,`agent_code`,`session_id`,`plan_id`),
  KEY `idx_plan_confirmation_pending` (`tenant_id`,`status`,`expire_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Plan/HITL 跨 Pod 挂起态';

-- ----------------------------------------------------------------------------
-- ai_project
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_project` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `project_name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '项目名称',
  `description` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '描述',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  KEY `idx_ai_project_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='会话项目分组（跨智能体自由归类会话）';

-- ----------------------------------------------------------------------------
-- ai_project_session
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_project_session` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `project_id` bigint NOT NULL COMMENT '项目ID',
  `agent_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '会话所属智能体编码',
  `session_id` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '会话ID（AgentStateStore 里的逻辑 key，非本表自增主键）',
  `create_by` bigint DEFAULT NULL COMMENT '添加人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '添加时间',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_project_session` (`project_id`,`agent_code`,`session_id`),
  KEY `idx_ai_project_session_project` (`project_id`),
  KEY `idx_ai_project_session_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='项目-会话关联';

-- ----------------------------------------------------------------------------
-- ai_runtime_config_ack
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_runtime_config_ack` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `revision` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `content_hash` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `instance_id` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL,
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL,
  `reason` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `applied_at_ms` bigint NOT NULL,
  `created_at_ms` bigint NOT NULL,
  `updated_at_ms` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_runtime_ack_tenant_revision_instance` (`tenant_id`,`revision`,`instance_id`),
  KEY `idx_runtime_ack_revision_status` (`tenant_id`,`revision`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='运行时配置实例应用回执';

-- ----------------------------------------------------------------------------
-- ai_runtime_publish_task
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_runtime_publish_task` (
  `id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `seq` bigint NOT NULL AUTO_INCREMENT COMMENT '严格写入顺序，避免同毫秒任务排序不确定',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `target_code` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `target_id` bigint NOT NULL,
  `experiment_id` bigint DEFAULT NULL COMMENT '在线实验ID；通用发布任务为空',
  `experiment_publish_action` varchar(16) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'ACTIVATE/DEACTIVATE；通用发布任务为空',
  `operation_id` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '一次回滚/灰度操作ID；灰度多任务共用',
  `publish_intent` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'NORMAL' COMMENT 'NORMAL/SAFE_ROLLBACK/SAFE_GRAY',
  `source_config_version_id` bigint DEFAULT NULL COMMENT '白名单补丁来源配置版本主键',
  `source_content_hash` char(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '来源完整快照SHA-256，仅作完整性审计',
  `rollback_patch_json` json DEFAULT NULL COMMENT '仅允许systemPrompt/maxIters，不含模型、凭据、MCP、路由与实验',
  `channel_code` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `data_id` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `group_name` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `revision` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `content_hash` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `ack_targets_json` text COLLATE utf8mb4_unicode_ci COMMENT '入队时冻结的目标实例ID JSON',
  `publish_scope` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'FULL',
  `gray_tenants` text COLLATE utf8mb4_unicode_ci,
  `source_version` int DEFAULT NULL,
  `remark` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL,
  `attempts` int NOT NULL DEFAULT '0',
  `next_attempt_at_ms` bigint NOT NULL,
  `lease_owner` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `lease_until_ms` bigint NOT NULL DEFAULT '0',
  `last_error` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `candidate_versions_json` text COLLATE utf8mb4_unicode_ci COMMENT '待发布候选的可比版本绑定JSON',
  `gate_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'NOT_REQUIRED' COMMENT 'NOT_REQUIRED/PENDING/PASSED/BLOCKED/OVERRIDDEN',
  `gate_eval_run_ids_json` text COLLATE utf8mb4_unicode_ci COMMENT '本次判定使用的EvalRun ID数组',
  `gate_decision_json` longtext COLLATE utf8mb4_unicode_ci COMMENT '完整门禁判定JSON',
  `gate_evaluated_at_ms` bigint DEFAULT NULL COMMENT '门禁判定时间戳',
  `gate_override_id` bigint DEFAULT NULL COMMENT '紧急豁免审计ID',
  `created_at_ms` bigint NOT NULL,
  `updated_at_ms` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_runtime_publish_seq` (`seq`),
  UNIQUE KEY `uk_runtime_publish_tenant_revision` (`tenant_id`,`revision`),
  KEY `idx_runtime_publish_due` (`status`,`next_attempt_at_ms`,`lease_until_ms`),
  KEY `idx_runtime_publish_target` (`tenant_id`,`target_id`,`seq`),
  KEY `idx_runtime_publish_gate` (`tenant_id`,`gate_status`,`seq`),
  KEY `idx_runtime_publish_experiment` (`tenant_id`,`experiment_id`,`seq`),
  KEY `idx_runtime_publish_operation` (`tenant_id`,`operation_id`,`seq`),
  KEY `idx_runtime_publish_source_version` (`tenant_id`,`source_config_version_id`,`seq`),
  KEY `idx_runtime_publish_nacos_key` (`tenant_id`,`data_id`,`group_name`,`seq`,`status`),
  CONSTRAINT `chk_runtime_publish_experiment_intent` CHECK ((((`experiment_id` is null) and (`experiment_publish_action` is null)) or ((`experiment_id` is not null) and (`experiment_publish_action` in (_utf8mb4'ACTIVATE',_utf8mb4'DEACTIVATE'))))),
  CONSTRAINT `chk_runtime_publish_safe_intent` CHECK ((((`publish_intent` = _utf8mb4'NORMAL') and (`source_config_version_id` is null) and (`source_content_hash` is null) and (`rollback_patch_json` is null)) or ((`publish_intent` in (_utf8mb4'SAFE_ROLLBACK',_utf8mb4'SAFE_GRAY')) and (`operation_id` is not null) and (`source_config_version_id` is not null) and (`source_content_hash` is not null) and (`rollback_patch_json` is not null))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='运行时配置可靠发布任务';

-- ----------------------------------------------------------------------------
-- ai_scheduled_task
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_scheduled_task` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `task_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '任务编码（= XXL-JOB JobHandler 调用时的业务标识，全局唯一）',
  `task_name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '任务名称',
  `agent_id` bigint NOT NULL COMMENT '关联智能体ID（逻辑关联 ai_agent.id）',
  `prompt` text COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '每次触发时传给 Agent 的用户消息内容',
  `cron` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'cron 表达式（内置动态调度器按此周期执行；为空则不参与内置周期调度，仅可手动/外部触发）',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '是否允许执行：0禁用 / 1启用',
  `remark` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_scheduled_task_code` (`task_code`),
  KEY `idx_ai_scheduled_task_agent` (`agent_id`),
  KEY `idx_ai_scheduled_task_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='定时任务定义';

-- ----------------------------------------------------------------------------
-- ai_scheduled_task_claim
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_scheduled_task_claim` (
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '任务所属租户',
  `task_id` bigint NOT NULL COMMENT '定时任务ID',
  `task_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '任务编码快照',
  `fire_time` datetime(3) NOT NULL COMMENT 'Cron 计算出的计划触发时刻',
  `owner_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '成功认领的 Admin 实例ID',
  `claim_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '认领时间',
  PRIMARY KEY (`tenant_id`,`task_id`,`fire_time`),
  KEY `idx_scheduled_task_claim_time` (`claim_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='内置定时任务多Pod触发认领';

-- ----------------------------------------------------------------------------
-- ai_scheduled_task_run
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_scheduled_task_run` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `task_id` bigint NOT NULL COMMENT '任务ID',
  `task_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '任务编码（冗余，任务被删除后历史记录仍可读）',
  `trigger_type` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '触发方式：XXL_JOB / MANUAL',
  `start_time` datetime NOT NULL COMMENT '开始执行时间',
  `end_time` datetime DEFAULT NULL COMMENT '结束时间',
  `cost_ms` bigint DEFAULT NULL COMMENT '耗时（毫秒）',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '执行结果：SUCCESS / FAILED',
  `output` text COLLATE utf8mb4_unicode_ci COMMENT 'Agent 回复内容（落库前截断到 8000 字符）',
  `error_message` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '失败原因',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  PRIMARY KEY (`id`),
  KEY `idx_ai_scheduled_task_run_task_time` (`task_id`,`start_time` DESC),
  KEY `idx_ai_scheduled_task_run_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='定时任务执行历史（只追加，不做逻辑删除）';

-- ----------------------------------------------------------------------------
-- ai_secret_material
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_secret_material` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `secret_ref_id` bigint NOT NULL COMMENT 'ai_secret_ref.id',
  `version` int NOT NULL COMMENT '不可变密钥版本',
  `cipher_text` varchar(2048) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'LOCAL_AES 密文，禁止通过接口返回',
  `key_id` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'admin-aes-gcm' COMMENT '加密主密钥标识',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/SUPERSEDED/REVOKED',
  `create_by` bigint DEFAULT NULL COMMENT '创建人',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_secret_material_version` (`secret_ref_id`,`version`),
  KEY `idx_secret_material_tenant_ref` (`tenant_id`,`secret_ref_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='本地加密密钥版本';

-- ----------------------------------------------------------------------------
-- ai_secret_ref
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_secret_ref` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `ref_code` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户内稳定凭据引用编码',
  `ref_name` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '凭据名称',
  `provider_type` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'LOCAL_AES' COMMENT 'LOCAL_AES/VAULT/AWS_SM/AZURE_KV/GCP_SM/ENV',
  `external_ref` varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '外部密钥管理器引用，不保存密钥值',
  `current_version` int NOT NULL DEFAULT '1' COMMENT '当前版本',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/EXPIRED/DISABLED/ERROR',
  `expires_at` datetime DEFAULT NULL COMMENT '凭据过期时间',
  `last_rotated_at` datetime DEFAULT NULL COMMENT '最近轮换时间',
  `last_rotated_by` bigint DEFAULT NULL COMMENT '最近轮换人',
  `create_by` bigint DEFAULT NULL COMMENT '创建人',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '修改人',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_secret_ref_tenant_code` (`tenant_id`,`ref_code`,`deleted`),
  KEY `idx_secret_ref_tenant_status` (`tenant_id`,`status`,`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='密钥引用元数据';

-- ----------------------------------------------------------------------------
-- ai_site_message
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_site_message` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `user_id` bigint NOT NULL COMMENT '接收人（admin 用户 id）',
  `title` varchar(200) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '消息标题',
  `content` varchar(2000) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '消息正文',
  `biz_type` varchar(50) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '业务类型（如 CODE_REVIEW）',
  `biz_id` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '业务主键',
  `link` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '前端跳转路由（可空）',
  `read_flag` tinyint NOT NULL DEFAULT '0' COMMENT '已读标记：0未读/1已读',
  `read_time` datetime DEFAULT NULL COMMENT '标记已读时间',
  `create_time` datetime NOT NULL COMMENT '创建时间',
  `update_time` datetime NOT NULL COMMENT '更新时间',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  KEY `idx_user_read` (`user_id`,`read_flag`),
  KEY `idx_ai_site_message_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='通用站内消息';

-- ----------------------------------------------------------------------------
-- ai_skill
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_skill` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `skill_name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '技能名称',
  `skill_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '技能编码',
  `content` text COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '技能内容/定义（SKILL.md 内容）',
  `description` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '描述',
  `status` tinyint NOT NULL DEFAULT '1' COMMENT '状态：0禁用 / 1启用',
  `current_version_id` bigint DEFAULT NULL COMMENT '当前不可变版本ID',
  `latest_version_no` int NOT NULL DEFAULT '0' COMMENT '最新版本号',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  `storage_targets` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'local' COMMENT '存储目标，逗号分隔：local,nacos,sftp',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_skill_code` (`skill_code`),
  KEY `idx_ai_skill_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Skill 配置';

-- ----------------------------------------------------------------------------
-- ai_skill_file
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_skill_file` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `skill_id` bigint NOT NULL COMMENT '所属 Skill（ai_skill.id）',
  `file_path` varchar(512) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '相对 SKILL.md 所在目录的路径，如 references/api.md',
  `file_size` bigint NOT NULL DEFAULT '0' COMMENT '文件字节数',
  `content` longblob COMMENT '文件内容（文本/二进制统一按字节存）',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  KEY `idx_ai_skill_file_skill` (`skill_id`),
  KEY `idx_ai_skill_file_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Skill 附属文件（zip 上传的 references/scripts 等）';

-- ----------------------------------------------------------------------------
-- ai_skill_version
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_skill_version` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID',
  `skill_id` bigint NOT NULL COMMENT '稳定 Skill ID',
  `version_no` int NOT NULL COMMENT '版本号',
  `skill_name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '版本冻结名称',
  `skill_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '版本冻结编码',
  `content` longtext COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '版本冻结 SKILL.md',
  `description` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '版本冻结描述',
  `content_hash` char(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '版本内容指纹',
  `change_note` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '变更说明',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_skill_version_no` (`tenant_id`,`skill_id`,`version_no`),
  KEY `idx_ai_skill_version_skill` (`tenant_id`,`skill_id`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Skill 不可变版本';

-- ----------------------------------------------------------------------------
-- ai_skill_version_file
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_skill_version_file` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID',
  `skill_version_id` bigint NOT NULL COMMENT 'Skill 版本ID',
  `file_path` varchar(512) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '相对文件路径',
  `file_size` bigint NOT NULL DEFAULT '0' COMMENT '文件字节数',
  `content` longblob COMMENT '文件内容',
  `content_hash` char(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '文件内容指纹',
  `create_time` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_skill_version_file` (`skill_version_id`,`file_path`),
  KEY `idx_ai_skill_version_file_tenant` (`tenant_id`,`skill_version_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Skill 版本附属文件';

-- ----------------------------------------------------------------------------
-- ai_slo_alert
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_slo_alert` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `policy_id` bigint NOT NULL COMMENT 'SLO策略ID',
  `window_end_minute` bigint NOT NULL COMMENT '评估时刻UTC分钟桶',
  `alert_type` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'MULTI_WINDOW_BURN',
  `active_policy_id` bigint DEFAULT NULL COMMENT '活跃告警策略ID，恢复后置空',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/ACKED/RESOLVED',
  `short_burn_rate` decimal(12,6) NOT NULL COMMENT '短窗口燃烧率',
  `long_burn_rate` decimal(12,6) NOT NULL COMMENT '长窗口燃烧率',
  `first_seen_at` datetime NOT NULL COMMENT '首次发现时间',
  `last_seen_at` datetime DEFAULT NULL COMMENT '最近燃烧或恢复观测时间',
  `ack_by` bigint DEFAULT NULL COMMENT '确认人',
  `ack_at` datetime DEFAULT NULL COMMENT '确认时间',
  `resolved_at` datetime DEFAULT NULL COMMENT '恢复时间',
  `update_time` datetime DEFAULT NULL COMMENT '状态更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_slo_alert_active` (`tenant_id`,`active_policy_id`),
  KEY `idx_slo_alert_tenant_time` (`tenant_id`,`first_seen_at` DESC),
  KEY `idx_slo_alert_tenant_status` (`tenant_id`,`status`,`last_seen_at`),
  CONSTRAINT `chk_slo_alert_type` CHECK ((`alert_type` = _utf8mb4'MULTI_WINDOW_BURN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SLO错误预算告警事实';

-- ----------------------------------------------------------------------------
-- ai_slo_alert_event
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_slo_alert_event` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `alert_id` bigint NOT NULL,
  `policy_id` bigint NOT NULL,
  `event_type` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'OPENED/ACKED/RESOLVED',
  `actor_user_id` bigint DEFAULT NULL,
  `short_burn_rate` decimal(12,6) NOT NULL,
  `long_burn_rate` decimal(12,6) NOT NULL,
  `occurred_at` datetime NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_slo_alert_event_once` (`alert_id`,`event_type`),
  KEY `idx_slo_alert_event_tenant_time` (`tenant_id`,`occurred_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SLO告警状态迁移事件';

-- ----------------------------------------------------------------------------
-- ai_slo_notification_task
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_slo_notification_task` (
  `id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `event_id` bigint NOT NULL,
  `alert_id` bigint NOT NULL,
  `policy_id` bigint NOT NULL,
  `event_type` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL,
  `title` varchar(200) COLLATE utf8mb4_unicode_ci NOT NULL,
  `content` varchar(1000) COLLATE utf8mb4_unicode_ci NOT NULL,
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'PENDING/PROCESSING/DELIVERED',
  `attempts` int NOT NULL DEFAULT '0',
  `next_attempt_at_ms` bigint NOT NULL,
  `lease_owner` varchar(160) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `lease_until_ms` bigint NOT NULL DEFAULT '0',
  `last_error` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `recipient_count` int NOT NULL DEFAULT '0',
  `created_at_ms` bigint NOT NULL,
  `updated_at_ms` bigint NOT NULL,
  `delivered_at_ms` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_slo_notification_event` (`event_id`),
  KEY `idx_slo_notification_due` (`status`,`next_attempt_at_ms`,`lease_until_ms`),
  KEY `idx_slo_notification_tenant` (`tenant_id`,`created_at_ms`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SLO告警可靠通知任务';

-- ----------------------------------------------------------------------------
-- ai_slo_policy
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_slo_policy` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `policy_name` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '策略名称',
  `scope_type` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'TENANT/AGENT/CHANNEL',
  `scope_key` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'Agent编码或渠道编码；租户范围为空',
  `availability_target` decimal(8,7) NOT NULL COMMENT '成功率目标0..1',
  `latency_target` decimal(8,7) NOT NULL COMMENT '阈值内完成比例目标0..1',
  `latency_threshold_ms` bigint NOT NULL COMMENT '延迟阈值毫秒',
  `short_window_minutes` int NOT NULL COMMENT '短窗口分钟',
  `long_window_minutes` int NOT NULL COMMENT '长窗口分钟',
  `minimum_sample_count` int NOT NULL DEFAULT '100' COMMENT '短长窗口各自触发评估所需的最低调用样本数',
  `burn_rate_threshold` decimal(12,6) NOT NULL COMMENT '短长窗口共同触发的燃烧率阈值',
  `enabled` tinyint(1) NOT NULL DEFAULT '1' COMMENT '是否启用',
  `next_evaluation_at_ms` bigint NOT NULL DEFAULT '0' COMMENT '下次周期评估时间',
  `evaluation_lease_owner` varchar(160) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '周期评估租约持有者',
  `evaluation_lease_until_ms` bigint NOT NULL DEFAULT '0' COMMENT '周期评估租约截止时间',
  `evaluation_failures` int NOT NULL DEFAULT '0' COMMENT '连续评估失败次数',
  `last_evaluated_at` datetime DEFAULT NULL COMMENT '最近评估时间',
  `last_evaluation_status` varchar(32) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '最近评估状态',
  `last_evaluation_error` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '最近评估错误',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_slo_policy_tenant_name` (`tenant_id`,`policy_name`),
  KEY `idx_slo_policy_tenant_scope` (`tenant_id`,`scope_type`,`scope_key`,`enabled`),
  KEY `idx_slo_policy_evaluation_due` (`enabled`,`next_evaluation_at_ms`,`evaluation_lease_until_ms`),
  CONSTRAINT `chk_slo_policy_availability` CHECK (((`availability_target` > 0) and (`availability_target` < 1))),
  CONSTRAINT `chk_slo_policy_burn` CHECK ((`burn_rate_threshold` > 0)),
  CONSTRAINT `chk_slo_policy_latency` CHECK (((`latency_target` > 0) and (`latency_target` < 1))),
  CONSTRAINT `chk_slo_policy_latency_ms` CHECK ((`latency_threshold_ms` > 0)),
  CONSTRAINT `chk_slo_policy_minimum_samples` CHECK ((`minimum_sample_count` > 0)),
  CONSTRAINT `chk_slo_policy_scope` CHECK ((`scope_type` in (_utf8mb4'TENANT',_utf8mb4'AGENT',_utf8mb4'CHANNEL'))),
  CONSTRAINT `chk_slo_policy_windows` CHECK (((`short_window_minutes` > 0) and (`long_window_minutes` > `short_window_minutes`)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户SLO策略';

-- ----------------------------------------------------------------------------
-- ai_system_tool
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_system_tool` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tool_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '工具编码（唯一，运行时按此值取同名 Spring Bean，不可修改）',
  `tool_name` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '工具展示名称',
  `description` varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '工具描述',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '是否启用：0禁用 / 1启用',
  `remark` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_system_tool_code` (`tool_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='系统工具目录（代码定义，库存启停状态）';

-- ----------------------------------------------------------------------------
-- ai_workspace_message_receipt
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_workspace_message_receipt` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '受理记录主键',
  `tenant_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '服务端租户',
  `owner_user_id` bigint NOT NULL COMMENT '实际发起用户',
  `agent_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '智能体编码',
  `session_id` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '会话标识',
  `channel` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'chat 或 vibecoding',
  `client_message_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '客户端稳定消息 UUID',
  `input_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '原始请求 SHA256',
  `accepted_at_ms` bigint NOT NULL COMMENT '持久受理时间',
  `terminal_phase` varchar(32) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '为空时结果尚未记录',
  `turn_id` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '框架用户消息标识',
  `message_id` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '框架助手消息标识',
  `finish_reason` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '框架终止原因',
  `history_saved` tinyint(1) DEFAULT NULL COMMENT '历史回读事实',
  `artifacts_saved` tinyint(1) DEFAULT NULL COMMENT '产物保存事实',
  `knowledge_sources_saved` tinyint(1) DEFAULT NULL COMMENT '来源保存事实',
  `error_message` text COLLATE utf8mb4_unicode_ci COMMENT '可展示的结果核对提示',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_workspace_message_owner` (`tenant_id`,`owner_user_id`,`client_message_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='工作区持久消息受理';

-- ----------------------------------------------------------------------------
-- ai_workspace_session
-- ----------------------------------------------------------------------------
CREATE TABLE `ai_workspace_session` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `agent_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `session_id` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL,
  `owner_user_id` bigint NOT NULL,
  `created_at_ms` bigint NOT NULL,
  `updated_at_ms` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_workspace_session_tenant_agent_session` (`tenant_id`,`agent_code`,`session_id`),
  KEY `idx_workspace_session_tenant_owner` (`tenant_id`,`owner_user_id`,`updated_at_ms`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='工作区会话租户与用户归属';

-- ----------------------------------------------------------------------------
-- cw_agent_call_log
-- ----------------------------------------------------------------------------
CREATE TABLE `cw_agent_call_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `request_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '请求ID（全链路关联）',
  `user_id` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '用户ID（ctx.userId）',
  `username` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '用户名',
  `agent_code` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '智能体编码',
  `agent_name` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '智能体名称',
  `session_id` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '会话ID',
  `session_type` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'CHAT' COMMENT '会话类型 CHAT/VIBE_CODING',
  `question` mediumtext COLLATE utf8mb4_unicode_ci COMMENT '用户问题',
  `answer` mediumtext COLLATE utf8mb4_unicode_ci COMMENT '智能体回答',
  `start_time` bigint NOT NULL COMMENT '调用开始时间戳（毫秒）',
  `end_time` bigint NOT NULL COMMENT '调用结束时间戳（毫秒）',
  `duration_ms` bigint NOT NULL DEFAULT '0' COMMENT '总耗时（毫秒）',
  `model_ms` bigint NOT NULL DEFAULT '0' COMMENT 'MODEL段耗时合计（毫秒）',
  `tool_ms` bigint NOT NULL DEFAULT '0' COMMENT 'TOOL段耗时合计（毫秒）',
  `mcp_ms` bigint NOT NULL DEFAULT '0' COMMENT 'MCP段耗时合计（毫秒）',
  `skill_ms` bigint NOT NULL DEFAULT '0' COMMENT 'SKILL段耗时合计（毫秒）',
  `segment_count` int NOT NULL DEFAULT '0' COMMENT '分段总数',
  `input_tokens` bigint DEFAULT NULL COMMENT '请求级输入token合计（缺失为NULL）',
  `output_tokens` bigint DEFAULT NULL COMMENT '请求级输出token合计（缺失为NULL）',
  `total_tokens` bigint DEFAULT NULL COMMENT '请求级总token合计（缺失为NULL）',
  `cached_tokens` bigint DEFAULT NULL COMMENT '命中缓存的输入token（input_tokens的子集，不计入total）',
  `model_reported_ms` bigint DEFAULT NULL COMMENT '模型自报耗时合计（毫秒），与model_ms之差=网络/排队开销',
  `model_cost_amount` decimal(30,14) DEFAULT NULL COMMENT '本次调用已结算模型金额',
  `model_cost_currency` varchar(16) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '单币种结算币种',
  `model_cost_status` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'NO_MODEL' COMMENT 'COMPLETE/PARTIAL/UNAVAILABLE/MULTI_CURRENCY/NO_MODEL',
  `model_segment_count` int NOT NULL DEFAULT '0' COMMENT '模型分段数',
  `settled_cost_segment_count` int NOT NULL DEFAULT '0' COMMENT '已结算模型分段数',
  `unsettled_cost_segment_count` int NOT NULL DEFAULT '0' COMMENT '未结算模型分段数',
  `trace_id` varchar(32) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'W3C trace-id，关联 OTel/Tempo',
  `runtime_revision` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '实例实际应用的运行配置发布修订',
  `runtime_content_hash` char(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '运行配置内容摘要，关联发布任务与实例ACK',
  `version_binding_json` json DEFAULT NULL COMMENT '模型/提示词/Agent/知识库/工具版本绑定（不含密钥）',
  `replay_snapshot_json` json DEFAULT NULL COMMENT '脱敏模型参数、RAG与工具重放事实',
  `experiment_id` bigint DEFAULT NULL COMMENT '在线实验ID',
  `experiment_revision` int DEFAULT NULL COMMENT '不可变实验修订号',
  `experiment_arm` varchar(16) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'CONTROL/TREATMENT',
  `experiment_deployment_id` bigint DEFAULT NULL COMMENT '实际命中的模型部署ID',
  `experiment_bucket` int DEFAULT NULL COMMENT '稳定分桶0..9999；无可信主体时为空',
  `success` tinyint(1) NOT NULL DEFAULT '1' COMMENT '整次调用是否成功',
  `error_msg` varchar(1024) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '失败原因',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '落库时间',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  KEY `idx_call_request` (`request_id`),
  KEY `idx_call_username` (`username`),
  KEY `idx_call_agent_code` (`agent_code`),
  KEY `idx_call_session` (`session_id`),
  KEY `idx_call_start` (`start_time`),
  KEY `idx_cw_agent_call_log_tenant` (`tenant_id`),
  KEY `idx_call_trace_id` (`trace_id`),
  KEY `idx_call_runtime_revision` (`runtime_revision`),
  KEY `idx_call_experiment_arm` (`experiment_id`,`experiment_revision`,`experiment_arm`,`start_time`),
  KEY `idx_agent_call_cost_window` (`tenant_id`,`start_time`,`model_cost_status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='智能体调用主记录（分段耗时统计）';

-- ----------------------------------------------------------------------------
-- cw_agent_call_segment
-- ----------------------------------------------------------------------------
CREATE TABLE `cw_agent_call_segment` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `call_log_id` bigint NOT NULL COMMENT '所属主记录ID',
  `seq` int NOT NULL COMMENT '调用内分段序号（从1起）',
  `kind` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '分段类别 MODEL/TOOL/MCP/SKILL',
  `name` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '分段名称（模型名/工具名）',
  `start_time` bigint NOT NULL COMMENT '分段开始时间戳（毫秒）',
  `duration_ms` bigint NOT NULL DEFAULT '0' COMMENT '分段耗时（毫秒）',
  `input_tokens` bigint DEFAULT NULL COMMENT '输入token（仅MODEL段，缺失为NULL）',
  `output_tokens` bigint DEFAULT NULL COMMENT '输出token（仅MODEL段，缺失为NULL）',
  `cached_tokens` bigint DEFAULT NULL COMMENT '命中缓存的输入token（仅MODEL段）',
  `model_reported_ms` bigint DEFAULT NULL COMMENT '模型自报耗时（毫秒，仅MODEL段）',
  `provider` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '实际模型供应商',
  `deployment_id` bigint DEFAULT NULL COMMENT '实际模型部署ID',
  `model_name` varchar(191) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '实际模型名',
  `price_id` bigint DEFAULT NULL COMMENT '调用时冻结的价目ID',
  `currency` varchar(16) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '调用时冻结的币种',
  `input_unit_price` decimal(20,8) DEFAULT NULL COMMENT '调用时输入单价（每百万token）',
  `output_unit_price` decimal(20,8) DEFAULT NULL COMMENT '调用时输出单价（每百万token）',
  `cached_unit_price` decimal(20,8) DEFAULT NULL COMMENT '调用时缓存输入单价（每百万token）',
  `pricing_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'UNPRICED' COMMENT 'PRICED/UNPRICED',
  `cost_amount` decimal(30,14) DEFAULT NULL COMMENT '按冻结价目结算的模型金额',
  `cost_currency` varchar(16) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '结算币种',
  `cost_status` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'NOT_APPLICABLE' COMMENT 'SETTLED/UNPRICED/USAGE_MISSING/USAGE_INVALID/NOT_APPLICABLE',
  `success` tinyint(1) NOT NULL DEFAULT '1' COMMENT '分段是否成功',
  `error_msg` varchar(1024) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '失败原因',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '修改时间',
  PRIMARY KEY (`id`),
  KEY `idx_segment_call_log` (`call_log_id`,`seq`),
  KEY `idx_cw_agent_call_segment_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='智能体调用分段明细';

-- ----------------------------------------------------------------------------
-- cw_tenant_usage_daily
-- ----------------------------------------------------------------------------
CREATE TABLE `cw_tenant_usage_daily` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户ID',
  `stat_date` date NOT NULL COMMENT '统计日期（自然日）',
  `provider` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '模型厂商',
  `model_name` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '模型名',
  `call_count` bigint NOT NULL DEFAULT '0' COMMENT '调用次数',
  `input_tokens` bigint NOT NULL DEFAULT '0' COMMENT '输入 token',
  `output_tokens` bigint NOT NULL DEFAULT '0' COMMENT '输出 token',
  `cached_tokens` bigint NOT NULL DEFAULT '0' COMMENT '缓存命中输入 token（input 的子集）',
  `total_tokens` bigint NOT NULL DEFAULT '0' COMMENT '总 token',
  `model_segment_count` bigint NOT NULL DEFAULT '0' COMMENT '模型分段数',
  `settled_segment_count` bigint NOT NULL DEFAULT '0' COMMENT '已结算模型分段数',
  `unsettled_segment_count` bigint NOT NULL DEFAULT '0' COMMENT '未结算模型分段数',
  `amount` decimal(30,14) NOT NULL DEFAULT '0.00000000000000' COMMENT '已结算模型金额（由调用事实精确求和）',
  `currency` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '币种；不同币种禁止相加',
  `source_max_call_log_id` bigint NOT NULL DEFAULT '0' COMMENT '本次归集冻结的客服端调用日志上界',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_usage_daily` (`tenant_id`,`stat_date`,`provider`,`model_name`,`currency`),
  KEY `idx_usage_daily_date` (`stat_date`),
  KEY `idx_usage_daily_tenant` (`tenant_id`,`stat_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户日用量归集（账单与报表数据源）';

-- ----------------------------------------------------------------------------
-- cw_usage_aggregation_lock
-- ----------------------------------------------------------------------------
CREATE TABLE `cw_usage_aggregation_lock` (
  `stat_date` date NOT NULL COMMENT '归集日期',
  `update_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后一次领取时间',
  PRIMARY KEY (`stat_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='日账单归集数据库串行锁';

-- ----------------------------------------------------------------------------
-- login_carousel_image
-- ----------------------------------------------------------------------------
CREATE TABLE `login_carousel_image` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `image_name` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '上传时的原始文件名（管理页展示用）',
  `image_url` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '对外访问相对URL：/api/login-images/{uuid}.{ext}',
  `sort_order` int NOT NULL DEFAULT '0' COMMENT '轮播顺序，小的在前',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '是否启用：0禁用 / 1启用',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  PRIMARY KEY (`id`),
  KEY `idx_login_carousel_sort` (`sort_order`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='登录页轮播背景图';

-- ----------------------------------------------------------------------------
-- sql_datasource
-- ----------------------------------------------------------------------------
CREATE TABLE `sql_datasource` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '数据源名称（唯一，供 SQL 定义下拉选择）',
  `jdbc_url` varchar(512) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'JDBC 连接串',
  `username` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '连接用户名',
  `password` varchar(512) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '连接密码（AES-GCM 密文，永不明文返回）',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '是否启用：0禁用 / 1启用',
  `remark` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sql_datasource_name` (`name`),
  KEY `idx_sql_datasource_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SQL 配置外部数据源';

-- ----------------------------------------------------------------------------
-- sql_define
-- ----------------------------------------------------------------------------
CREATE TABLE `sql_define` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `define_key` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '定义编码（唯一，通用查询接口按此 key 执行）',
  `datasource_id` bigint NOT NULL COMMENT '关联数据源ID（逻辑关联 sql_datasource.id）',
  `sql_describe` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'SQL 用途描述',
  `query_sql` text COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '查询 SQL（命名参数 :paramName，强制只读 SELECT/WITH）',
  `count_sql` text COLLATE utf8mb4_unicode_ci COMMENT '总数 SQL（可空；为空则前端只有上/下一页无总数）',
  `auto_load` tinyint NOT NULL DEFAULT '0' COMMENT '打开页面是否自动执行：0否 / 1是',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '是否启用：0禁用 / 1启用',
  `remark` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sql_define_key` (`define_key`),
  KEY `idx_sql_define_datasource` (`datasource_id`),
  KEY `idx_sql_define_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SQL 查询定义';

-- ----------------------------------------------------------------------------
-- sql_define_param
-- ----------------------------------------------------------------------------
CREATE TABLE `sql_define_param` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `define_id` bigint NOT NULL COMMENT '所属 SQL 定义ID',
  `param_name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '参数名（对应 SQL 里的 :paramName）',
  `param_desc` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '参数说明（前端表单 label）',
  `param_type` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '参数类型：STRING / INTEGER / DATETIME',
  `date_format` varchar(32) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '日期格式（仅 DATETIME 类型生效，如 yyyy-MM-dd HH:mm:ss / yyyy-MM-dd；空默认 yyyy-MM-dd HH:mm:ss）',
  `required` tinyint NOT NULL DEFAULT '0' COMMENT '是否必填：0否 / 1是',
  `default_value` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '默认值（支持 ${now}/${now-14d}/${now-2h} 时间表达式）',
  `drop_down` text COLLATE utf8mb4_unicode_ci COMMENT '下拉选项（JSON 对象 {"值":"显示名"}，可空）',
  `is_page_num` tinyint NOT NULL DEFAULT '0' COMMENT '是否分页页码参数：其值换算为 offset 绑定',
  `is_page_size` tinyint NOT NULL DEFAULT '0' COMMENT '是否分页页大小参数：绑定 pageSize 本身',
  `sort` int NOT NULL DEFAULT '0' COMMENT '表单排序（升序）',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  KEY `idx_sql_define_param_define` (`define_id`),
  KEY `idx_sql_define_param_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SQL 查询参数元数据';

-- ----------------------------------------------------------------------------
-- sql_field_transform
-- ----------------------------------------------------------------------------
CREATE TABLE `sql_field_transform` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `define_id` bigint NOT NULL COMMENT '所属 SQL 定义ID',
  `field_name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '匹配的结果列名',
  `transform_type` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '转换类型：DATE_FORMAT / VALUE_MAP',
  `transform_config` varchar(512) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '转换配置（DATE_FORMAT 为格式串 / VALUE_MAP 为 JSON 映射）',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  KEY `idx_sql_field_transform_define` (`define_id`),
  KEY `idx_sql_field_transform_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SQL 结果列转换器';

-- ----------------------------------------------------------------------------
-- sys_menu_change_log
-- ----------------------------------------------------------------------------
CREATE TABLE `sys_menu_change_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `menu_id` bigint NOT NULL COMMENT '被操作的菜单节点ID（删除后节点已不存在，此处仍保留历史指向）',
  `action` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '操作类型：CREATE/UPDATE/DELETE/MOVE',
  `before_snapshot` text COLLATE utf8mb4_unicode_ci COMMENT '变更前节点 JSON（CREATE 时为空）',
  `after_snapshot` text COLLATE utf8mb4_unicode_ci COMMENT '变更后节点 JSON（DELETE 时为空）',
  `operator_id` bigint DEFAULT NULL COMMENT '操作人用户ID',
  `operator_name` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '操作人昵称（冗余存储，用户改名/删除后历史记录仍可读）',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_menu_change_log_menu` (`menu_id`),
  KEY `idx_menu_change_log_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='菜单变更审计流水（排查用，不支持回滚）';

-- ----------------------------------------------------------------------------
-- sys_operation_log
-- ----------------------------------------------------------------------------
CREATE TABLE `sys_operation_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint DEFAULT NULL COMMENT '操作人ID（登录失败等未认证场景可为空）',
  `username` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '操作人账号',
  `operation` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '操作类型（登录/登出/新增/修改/删除/测试等）',
  `method` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '请求方法/接口',
  `target` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '操作对象（模块+资源标识）',
  `params` text COLLATE utf8mb4_unicode_ci COMMENT '请求参数（脱敏后）',
  `result` tinyint NOT NULL COMMENT '结果：1成功 / 0失败',
  `error_msg` varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '失败原因',
  `ip` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '操作IP',
  `event_id` varchar(36) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '一次操作的稳定审计事件ID',
  `audit_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'COMPLETED' COMMENT 'STARTED/COMPLETED',
  `retention_until` datetime DEFAULT NULL COMMENT '最短留存截止时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '操作时间',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_operation_log_event` (`event_id`),
  KEY `idx_sys_operation_log_user` (`user_id`),
  KEY `idx_sys_operation_log_time` (`create_time`),
  KEY `idx_sys_operation_log_tenant` (`tenant_id`),
  KEY `idx_sys_operation_log_retention` (`audit_status`,`retention_until`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='操作日志（含登录/登出日志）';

-- ----------------------------------------------------------------------------
-- sys_permission
-- ----------------------------------------------------------------------------
CREATE TABLE `sys_permission` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `parent_id` bigint NOT NULL DEFAULT '0' COMMENT '父权限ID（支持菜单树，0=根节点）',
  `perm_name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '权限/菜单名称',
  `perm_code` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '权限标识（如 mcp:add / skill:delete）',
  `type` tinyint NOT NULL COMMENT '类型：1菜单 / 2按钮 / 3接口',
  `path` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '前端路由 / 接口路径',
  `icon` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '图标库图标名或上传图片URL（按 icon_type 区分）',
  `icon_type` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'library' COMMENT '图标类型：library=图标库图标名，image=上传图片URL',
  `sort` int NOT NULL DEFAULT '0' COMMENT '排序',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_permission_code` (`perm_code`),
  KEY `idx_sys_permission_parent` (`parent_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='权限/菜单（树形）';

-- ----------------------------------------------------------------------------
-- sys_role
-- ----------------------------------------------------------------------------
CREATE TABLE `sys_role` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `role_name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '角色名称',
  `role_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '角色编码（唯一，如 super_admin）',
  `remark` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `status` tinyint NOT NULL DEFAULT '1' COMMENT '状态：0禁用 / 1启用',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  `data_scope` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'SELF' COMMENT '数据范围：ALL全部租户 / TENANT本租户全部 / SELF仅本人创建',
  `control_plane` tinyint NOT NULL DEFAULT '0' COMMENT '是否控制面角色：0否 / 1是',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_role_tenant_code` (`tenant_id`,`role_code`),
  KEY `idx_sys_role_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='角色';

-- ----------------------------------------------------------------------------
-- sys_role_permission
-- ----------------------------------------------------------------------------
CREATE TABLE `sys_role_permission` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `role_id` bigint NOT NULL COMMENT '角色ID',
  `permission_id` bigint NOT NULL COMMENT '权限ID',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_role_permission` (`role_id`,`permission_id`),
  KEY `idx_sys_role_permission_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='角色-权限关联';

-- ----------------------------------------------------------------------------
-- sys_tenant
-- ----------------------------------------------------------------------------
CREATE TABLE `sys_tenant` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_code` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户编码（业务主键，出现在 API Key 映射/日志/指标标签里）',
  `tenant_name` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户名称',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE正常 / SUSPENDED冻结 / TERMINATED退租',
  `contact_name` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '联系人',
  `contact_phone` varchar(32) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '联系电话',
  `contact_email` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '联系邮箱',
  `remark` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `expire_time` datetime DEFAULT NULL COMMENT '到期时间（空=不限期）',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  `access_epoch` bigint NOT NULL DEFAULT '0' COMMENT '访问版本；冻结、恢复、退租或主动撤权时递增',
  `data_erase_started_at_ms` bigint DEFAULT NULL COMMENT '开始擦除业务数据的时间；非空后日账单不再重建该租户，避免按已删除的调用记录清空历史账单',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_tenant_code` (`tenant_code`),
  KEY `idx_sys_tenant_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户主数据';

-- ----------------------------------------------------------------------------
-- sys_tenant_access_publish_task
-- ----------------------------------------------------------------------------
CREATE TABLE `sys_tenant_access_publish_task` (
  `id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `seq` bigint NOT NULL AUTO_INCREMENT COMMENT '严格写入顺序',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `tenant_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL,
  `access_epoch` bigint NOT NULL,
  `operation` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'PROVISION/EXPIRY_CHANGE/STATUS_CHANGE/SESSION_REVOKE/OFFBOARD',
  `session_revocation_status` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'NOT_REQUIRED/EPOCH_ENFORCED',
  `channel_disable_status` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'NOT_REQUIRED/COMPLETED',
  `channels_disabled_count` int NOT NULL DEFAULT '0',
  `expire_time` datetime DEFAULT NULL,
  `data_id` varchar(255) COLLATE utf8mb4_unicode_ci NOT NULL,
  `group_name` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL,
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL,
  `attempts` int NOT NULL DEFAULT '0',
  `next_attempt_at_ms` bigint NOT NULL,
  `active_lease_key` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '处理中写租户ID；唯一键保证同租户仅一个发布者',
  `lease_owner` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `lease_until_ms` bigint NOT NULL DEFAULT '0',
  `last_error` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `published_at_ms` bigint DEFAULT NULL,
  `created_at_ms` bigint NOT NULL,
  `updated_at_ms` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_access_publish_seq` (`seq`),
  UNIQUE KEY `uk_tenant_access_publish_epoch` (`tenant_id`,`access_epoch`),
  UNIQUE KEY `uk_tenant_access_publish_active_lease` (`active_lease_key`),
  KEY `idx_tenant_access_publish_due` (`status`,`next_attempt_at_ms`,`lease_until_ms`),
  KEY `idx_tenant_access_publish_tenant` (`tenant_id`,`seq`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户访问快照可靠发布任务';

-- ----------------------------------------------------------------------------
-- sys_tenant_offboarding_item
-- ----------------------------------------------------------------------------
CREATE TABLE `sys_tenant_offboarding_item` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '退租租户编码',
  `task_id` varchar(36) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'sys_tenant_offboarding_task.id',
  `store_name` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '存储位置',
  `item_name` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '表名或对象分组名',
  `disposition` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'ERASE 归档后擦除 / RETAIN 归档但保留 / ERASE_ONLY 只擦除',
  `archived_count` bigint NOT NULL DEFAULT '0' COMMENT '归档的行数或对象数',
  `archived_bytes` bigint NOT NULL DEFAULT '0' COMMENT '归档内容字节数',
  `archived_sha256` char(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '归档内容 SHA-256，擦除前据此核对数据没有变化',
  `residual_count` bigint DEFAULT NULL COMMENT '擦除后复查仍存在的数量；空表示未擦除',
  `note` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '保留理由或补充说明',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_offboarding_item` (`task_id`,`store_name`,`item_name`),
  KEY `idx_tenant_offboarding_item_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户退租数据清单';

-- ----------------------------------------------------------------------------
-- sys_tenant_offboarding_task
-- ----------------------------------------------------------------------------
CREATE TABLE `sys_tenant_offboarding_task` (
  `id` varchar(36) COLLATE utf8mb4_unicode_ci NOT NULL,
  `seq` bigint NOT NULL AUTO_INCREMENT COMMENT '严格写入顺序',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '退租租户编码',
  `active_key` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '当前有效任务写租户编码，被新归档取代后置空；唯一键保证同租户只有一个有效任务',
  `status` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'ARCHIVING/ARCHIVE_FAILED/ARCHIVED/ARCHIVE_STALE/ARCHIVE_EXPIRED/SUPERSEDED/ERASING/ERASE_FAILED/ERASED',
  `requested_by` bigint DEFAULT NULL COMMENT '发起人ID',
  `requested_by_name` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '发起人账号快照',
  `archive_object` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '归档包对象键',
  `archive_bytes` bigint DEFAULT NULL COMMENT '归档包字节数',
  `archive_sha256` char(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '归档包 SHA-256',
  `archived_at_ms` bigint DEFAULT NULL COMMENT '归档完成时间',
  `archive_expires_at_ms` bigint DEFAULT NULL COMMENT '归档包到期时间，到期后不可下载并被删除',
  `archive_purged_at_ms` bigint DEFAULT NULL COMMENT '归档包实际删除时间',
  `download_count` int NOT NULL DEFAULT '0' COMMENT '下载次数',
  `last_downloaded_at_ms` bigint DEFAULT NULL COMMENT '最近下载时间',
  `delivered_at_ms` bigint DEFAULT NULL COMMENT '确认客户已收到完整归档的时间',
  `delivered_by_name` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '确认交付的账号快照',
  `governed_request_id` varchar(36) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '批准擦除的双人复核请求ID',
  `governed_tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '复核请求所在租户',
  `erase_started_at_ms` bigint DEFAULT NULL COMMENT '核对通过、开始删除的时间；非空表示已有数据被删除',
  `erased_at_ms` bigint DEFAULT NULL COMMENT '擦除完成时间',
  `receipt_json` mediumtext COLLATE utf8mb4_unicode_ci COMMENT '擦除回执',
  `receipt_sha256` char(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '擦除回执 SHA-256，同时写入治理审计链',
  `attempts` int NOT NULL DEFAULT '0' COMMENT '当前阶段失败次数',
  `next_attempt_at_ms` bigint NOT NULL DEFAULT '0',
  `lease_owner` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `lease_until_ms` bigint NOT NULL DEFAULT '0',
  `last_error` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `created_at_ms` bigint NOT NULL,
  `updated_at_ms` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_offboarding_seq` (`seq`),
  UNIQUE KEY `uk_tenant_offboarding_active` (`active_key`),
  KEY `idx_tenant_offboarding_tenant` (`tenant_id`,`seq`),
  KEY `idx_tenant_offboarding_due` (`status`,`next_attempt_at_ms`,`lease_until_ms`),
  KEY `idx_tenant_offboarding_expiry` (`archive_purged_at_ms`,`archive_expires_at_ms`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户退租归档与擦除任务';

-- ----------------------------------------------------------------------------
-- sys_user
-- ----------------------------------------------------------------------------
CREATE TABLE `sys_user` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `username` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '登录账号',
  `password` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '密码（BCrypt 加密存储，LDAP 账号为 NULL）',
  `nickname` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '昵称',
  `email` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '注册邮箱（自助注册必填，LDAP/预建账号可空）',
  `email_verified` tinyint NOT NULL DEFAULT '0' COMMENT '邮箱是否已验证：0否 / 1是',
  `login_type` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'LOCAL' COMMENT '账号来源：LOCAL本地账号 / LDAP域账号(OA单点登录)',
  `status` tinyint NOT NULL DEFAULT '1' COMMENT '状态：0禁用 / 1启用',
  `approval_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'APPROVED' COMMENT '注册审核状态：PENDING/APPROVED/REJECTED',
  `approval_by` bigint DEFAULT NULL COMMENT '最近一次审核人 sys_user.id',
  `approval_time` datetime DEFAULT NULL COMMENT '最近一次审核时间',
  `approval_remark` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '最近一次审核说明或拒绝原因',
  `last_login_time` datetime DEFAULT NULL COMMENT '最后登录时间',
  `last_login_ip` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '最后登录 IP',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  `level_code` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '配额等级编码（空=默认档），见客服端库 cw_subject_quota_level',
  `auth_epoch` bigint NOT NULL DEFAULT '0' COMMENT '认证版本；禁用、删号、改密或角色变化时递增',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_user_username` (`username`),
  UNIQUE KEY `uk_sys_user_email` (`email`),
  KEY `idx_sys_user_tenant` (`tenant_id`),
  KEY `idx_sys_user_approval` (`tenant_id`,`approval_status`,`deleted`,`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='后台用户';

-- ----------------------------------------------------------------------------
-- sys_user_role
-- ----------------------------------------------------------------------------
CREATE TABLE `sys_user_role` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL COMMENT '用户ID',
  `role_id` bigint NOT NULL COMMENT '角色ID',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_user_role` (`user_id`,`role_id`),
  KEY `idx_sys_user_role_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户-角色关联';

-- ----------------------------------------------------------------------------
-- tool_sftp_allowlist
-- ----------------------------------------------------------------------------
CREATE TABLE `tool_sftp_allowlist` (
  `id` tinyint NOT NULL,
  `enabled` tinyint NOT NULL DEFAULT '0',
  `hosts` text COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '每行一个允许访问的主机名或 IP',
  `revision` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号',
  `updated_by` bigint DEFAULT NULL,
  `updated_at` datetime DEFAULT NULL ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  CONSTRAINT `chk_sftp_allowlist_enabled` CHECK ((`enabled` in (0,1))),
  CONSTRAINT `chk_sftp_allowlist_singleton` CHECK ((`id` = 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SFTP 内网访问白名单';

-- ----------------------------------------------------------------------------
-- tool_sftp_connection
-- ----------------------------------------------------------------------------
CREATE TABLE `tool_sftp_connection` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `owner_id` bigint NOT NULL,
  `name` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL,
  `group_name` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '',
  `remark` varchar(500) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '',
  `host` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `port` int NOT NULL,
  `username` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `login_mode` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL,
  `password_cipher` text CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
  `private_key_cipher` mediumtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
  `passphrase_cipher` text CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
  `fingerprint` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `root_path` varchar(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `connect_timeout_ms` int NOT NULL,
  `read_timeout_ms` int NOT NULL,
  `date_mode` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL,
  `date_template` varchar(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_sftp_owner` (`tenant_id`,`owner_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SFTP 私有连接';

-- ----------------------------------------------------------------------------
-- tool_sftp_connection_permission
-- ----------------------------------------------------------------------------
CREATE TABLE `tool_sftp_connection_permission` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `connection_id` bigint NOT NULL,
  `subject_type` varchar(8) COLLATE utf8mb4_unicode_ci NOT NULL,
  `subject_id` bigint NOT NULL,
  `permissions` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sftp_subject` (`tenant_id`,`connection_id`,`subject_type`,`subject_id`),
  KEY `idx_sftp_subject` (`tenant_id`,`subject_type`,`subject_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SFTP 连接用户及角色授权';

-- ----------------------------------------------------------------------------
-- tool_sftp_file_version
-- ----------------------------------------------------------------------------
CREATE TABLE `tool_sftp_file_version` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `connection_id` bigint NOT NULL,
  `path` varchar(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `path_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `version_no` int NOT NULL,
  `object_key` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `size_bytes` bigint NOT NULL,
  `digest` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `user_id` bigint NOT NULL,
  `username` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `publish_status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'SAVED' COMMENT 'SAVED 已确认写入，UNCERTAIN 结果待核实',
  `remark` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sftp_version` (`tenant_id`,`connection_id`,`path_hash`,`version_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SFTP 文件历史版本，正文由对象存储保管';

-- ----------------------------------------------------------------------------
-- tool_sftp_location
-- ----------------------------------------------------------------------------
CREATE TABLE `tool_sftp_location` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `user_id` bigint NOT NULL,
  `connection_id` bigint NOT NULL,
  `kind` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL,
  `path` varchar(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `path_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `visited_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sftp_location` (`tenant_id`,`user_id`,`connection_id`,`kind`,`path_hash`),
  KEY `idx_sftp_recent` (`tenant_id`,`user_id`,`kind`,`visited_at`),
  KEY `idx_sftp_location_connection` (`tenant_id`,`connection_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SFTP 个人收藏与最近访问目录';

-- ----------------------------------------------------------------------------
-- tool_sftp_operation_log
-- ----------------------------------------------------------------------------
CREATE TABLE `tool_sftp_operation_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `connection_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `action` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `path` varchar(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `success` tinyint(1) NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_sftp_audit` (`tenant_id`,`connection_id`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SFTP 操作审计';

-- ----------------------------------------------------------------------------
-- tool_sftp_transfer_task
-- ----------------------------------------------------------------------------
CREATE TABLE `tool_sftp_transfer_task` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `connection_id` bigint NOT NULL,
  `path` varchar(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `upload_id` char(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `user_id` bigint NOT NULL,
  `total_bytes` bigint NOT NULL,
  `offset_bytes` bigint NOT NULL DEFAULT '0',
  `status` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sftp_upload` (`tenant_id`,`connection_id`,`user_id`,`upload_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SFTP 分片上传断点';

-- ----------------------------------------------------------------------------
-- workbench_site
-- ----------------------------------------------------------------------------
CREATE TABLE `workbench_site` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '系统名称',
  `category` varchar(32) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '分类：如 git/jenkins/oa',
  `url` varchar(512) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '访问地址',
  `account` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '登录账号',
  `password` varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '登录密码（AES-GCM 密文，永不明文返回）',
  `remark` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '是否启用：0禁用 / 1启用',
  `username_selector` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '用户名输入框 CSS 选择器，留空用启发式',
  `password_selector` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '密码输入框 CSS 选择器，留空用 input[type=password]',
  `submit_selector` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '登录按钮 CSS 选择器，留空用启发式',
  `fill_mode` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'auto' COMMENT '填充模式：auto=原生setter一次性 / typing=逐字模拟（顽固React如Kibana）',
  `submit_mode` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'click' COMMENT '提交方式：click=点按钮 / formSubmit=表单提交',
  `init_delay_ms` int NOT NULL DEFAULT '500' COMMENT '进页面后开始查找元素的延迟毫秒',
  `submit_delay_ms` int NOT NULL DEFAULT '300' COMMENT '填完到点击提交的延迟毫秒',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_workbench_site_name` (`name`),
  KEY `idx_workbench_site_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='内网工作台系统账号本';

-- ----------------------------------------------------------------------------
-- workbench_token
-- ----------------------------------------------------------------------------
CREATE TABLE `workbench_token` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL COMMENT '令牌所属用户ID',
  `name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '令牌用途备注',
  `token_hash` char(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '令牌明文的 SHA-256 十六进制，明文只在创建时返回一次',
  `token_prefix` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '令牌前缀（如 wbt_ab12cd34），列表展示用',
  `expire_time` datetime DEFAULT NULL COMMENT '过期时间，NULL 表示永不过期',
  `last_used_time` datetime DEFAULT NULL COMMENT '最近一次使用时间',
  `revoked` tinyint NOT NULL DEFAULT '0' COMMENT '是否已吊销：0否 / 1是',
  `create_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint DEFAULT NULL COMMENT '更新人ID',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0正常 / 1删除',
  `tenant_id` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'default' COMMENT '租户ID（多租户行级隔离）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_workbench_token_hash` (`token_hash`),
  KEY `idx_workbench_token_user` (`user_id`),
  KEY `idx_workbench_token_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='内网工作台个人访问令牌';

-- ----------------------------------------------------------------------------
-- ai_model_price · 系统种子数据
-- ----------------------------------------------------------------------------
INSERT INTO `ai_model_price` (`id`, `provider`, `model_name`, `input_price`, `output_price`, `cached_price`, `currency`, `effective_from`, `remark`, `create_by`, `update_by`, `deleted`) VALUES
  (1, 'dashscope', 'qwen-max', 2.400000, 9.600000, 0.480000, 'CNY', '2026-01-01 00:00:00', '示意价格，上线前按厂商实际报价维护', NULL, NULL, 0);

-- ----------------------------------------------------------------------------
-- ai_system_tool · 系统种子数据
-- ----------------------------------------------------------------------------
INSERT INTO `ai_system_tool` (`id`, `tool_code`, `tool_name`, `description`, `enabled`, `remark`, `create_by`, `update_by`, `deleted`) VALUES
  (1, 'httpclient', 'HTTP请求工具', 'http请求工具', 1, 'http请求工具', NULL, NULL, 0),
  (2, 'devtoolbox', '开发者工具箱', '开发者常用本地工具集：JSON格式化/压缩/校验/转义/去转义/Unicode解码、时间戳转换、Base64/URL/Hex编解码、哈希(HMAC)、UUID生成、AES加解密(CBC/ECB/CTR/GCM)、正则测试、X.509证书/CSR解析、私钥与证书配对校验、cron表达式解析、JWT解析、文本比对、JSON/YAML/XML互转', 1, '纯本地计算，无外部依赖；注意 cert_match 需传入私钥明文、jwt_decode 可能传入令牌与签名密钥，均会进入模型上下文与对话历史', NULL, NULL, 0);

-- ----------------------------------------------------------------------------
-- sql_datasource · 系统种子数据
-- ----------------------------------------------------------------------------
INSERT INTO `sql_datasource` (`id`, `name`, `jdbc_url`, `username`, `password`, `enabled`, `remark`, `create_by`, `update_by`, `deleted`, `tenant_id`) VALUES
  (1, '审计日志测试查看', 'jdbc:mysql://localhost:3306/agent_scope_customer_work', 'root', 'J9DLVag0gGSLSKGUpocWq72j0qZ4cuke/NYhL9fW3XU=', 1, '', 1, 1, 0, 'default');

-- ----------------------------------------------------------------------------
-- sql_define · 系统种子数据
-- ----------------------------------------------------------------------------
INSERT INTO `sql_define` (`id`, `define_key`, `datasource_id`, `sql_describe`, `query_sql`, `count_sql`, `auto_load`, `enabled`, `remark`, `create_by`, `update_by`, `deleted`, `tenant_id`) VALUES
  (1, 'defineKey', 1, '审计日志', 'SELECT id, session_id AS \'会话ID\',duration_ms as \'操作耗时\', create_time AS \'创建时间\'\nFROM customer_admin.ai_coding_audit_log WHERE create_time >= :startTime\nORDER BY id DESC LIMIT :pageNum, :pageSize', 'SELECT count(*)\nFROM customer_admin.ai_coding_audit_log WHERE create_time >= :startTime', 1, 1, '', 1, 1, 0, 'default');

-- ----------------------------------------------------------------------------
-- sql_define_param · 系统种子数据
-- ----------------------------------------------------------------------------
INSERT INTO `sql_define_param` (`id`, `define_id`, `param_name`, `param_desc`, `param_type`, `date_format`, `required`, `default_value`, `drop_down`, `is_page_num`, `is_page_size`, `sort`, `create_by`, `update_by`, `deleted`, `tenant_id`) VALUES
  (1, 1, 'startTime', '', 'STRING', NULL, 0, '${now-14d}', '', 0, 0, 0, 1, 1, 0, 'default'),
  (2, 1, 'pageNum', '分页页码', 'INTEGER', NULL, 0, '0', '', 1, 0, 0, 1, 1, 0, 'default'),
  (3, 1, 'pageSize', '', 'INTEGER', NULL, 0, '30', '', 0, 1, 0, 1, 1, 0, 'default');

-- ----------------------------------------------------------------------------
-- sql_field_transform · 系统种子数据
-- ----------------------------------------------------------------------------
INSERT INTO `sql_field_transform` (`id`, `define_id`, `field_name`, `transform_type`, `transform_config`, `create_by`, `update_by`, `deleted`, `tenant_id`) VALUES
  (1, 1, 'create_time', 'DATE_FORMAT', 'yyyy-MM-dd HH:mm:ss', 1, 1, 0, 'default');

-- ----------------------------------------------------------------------------
-- sys_permission · 系统种子数据
-- ----------------------------------------------------------------------------
INSERT INTO `sys_permission` (`id`, `parent_id`, `perm_name`, `perm_code`, `type`, `path`, `icon`, `icon_type`, `sort`, `create_by`, `update_by`, `deleted`) VALUES
  (1, 0, '系统管理', 'system', 1, '/system', 'Setting', 'library', 1, NULL, NULL, 0),
  (2, 0, 'AI 配置', 'aiconfig', 1, '/aiconfig', 'Opportunity', 'library', 2, NULL, NULL, 0),
  (3, 0, '智能体工作区', 'workspace', 1, '/workspace', 'Service', 'library', 3, NULL, NULL, 0),
  (4, 0, 'Projects', 'project', 1, '/project', 'Files', 'library', 4, NULL, NULL, 0),
  (10, 1, '用户管理', 'user', 1, '/system/user', 'User', 'library', 1, NULL, NULL, 0),
  (11, 1, '角色权限', 'role', 1, '/system/role', 'Avatar', 'library', 2, NULL, NULL, 0),
  (12, 1, '操作日志', 'log', 1, '/system/log', 'Tickets', 'library', 3, NULL, NULL, 0),
  (13, 1, '菜单管理', 'menu', 1, '/system/menu', 'Menu', 'library', 4, NULL, NULL, 0),
  (20, 2, '模型配置', 'model', 1, '/aiconfig/model', 'Cpu', 'library', 1, NULL, NULL, 0),
  (21, 2, 'MCP 管理', 'mcp', 1, '/aiconfig/mcp', 'Connection', 'library', 2, NULL, NULL, 0),
  (22, 2, 'Skill 管理', 'skill', 1, '/aiconfig/skill', 'Tools', 'library', 3, NULL, NULL, 0),
  (23, 2, '智能体管理', 'agent', 1, '/aiconfig/agent', 'MagicStick', 'library', 4, NULL, NULL, 0),
  (24, 10, '查看用户', 'user:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (25, 10, '新增用户', 'user:add', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (26, 10, '编辑用户', 'user:edit', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (27, 10, '删除用户', 'user:delete', 2, NULL, NULL, 'library', 4, NULL, NULL, 0),
  (28, 11, '查看角色', 'role:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (29, 11, '新增角色', 'role:add', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (30, 11, '编辑角色', 'role:edit', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (31, 11, '删除角色', 'role:delete', 2, NULL, NULL, 'library', 4, NULL, NULL, 0),
  (32, 12, '查看日志', 'log:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (33, 20, '查看模型', 'model:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (34, 20, '新增模型', 'model:add', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (35, 20, '编辑模型', 'model:edit', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (36, 20, '删除模型', 'model:delete', 2, NULL, NULL, 'library', 4, NULL, NULL, 0),
  (37, 21, '查看MCP', 'mcp:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (38, 21, '新增MCP', 'mcp:add', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (39, 21, '编辑MCP', 'mcp:edit', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (40, 21, '删除MCP', 'mcp:delete', 2, NULL, NULL, 'library', 4, NULL, NULL, 0),
  (41, 22, '查看Skill', 'skill:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (42, 22, '新增Skill', 'skill:add', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (43, 22, '编辑Skill', 'skill:edit', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (44, 22, '删除Skill', 'skill:delete', 2, NULL, NULL, 'library', 4, NULL, NULL, 0),
  (45, 23, '查看智能体', 'agent:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (46, 23, '新增智能体', 'agent:add', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (47, 23, '编辑智能体', 'agent:edit', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (48, 23, '删除智能体', 'agent:delete', 2, NULL, NULL, 'library', 4, NULL, NULL, 0),
  (49, 13, '查看菜单', 'menu:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (50, 13, '新增菜单', 'menu:add', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (51, 13, '编辑菜单', 'menu:edit', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (52, 13, '删除菜单', 'menu:delete', 2, NULL, NULL, 'library', 4, NULL, NULL, 0),
  (60, 2, '定时任务', 'scheduler', 1, '/aiconfig/scheduled-task', 'Timer', 'library', 5, NULL, NULL, 0),
  (61, 60, '查看定时任务', 'scheduler:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (62, 60, '新增定时任务', 'scheduler:add', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (63, 60, '编辑定时任务', 'scheduler:edit', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (64, 60, '删除定时任务', 'scheduler:delete', 2, NULL, NULL, 'library', 4, NULL, NULL, 0),
  (65, 60, '手动触发定时任务', 'scheduler:trigger', 2, NULL, NULL, 'library', 5, NULL, NULL, 0),
  (100, 1, 'AI编码审计', 'ai-audit', 1, '/system/ai-audit', 'DataAnalysis', 'library', 5, NULL, NULL, 0),
  (101, 100, '查看AI编码审计', 'ai-audit:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (110, 0, 'SQL配置管理', 'sql-config', 1, '', 'DataLine', 'library', 6, NULL, NULL, 0),
  (111, 110, '数据源管理', 'sql-datasource', 1, '/sql/datasource', 'Coin', 'library', 1, NULL, NULL, 0),
  (112, 110, 'SQL定义', 'sql-define', 1, '/sql/define', 'Document', 'library', 2, NULL, NULL, 0),
  (113, 111, '查看数据源', 'sql-datasource:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (114, 111, '新增数据源', 'sql-datasource:add', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (115, 111, '编辑数据源', 'sql-datasource:edit', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (116, 111, '删除数据源', 'sql-datasource:delete', 2, NULL, NULL, 'library', 4, NULL, NULL, 0),
  (117, 112, '查看SQL定义', 'sql-define:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (118, 112, '新增SQL定义', 'sql-define:add', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (119, 112, '编辑SQL定义', 'sql-define:edit', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (120, 112, '删除SQL定义', 'sql-define:delete', 2, NULL, NULL, 'library', 4, NULL, NULL, 0),
  (121, 110, '执行SQL查询', 'sql-query:view', 2, NULL, NULL, 'library', 5, NULL, NULL, 0),
  (122, 110, '导出SQL查询', 'sql-query:export', 2, NULL, NULL, 'library', 6, NULL, NULL, 0),
  (124, 2, '系统工具', 'system-tool', 1, '/aiconfig/system-tool', 'SetUp', 'library', 6, NULL, NULL, 0),
  (125, 124, '查看系统工具', 'system-tool:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (126, 124, '编辑系统工具', 'system-tool:edit', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (130, 0, '客服工单', 'ticket', 1, '/ticket', 'Headset', 'library', 6, NULL, NULL, 0),
  (131, 130, '用户工单', 'user-ticket', 1, '/ticket/user-ticket', 'Tickets', 'library', 1, NULL, NULL, 0),
  (132, 131, '查看用户工单', 'user-ticket:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (133, 131, '抢单受理工单', 'user-ticket:claim', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (134, 131, '回复工单', 'user-ticket:reply', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (135, 131, '转派工单', 'user-ticket:transfer', 2, NULL, NULL, 'library', 4, NULL, NULL, 0),
  (136, 131, '解决工单', 'user-ticket:resolve', 2, NULL, NULL, 'library', 5, NULL, NULL, 0),
  (137, 131, '关闭工单', 'user-ticket:close', 2, NULL, NULL, 'library', 6, NULL, NULL, 0),
  (138, 131, '编辑工单', 'user-ticket:edit', 2, NULL, NULL, 'library', 7, NULL, NULL, 0),
  (139, 130, '用户订单', 'user-order', 1, '/ticket/user-order', 'List', 'library', 2, NULL, NULL, 0),
  (140, 139, '查看用户订单', 'user-order:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (141, 139, '编辑用户订单', 'user-order:edit', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (150, 1, '开发者工具箱', 'devtools', 1, '/system/devtools', 'Tools', 'library', 6, NULL, NULL, 0),
  (151, 150, '查看开发者工具箱', 'devtools:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (160, 0, '我的工作台', 'workbench', 1, '', 'Grid', 'library', 7, NULL, NULL, 0),
  (161, 160, '内网工作台', 'workbench-site:view', 1, '/workbench/site', 'Monitor', 'library', 1, NULL, NULL, 0),
  (162, 161, '新增内网工作台站点', 'workbench-site:add', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (163, 161, '编辑内网工作台站点', 'workbench-site:edit', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (164, 161, '删除内网工作台站点', 'workbench-site:delete', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (165, 160, 'SQL 客户端', 'sql-console:query', 1, '/workbench/sql-console', 'DataAnalysis', 'library', 2, NULL, NULL, 0),
  (166, 165, '导出SQL查询结果', 'sql-console:export', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (180, 1, '登录页图片', 'login-image:view', 1, '/system/login-image', 'Picture', 'library', 7, NULL, NULL, 0),
  (181, 180, '上传登录页图片', 'login-image:add', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (182, 180, '编辑登录页图片', 'login-image:edit', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (183, 180, '删除登录页图片', 'login-image:delete', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (190, 2, '渠道接入', 'channel-robot:view', 1, '/aiconfig/channel-robot', 'Connection', 'library', 7, NULL, NULL, 0),
  (191, 190, '新增渠道机器人', 'channel-robot:add', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (192, 190, '编辑渠道机器人', 'channel-robot:edit', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (193, 190, '删除渠道机器人', 'channel-robot:delete', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (194, 1, '智能体耗时统计', 'agent-call-stats:view', 1, '/system/agent-call-stats', 'Timer', 'library', 6, NULL, NULL, 0),
  (195, 194, '删除调用日志', 'agent-call-stats:delete', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (200, 2, '知识库管理', 'knowledge-base:view', 1, '/aiconfig/knowledge-base', 'Collection', 'library', 8, NULL, NULL, 0),
  (201, 200, '新增知识库', 'knowledge-base:add', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (202, 200, '编辑知识库', 'knowledge-base:edit', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (203, 200, '删除知识库', 'knowledge-base:delete', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (204, 0, '内容风控', 'contentguard', 1, '/contentguard', 'Lock', 'library', 8, NULL, NULL, 0),
  (205, 204, '敏感词词库', 'sensitive-word:view', 1, '/contentguard/sensitive-word', 'ChatLineSquare', 'library', 1, NULL, NULL, 0),
  (206, 205, '新增敏感词', 'sensitive-word:add', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (207, 205, '编辑敏感词', 'sensitive-word:edit', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (208, 205, '删除敏感词', 'sensitive-word:delete', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (209, 204, '限流规则', 'rate-limit-rule:view', 1, '/contentguard/rate-limit', 'Odometer', 'library', 2, NULL, NULL, 0),
  (210, 209, '新增限流规则', 'rate-limit-rule:add', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (211, 209, '编辑限流规则', 'rate-limit-rule:edit', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (212, 209, '删除限流规则', 'rate-limit-rule:delete', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (213, 204, '命中看板', 'sensitive-hit-log:view', 1, '/contentguard/hit-log', 'DataAnalysis', 'library', 3, NULL, NULL, 0),
  (214, 2, '后台任务', 'agent-task:view', 1, '/aiconfig/agent-task', 'Timer', 'library', 9, NULL, NULL, 0),
  (215, 214, '取消任务', 'agent-task:cancel', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (216, 1, '字典管理', 'dict:view', 1, '/system/dict', 'Collection', 'library', 8, NULL, NULL, 0),
  (217, 216, '新增字典', 'dict:add', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (218, 216, '编辑字典', 'dict:edit', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (219, 216, '删除字典', 'dict:delete', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (220, 1, '租户管理', 'tenant:view', 1, '/system/tenant', 'OfficeBuilding', 'library', 9, NULL, NULL, 0),
  (221, 220, '新增租户', 'tenant:add', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (222, 220, '编辑租户', 'tenant:edit', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (223, 220, '删除租户', 'tenant:delete', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (224, 1, '配额与计费', 'billing:view', 1, '/system/billing', 'Wallet', 'library', 10, NULL, NULL, 0),
  (225, 224, '编辑配额', 'billing:quota-edit', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (226, 224, '编辑单价', 'billing:price-edit', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (227, 224, '导出账单', 'billing:export', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (228, 1, '配置版本', 'config-version:view', 1, '/system/config-version', 'DocumentCopy', 'library', 11, NULL, NULL, 0),
  (229, 228, '回滚配置', 'config-version:rollback', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (230, 228, '灰度发布', 'config-version:gray', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (231, 0, '运营闭环', 'ops', 1, '/ops', 'TrendCharts', 'library', 4, NULL, NULL, 0),
  (232, 231, '评测中心', 'eval:view', 1, '/ops/eval', 'DataAnalysis', 'library', 1, NULL, NULL, 0),
  (233, 232, '触发评测', 'eval:run', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (234, 231, 'badcase回流', 'badcase:view', 1, '/ops/badcase', 'Warning', 'library', 2, NULL, NULL, 0),
  (235, 234, '筛选与回流', 'badcase:adopt', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (236, 231, '语义缓存', 'semantic-cache:view', 1, '/ops/semantic-cache', 'Lightning', 'library', 3, NULL, NULL, 0),
  (237, 231, '提示词版本', 'prompt-version:view', 1, '/ops/prompt-version', 'Document', 'library', 4, NULL, NULL, 0),
  (238, 231, '满意度看板', 'csat:view', 1, '/ops/csat', 'Star', 'library', 5, NULL, NULL, 0),
  (239, 231, '知识盲区', 'knowledge-gap:view', 1, '/ops/knowledge-gap', 'QuestionFilled', 'library', 6, NULL, NULL, 0),
  (240, 231, '死信队列', 'dead-letter:view', 1, '/ops/dead-letter', 'RefreshRight', 'library', 7, NULL, NULL, 0),
  (241, 236, '清除缓存', 'semantic-cache:evict', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (242, 239, '补充知识', 'knowledge-gap:fill', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (243, 240, '重开死信', 'dead-letter:reopen', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (244, 204, '用户额度', 'subject-quota:view', 1, '/contentguard/subject-quota', 'Stopwatch', 'library', 4, NULL, NULL, 0),
  (245, 244, '维护等级', 'subject-quota:level-edit', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (246, 244, '分配用户等级', 'subject-quota:user-edit', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (247, 22, '下载技能包', 'skill:export', 2, NULL, NULL, 'library', 5, NULL, NULL, 0),
  (248, 224, '手工归集', 'billing:aggregate', 2, NULL, NULL, 'library', 4, NULL, NULL, 0),
  (249, 20, '模型健康探测', 'model:health-test', 2, NULL, NULL, 'library', 5, NULL, NULL, 0),
  (250, 232, '编辑发布门禁策略', 'eval:gate-policy-edit', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (251, 232, '紧急豁免发布门禁', 'eval:gate-override', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (252, 20, '模型上线认证', 'model:certify', 2, NULL, NULL, 'library', 6, NULL, NULL, 0),
  (253, 20, '查看模型实验', 'model-experiment:view', 2, NULL, NULL, 'library', 7, NULL, NULL, 0),
  (254, 20, '创建模型实验', 'model-experiment:create', 2, NULL, NULL, 'library', 8, NULL, NULL, 0),
  (255, 20, '启动模型实验', 'model-experiment:start', 2, NULL, NULL, 'library', 9, NULL, NULL, 0),
  (256, 20, '停止模型实验', 'model-experiment:stop', 2, NULL, NULL, 'library', 10, NULL, NULL, 0),
  (257, 1, 'SLO 错误预算', 'slo:view', 1, '/system/slo', 'DataAnalysis', 'library', 9, NULL, NULL, 0),
  (258, 257, '编辑 SLO 策略', 'slo:edit', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (259, 257, '评估错误预算', 'slo:evaluate', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (260, 231, '业务结果与成本', 'business-outcome:view', 1, '/ops/business-outcome', 'PieChart', 'library', 8, NULL, NULL, 0),
  (261, 228, '查看高风险审批', 'governance:view', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (262, 228, '复核高风险变更', 'governance:approve', 2, NULL, NULL, 'library', 4, NULL, NULL, 0),
  (263, 20, '模型健康路由覆盖', 'model:health-override', 2, NULL, NULL, 'library', 7, NULL, NULL, 0),
  (264, 200, '同步知识文档源', 'knowledge-base:source-sync', 2, NULL, NULL, 'library', 4, NULL, NULL, 0),
  (265, 232, '编辑评测数据集', 'eval:dataset-edit', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (266, 232, '审核评测数据集版本', 'eval:dataset-review', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (267, 194, '隔离重放调用', 'agent-call-stats:replay', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (268, 257, '确认 SLO 告警', 'slo:ack', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (269, 231, '管理改进闭环', 'improvement:manage', 2, NULL, NULL, 'library', 20, NULL, NULL, 0),
  (270, 200, '预览知识原文', 'knowledge-base:source-preview', 2, NULL, NULL, 'library', 5, NULL, NULL, 0),
  (271, 130, '售后处理', 'after-sales', 1, '/ticket/after-sales', 'RefreshLeft', 'library', 3, NULL, NULL, 0),
  (272, 271, '查看售后处理', 'after-sales:view', 2, NULL, NULL, 'library', 1, NULL, NULL, 0),
  (273, 271, '处理售后申请与发票', 'after-sales:handle', 2, NULL, NULL, 'library', 2, NULL, NULL, 0),
  (274, 271, '审批退款', 'after-sales:approve', 2, NULL, NULL, 'library', 3, NULL, NULL, 0),
  (275, 220, '退租归档与擦除', 'tenant:offboard', 2, NULL, NULL, 'library', 4, NULL, NULL, 0),
  (276, 220, '下载退租归档', 'tenant:archive-download', 2, NULL, NULL, 'library', 5, NULL, NULL, 0),
  (277, 0, '工具中心', 'tools', 1, '', 'Tools', 'library', 10, NULL, NULL, 0),
  (278, 277, 'SFTP 文件管理', 'sftp:view', 1, '/tools/sftp', 'FolderOpened', 'library', 1, NULL, NULL, 0),
  (279, 278, '配置 SFTP 服务器', 'sftp-admin:create', 2, NULL, NULL, 'library', 1, NULL, NULL, 0);

-- ----------------------------------------------------------------------------
-- sys_role · 系统种子数据
-- ----------------------------------------------------------------------------
INSERT INTO `sys_role` (`id`, `role_name`, `role_code`, `remark`, `status`, `create_by`, `update_by`, `deleted`, `tenant_id`, `data_scope`, `control_plane`) VALUES
  (1, '超级管理员', 'super_admin', '拥有全部权限，系统初始化内置', 1, NULL, NULL, 0, 'default', 'ALL', 1),
  (2, '运营管理员', 'operator', '默认无权限，需超管手动分配', 1, NULL, NULL, 0, 'default', 'ALL', 1),
  (3, '租户管理员', 'tenant_admin', '租户开通时自动创建，拥有本租户内全部管理权限', 1, NULL, NULL, 0, 'default', 'TENANT', 0);

-- ----------------------------------------------------------------------------
-- sys_role_permission · 系统种子数据
-- ----------------------------------------------------------------------------
INSERT INTO `sys_role_permission` (`id`, `role_id`, `permission_id`, `tenant_id`) VALUES
  (1, 3, 23, 'default'),
  (2, 3, 195, 'default'),
  (3, 3, 267, 'default'),
  (4, 3, 194, 'default'),
  (5, 3, 215, 'default'),
  (6, 3, 214, 'default'),
  (7, 3, 46, 'default'),
  (8, 3, 48, 'default'),
  (9, 3, 47, 'default'),
  (10, 3, 45, 'default'),
  (13, 3, 2, 'default'),
  (14, 3, 235, 'default'),
  (15, 3, 234, 'default'),
  (17, 3, 260, 'default'),
  (18, 3, 191, 'default'),
  (19, 3, 193, 'default'),
  (20, 3, 192, 'default'),
  (21, 3, 190, 'default'),
  (22, 3, 204, 'default'),
  (23, 3, 238, 'default'),
  (32, 3, 265, 'default'),
  (33, 3, 266, 'default'),
  (34, 3, 251, 'default'),
  (35, 3, 250, 'default'),
  (36, 3, 233, 'default'),
  (37, 3, 232, 'default'),
  (41, 3, 201, 'default'),
  (42, 3, 203, 'default'),
  (43, 3, 202, 'default'),
  (44, 3, 264, 'default'),
  (45, 3, 200, 'default'),
  (46, 3, 242, 'default'),
  (47, 3, 239, 'default'),
  (48, 3, 12, 'default'),
  (49, 3, 32, 'default'),
  (67, 3, 231, 'default'),
  (68, 3, 4, 'default'),
  (69, 3, 237, 'default'),
  (74, 3, 11, 'default'),
  (75, 3, 29, 'default'),
  (76, 3, 31, 'default'),
  (77, 3, 30, 'default'),
  (78, 3, 28, 'default'),
  (79, 3, 60, 'default'),
  (80, 3, 62, 'default'),
  (81, 3, 64, 'default'),
  (82, 3, 63, 'default'),
  (83, 3, 65, 'default'),
  (84, 3, 61, 'default'),
  (115, 3, 246, 'default'),
  (116, 3, 244, 'default'),
  (117, 3, 1, 'default'),
  (118, 3, 130, 'default'),
  (119, 3, 10, 'default'),
  (120, 3, 139, 'default'),
  (121, 3, 141, 'default'),
  (122, 3, 140, 'default'),
  (123, 3, 131, 'default'),
  (124, 3, 133, 'default'),
  (125, 3, 137, 'default'),
  (126, 3, 138, 'default'),
  (127, 3, 134, 'default'),
  (128, 3, 136, 'default'),
  (129, 3, 135, 'default'),
  (130, 3, 132, 'default'),
  (131, 3, 25, 'default'),
  (132, 3, 27, 'default'),
  (133, 3, 26, 'default'),
  (134, 3, 24, 'default'),
  (140, 3, 3, 'default');

-- ----------------------------------------------------------------------------
-- sys_tenant · 系统种子数据
-- ----------------------------------------------------------------------------
INSERT INTO `sys_tenant` (`id`, `tenant_code`, `tenant_name`, `status`, `contact_name`, `contact_phone`, `contact_email`, `remark`, `expire_time`, `create_by`, `update_by`, `deleted`, `access_epoch`, `data_erase_started_at_ms`) VALUES
  (1, 'default', '默认租户', 'ACTIVE', NULL, NULL, NULL, '升级前的存量数据归属，等价于原单租户系统', NULL, NULL, NULL, 0, 0, NULL);

-- ----------------------------------------------------------------------------
-- sys_user · 系统种子数据
-- ----------------------------------------------------------------------------
INSERT INTO `sys_user` (`id`, `username`, `password`, `nickname`, `email`, `email_verified`, `login_type`, `status`, `approval_status`, `approval_by`, `approval_time`, `approval_remark`, `last_login_time`, `last_login_ip`, `create_by`, `update_by`, `deleted`, `tenant_id`, `level_code`, `auth_epoch`) VALUES
  (1, 'admin', '$2a$10$M7Z.8TA1.6l01JSeZRGAb.olJkoDmvk4JSX81kNlZ5rzE1LCsDCFC', '超级管理员', NULL, 0, 'LOCAL', 1, 'APPROVED', NULL, NULL, NULL, NULL, NULL, NULL, NULL, 0, 'default', NULL, 0);

-- ----------------------------------------------------------------------------
-- sys_user_role · 系统种子数据
-- ----------------------------------------------------------------------------
INSERT INTO `sys_user_role` (`id`, `user_id`, `role_id`, `tenant_id`) VALUES
  (1, 1, 1, 'default');

-- ----------------------------------------------------------------------------
-- tool_sftp_allowlist · 系统种子数据
-- ----------------------------------------------------------------------------
INSERT INTO `tool_sftp_allowlist` (`id`, `enabled`, `hosts`, `revision`, `updated_by`, `updated_at`) VALUES
  (1, 0, '', 0, NULL, NULL);
