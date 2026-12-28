package com.richard.fyoung.customeradmin.sftp.connection;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.richard.fyoung.customeradmin.common.crypto.AesGcmCryptoUtil;
import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.exception.GlobalExceptionHandler;
import com.richard.fyoung.customeradmin.common.log.SensitiveDataMasker;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customeradmin.config.MybatisPlusConfig;
import com.richard.fyoung.customeradmin.datascope.DataScopeProperties;
import com.richard.fyoung.customeradmin.sftp.connection.mapper.SftpAuthorizationMapper;
import com.richard.fyoung.customeradmin.sftp.connection.mapper.SftpConnectionMapper;
import com.richard.fyoung.customeradmin.system.role.service.UserRoleResolver;
import com.richard.fyoung.customeradmin.tenant.AdminTenantProperties;
import com.richard.fyoung.customeradmin.tenant.CrossTenantAuthority;
import com.richard.fyoung.customertools.sftp.SftpClient;
import com.richard.fyoung.customertools.sftp.SftpFailure;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.apache.sshd.server.SshServer;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.security.KeyPairGenerator;
import java.sql.DriverManager;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.richard.fyoung.customeradmin.sftp.connection.SftpConnectionTest.FINGERPRINT;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpConnectionTest.HOST;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpConnectionTest.draft;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.EDIT;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.READ;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/** 临时空库上跑全部真实迁移及租户插件，只连接临时回环 SSH 服务。 */
class SftpPersistenceIntegrationTest {
    private static final String HOSTNAME = System.getenv().getOrDefault("MYSQL_HOST", "127.0.0.1");
    private static final String PORT = System.getenv().getOrDefault("MYSQL_PORT", "3306");
    private static final String USER = System.getenv().getOrDefault("ADMIN_MYSQL_USERNAME", "root");
    private static final String PASSWORD = System.getenv().getOrDefault("ADMIN_MYSQL_PASSWORD", "root");
    private static String database;
    private static JdbcTemplate jdbc;
    private static SftpConnectionService service;

