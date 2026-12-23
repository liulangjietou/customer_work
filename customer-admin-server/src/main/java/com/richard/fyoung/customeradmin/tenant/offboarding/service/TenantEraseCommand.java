package com.richard.fyoung.customeradmin.tenant.offboarding.service;

/** 擦除审批的执行载荷；绑定具体任务与归档摘要，审批期间重新归档会使其失效。 */
public record TenantEraseCommand(String taskId, String tenantId, String archiveSha256, String reason) {
}
