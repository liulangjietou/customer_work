package com.richard.fyoung.customeradmin.aiconfig.channel.publish;

import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.config.ConfigService;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customeradmin.aiconfig.agent.entity.AiAgent;
import com.richard.fyoung.customeradmin.aiconfig.agent.mapper.AiAgentBackupModelMapper;
import com.richard.fyoung.customeradmin.aiconfig.agent.mapper.AiAgentMapper;
import com.richard.fyoung.customeradmin.aiconfig.agent.mapper.AiAgentMcpMapper;
import com.richard.fyoung.customeradmin.aiconfig.channel.RuntimePublishProperties;
import com.richard.fyoung.customeradmin.aiconfig.channel.entity.AiChannelBinding;
import com.richard.fyoung.customeradmin.aiconfig.channel.mapper.AiChannelBindingMapper;
import com.richard.fyoung.customeradmin.aiconfig.channel.publish.entity.RuntimePublishTask;
import com.richard.fyoung.customeradmin.aiconfig.channel.publish.mapper.RuntimeConfigAckMapper;
import com.richard.fyoung.customeradmin.aiconfig.channel.publish.mapper.RuntimePublishTaskMapper;
import com.richard.fyoung.customeradmin.aiconfig.channel.publish.service.RuntimePublishTaskService;
import com.richard.fyoung.customeradmin.aiconfig.mcp.mapper.AiMcpMapper;
import com.richard.fyoung.customeradmin.aiconfig.model.dto.ModelTestResult;
import com.richard.fyoung.customeradmin.aiconfig.model.entity.AiModelConfig;
import com.richard.fyoung.customeradmin.aiconfig.model.runtime.AdminModelFactory;
import com.richard.fyoung.customeradmin.aiconfig.model.service.ModelConfigAccess;
import com.richard.fyoung.customeradmin.common.constant.ConnectivityTestStatus;
import com.richard.fyoung.customeradmin.common.crypto.AesGcmCryptoUtil;
import com.richard.fyoung.customeradmin.common.exception.GlobalExceptionHandler;
import com.richard.fyoung.customeradmin.openapi.OpenApiWebConfig;
import com.richard.fyoung.customeradmin.openapi.RuntimeConfigAckAuthInterceptor;
import com.richard.fyoung.customeradmin.openapi.controller.RuntimeConfigAckController;
import com.richard.fyoung.customeradmin.tenant.AdminTenantProperties;
import com.richard.fyoung.customerwork.core.constant.OpenApiProtocol;
import com.richard.fyoung.customerwork.core.service.CustomerServiceService;
import com.richard.fyoung.customerwork.data.outbox.InMemoryOutboxStore;
import com.richard.fyoung.customerwork.data.outbox.OutboxService;
import com.richard.fyoung.customerwork.data.outbox.OutboxStatus;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkRuntimeConfig;
import com.richard.fyoung.customerwork.infra.config.ModelConfig;
import com.richard.fyoung.customerwork.infra.config.MutableDelegatingModel;
import com.richard.fyoung.customerwork.infra.config.NacosPromptService;
import com.richard.fyoung.customerwork.infra.config.NacosRuntimeConfigService;
import com.richard.fyoung.customerwork.infra.config.RuntimeConfigAckOutboxHandler;
import com.richard.fyoung.customerwork.infra.config.RuntimeConfigApplier;
import com.richard.fyoung.customerwork.infra.config.RuntimeConfigContentHasher;
import com.richard.fyoung.customerwork.infra.config.properties.NacosProperties;
import com.richard.fyoung.customerwork.infra.config.properties.OutboxProperties;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.richard.fyoung.customerwork.safety.tenant.TenantInterceptors;
import com.sun.net.httpserver.HttpServer;
import io.agentscope.core.model.Model;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.session.SqlSessionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.sql.DriverManager;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 运行时配置「发布 → 多实例应用 → ACK → 回滚」端到端演练：真实 Nacos、真实 MySQL 状态机、真实 HTTP 回执。
 *
 * <p>每个客服实例拥有独立的 Nacos 长连接、配置对象、模型链与 Outbox，等价于同一租户下的多个 Pod；
 * 与 K8s 的差异只在它们跑在同一个 JVM 里，不覆盖容器网络与滚动发布。Nacos 或 MySQL 不可达时自动跳过。</p>
 */
class RuntimePublishNacosDrillTest {

