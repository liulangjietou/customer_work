package com.richard.fyoung.customeradmin.aiconfig.model.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customeradmin.aiconfig.channel.publish.CustomerWorkConfigPublisher;
import com.richard.fyoung.customeradmin.aiconfig.model.dto.ModelAgentReference;
import com.richard.fyoung.customeradmin.aiconfig.model.dto.ModelImpactItemVO;
import com.richard.fyoung.customeradmin.aiconfig.model.dto.ModelSaveRequest;
import com.richard.fyoung.customeradmin.aiconfig.model.dto.ModelTestResult;
import com.richard.fyoung.customeradmin.aiconfig.model.entity.AiModelAsset;
import com.richard.fyoung.customeradmin.aiconfig.model.entity.AiModelConfig;
import com.richard.fyoung.customeradmin.aiconfig.model.mapper.AiModelConfigMapper;
import com.richard.fyoung.customeradmin.aiconfig.model.mapper.ModelImpactMapper;
import com.richard.fyoung.customeradmin.aiconfig.secret.dto.SecretRotationRequest;
import com.richard.fyoung.customeradmin.aiconfig.secret.mapper.AiSecretMaterialMapper;
import com.richard.fyoung.customeradmin.aiconfig.secret.mapper.AiSecretRefMapper;
import com.richard.fyoung.customeradmin.aiconfig.secret.service.SecretRefService;
import com.richard.fyoung.customeradmin.common.constant.ConnectivityTestStatus;
import com.richard.fyoung.customeradmin.common.crypto.AesGcmCryptoUtil;
import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customeradmin.tenant.AdminTenantProperties;
import com.richard.fyoung.customeradmin.tenant.CrossTenantAuthority;
import com.richard.fyoung.customeradmin.workspace.runtime.AgentInstanceCache;
import com.richard.fyoung.customerwork.safety.security.ModelEndpointPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.InetAddress;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 使用隔离库验证真实的凭据版本、兼容列和 Spring 事务；模型端点与发布系统由边界替身代替。 */
class ModelCredentialRotationIntegrationTest {

    private JdbcTemplate jdbc;
    private SecretRefService secrets;
    private AiModelConfigMapper models;
    private ModelConfigService service;
    private ModelAssetService assets;
    private CustomerWorkConfigPublisher publisher;
    private Long refId;
    private ModelHealthService health;
    private ModelImpactItemVO item;

