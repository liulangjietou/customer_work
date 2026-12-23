package com.richard.fyoung.customeradmin.tenant.offboarding;

import com.richard.fyoung.customeradmin.common.gateway.CustomerWorkDbProperties;
import com.richard.fyoung.customeradmin.common.gateway.CustomerWorkFacade;
import com.richard.fyoung.customeradmin.tenant.AdminCrossDbTenantPlugins;
import com.richard.fyoung.customeradmin.tenant.offboarding.jdbc.CustomerObjectKeyMapper;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.List;

/** 退租处理访问客服端库的惰性门面。 */
@Component
public class CustomerOffboardingGatewayProvider {

    private final CustomerWorkFacade<Gateway> facade;

    public CustomerOffboardingGatewayProvider(CustomerWorkDbProperties properties,
                                              AdminCrossDbTenantPlugins tenantPlugins) {
        this.facade = CustomerWorkFacade.builder("tenant-offboarding-pool", properties, tenantPlugins)
            .mapperClasses(List.of(CustomerObjectKeyMapper.class))
            .maxPoolSize(2)
            .readOnly(false)
            .error("TENANT-OFFBOARDING-DS-UNAVAILABLE", "客服端库不可达（退租归档与擦除需要读写租户业务数据）")
            .build(gateway -> new Gateway(gateway.dataSource(), gateway.getMapper(CustomerObjectKeyMapper.class)));
    }

    public Gateway get() {
        return facade.get();
    }

    @PreDestroy
    public void close() {
        facade.close();
    }

    public record Gateway(DataSource dataSource, CustomerObjectKeyMapper objectKeys) {
    }
}