    private static final String NACOS_HOST = System.getenv().getOrDefault("NACOS_HOST", "localhost");
    private static final int NACOS_PORT = 8848;
    private static final String MYSQL_HOST = System.getenv().getOrDefault("MYSQL_HOST", "localhost");
    private static final int MYSQL_PORT = Integer.parseInt(System.getenv().getOrDefault("MYSQL_PORT", "3306"));
    private static final String MYSQL_USER = System.getenv().getOrDefault("ADMIN_MYSQL_USERNAME", "root");
    private static final String MYSQL_PASSWORD = System.getenv().getOrDefault("ADMIN_MYSQL_PASSWORD", "root");

    private static final String GROUP = "DEFAULT_GROUP";
    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final String AES_KEY = "0123456789abcdef0123456789abcdef";
    private static final String OTHER_AES_KEY = "fedcba9876543210fedcba9876543210";
    private static final String SIGNING_KEY_ID = "drill-key";
    private static final String SIGNING_SECRET = "drill-signing-secret-0123456789abcdef";
    private static final long AGENT_ID = 1L;
    private static final long MODEL_ID = 100L;
    private static final long WAIT_MS = 15_000L;

    private static String database;
    private static PooledDataSource dataSource;
    private static AnnotationConfigApplicationContext context;
    private static ConfigService nacos;

    private final ObjectMapper json = new ObjectMapper();
    private final List<CustomerInstance> instances = new ArrayList<>();
    private final AiAgent agent = new AiAgent();
    private String baseDataId;
    private JdbcTemplate jdbc;
    private RuntimePublishTaskService taskService;
    private RuntimePublishTaskService staleTaskService;
    private CustomerWorkConfigPublisher publisher;
    private RuntimePublishWorker worker;
    private HttpServer ackServer;

    @Configuration
    @EnableTransactionManagement(proxyTargetClass = true)
    static class PersistenceConfig {

        @Bean
        PlatformTransactionManager transactionManager(DataSource source) {
            return new DataSourceTransactionManager(source);
        }

        @Bean
        SqlSessionTemplate sqlSessionTemplate(DataSource source) throws Exception {
            MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
            interceptor.addInnerInterceptor(TenantInterceptors.build("tenant_id", List.of()));
            MybatisSqlSessionFactoryBean bean = new MybatisSqlSessionFactoryBean();
            bean.setDataSource(source);
            bean.setPlugins(new Interceptor[] {interceptor});
            bean.setMapperLocations(new ClassPathResource("mapper/RuntimePublishTaskMapper.xml"),
                new ClassPathResource("mapper/RuntimeConfigAckMapper.xml"));
            SqlSessionFactory factory = bean.getObject();
            for (Class<?> mapper : List.of(RuntimePublishTaskMapper.class, RuntimeConfigAckMapper.class)) {
                if (!factory.getConfiguration().hasMapper(mapper)) {
                    factory.getConfiguration().addMapper(mapper);
                }
            }
            return new SqlSessionTemplate(factory);
        }

        @Bean
        RuntimePublishProperties runtimePublishProperties() {
            return publishProperties(60_000L);
        }

        @Bean
        RuntimePublishTaskService taskService(SqlSessionTemplate template, RuntimePublishProperties properties) {
            return service(template, properties);
        }

        /** 租约极短的另一个 Worker，用来模拟卡顿后又醒来的旧 Pod。 */
        @Bean
        RuntimePublishTaskService staleTaskService(SqlSessionTemplate template) {
            return service(template, publishProperties(1L));
        }

        private static RuntimePublishTaskService service(SqlSessionTemplate template,
                                                         RuntimePublishProperties properties) {
            AdminTenantProperties tenant = new AdminTenantProperties();
            tenant.setEnabled(true);
            return new RuntimePublishTaskService(template.getMapper(RuntimePublishTaskMapper.class),
                template.getMapper(RuntimeConfigAckMapper.class), properties, tenant);
        }
    }

    @BeforeAll
    static void prepareInfrastructure() throws Exception {
        assumeTrue(reachable(NACOS_HOST, NACOS_PORT), "Nacos 不可达，跳过发布演练");
        assumeTrue(reachable(MYSQL_HOST, MYSQL_PORT), "MySQL 不可达，跳过发布演练");
        database = "runtime_drill_" + UUID.randomUUID().toString().replace("-", "");
        execute("CREATE DATABASE `" + database + "`");
        dataSource = new PooledDataSource("com.mysql.cj.jdbc.Driver", jdbcUrl(database), MYSQL_USER, MYSQL_PASSWORD);
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration")
            .placeholderReplacement(false).load().migrate();
        context = new AnnotationConfigApplicationContext();
        context.registerBean(DataSource.class, () -> dataSource);
        context.register(PersistenceConfig.class);
        context.refresh();
        Properties properties = new Properties();
        properties.put(PropertyKeyConst.SERVER_ADDR, NACOS_HOST + ":" + NACOS_PORT);
        properties.put(PropertyKeyConst.USERNAME, "nacos");
        properties.put(PropertyKeyConst.PASSWORD, "nacos");
        nacos = NacosFactory.createConfigService(properties);
    }