    @BeforeEach
    void setUp() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:rotation_" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VERSION", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("""
            CREATE TABLE ai_model_config (
              id BIGINT PRIMARY KEY, tenant_id VARCHAR, asset_id BIGINT, model_name VARCHAR, deployment_code VARCHAR,
              context_window_override INT, max_output_tokens_override INT,
              provider VARCHAR, protocol_adapter VARCHAR, api_key VARCHAR, secret_ref_id BIGINT, base_url VARCHAR,
              region VARCHAR, environment VARCHAR, endpoint_revision INT, lifecycle_status VARCHAR,
              certification_required INT, model VARCHAR, is_default INT, status INT, test_status INT, test_time DATETIME,
              create_by BIGINT, update_by BIGINT, create_time DATETIME, update_time DATETIME, deleted INT DEFAULT 0)
            """);
        jdbc.execute("""
            CREATE TABLE ai_secret_ref (
              id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_id VARCHAR, ref_code VARCHAR, ref_name VARCHAR,
              provider_type VARCHAR, external_ref VARCHAR, current_version INT, status VARCHAR, expires_at DATETIME,
              last_rotated_at DATETIME, last_rotated_by BIGINT, create_by BIGINT, update_by BIGINT,
              create_time DATETIME, update_time DATETIME, deleted INT DEFAULT 0)
            """);
        jdbc.execute("""
            CREATE TABLE ai_secret_material (
              id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_id VARCHAR, secret_ref_id BIGINT, version INT,
              cipher_text VARCHAR, key_id VARCHAR, status VARCHAR, create_by BIGINT, create_time DATETIME,
              UNIQUE (tenant_id, secret_ref_id, version))
            """);
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(AiModelConfigMapper.class);
        configuration.addMapper(AiSecretRefMapper.class);
        configuration.addMapper(AiSecretMaterialMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        var session = new SqlSessionTemplate(factory.getObject());
        models = session.getMapper(AiModelConfigMapper.class);
        secrets = new SecretRefService(session.getMapper(AiSecretRefMapper.class),
            session.getMapper(AiSecretMaterialMapper.class), new AesGcmCryptoUtil("0123456789abcdef"));
        var initial = secrets.createLocal("default", "test", "previous", LocalDateTime.now().plusDays(1));
        refId = initial.refId();
        jdbc.update("""
            INSERT INTO ai_model_config (id, tenant_id, asset_id, model_name, provider, protocol_adapter,
                api_key, secret_ref_id, base_url, endpoint_revision, lifecycle_status, certification_required,
                model, is_default, status)
            VALUES (3, 'default', 3, 'demo', 'openai', 'openai', ?, ?, 'https://example.test/v1', 1,
                'ACTIVE', 0, 'same-model', 1, 1)
            """, initial.cipherText(), refId);

        AdminTenantProperties tenant = new AdminTenantProperties();
        tenant.setEnabled(false);
        ModelImpactMapper impacts = mock(ModelImpactMapper.class);
        item = new ModelImpactItemVO();
        item.setResourceType("AGENT");
        item.setBlocking(true);
        when(impacts.findImpacts(3L, null)).thenReturn(List.of(item));
        ModelReferenceAccess references = mock(ModelReferenceAccess.class);
        ModelAgentReference reference = new ModelAgentReference();
        reference.setAgentId(42L);
        reference.setAgentCode("demo-agent");
        reference.setTenantId("default");
        when(references.findReferences(any())).thenReturn(List.of(reference));
        health = mock(ModelHealthService.class);
        when(health.verifyCredential(any(), eq("candidate"))).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            assertCurrent(1, "previous");
            return new ModelTestResult(ConnectivityTestStatus.SUCCESS, LocalDateTime.now(), null);
        });
        when(health.verifyCredential(any(), eq("rejected")))
            .thenThrow(new BizException(ResultCode.MODEL_TEST_FAILED));
        publisher = mock(CustomerWorkConfigPublisher.class);
        assets = mock(ModelAssetService.class);
        AiModelAsset asset = new AiModelAsset();
        asset.setId(3L);
        asset.setContextWindow(8192);
        asset.setMaxOutputTokens(2048);
        when(assets.requireVisible(3L, "default", false)).thenReturn(asset);
        service = new ModelConfigService(models, references, assets, secrets, health,
            new ModelImpactService(impacts), mock(ModelCertificationService.class), mock(AgentInstanceCache.class),
            publisher, tenant, mock(CrossTenantAuthority.class), new ModelEndpointPolicy(List::of,
                host -> new InetAddress[] {InetAddress.getByName("8.8.8.8")}),
            new TransactionTemplate(new DataSourceTransactionManager(source)));
    }

    @AfterEach
    void closeDatabase() {
        jdbc.execute("SHUTDOWN");
    }

    @Test
    void editLimitsShouldPersistForThisDeploymentAndClearBackToAssetDefaults() throws Exception {
        item.setBlocking(false);
        service.update(3L, limitRequest(32768, 4096));

        assertEquals(32768, service.get(3L).getContextWindow());
        assertEquals(4096, service.get(3L).getMaxOutputTokens());
        assertEquals(3L, models.selectById(3L).getAssetId());
        assertEquals(2, models.selectById(3L).getEndpointRevision());
        assertEquals("DRAFT", models.selectById(3L).getLifecycleStatus());
        assertEquals(0, models.selectById(3L).getStatus());
        assertEquals(1, models.selectById(3L).getCertificationRequired());

        // 旧请求没有更新额度的意图，不能抹掉已保存的值。
        service.update(3L, new ModelSaveRequest("demo", "openai", "",
            "https://example.test/v1", "same-model", true, 0));
        assertEquals(32768, service.get(3L).getContextWindow());
        assertEquals(2, models.selectById(3L).getEndpointRevision());

        service.update(3L, limitRequest(null, 4096));
        assertEquals(8192, service.get(3L).getContextWindow());
        assertEquals(4096, service.get(3L).getMaxOutputTokens());
        service.update(3L, limitRequest(null, null));
        assertEquals(2048, service.get(3L).getMaxOutputTokens());
    }

    @Test
    void referencedDeploymentShouldRejectLimitChangesButAllowUnchangedValues() throws Exception {
        service.update(3L, limitRequest(8192, 2048));
        assertCurrent(1, "previous");
        BizException error = assertThrows(BizException.class, () -> service.update(3L, limitRequest(32768, 4096)));
        assertEquals(ResultCode.RESOURCE_IN_USE, error.getResultCode());
        assertEquals(8192, service.get(3L).getContextWindow());
        assertEquals(2048, service.get(3L).getMaxOutputTokens());
        assertCurrent(1, "previous");
    }

    @Test
    void changingAssetShouldDiscardBothOverridesEvenWhenModelKeyIsUnchanged() throws Exception {
        item.setBlocking(false);
        service.update(3L, limitRequest(32768, 4096));
        AiModelAsset replacement = new AiModelAsset();
        replacement.setId(4L);
        replacement.setContextWindow(16384);
        when(assets.requireVisible(4L, "default", false)).thenReturn(replacement);
        ModelSaveRequest switchAsset = new ObjectMapper().readValue("""
            {"assetId":4, "modelName":"demo", "provider":"openai", "baseUrl":"https://example.test/v1",
             "model":"same-model"}
            """, ModelSaveRequest.class);
        when(assets.resolveOrCreate("default", "default", switchAsset, false)).thenReturn(replacement);

        service.update(3L, switchAsset);

        var saved = service.get(3L);
        assertEquals(4L, saved.getAssetId());
        assertEquals(16384, saved.getContextWindow());
        assertNull(saved.getMaxOutputTokens());
        assertEquals(3, saved.getEndpointRevision());
    }

    private ModelSaveRequest limitRequest(Integer window, Integer output) throws Exception {
        return new ObjectMapper().readValue("""
            {"assetId":3, "modelName":"demo", "provider":"openai", "baseUrl":"https://example.test/v1",
             "model":"same-model", "updateTokenLimits":true, "contextWindow":%s, "maxOutputTokens":%s}
            """.formatted(window, output), ModelSaveRequest.class);
    }

    @Test
    void rejectedKeyLeavesOnlyPreviousVersion() {
        assertThrows(BizException.class,
            () -> service.rotateCredential(3L, new SecretRotationRequest("rejected", null)));
        assertCurrent(1, "previous");
        verifyNoInteractions(publisher);
    }

    @Test
    void experimentStartedDuringVerificationRequiresNewCertificationBeforeSwitch() {
        when(health.verifyCredential(any(), eq("late"))).thenAnswer(invocation -> {
            item.setResourceType("MODEL_EXPERIMENT");
            return new ModelTestResult(ConnectivityTestStatus.SUCCESS, LocalDateTime.now(), null);
        });

        BizException failure = assertThrows(BizException.class,
            () -> service.rotateCredential(3L, new SecretRotationRequest("late", null)));

        assertEquals(ResultCode.CONFIG_EDIT_CONFLICT, failure.getResultCode());
        assertCurrent(1, "previous");
        verifyNoInteractions(publisher);
    }

    @Test
    void materialChangedIndependentlyDuringVerificationCannotBeOverwritten() {
        when(health.verifyCredential(any(), eq("late"))).thenAnswer(invocation -> {
            secrets.rotateLocal(refId, "default", "winner", null);
            return new ModelTestResult(ConnectivityTestStatus.SUCCESS, LocalDateTime.now(), null);
        });
        BizException failure = assertThrows(BizException.class,
            () -> service.rotateCredential(3L, new SecretRotationRequest("late", null)));
        assertEquals(ResultCode.CONFIG_EDIT_CONFLICT, failure.getResultCode());
        assertEquals("winner", secrets.resolvePlaintext(models.selectById(3L)));
        assertEquals(2, secrets.metadata(refId, "default").currentVersion());
        verifyNoInteractions(publisher);
    }

    @Test
    void publicationFailureRollsBackEvenAfterBothCredentialWrites() {
        when(publisher.publishForAgentId(42L)).thenAnswer(invocation -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertCurrent(2, "candidate");
            throw new IllegalStateException("publication failed");
        });
        assertThrows(IllegalStateException.class,
            () -> service.rotateCredential(3L, new SecretRotationRequest("candidate", null)));
        assertCurrent(1, "previous");
    }

    @Test
    void referencedEditSwitchesOnceAndClearsPreviousExpiry() {
        service.update(3L, new ModelSaveRequest("demo", "openai", "candidate",
            "https://example.test/v1", "same-model", true, 1));
        assertCurrent(2, "candidate");
        assertNull(secrets.metadata(refId, "default").expiresAt());
        assertEquals("SUPERSEDED", jdbc.queryForObject(
            "SELECT status FROM ai_secret_material WHERE version=1", String.class));
    }

    private void assertCurrent(int version, String value) {
        AiModelConfig model = models.selectById(3L);
        assertEquals("ACTIVE", model.getLifecycleStatus());
        assertEquals(1, model.getStatus());
        assertEquals(1, model.getIsDefault());
        assertEquals(refId, model.getSecretRefId());
        assertEquals(version, secrets.metadata(refId, "default").currentVersion());
        assertEquals(version, jdbc.queryForObject("SELECT COUNT(*) FROM ai_secret_material", Integer.class));
        assertEquals(model.getApiKey(), jdbc.queryForObject(
            "SELECT cipher_text FROM ai_secret_material WHERE status='ACTIVE'", String.class));
        assertEquals(value, secrets.resolvePlaintext(model));
    }
}
