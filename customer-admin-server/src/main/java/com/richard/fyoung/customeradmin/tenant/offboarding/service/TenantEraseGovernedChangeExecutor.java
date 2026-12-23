package com.richard.fyoung.customeradmin.tenant.offboarding.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customeradmin.governance.change.GovernedChangeType;
import com.richard.fyoung.customeradmin.governance.change.entity.AiGovernedChangeRequest;
import com.richard.fyoung.customeradmin.governance.change.service.GovernedChangeExecutor;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;

/** 擦除审批通过后的执行入口：只把任务转入擦除队列，完成与否以任务状态和回执为准。 */
@Component
public class TenantEraseGovernedChangeExecutor implements GovernedChangeExecutor {

    private final TenantOffboardingTaskService taskService;
    private final ObjectMapper objectMapper;

    public TenantEraseGovernedChangeExecutor(TenantOffboardingTaskService taskService, ObjectMapper objectMapper) {
        this.taskService = taskService;
        this.objectMapper = objectMapper;
    }

    @Override
    public Set<GovernedChangeType> types() {
        return Set.of(GovernedChangeType.TENANT_ERASE);
    }

    @Override
    public Object execute(AiGovernedChangeRequest request) {
        TenantEraseCommand command;
        try {
            command = objectMapper.readValue(request.getPayloadJson(), TenantEraseCommand.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("invalid tenant erase command", e);
        }
        taskService.approveErase(command, request.getId(), request.getTenantId());
        return Map.of("taskId", command.taskId(), "tenantId", command.tenantId(), "status", "QUEUED");
    }
}