    @AfterAll
    static void releaseInfrastructure() throws Exception {
        if (nacos != null) {
            nacos.shutDown();
        }
        if (context != null) {
            context.close();
        }
        if (dataSource != null) {
            dataSource.forceCloseAll();
        }
        if (database != null) {
            execute("DROP DATABASE IF EXISTS `" + database + "`");
        }
    }

    @BeforeEach
    void assemble() throws Exception {
        baseDataId = "customer-work-drill-" + UUID.randomUUID();
        jdbc = new JdbcTemplate(dataSource);
        RuntimePublishProperties properties = context.getBean(RuntimePublishProperties.class);
        properties.getNacos().setDataId(baseDataId);
        taskService = context.getBean("taskService", RuntimePublishTaskService.class);
        staleTaskService = context.getBean("staleTaskService", RuntimePublishTaskService.class);
        publisher = publisher(properties);
        worker = new RuntimePublishWorker(properties, taskService, publisher);
        ackServer = ackServer(properties);
    }

    @AfterEach
    void cleanUp() throws Exception {
        TenantContext.clear();
        instances.forEach(CustomerInstance::stop);
        ackServer.stop(0);
        jdbc.update("DELETE FROM ai_runtime_publish_task");
        jdbc.update("DELETE FROM ai_runtime_config_ack");
        nacos.removeConfig(dataId(TENANT_A), GROUP);
        nacos.removeConfig(dataId(TENANT_B), GROUP);
    }

    @Test
    void publishAndRollback_shouldReachEveryInstanceAndConvergeToApplied() throws Exception {
        CustomerInstance first = start(TENANT_A, "pod-a1", AES_KEY);
        CustomerInstance second = start(TENANT_A, "pod-a2", AES_KEY);

        agent.setSystemPrompt("第一版提示词");
        agent.setTemperature(0.1);
        agent.setModelRetryAttempts(2);
        String firstTask = publish(TENANT_A);
        awaitPrompt("第一版提示词", first, second);
        first.deliverAcks();
        assertEquals("PARTIAL", status(firstTask), "只有一个实例确认时不能算整体完成");
        second.deliverAcks();
        assertEquals("APPLIED", status(firstTask));
        for (CustomerInstance instance : List.of(first, second)) {
            assertEquals("sk-live", instance.properties.getModel().getApiKey(), "密文应由实例自行解密");
            assertEquals(0.1, instance.properties.getModel().getTemperature());
            assertTrue(instance.properties.getModel().getRetry().isEnabled());
        }

        agent.setSystemPrompt("第二版提示词");
        agent.setTemperature(0.8);
        String secondTask = publish(TENANT_A);
        awaitPrompt("第二版提示词", first, second);
        first.deliverAcks();
        second.deliverAcks();
        assertEquals("APPLIED", status(secondTask));

        String rollbackTask = rollback("{\"systemPrompt\":\"第一版提示词\",\"maxIters\":3}");
        awaitPrompt("第一版提示词", first, second);
        first.deliverAcks();
        second.deliverAcks();
        assertEquals("APPLIED", status(rollbackTask));
        assertEquals(3, first.properties.getAgent().getMaxIters());
        assertEquals(0.8, first.properties.getModel().getTemperature(), "安全回滚不改采样参数，取当前权威值");
        assertEquals(first.service.activeRevision(), second.service.activeRevision());
        assertEquals(revision(rollbackTask), first.service.activeRevision());
    }

