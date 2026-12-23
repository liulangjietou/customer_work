package com.richard.fyoung.customerworkapp.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.boot.context.properties.bind.Binder;
import java.io.IOException;
import java.util.Map;
import com.richard.fyoung.customerwork.core.constant.DevDefaultCredentials;
import com.richard.fyoung.customerwork.core.constant.KnowledgeProviders;
import com.richard.fyoung.customerwork.data.attachment.AttachmentProperties;
import com.richard.fyoung.customerwork.capability.approval.ApprovalExecutionHandler;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.infra.ws.NoOpWsDownstreamBroadcaster;
import com.richard.fyoung.customerwork.infra.ws.WsDownstreamBroadcaster;
import com.richard.fyoung.customerwork.infra.config.properties.HarnessProperties;
import com.richard.fyoung.customerwork.infra.config.properties.SecurityProperties;
import com.richard.fyoung.customerwork.safety.security.ApiKeySecretHasher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** 生产启动门禁单元测试。 */
class ProductionReadinessValidatorTest {

    /** 照着 K8s 清单填完占位符就应当能启动；清单漏配在集群里只表现为 Pod 反复重启。 */
    @Test
    void k8sManifests_shouldSatisfyProductionChecks() throws IOException {
        // 实例的回执令牌由 initContainer 按序号写入，不在 envFrom 里
        Binder binder = Binder.get(K8sManifestEnvironment.load(Map.of(
            "CUSTOMER_WORK_NACOS_RUNTIME_CONFIG_ACK_TOKEN", "REPLACE_WITH_APP_0_ACK_TOKEN")));
        CustomerWorkProperties properties = binder.bind("customer-work", CustomerWorkProperties.class).get();
        AttachmentProperties attachment =
            binder.bind("customer-work.attachment", AttachmentProperties.class).get();

        assertDoesNotThrow(() -> new ProductionReadinessValidator(properties, attachment).afterPropertiesSet());
        assertTrue(properties.getDistributed().isSchedulerLeaseEnabled(), "多副本下巡检必须互斥");
    }

    /**
     * 环境变量名拼错不会报错，只会静默沿用默认值。
     *
     * <p>带连字符的配置项必须逐段用下划线分开：{@code counter-mode} 写成 {@code COUNTERMODE} 就绑定不上。</p>
     */
    @Test
    void k8sManifests_shouldOnlyUseEffectiveVariableNames() throws IOException {
        Set<String> effective = new HashSet<>();
        Enumeration<URL> resources =
            getClass().getClassLoader().getResources("META-INF/spring-configuration-metadata.json");
        while (resources.hasMoreElements()) {
            for (JsonNode property : new ObjectMapper().readTree(resources.nextElement()).path("properties")) {
                effective.add(property.path("name").asText().replaceAll("[.-]", "_").toUpperCase(Locale.ROOT));
            }
        }
        assertTrue(effective.contains("CUSTOMER_WORK_DISTRIBUTED_COUNTER_MODE"), "配置元数据应已生成");
        String yml = Files.readString(Path.of("src/main/resources/application.yml"))
            + Files.readString(Path.of("src/main/resources/application-prod.yml"));

        List<String> ignored = K8sManifestEnvironment.variables().stream()
            .filter(name -> name.startsWith("CUSTOMER_WORK_"))
            .filter(name -> !effective.contains(name) && !yml.contains("${" + name + ":") && !yml.contains("${" + name + "}"))
            .toList();

        assertEquals(List.of(), ignored);
    }

    @Test
    void validProductionProperties_shouldPass() {
        CustomerWorkProperties properties = validProperties();
        AttachmentProperties attachment = validAttachmentProperties();

        assertDoesNotThrow(() -> new ProductionReadinessValidator(properties, attachment).afterPropertiesSet());
    }

