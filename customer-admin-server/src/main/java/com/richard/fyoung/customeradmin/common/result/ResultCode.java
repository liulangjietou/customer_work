package com.richard.fyoung.customeradmin.common.result;

import lombok.Getter;

/**
 * 业务错误码：按需求文档"认证类/权限类/参数类/外部依赖类"四分类分段。
 * @author owlzhangfq@gmail.com
 */
@Getter
public enum ResultCode {

    SUCCESS(0, "ok"),

    // 1xxxx 认证类
    UNAUTHORIZED(10001, "未登录或登录已失效"),
    LOGIN_FAILED(10002, "用户名或密码错误"),
    TOKEN_EXPIRED(10003, "登录状态已过期，请重新登录"),
    SSO_LOGIN_FAILED(10004, "OA账号或密码错误"),
    SSO_SERVICE_UNAVAILABLE(10005, "OA域服务暂不可用，请稍后重试或联系管理员"),
    SSO_NOT_ENABLED(10006, "OA单点登录未开通"),
    // 对外开放实例的登录爆破防线：锁的是"账号+来源IP"这对组合，
    // 不区分"密码错"与"账号不存在"，否则错误差异本身就是账号枚举接口
    LOGIN_LOCKED(10007, "连续登录失败次数过多，请稍后再试"),

    // 2xxxx 权限类
    FORBIDDEN(20001, "无权限执行该操作"),
    FORCE_CHANGE_PASSWORD(20002, "首次登录请先修改密码"),

    // 3xxxx 参数类
    PARAM_INVALID(30001, "参数校验失败"),
    PARAM_MISSING(30002, "缺少必填参数"),
    RESOURCE_NOT_FOUND(30003, "资源不存在"),
    RESOURCE_DUPLICATE(30004, "资源已存在，唯一键冲突"),
    RESOURCE_IN_USE(30005, "资源正被引用，无法删除"),
    SCHEDULED_TASK_DISABLED(30006, "定时任务未启用"),
    NO_FILE_CHANGES(30007, "本轮对话暂无文件变更"),
    SQL_NOT_READONLY(30008, "仅允许只读 SELECT/WITH 查询"),
    SQL_PARAM_INVALID(30009, "SQL 查询参数不合法"),
    CAPTCHA_INVALID(30010, "图形验证码错误或已过期"),
    PASSWORD_TOO_WEAK(30011, "密码强度不足，请至少包含字母与数字且不少于 8 位"),
    EMAIL_CODE_INVALID(30012, "邮箱验证码错误"),
    EMAIL_CODE_REISSUE_REQUIRED(30013, "邮箱验证码已失效，请重新获取"),
    LOGIN_CAPTCHA_INVALID(30014, "拼图验证无效或已过期，请重新验证"),
    // 找回密码的所有失败都归到这一个码：用户名与邮箱对不上、验证码错、验证码过期，
    // 三者返回同一句话。分开报会让"填一个随机验证码看报的是哪种错"变成账号存在性探针，
    // 而发码那一步费力做的含糊响应也就白做了。真实用户三种情况的动作都是"重新获取一次"
    PASSWORD_RESET_REJECTED(30015, "验证信息有误或已失效，请重新获取验证码"),
    CONFIG_EDIT_CONFLICT(30016, "配置已在其他位置更新，请保留当前内容并重新核对"),

    KNOWLEDGE_GAP_REVIEW_CONFLICT(30017, "该问题已被其他人复核，请保留输入并重新核对"),

    // 4xxxx 外部依赖类
    MODEL_TEST_TIMEOUT(40001, "模型连通性测试超时"),
    MODEL_TEST_FAILED(40002, "模型连通性测试失败"),
    MCP_CONNECT_FAILED(40003, "MCP 连接失败"),
    AGENT_CAPABILITY_NOT_SUPPORTED(40004, "智能体不支持该能力"),
    AGENT_DISABLED(40005, "智能体未启用"),
    GIT_COMMAND_FAILED(40006, "Git 命令执行失败"),
    GIT_ASSISTANT_AI_FAILED(40007, "AI 生成失败，请稍后重试"),
    SQL_DATASOURCE_UNAVAILABLE(40008, "SQL 数据源不可用"),
    SQL_QUERY_EXECUTE_FAILED(40009, "SQL 查询执行失败"),
    TICKET_STATE_CONFLICT(40010, "工单状态已变化或已被其他坐席处理，请刷新后重试"),
    CUSTOMER_WORK_AUTH_FAILED(40011, "客服坐席服务鉴权失败"),
    CUSTOMER_WORK_UNAVAILABLE(40012, "客服坐席服务暂不可用，请稍后重试"),
    ORDER_NOT_FOUND(40013, "订单不存在"),
    ORDER_STATE_CONFLICT(40014, "订单当前状态不允许该操作"),
    // 40015 已退役：P1-3 bind mount 产物同步落地后 docker 模式一键回滚与 local 等价可用，不再拦截；
    // 保留枚举占位以稳定错误码注册表，不再抛出、也不复用该数值。
    ROLLBACK_NOT_SUPPORTED_IN_DOCKER(40015, "Docker 沙箱模式暂不支持一键回滚"),
    ROLLBACK_BASELINE_MISSING(40016, "会话基线不存在，无法回滚"),
    SCHEDULER_CRON_INVALID(40017, "cron 表达式非法"),
    SYSTEM_TOOL_HTTP_FORBIDDEN(40018, "目标地址不在允许访问范围内，已被安全策略拦截"),
    AI_REVIEW_FAILED(40019, "AI 代码审查失败，请稍后重试"),
    MODEL_PROVIDER_NOT_SUPPORTED(40020, "暂不支持的模型 provider"),
    RUNTIME_PUBLISH_DISABLED(40021, "运行时配置发布未启用"),
    RUNTIME_PUBLISH_FAILED(40022, "运行时配置发布失败"),
    CHANNEL_BINDING_NOT_FOUND(40023, "渠道绑定不存在"),
    PLAN_CONFIRM_NOT_FOUND(40024, "计划确认项不存在或已失效（可能已处理、已超时，或服务重启后挂起态已丢失）"),
    // P3-1 多 Agent 协作编程
    COLLAB_ROLE_FAILED(40025, "协作编程某角色执行失败，流水已中断，请稍后重试"),
    COLLAB_NO_ROLES(40026, "协作编程未配置任何角色"),
    // P3-2 代码知识库问答
    KNOWLEDGE_EMBEDDING_NOT_CONFIGURED(40027, "未配置可用的 DashScope Embedding 模型，无法构建/检索代码知识库"),
    KNOWLEDGE_EMBEDDING_FAILED(40028, "Embedding 向量生成失败，请稍后重试"),
    KNOWLEDGE_INDEX_NOT_FOUND(40029, "代码知识库索引不存在"),
    KNOWLEDGE_PATH_NOT_ALLOWED(40030, "指定的源码路径不在允许的根目录范围内，已被安全策略拦截"),
    KNOWLEDGE_INDEX_BUILDING(40031, "该索引正在构建中，请等待构建完成后再操作"),
    MENU_REORDER_CONFLICT(40032, "菜单排序正在被其他管理员调整，请稍后重试"),
    AGENT_MEMORY_OPERATION_FAILED(40033, "智能体记忆操作失败，请稍后重试"),
    // 外部 RAG 知识库检索（40032/40033 已占用，故从 40034 起）
    KNOWLEDGE_BASE_TEST_FAILED(40034, "知识库连通性测试失败"),
    KNOWLEDGE_BASE_HTTP_FORBIDDEN(40035, "知识库服务地址不在允许访问范围内，已被安全策略拦截"),
    KNOWLEDGE_BASE_SEARCH_FAILED(40036, "知识库检索失败"),