    @Test
    void faultyInstance_shouldKeepOldConfigBlockCompletionAndRecoverAfterRestart() throws Exception {
        CustomerInstance healthy = start(TENANT_A, "pod-a1", AES_KEY);
        CustomerInstance wrongKey = start(TENANT_A, "pod-a2", OTHER_AES_KEY);

        agent.setSystemPrompt("需要全部实例生效");
        String task = publish(TENANT_A);
        awaitPrompt("需要全部实例生效", healthy);
        await(() -> wrongKey.outboxStore.count(OutboxStatus.PENDING) == 1);
        healthy.deliverAcks();
        wrongKey.deliverAcks();
        assertEquals("PARTIAL", status(task), "密钥不一致的实例必须让发布停在部分成功");
        assertTrue(wrongKey.prompt().isEmpty(), "解密失败不能应用任何一部分配置");
        assertEquals("REJECTED", ackStatus(task, "pod-a2"));

        wrongKey.stop();
        CustomerInstance repaired = start(TENANT_A, "pod-a2", AES_KEY);
        awaitPrompt("需要全部实例生效", repaired);
        repaired.deliverAcks();
        assertEquals("APPLIED", status(task), "实例修复重启后应自动拉取并补齐确认");
    }

    @Test
    void staleWorker_shouldNotOverwriteNewerPublishAfterLosingLease() throws Exception {
        CustomerInstance instance = start(TENANT_A, "pod-a1", AES_KEY);
        agent.setSystemPrompt("旧 Worker 读到的配置");
        String task = TenantContext.callWith(TENANT_A, () -> taskService.enqueueAgent(AGENT_ID));
        RuntimePublishTask stale = staleTaskService.claimDue().get(0);
        CustomerWorkConfigPublisher.PreparedRuntimeConfig stalePayload =
            TenantContext.callWith(TENANT_A, () -> publisher.prepareTask(stale));
        Thread.sleep(20);

        agent.setSystemPrompt("新 Worker 发布的配置");
        worker.dispatchSafely();
        awaitPrompt("新 Worker 发布的配置", instance);
        String published = nacos.getConfig(dataId(TENANT_A), GROUP, 3000);

        assertThrows(RuntimePublishLeaseLostException.class, () -> TenantContext.runWith(TENANT_A,
            () -> staleTaskService.publishWithFencing(stale, () -> publisher.publishPrepared(stale, stalePayload))));
        assertEquals(published, nacos.getConfig(dataId(TENANT_A), GROUP, 3000));
        assertEquals("PUBLISHED", status(task));
    }

    @Test
    void otherTenantInstance_shouldNeitherReceiveNorAcknowledgeForeignPublish() throws Exception {
        CustomerInstance own = start(TENANT_A, "pod-a1", AES_KEY);
        CustomerInstance foreign = start(TENANT_B, "pod-b1", AES_KEY);
        agent.setSystemPrompt("仅租户 A 可见");
        String task = publish(TENANT_A);
        awaitPrompt("仅租户 A 可见", own);
        assertTrue(foreign.prompt().isEmpty());
        assertEquals("", foreign.service.activeRevision());

        // 即使实例 B 得知了修订号，用自己的凭据也确认不了租户 A 的发布
        foreign.outbox.publish(RuntimeConfigAckOutboxHandler.TYPE, revision(task), json.writeValueAsString(
            new com.richard.fyoung.customerwork.infra.config.RuntimeConfigAck(revision(task),
                own.service.activeContentHash(), "pod-b1", "APPLIED", null, System.currentTimeMillis())));
        assertEquals(0, foreign.outbox.dispatchDue());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_runtime_config_ack", Integer.class));
        assertEquals("PUBLISHED", status(task));
    }

    /** Nacos 写权限外泄的场景：内容与摘要自洽，但没有后台签名。 */
    @Test
    void tamperedPayload_shouldBeRejectedByRunningInstance() throws Exception {
        CustomerInstance instance = start(TENANT_A, "pod-a1", AES_KEY);
        agent.setSystemPrompt("可信配置");
        publish(TENANT_A);
        awaitPrompt("可信配置", instance);
        instance.deliverAcks();

        CustomerWorkRuntimeConfig forged = json.readValue(
            nacos.getConfig(dataId(TENANT_A), GROUP, 3000), CustomerWorkRuntimeConfig.class);
        String trustedRevision = instance.service.activeRevision();
        forged.setSystemPrompt("被篡改的配置");
        forged.setRevision("forged-revision");
        forged.setContentHash(RuntimeConfigContentHasher.compute(forged, json));
        assertTrue(nacos.publishConfig(dataId(TENANT_A), GROUP, json.writeValueAsString(forged)));

        await(() -> instance.outboxStore.count(OutboxStatus.PENDING) == 1);
        assertEquals("可信配置", instance.prompt());
        assertEquals(trustedRevision, instance.service.activeRevision());
    }

