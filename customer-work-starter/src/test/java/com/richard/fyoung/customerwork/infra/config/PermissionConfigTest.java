package com.richard.fyoung.customerwork.infra.config;

import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.richard.fyoung.customerwork.infra.config.properties.HarnessProperties;

/**
 * 权限系统配置单测（2.0 新增能力「Permission System」）：模式映射、ask/deny 规则装配、关闭时 trivial。
 * @author owlzhangfq@gmail.com
 */
class PermissionConfigTest {

    private final PermissionConfig config = new PermissionConfig();

    @Test
    void resolveMode_shouldMapStringsToEnum() {
        assertEquals(PermissionMode.DEFAULT, PermissionConfig.resolveMode("default"));
        assertEquals(PermissionMode.ACCEPT_EDITS, PermissionConfig.resolveMode("acceptEdits"));
        assertEquals(PermissionMode.EXPLORE, PermissionConfig.resolveMode("explore"));
        assertEquals(PermissionMode.BYPASS, PermissionConfig.resolveMode("bypass"));
        assertEquals(PermissionMode.DONT_ASK, PermissionConfig.resolveMode("dontAsk"));
        assertEquals(PermissionMode.DEFAULT, PermissionConfig.resolveMode("unknown"));
    }

    @Test
    void permissionContextState_shouldBeTrivial_whenDisabled() {
        CustomerWorkProperties props = new CustomerWorkProperties();
        props.getHarness().getPermission().setEnabled(false);

        PermissionContextState state = config.permissionContextState(props);

        assertEquals(PermissionMode.DEFAULT, state.getMode());
        assertTrue(state.getAskRules().isEmpty(), "未启用时不应有 ask 规则");
    }

    @Test
    void permissionContextState_shouldApplyRules_whenEnabled() {
        CustomerWorkProperties props = new CustomerWorkProperties();
        HarnessProperties.Permission p = props.getHarness().getPermission();
        p.setEnabled(true);
        p.setMode("explore");
        p.setAskTools(List.of("submitRefund", "transferToHuman"));

        PermissionContextState state = config.permissionContextState(props);

        assertEquals(PermissionMode.EXPLORE, state.getMode());
        assertTrue(state.getAskRules().containsKey("submitRefund"), "应为受控工具生成 ask 规则");
        assertTrue(state.getAskRules().containsKey("transferToHuman"));
    }

    /** 没有确认界面的入口开了 ASK，工具永远不执行；只开权限系统不应连带改变退款与转人工。 */
    @Test
    void askTools_shouldBeEmptyByDefault() {
        CustomerWorkProperties props = new CustomerWorkProperties();
        props.getHarness().getPermission().setEnabled(true);

        assertTrue(config.permissionContextState(props).getAskRules().isEmpty());
    }
}
