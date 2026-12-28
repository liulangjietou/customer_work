package com.richard.fyoung.customeradmin.sftp.connection;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.tenant.TenantSession;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Arrays;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

class SftpSingleTenantConfigTest {
    private final SftpSingleTenantConfig.SessionTenant interceptor = new SftpSingleTenantConfig.SessionTenant();
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    @AfterEach
    void clean() {
        TenantContext.clear();
    }

    @Test
    void bindsOnlySessionOwnerAndCleansOnFailure() {
        try (var session = mockStatic(TenantSession.class)) {
            assertThrows(BizException.class, () -> interceptor.preHandle(request, null, null));
            session.when(TenantSession::currentUserTenant).thenReturn("operator");
            assertTrue(interceptor.preHandle(request, null, null));
            assertEquals("operator", TenantContext.require());
            interceptor.afterCompletion(request, null, null, new IllegalStateException());
            assertFalse(TenantContext.isPresent());
        }
    }

    @Test
    void preservesPreexistingContextAndRejectsConflictingIdentity() {
        TenantContext.set("operator");
        try (var session = mockStatic(TenantSession.class)) {
            session.when(TenantSession::currentUserTenant).thenReturn("operator");
            assertTrue(interceptor.preHandle(request, null, null));
            interceptor.afterCompletion(request, null, null, null);
            assertEquals("operator", TenantContext.require());
            session.when(TenantSession::currentUserTenant).thenReturn("other");
            assertThrows(BizException.class, () -> interceptor.preHandle(request, null, null));
            assertEquals("operator", TenantContext.require());
        }
    }

    @Test
    void networkAndCredentialActionsRequireBothPermissions() {
        var actions = Set.of("create", "update", "delete", "test", "fingerprint");
        var methods = Arrays.stream(SftpConnectionController.class.getDeclaredMethods())
            .filter(method -> actions.contains(method.getName())).toList();
        assertEquals(actions.size(), methods.size());
        for (var method : methods) {
            assertEquals(Set.of("sftp:view", "sftp-admin:create"),
                Set.of(method.getAnnotation(SaCheckPermission.class).value()));
        }
    }
}