    private String publish(String tenant) {
        String task = TenantContext.callWith(tenant, () -> taskService.enqueueAgent(AGENT_ID));
        worker.dispatchSafely();
        assertEquals("PUBLISHED", status(task));
        return task;
    }

    private String rollback(String patch) {
        String task = taskService.enqueueSafe(new RuntimePublishTaskService.SafePublishCommand(
            UUID.randomUUID().toString(), RuntimePublishIntent.SAFE_ROLLBACK, 1L, "a".repeat(64), patch, 1,
            "drill", null, List.of(new RuntimePublishTaskService.SafePublishTarget(TENANT_A, AGENT_ID)))).get(0).getId();
        worker.dispatchSafely();
        assertEquals("PUBLISHED", status(task));
        return task;
    }

    private String status(String taskId) {
        return jdbc.queryForObject("SELECT status FROM ai_runtime_publish_task WHERE id = ?", String.class, taskId);
    }

    private String revision(String taskId) {
        return jdbc.queryForObject("SELECT revision FROM ai_runtime_publish_task WHERE id = ?", String.class, taskId);
    }

    private String ackStatus(String taskId, String instanceId) {
        return jdbc.queryForObject("SELECT status FROM ai_runtime_config_ack WHERE revision = ? AND instance_id = ?",
            String.class, revision(taskId), instanceId);
    }

    private String dataId(String tenant) {
        return baseDataId + "-tenant-" + tenant;
    }

    private CustomerInstance start(String tenant, String instanceId, String aesKey) {
        CustomerInstance instance = new CustomerInstance(tenant, instanceId, aesKey);
        instances.add(instance);
        instance.service.start();
        return instance;
    }

    private void awaitPrompt(String expected, CustomerInstance... targets) throws Exception {
        for (CustomerInstance target : targets) {
            await(() -> expected.equals(target.prompt()));
        }
    }

    private static void await(Callable<Boolean> condition) throws Exception {
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (!condition.call()) {
            assertTrue(System.currentTimeMillis() < deadline, "等待实例处理配置超时");
            Thread.sleep(50);
        }
    }

    private static RuntimePublishProperties publishProperties(long leaseMs) {
        RuntimePublishProperties properties = new RuntimePublishProperties();
        properties.setLeaseMs(leaseMs);
        properties.getNacos().setEnabled(true);
        properties.getNacos().setServerAddr(NACOS_HOST + ":" + NACOS_PORT);
        properties.getNacos().setUsername("nacos");
        properties.getNacos().setPassword("nacos");
        properties.getSigning().setEnabled(true);
        properties.getSigning().setKeyId(SIGNING_KEY_ID);
        properties.getSigning().setSecret(SIGNING_SECRET);
        properties.setAckIdentities(List.of(TENANT_A + "|pod-a1|token-pod-a1", TENANT_A + "|pod-a2|token-pod-a2",
            TENANT_B + "|pod-b1|token-pod-b1"));
        return properties;
    }

    /** 业务表用桩替代，发布状态机、加解密、签名与 Nacos 写入全部走真实实现。 */
    private CustomerWorkConfigPublisher publisher(RuntimePublishProperties properties) {
        AesGcmCryptoUtil crypto = new AesGcmCryptoUtil(AES_KEY);
        agent.setId(AGENT_ID);
        agent.setAgentCode("cs-bot");
        agent.setModelId(MODEL_ID);
        agent.setMaxIters(8);
        AiModelConfig model = new AiModelConfig();
        model.setId(MODEL_ID);
        model.setProvider("openai");
        model.setModel("gpt-drill");
        // 公网字面地址：建模要过出网策略，但演练不发起推理请求，也不依赖 DNS
        model.setBaseUrl("https://93.184.216.34/v1");
        model.setApiKey(crypto.encrypt("sk-live"));
        AiChannelBinding binding = new AiChannelBinding();
        binding.setAgentId(AGENT_ID);
        binding.setChannelCode("webchat");
        binding.setStatus(1);
        AiChannelBindingMapper bindings = mock(AiChannelBindingMapper.class);
        when(bindings.selectList(any())).thenReturn(List.of(binding));
        AiAgentMapper agents = mock(AiAgentMapper.class);
        when(agents.selectById(AGENT_ID)).thenReturn(agent);
        ModelConfigAccess models = mock(ModelConfigAccess.class);
        when(models.findVisibleById(MODEL_ID)).thenReturn(model);
        AdminModelFactory modelFactory = mock(AdminModelFactory.class);
        when(modelFactory.testConnectivity(any(), any(), any(), any()))
            .thenReturn(new ModelTestResult(ConnectivityTestStatus.SUCCESS, LocalDateTime.now(), "ok"));
        return new CustomerWorkConfigPublisher(bindings, agents, models, mock(AiAgentBackupModelMapper.class),
            mock(AiAgentMcpMapper.class), mock(AiMcpMapper.class), crypto, modelFactory, properties, true);
    }