    /**
     * 内置演示知识库不得上生产。
     *
     * <p>{@code provider=memory} 的语料是 {@code KnowledgeProvider} 里硬编码的 4 条售后政策文本。
     * 漏配 {@code RAG_PROVIDER} 环境变量时 prod yml 会落到这个兜底值上，
     * 后果是客服智能体只认那 4 条政策，而后台整套企业知识库对线上对话零影响，且不报任何错。</p>
     */
    @Test
    void memoryKnowledgeProvider_shouldFailInProduction() {
        CustomerWorkProperties properties = validProperties();
        properties.getRag().setEnabled(true);
        properties.getRag().setProvider(KnowledgeProviders.MEMORY);
        AttachmentProperties attachment = validAttachmentProperties();

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, attachment).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.rag.provider"));
    }

    /** 未实现的取值同样要被拒——此前它们会静默落进 default 分支降级成演示语料。 */
    @Test
    void unimplementedKnowledgeProvider_shouldFailInProduction() {
        CustomerWorkProperties properties = validProperties();
        properties.getRag().setEnabled(true);
        properties.getRag().setProvider("ragflow");
        AttachmentProperties attachment = validAttachmentProperties();

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, attachment).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.rag.provider"));
    }

    /** 只配了两项多副本能力、漏掉实时消息广播时，坐席回复到不了连在其他副本的用户。 */
    @Test
    void singleNodeWsDownstream_shouldFailInProduction() {
        CustomerWorkProperties properties = validProperties();
        properties.getDistributed().setWsDownstreamMode("memory");

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, validAttachmentProperties()).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.distributed.ws-downstream-mode"));
    }

    /** 配置写着 redis，但缺客户端时实际装配的是单副本实现；只看配置值会放行。 */
    @Test
    void configuredButNotAssembledWsDownstream_shouldFailInProduction() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("approvalExecutionHandler", mock(ApprovalExecutionHandler.class));
        beans.addBean("wsDownstreamBroadcaster", new NoOpWsDownstreamBroadcaster());

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(validProperties(), validAttachmentProperties(),
                beans.getBeanProvider(ApprovalExecutionHandler.class),
                beans.getBeanProvider(WsDownstreamBroadcaster.class)).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.distributed.ws-downstream-mode"));
    }

    /** 多租户实例没有租户码时没有可订阅的发布键。 */
    @Test
    void multiTenantRuntimeConfigWithoutTenantCode_shouldFailInProduction() {
        CustomerWorkProperties properties = validProperties();
        properties.getNacos().setRuntimeConfigEnabled(true);
        properties.getTenant().setEnabled(true);

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, validAttachmentProperties()).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.nacos.tenant-code"));
    }

    /** 用户端没有确认界面，ASK 规则会让退款、转人工永远不执行。 */
    @Test
    void askToolsWithoutConfirmationUi_shouldFailInProduction() {
        CustomerWorkProperties properties = validProperties();
        properties.getHarness().getPermission().setEnabled(true);
        properties.getHarness().getPermission().setAskTools(List.of("transferToHuman"));

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, validAttachmentProperties()).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.harness.permission.ask-tools"));
    }

    /** 直接绑定生产 yml：门禁拦得住错误配置还不够，仓库自带的这一份就必须是对的。 */
    @Test
    void shippedProductionProfile_shouldNotAskForConfirmation() throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        new YamlPropertySourceLoader().load("prod", new ClassPathResource("application-prod.yml"))
            .forEach(environment.getPropertySources()::addLast);

        HarnessProperties.Permission permission = Binder.get(environment)
            .bind("customer-work.harness.permission", HarnessProperties.Permission.class).get();

        assertTrue(permission.isEnabled());
        assertTrue(permission.getAskTools().isEmpty());
    }

    /** simple 的向量库没有灌库入口，上生产等于每次检索都查不到且不报错。 */
    @Test
    void simpleKnowledge_shouldFail() {
        CustomerWorkProperties properties = validProperties();
        properties.getRag().setProvider(KnowledgeProviders.SIMPLE);

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, validAttachmentProperties()).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.rag.provider"));
    }

    /** RAG 整体关闭时不校验知识库取值——没有知识库就谈不上演示语料泄漏到生产。 */
    @Test
    void disabledRag_shouldSkipKnowledgeProviderCheck() {
        CustomerWorkProperties properties = validProperties();
        properties.getRag().setEnabled(false);
        properties.getRag().setProvider(KnowledgeProviders.MEMORY);
        AttachmentProperties attachment = validAttachmentProperties();

        assertDoesNotThrow(() -> new ProductionReadinessValidator(properties, attachment).afterPropertiesSet());
    }

    @Test
    void developmentDefaults_shouldFailWithoutLeakingSecretValues() {
        CustomerWorkProperties properties = new CustomerWorkProperties();
        properties.getUserAuth().setJwtSecret(DevDefaultCredentials.USER_JWT_SECRET);
        properties.getAgentAccess().setSecret(DevDefaultCredentials.AGENT_ACCESS_SECRET);
        AttachmentProperties attachment = new AttachmentProperties();

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, attachment).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.security.auth.enabled"));
        assertTrue(error.getMessage().contains("customer-work.user-auth.jwt-secret"));
        assertTrue(error.getMessage().contains("customer-work.attachment.storage.minio.secret-key"));
        assertFalse(error.getMessage().contains(DevDefaultCredentials.USER_JWT_SECRET));
        assertFalse(error.getMessage().contains(DevDefaultCredentials.MINIO_CREDENTIAL));
    }

    @Test
    void placeholderSecrets_shouldFail() {
        CustomerWorkProperties properties = validProperties();
        properties.getModel().setApiKey("REPLACE_ME");
        AttachmentProperties attachment = validAttachmentProperties();

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, attachment).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.model.api-key"));
        assertFalse(error.getMessage().contains("REPLACE_ME"));
    }

    @Test
    void runtimeConfigWithoutDurableAck_shouldFail() {
        CustomerWorkProperties properties = validProperties();
        properties.getNacos().setRuntimeConfigEnabled(true);
        properties.getNacos().setConfigAesKey("1234567890abcdef");
        properties.getNacos().setRuntimeConfigSubscribeRetryMs(0L);
        properties.getOutbox().setStoreMode("memory");

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, validAttachmentProperties()).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.nacos.runtime-config-ack-url"));
        assertTrue(error.getMessage().contains("customer-work.nacos.runtime-config-ack-token"));
        assertTrue(error.getMessage().contains("customer-work.nacos.runtime-config-subscribe-retry-ms"));
        assertTrue(error.getMessage().contains("customer-work.outbox.store-mode"));
        assertTrue(error.getMessage().contains("customer-work.model.egress.allowed-hosts"));
        assertTrue(error.getMessage().contains("customer-work.nacos.runtime-config-signature-required"));
        assertTrue(error.getMessage().contains("customer-work.nacos.runtime-config-signing-key-id"));
        assertTrue(error.getMessage().contains("customer-work.nacos.runtime-config-signing-secret"));
    }

    @Test
    void volatileCallLog_shouldFailBecauseExperimentAndSloFactsWouldDisappear() {
        CustomerWorkProperties properties = validProperties();
        properties.getCallLog().setStoreMode("memory");

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, validAttachmentProperties()).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.call-log.store-mode"));
    }

    @Test
    void longTermMemoryWithoutConsent_shouldFail() {
        CustomerWorkProperties properties = validProperties();
        properties.getMemory().setConsentRequired(false);

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, validAttachmentProperties()).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.memory.consent-required"));
    }

    @Test
    void longTermMemoryWithVolatileConsentStore_shouldFail() {
        CustomerWorkProperties properties = validProperties();
        properties.getMemory().setConsentStoreMode("memory");

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, validAttachmentProperties()).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.memory.consent-store-mode"));
    }

    @Test
    void longTermMemoryWithVolatileMemoryStore_shouldFail() {
        CustomerWorkProperties properties = validProperties();
        properties.getMemory().setStoreMode("memory");

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, validAttachmentProperties()).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.memory.store-mode"));
    }

    @Test
    void externalMemoryProviderWithoutErasureCapability_shouldFail() {
        CustomerWorkProperties properties = validProperties();
        properties.getMemory().setProvider("mem0");

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, validAttachmentProperties()).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.memory.provider.external-erasure-capability"));
    }

    @Test
    void disabledMemoryRetentionCleanup_shouldFail() {
        CustomerWorkProperties properties = validProperties();
        properties.getMemory().setRetentionCleanupEnabled(false);

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, validAttachmentProperties()).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.memory.retention-cleanup-enabled"));
    }

    @Test
    void legacyPlaintextApiKey_shouldFailProductionGate() {
        CustomerWorkProperties properties = validProperties();
        properties.getSecurity().getAuth().setApiKeys(List.of("legacy-plaintext-secret"));

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(properties, validAttachmentProperties()).afterPropertiesSet());

        assertTrue(error.getMessage().contains("customer-work.security.auth.legacy-plaintext-disabled"));
        assertFalse(error.getMessage().contains("legacy-plaintext-secret"));
    }

    @Test
    void malformedOrExpiredStructuredApiKey_shouldFailProductionGate() {
        CustomerWorkProperties malformed = validProperties();
        malformed.getSecurity().getAuth().getCredentials().get(0).setKeyHash("not-sha256");
        CustomerWorkProperties expired = validProperties();
        expired.getSecurity().getAuth().getCredentials().get(0)
            .setExpiresAt(Instant.parse("2020-01-01T00:00:00Z"));

        IllegalStateException malformedError = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(malformed, validAttachmentProperties()).afterPropertiesSet());
        IllegalStateException expiredError = assertThrows(IllegalStateException.class,
            () -> new ProductionReadinessValidator(expired, validAttachmentProperties()).afterPropertiesSet());

        assertTrue(malformedError.getMessage().contains("customer-work.security.auth.credentials"));
        assertTrue(expiredError.getMessage().contains("customer-work.security.auth.credentials"));
    }

    private CustomerWorkProperties validProperties() {
        CustomerWorkProperties properties = new CustomerWorkProperties();
        // 生产禁用内置演示知识库（provider=memory 的语料是硬编码的 4 条政策文本），
        // 基准配置必须给一个合法取值，否则本类其余用例会因这条新门禁连带全红。
        properties.getRag().setProvider(KnowledgeProviders.MANAGED);
        properties.getModel().setApiKey("model-secret");
        properties.getSession().getMysql().setPassword("database-secret");
        properties.getSession().getMysql().setMigrationEnabled(true);
        properties.getHumanApproval().setStoreMode("jdbc");
        properties.getCallLog().setEnabled(true);
        properties.getCallLog().setStoreMode("jdbc");
        properties.getSecurity().getAuth().setEnabled(true);
        properties.getSecurity().getAuth().getCredentials().add(structuredCredential());
        properties.getSecurity().getApprovalAuth().setEnabled(true);
        properties.getSecurity().getApprovalAuth().getOperators().put("approval-secret", "operator-a");
        properties.getUserAuth().setJwtSecret("jwt-secret-with-at-least-32-characters-0001");
        properties.getAgentAccess().setSecret("agent-secret-with-at-least-32-characters-01");
        properties.getDistributed().setCounterMode("redis");
        properties.getDistributed().setSessionLockMode("redis");
        properties.getDistributed().setWsDownstreamMode("redis");
        properties.getMemory().setConsentRequired(true);
        properties.getMemory().setStoreMode("jdbc");
        properties.getMemory().setConsentStoreMode("jdbc");
        properties.getMemory().setProvider("memory");
        properties.getSkill().setRepository("mysql");
        properties.getNotification().setWebhookUrl("https://notify.internal.example/messages");
        properties.getNotification().setAuthToken("notification-secret");
        return properties;
    }

    private SecurityProperties.Credential structuredCredential() {
        SecurityProperties.Credential credential = new SecurityProperties.Credential();
        credential.setKeyId("partner-a");
        credential.setKeyHash(ApiKeySecretHasher.sha256Hex("api-secret"));
        credential.setTenantId("default");
        credential.setScopes(List.of("*"));
        credential.setEpoch(1L);
        return credential;
    }

    private AttachmentProperties validAttachmentProperties() {
        AttachmentProperties properties = new AttachmentProperties();
        properties.getStorage().getMinio().setEndpoint("https://minio.internal");
        properties.getStorage().getMinio().setAccessKey("production-access-key");
        properties.getStorage().getMinio().setSecretKey("production-secret-key");
        return properties;
    }
}
