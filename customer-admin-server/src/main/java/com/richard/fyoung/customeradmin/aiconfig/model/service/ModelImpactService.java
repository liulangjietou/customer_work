package com.richard.fyoung.customeradmin.aiconfig.model.service;

import com.richard.fyoung.customeradmin.aiconfig.model.dto.ModelImpactItemVO;
import com.richard.fyoung.customeradmin.aiconfig.model.dto.ModelImpactVO;
import com.richard.fyoung.customeradmin.aiconfig.model.entity.AiModelConfig;
import com.richard.fyoung.customeradmin.aiconfig.model.mapper.ModelImpactMapper;
import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customerwork.safety.tenant.CrossTenantOperations;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 删除、禁用按引用阻断；仅轮换凭据时保留影响清单，切换由新凭据验证把关。 */
@Service
public class ModelImpactService {

    private final ModelImpactMapper impactMapper;

    public ModelImpactService(ModelImpactMapper impactMapper) {
        this.impactMapper = impactMapper;
    }

    private List<ModelImpactItemVO> findImpacts(AiModelConfig model, String tenantScope) {
        return CrossTenantOperations.execute(() -> impactMapper.findImpacts(model.getId(), tenantScope));
    }

    /** 在线实验或路由策略即使使用历史免认证部署，也要求凭据版本有通过的认证。 */
    boolean requiresCertification(AiModelConfig model, String tenantScope) {
        return findImpacts(model, tenantScope).stream().anyMatch(item -> Boolean.TRUE.equals(item.getBlocking())
            && ("ROUTE_POLICY".equals(item.getResourceType()) || "MODEL_EXPERIMENT".equals(item.getResourceType())));
    }

    public ModelImpactVO query(AiModelConfig model, String tenantScope, String action) {
        List<ModelImpactItemVO> items = findImpacts(model, tenantScope);
        // 生成独立的轮换视图，避免修改 MyBatis 会话内缓存的删除、停用及认证判断。
        if ("ROTATE".equals(action)) {
            items = items.stream().map(this::rotationItem).toList();
        }
        int blockers = (int) items.stream().filter(item -> Boolean.TRUE.equals(item.getBlocking())).count();
        Map<String, Long> counts = items.stream().collect(Collectors.groupingBy(
            ModelImpactItemVO::getResourceType, LinkedHashMap::new, Collectors.counting()));
        return new ModelImpactVO(model.getId(), action, items.size(), blockers, blockers == 0,
            Map.copyOf(counts), List.copyOf(items));
    }

    private ModelImpactItemVO rotationItem(ModelImpactItemVO item) {
        ModelImpactItemVO visible = new ModelImpactItemVO();
        BeanUtils.copyProperties(item, visible);
        visible.setBlocking(false);
        return visible;
    }

    public ModelImpactVO requireAllowed(AiModelConfig model, String tenantScope, String action) {
        ModelImpactVO impact = query(model, tenantScope, action);
        if (!impact.allowed()) {
            String operation = "DISABLE".equals(action)
                ? "禁用或修改端点和资产。如需更换凭据，请保留原模型标识、地址和启用状态" : "删除";
            throw new BizException(ResultCode.RESOURCE_IN_USE,
                "模型部署存在 " + impact.blockerCount() + " 个生效引用，无法" + operation);
        }
        return impact;
    }
}