    /** 用真实端口承接客服端回执，再交给真实拦截器、控制器与全局异常处理。 */
    private HttpServer ackServer(RuntimePublishProperties properties) throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new RuntimeConfigAckController(taskService))
            .setControllerAdvice(new GlobalExceptionHandler())
            .addInterceptors(new RuntimeConfigAckAuthInterceptor(properties)).build();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext(OpenApiWebConfig.RUNTIME_CONFIG_ACK_PATH, exchange -> {
            int status = 500;
            try {
                status = mvc.perform(post(OpenApiWebConfig.RUNTIME_CONFIG_ACK_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(OpenApiProtocol.RUNTIME_CONFIG_ACK_TOKEN_HEADER, exchange.getRequestHeaders()
                        .getFirst(OpenApiProtocol.RUNTIME_CONFIG_ACK_TOKEN_HEADER))
                    .content(exchange.getRequestBody().readAllBytes())).andReturn().getResponse().getStatus();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            } finally {
                exchange.sendResponseHeaders(status, -1);
                exchange.close();
            }
        });
        server.start();
        return server;
    }

    private static boolean reachable(String host, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 500);
            return true;
        } catch (Exception unavailable) {
            return false;
        }
    }

    private static void execute(String sql) throws Exception {
        try (var connection = DriverManager.getConnection(jdbcUrl(""), MYSQL_USER, MYSQL_PASSWORD);
             var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static String jdbcUrl(String name) {
        return "jdbc:mysql://" + MYSQL_HOST + ":" + MYSQL_PORT + "/" + name
            + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8";
    }

    /** 一个客服端实例：除业务会话服务外都是生产实现。 */
    private final class CustomerInstance {
        private final CustomerWorkProperties properties = new CustomerWorkProperties();
        private final InMemoryOutboxStore outboxStore = new InMemoryOutboxStore();
        private final NacosPromptService promptService = new NacosPromptService(properties);
        private final OutboxService outbox;
        private final NacosRuntimeConfigService service;

        @SuppressWarnings("unchecked")
        private CustomerInstance(String tenant, String instanceId, String aesKey) {
            NacosProperties config = properties.getNacos();
            config.setRuntimeConfigEnabled(true);
            config.setServerAddr(NACOS_HOST + ":" + NACOS_PORT);
            config.setUsername("nacos");
            config.setPassword("nacos");
            config.setGroup(GROUP);
            config.setRuntimeConfigDataId(baseDataId);
            config.setTenantCode(tenant);
            config.setConfigAesKey(aesKey);
            config.setRuntimeConfigSignatureRequired(true);
            config.setRuntimeConfigSigningKeyId(SIGNING_KEY_ID);
            config.setRuntimeConfigSigningSecret(SIGNING_SECRET);
            config.setRuntimeConfigInstanceId(instanceId);
            config.setRuntimeConfigAckToken("token-" + instanceId);
            config.setRuntimeConfigAckUrl("http://127.0.0.1:" + ackServer.getAddress().getPort()
                + OpenApiWebConfig.RUNTIME_CONFIG_ACK_PATH);
            outbox = new OutboxService(outboxStore, new OutboxProperties(),
                List.of(new RuntimeConfigAckOutboxHandler(properties)));
            RuntimeConfigApplier applier = new RuntimeConfigApplier(properties, new ModelConfig(),
                new MutableDelegatingModel(mock(Model.class)), promptService, mock(CustomerServiceService.class));
            ObjectProvider<OutboxService> outboxProvider = mock(ObjectProvider.class);
            when(outboxProvider.getIfAvailable()).thenReturn(outbox);
            service = new NacosRuntimeConfigService(properties, applier, outboxProvider, null);
        }

        private String prompt() {
            return promptService.currentPrompt().orElse("");
        }

        /** 应用配置与写回执之间有极短间隔，先等回执入箱再投递。 */
        private void deliverAcks() throws Exception {
            await(() -> outboxStore.count(OutboxStatus.PENDING) > 0);
            assertFalse(outbox.dispatchDue() == 0, "回执应投递成功");
        }

        private void stop() {
            service.destroy();
        }
    }
}
