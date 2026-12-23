package com.richard.fyoung.customeradmin.config;

import com.richard.fyoung.customeradmin.aiconfig.channel.RuntimePublishProperties;
import com.richard.fyoung.customeradmin.aiconfig.channel.publish.RuntimeAckIdentity;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.infra.config.properties.NacosProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.StandardEnvironment;

import java.io.IOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * 照 K8s 清单部署时，后台写入的 Nacos 键必须正是客服端实例订阅的键。
 *
 * <p>两端各自的启动检查都通过，也照不出地址不一致：发布会一直停在部分确认，实例没有任何报错。
 * 演练测试显式传了租户码，同样发现不了清单漏配。</p>
 */
class RuntimePublishManifestContractTest {

    private static final String APP_RESOURCES = "../customer-work-app-server/src/main/resources/";

    @Test
    void everyAckTarget_shouldSubscribeExactlyWhatAdminPublishes() throws IOException {
        StandardEnvironment adminEnvironment = K8sManifestEnvironment.load(Map.of());
        RuntimePublishProperties publish = Binder.get(adminEnvironment)
            .bind("admin.runtime-publish", RuntimePublishProperties.class).get();
        boolean adminTenantEnabled = adminEnvironment.getRequiredProperty("admin.tenant.enabled", Boolean.class);
        CustomerWorkProperties consumer = Binder.get(K8sManifestEnvironment.load(APP_RESOURCES, Map.of()))
            .bind("customer-work", CustomerWorkProperties.class).get();
        NacosProperties subscription = consumer.getNacos();

        assertFalse(publish.getAckIdentities().isEmpty(), "清单应声明回执实例");
        for (String configured : publish.getAckIdentities()) {
            RuntimeAckIdentity identity = RuntimeAckIdentity.parse(configured).orElseThrow();
            assertEquals(address(publish.getNacos().getNamespace(), publish.getNacos().getGroup(),
                    publish.getNacos().publishDataId(adminTenantEnabled, identity.tenantId())),
                address(subscription.getNamespace(), subscription.getGroup(),
                    subscription.subscribedRuntimeConfigDataId(consumer.getTenant().isEnabled())),
                "实例 " + identity.instanceId() + " 的发布与订阅地址不一致");
        }
        assertEquals(publish.getMinimumAckCount(), publish.getAckIdentities().size(), "全部实例确认后才算生效");
    }

    private static String address(String namespace, String group, String dataId) {
        return String.join("/", namespace, group, dataId);
    }
}