    @BeforeAll
    static void init() throws Exception {
        String candidate = "sftp_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(url(""), USER, PASSWORD);
             var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + candidate);
            database = candidate;
        }
        var source = new DriverManagerDataSource(url(database), USER, PASSWORD);
        jdbc = new JdbcTemplate(source);
        Flyway.configure().dataSource(source).locations("classpath:db/migration")
            .placeholderReplacement(false).load().migrate();
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(SftpAuthorizationMapper.class);
        var tenant = new AdminTenantProperties();
        tenant.setEnabled(true);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setMapperLocations(new ClassPathResource("mapper/SftpConnectionMapper.xml"));
        factory.setPlugins(new MybatisPlusConfig().mybatisPlusInterceptor(tenant, new DataScopeProperties()));
        var session = new SqlSessionTemplate(factory.getObject());
        var mapper = session.getMapper(SftpConnectionMapper.class);
        var acl = new SftpAcl(mapper, session.getMapper(SftpAuthorizationMapper.class), mock(UserRoleResolver.class));
        service = new SftpConnectionService(mapper, acl, new AesGcmCryptoUtil("test-sftp-key-16"),
            mock(CrossTenantAuthority.class), new SftpClient(Set.of()));
    }

    @AfterEach
    void reset() {
        TenantContext.clear();
    }

    @AfterAll
    static void dropOwnedDatabase() throws Exception {
        if (database != null) {
            try (var connection = DriverManager.getConnection(url(""), USER, PASSWORD);
                 var statement = connection.createStatement()) {
                statement.execute("DROP DATABASE " + database);
            }
        }
    }

    @Test
    void credentialsLocationsAndHistoryRemainScopedAcrossTenantAndUserChanges() {
        try (var actor = mockStatic(StpUtil.class)) {
            actor.when(StpUtil::getLoginIdAsLong).thenReturn(7L);
            TenantContext.set("SftpFixture");
            long id = service.save(null, draft(HOST, FINGERPRINT, "fixture-password", null, null)).id();
            assertNotEquals("fixture-password", jdbc.queryForObject(
                "SELECT password_cipher FROM tool_sftp_connection WHERE id=?", String.class, id));
            service.save(id, draft(HOST, FINGERPRINT, "", null, null));
            assertEquals("fixture-password", service.require(id, READ).password());
            service.save(id, draft(HOST, FINGERPRINT, null, "fixture-private-key", "fixture-phrase"));
            assertNull(jdbc.queryForObject("SELECT password_cipher FROM tool_sftp_connection WHERE id=?", String.class, id));
            assertEquals("fixture-private-key", service.require(id, EDIT).privateKey());
            service.bookmark(id, "/对账");
            service.recent(id, "/对账");
            service.recent(id, "/对账");
            assertEquals(1, service.locations().recent().size());
            var bookmark = service.locations().bookmarks().get(0);
            assertEquals("/对账", bookmark.path());
            assertEquals("UPDATE_CONNECTION", service.logs(id).get(0).action());

            TenantContext.set("sftpfixture");
            assertEquals(List.of(), service.list());
            assertThrows(BizException.class, () -> service.require(id, READ));
            TenantContext.set("SftpFixture");
            actor.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertThrows(BizException.class, () -> service.require(id, READ));
            assertTrue(service.locations().bookmarks().isEmpty());
            service.unbookmark(bookmark.id());

            actor.when(StpUtil::getLoginIdAsLong).thenReturn(7L);
            assertEquals(List.of(bookmark), service.locations().bookmarks());
            service.unbookmark(bookmark.id());
            assertTrue(service.locations().bookmarks().isEmpty());
            service.delete(id);
            assertThrows(BizException.class, () -> service.require(id, READ));
        }
    }

    @Test
    void grantsAreReadFromCurrentTenantAndRevocationTakesEffectImmediately() {
        try (var actor = mockStatic(StpUtil.class)) {
            actor.when(StpUtil::getLoginIdAsLong).thenReturn(7L);
            TenantContext.set(TenantContext.DEFAULT);
            long id = service.save(null, draft(HOST, FINGERPRINT, "fixture-password", null, null)).id();
            service.share(id, List.of(new SftpGrant(SftpGrant.Type.USER, 1L, Set.of(READ))));
            actor.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertEquals("fixture-password", service.require(id, READ).password());
            assertFalse(service.list().get(0).owner());
            assertTrue(service.list().get(0).grants().isEmpty());
            assertThrows(BizException.class, () -> service.require(id, EDIT));
            assertThrows(BizException.class, () -> service.share(id, List.of()));
            assertThrows(BizException.class, () -> service.delete(id));
            actor.when(StpUtil::getLoginIdAsLong).thenReturn(7L);
            service.share(id, List.of());
            actor.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertTrue(service.list().isEmpty());
            assertThrows(BizException.class, () -> service.require(id, READ));
        }
    }

    @Test
    void allowlistRequiresControlPlaneAndKeepsAddressesOutOfAuditLogs() {
        var authority = mock(CrossTenantAuthority.class);
        doThrow(new BizException(ResultCode.TENANT_VIEW_FORBIDDEN)).when(authority).requireCurrentUserAuthority();
        var viewer = new SftpAllowlistService(jdbc, authority);
        var update = new SftpAllowlistService.Update(true, List.of("files.example.test"), 0L);
        assertThrows(BizException.class, viewer::settings);
        assertThrows(BizException.class, () -> viewer.save(update));
        var audit = new SensitiveDataMasker().maskToJson(update);
        assertTrue(audit.contains("enabled"));
        assertFalse(audit.contains("files.example.test"));
        var editor = new SftpAllowlistService(jdbc, mock(CrossTenantAuthority.class));
        assertThrows(SftpFailure.class, () -> editor.save(new SftpAllowlistService.Update(true, List.of("*"), 0L)));
        assertEquals(new SftpAllowlistService.Settings(false, List.of(), 0L), editor.settings());
    }

    @Test
    void allowlistEditsTakeEffectOnOtherInstancesWithoutRestarting() throws Exception {
        var editor = new SftpAllowlistService(jdbc, mock(CrossTenantAuthority.class));
        var mvc = MockMvcBuilders.standaloneSetup(new SftpConnectionController(service, editor))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
        var authority = mock(CrossTenantAuthority.class);
        doThrow(new BizException(ResultCode.TENANT_VIEW_FORBIDDEN)).when(authority).requireCurrentUserAuthority();
        var otherInstance = new SftpAllowlistService(jdbc, authority);
        var client = new SftpConfiguration().sftpClient(otherInstance);
        String endpoint = "/api/sftp/allowlist";
        String host = "127.0.0.1";
        try (var actor = mockStatic(StpUtil.class); var server = SshServer.setUpDefaultServer()) {
            actor.when(StpUtil::getLoginIdAsLong).thenReturn(7L);
            var key = KeyPairGenerator.getInstance("RSA").generateKeyPair();
            server.setHost(host);
            server.setPort(0);
            server.setKeyPairProvider(KeyPairProvider.wrap(key));
            server.start();
            String fingerprint = KeyUtils.getFingerPrint(key.getPublic());
            mvc.perform(get(endpoint).accept("application/json"))
                .andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.hosts").isEmpty())
                .andExpect(jsonPath("$.data.revision").value(0));
            assertEquals(fingerprint, client.fingerprint(host, server.getPort(), 5000));

            mvc.perform(put(endpoint).accept("application/json").contentType("application/json").content("""
                    {"enabled":true,"hosts":[" Files.Example.test ","files.example.test"],"revision":0}
                    """))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.hosts.length()").value(1))
                .andExpect(jsonPath("$.data.hosts[0]").value("files.example.test"))
                .andExpect(jsonPath("$.data.revision").value(1));
            assertTrue(assertThrows(SftpFailure.class,
                () -> client.fingerprint(host, server.getPort(), 5000)).getMessage().contains("白名单"));
            assertEquals(7L, jdbc.queryForObject("SELECT updated_by FROM tool_sftp_allowlist WHERE id=1", Long.class));

            var change = new SftpAllowlistService.Update(true, List.of(host), 1L);
            assertEquals(2L, editor.save(change).revision());
            assertEquals(fingerprint, client.fingerprint(host, server.getPort(), 5000));
            assertEquals(ResultCode.CONFIG_EDIT_CONFLICT, assertThrows(BizException.class,
                () -> editor.save(change)).getResultCode());

            mvc.perform(put(endpoint).accept("application/json").contentType("application/json")
                    .content("{\"hosts\":[],\"revision\":2}"))
                .andExpect(jsonPath("$.code").value(ResultCode.PARAM_INVALID.getCode()));
            editor.save(new SftpAllowlistService.Update(true, List.of(), 2L));
            assertThrows(SftpFailure.class, () -> client.fingerprint(host, server.getPort(), 5000));
            editor.save(new SftpAllowlistService.Update(false, List.of("files.example.test"), 3L));
            assertEquals(List.of("files.example.test"), editor.settings().hosts());
            assertEquals(fingerprint, client.fingerprint(host, server.getPort(), 5000));

            // 配置丢失时不能回退到关闭状态并继续向目标发起连接。
            jdbc.update("DELETE FROM tool_sftp_allowlist WHERE id=1");
            assertThrows(EmptyResultDataAccessException.class, () -> client.fingerprint(host, server.getPort(), 5000));
        } finally {
            jdbc.update("REPLACE INTO tool_sftp_allowlist (id, hosts) VALUES (1, '')");
        }
    }

    private static String url(String schema) {
        return "jdbc:mysql://" + HOSTNAME + ":" + PORT + "/" + schema
            + "?characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true";
    }
}
