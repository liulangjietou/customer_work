package com.richard.fyoung.customeradmin.aiconfig.model.service;

import com.richard.fyoung.customeradmin.aiconfig.model.dto.ModelImpactItemVO;
import com.richard.fyoung.customeradmin.aiconfig.model.dto.ModelImpactVO;
import com.richard.fyoung.customeradmin.aiconfig.model.entity.AiModelConfig;
import com.richard.fyoung.customeradmin.aiconfig.model.mapper.ModelImpactMapper;
import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 模型影响汇总与删除/禁用共用阻断规则测试。 */
class ModelImpactServiceTest {

    @Test
    void query_shouldAggregateExistingAgentChannelTaskAndVersionReferences() {
        ModelImpactMapper mapper = mock(ModelImpactMapper.class);
        when(mapper.findImpacts(9L, "tenant-a")).thenReturn(List.of(
            item("AGENT", true), item("CHANNEL_BINDING", true),
            item("SCHEDULED_TASK", false), item("CONFIG_VERSION", false)));
        ModelImpactService service = new ModelImpactService(mapper);

        ModelImpactVO impact = service.query(model(), "tenant-a", "DELETE");

        assertEquals(4, impact.totalCount());
        assertEquals(2, impact.blockerCount());
        assertFalse(impact.allowed());
        assertEquals(1L, impact.countsByType().get("AGENT"));
        assertEquals(1L, impact.countsByType().get("CONFIG_VERSION"));
        verify(mapper).findImpacts(9L, "tenant-a");
    }

    @Test
    void requireAllowed_shouldUseSamePreflightForDisableAndReturnResourceInUse() {
        ModelImpactMapper mapper = mock(ModelImpactMapper.class);
        when(mapper.findImpacts(9L, null)).thenReturn(List.of(item("CHANNEL_ROBOT", true)));
        ModelImpactService service = new ModelImpactService(mapper);

        BizException exception = assertThrows(BizException.class,
            () -> service.requireAllowed(model(), null, "DISABLE"));

        assertEquals(ResultCode.RESOURCE_IN_USE, exception.getResultCode());
        assertTrue(exception.getMessage().contains("禁用"));
        verify(mapper).findImpacts(9L, null);
    }

    @Test
    void rotationKeepsReferencesVisibleWithoutBlockingAndDisableStillBlocks() {
        ModelImpactMapper mapper = mock(ModelImpactMapper.class);
        when(mapper.findImpacts(9L, "tenant-a")).thenAnswer(invocation -> List.of(
            item("AGENT", true), item("CHANNEL_ROBOT", true), item("MODEL_EXPERIMENT", true),
            item("ROUTE_POLICY", true), item("PUBLISH_TASK", true), item("CONFIG_VERSION", false)));
        ModelImpactService service = new ModelImpactService(mapper);

        ModelImpactVO rotation = service.query(model(), "tenant-a", "ROTATE");

        assertTrue(rotation.allowed());
        assertEquals(0, rotation.blockerCount());
        assertEquals(6, rotation.totalCount());
        assertTrue(rotation.items().stream().noneMatch(ModelImpactItemVO::getBlocking));
        assertEquals(5, service.query(model(), "tenant-a", "DISABLE").blockerCount());
        assertFalse(service.query(model(), "tenant-a", "DELETE").allowed());
    }

    @Test
    void rotationProjectionKeepsOnlyActivePolicyConstraintsAndCannotChangeLaterDisableChecks() {
        ModelImpactMapper mapper = mock(ModelImpactMapper.class);
        ModelImpactItemVO inactive = item("ROUTE_POLICY", false);
        inactive.setStatus("ACTIVE");
        ModelImpactItemVO active = item("AGENT", true);
        when(mapper.findImpacts(9L, null)).thenReturn(List.of(inactive, active));
        ModelImpactService service = new ModelImpactService(mapper);
        assertTrue(service.query(model(), null, "ROTATE").allowed());
        assertFalse(service.requiresCertification(model(), null));
        assertFalse(service.query(model(), null, "DISABLE").allowed());

        when(mapper.findImpacts(9L, null)).thenReturn(List.of(item("ROUTE_POLICY", true)));
        assertTrue(service.requiresCertification(model(), null));
        when(mapper.findImpacts(9L, null)).thenReturn(List.of(item("MODEL_EXPERIMENT", true)));
        assertTrue(service.requiresCertification(model(), null));
    }

    private AiModelConfig model() {
        AiModelConfig model = new AiModelConfig();
        model.setId(9L);
        return model;
    }

    private ModelImpactItemVO item(String type, boolean blocking) {
        ModelImpactItemVO item = new ModelImpactItemVO();
        item.setTenantId("tenant-a");
        item.setResourceType(type);
        item.setBlocking(blocking);
        return item;
    }
}
