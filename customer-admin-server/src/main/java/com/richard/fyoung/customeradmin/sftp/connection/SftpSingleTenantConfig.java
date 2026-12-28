package com.richard.fyoung.customeradmin.sftp.connection;

import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customeradmin.tenant.TenantSession;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** 单租户部署没有全局租户拦截器。SFTP 仍需以登录归属隔离凭据、目录、传输任务与版本对象。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "admin.tenant", name = "enabled", havingValue = "false", matchIfMissing = true)
class SftpSingleTenantConfig implements WebMvcConfigurer {
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new SessionTenant()).addPathPatterns("/api/sftp/**").order(Ordered.LOWEST_PRECEDENCE);
    }

    static class SessionTenant implements HandlerInterceptor {
        private static final String BOUND = SessionTenant.class.getName() + ".bound";

        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
            String tenant = TenantSession.currentUserTenant();
            if (!TenantContext.isValidTenantId(tenant)) {
                throw new BizException(ResultCode.TOKEN_EXPIRED);
            }
            if (!TenantContext.isPresent()) {
                TenantContext.set(tenant);
                request.setAttribute(BOUND, true);
            } else if (!TenantContext.require().equals(tenant)) {
                throw new BizException(ResultCode.TENANT_VIEW_FORBIDDEN);
            }
            return true;
        }

        @Override
        public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
            if (Boolean.TRUE.equals(request.getAttribute(BOUND))) {
                request.removeAttribute(BOUND);
                TenantContext.clear();
            }
        }
    }
}