    // 多租户（B1 租户地基）
    TENANT_NOT_FOUND(40037, "租户不存在"),
    TENANT_CODE_DUPLICATE(40038, "租户编码已存在"),
    TENANT_CODE_IMMUTABLE(40039, "租户编码创建后不可修改"),
    TENANT_RESERVED_PROTECTED(40040, "系统保留租户不允许该操作"),
    TENANT_SUSPENDED(40041, "租户已被冻结或已退租，请联系管理员"),
    TENANT_VIEW_FORBIDDEN(40042, "缺少跨租户控制面权限"),
    SANDBOX_COMMAND_BLOCKED(40044, "命令命中沙箱安全规则，已拒绝执行"),
    SANDBOX_COMMAND_RUNNING(40045, "该会话已有命令正在执行"),
    SANDBOX_RUNTIME_FAILED(40046, "沙箱运行失败，请检查运行时配置"),
    MODEL_ENDPOINT_FORBIDDEN(40047, "模型端点不在允许访问范围内，已被安全策略拦截"),
    // 原为 40043，与下方 QUOTA_EXCEEDED 撞值：前端 sse.ts 按 40043 判定"额度用尽"，
    // 于是"AI 编码能力未开启"会被当成额度用尽提示。改号到未占用的 40048，
    // QUOTA_EXCEEDED 保持 40043 不动（前端已按它取值，改那边才是契约变更）
    AI_CODING_FEATURE_DISABLED(40048, "该 AI 编码能力未开启"),
    // 跨库只读门面上的写操作：既不是没权限也不是参数错，单独发码，
    // 让调用方知道"这条数据的写入方不是后台"而不是去申请权限
    CUSTOMER_WORK_READONLY(40049, "客服端运行库为只读接入，后台不支持写操作"),

    // 主体级速率配额（B7）：额度用尽不是权限问题也不是参数问题，单独发码，
    // 前端据此给"稍后再试"而不是"联系管理员开权限"
    QUOTA_EXCEEDED(40043, "本时段的 AI 用量额度已用尽，请稍后再试"),

    // 对外开放部署（admin.public-deployment.enabled=true）
    // 功能未开放与无权限刻意分开：前者申请权限也拿不到，提示"联系管理员开权限"只会浪费两边时间
    FEATURE_NOT_AVAILABLE(40050, "该功能在当前部署形态下未开放"),
    REGISTER_TOO_FREQUENT(40051, "注册请求过于频繁，请稍后再试"),
    // 发信是唯一会向站外第三方产生副作用的匿名操作，单独发码：
    // 前端据此提示"稍后再试"，而不是把它混进注册频率里让人以为是自己点太快
    EMAIL_CODE_TOO_FREQUENT(40052, "验证码获取过于频繁，请稍后再试"),
    EMAIL_CODE_SEND_FAILED(40053, "验证码发送失败，请稍后重试"),
    LOGIN_CAPTCHA_TOO_FREQUENT(40054, "拼图验证请求过于频繁，请稍后再试"),
    LOGIN_CAPTCHA_UNAVAILABLE(40055, "拼图验证服务暂不可用，请稍后重试"),

    WORKSPACE_MESSAGE_CONFLICT(40056, "消息标识已用于不同内容，请保留输入并核对原请求"),
    AFTER_SALES_STATE_CONFLICT(40057, "售后单状态已变化或须在退款审批中处理，请刷新后重试"),
    TENANT_OFFBOARDING_STATE_CONFLICT(40058, "退租任务当前状态不允许该操作，请刷新后重试"),

    // 5xxxx 系统兜底
    SYSTEM_ERROR(50000, "系统繁忙，请稍后重试");

    private final int code;
    private final String message;

    ResultCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
