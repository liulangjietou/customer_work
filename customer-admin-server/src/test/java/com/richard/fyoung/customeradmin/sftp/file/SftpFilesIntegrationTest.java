package com.richard.fyoung.customeradmin.sftp.file;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.richard.fyoung.customeradmin.sftp.connection.SftpConnectionService;
import com.richard.fyoung.customeradmin.sftp.connection.SftpPermission;
import com.richard.fyoung.customertools.sftp.SftpClient;
import com.richard.fyoung.customertools.sftp.SftpConfig;
import com.richard.fyoung.customertools.sftp.SftpFailure;
import com.richard.fyoung.customerwork.data.attachment.AttachmentProperties;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import io.minio.RemoveBucketArgs;
import io.minio.RemoveObjectArgs;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory;
import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 回环服务器、MySQL 临时库、一次性 MinIO 桶。只替换登录上下文和已通过授权的连接。 */
class SftpFilesIntegrationTest {
    private static final String HOST = "127.0.0.1";
    private static final String PATH = "/repayment.csv";
    private final String bucket = "sftp-it-" + UUID.randomUUID();
    private SftpFileReader reader;
    private SftpOperations operations;
    private SftpUploads uploads;

    @EnableTransactionManagement
    static class Transactions {}

    @Test
    void remoteRoundTrip(@TempDir Path home, @TempDir Path destination) throws Exception {
        String schema = "sftp_files_" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:mysql://" + System.getenv().getOrDefault("MYSQL_HOST", HOST) + ":"
            + System.getenv().getOrDefault("MYSQL_PORT", "3306")
            + "/";
        String options = "?useSSL=false&allowPublicKeyRetrieval=true&connectTimeout=2500";
        String username = System.getenv().getOrDefault("ADMIN_MYSQL_USERNAME", "root");
        String dbPassword = System.getenv().getOrDefault("ADMIN_MYSQL_PASSWORD", "root");
        var admin = new JdbcTemplate(new DriverManagerDataSource(url + options, username, dbPassword));
        var source = new DriverManagerDataSource(url + schema + options, username, dbPassword);
        var properties = new AttachmentProperties();
        var minio = properties.getStorage().getMinio();
        minio.setEndpoint(System.getenv().getOrDefault("MINIO_ENDPOINT", "http://127.0.0.1:9000"));
        minio.setAccessKey(System.getenv().getOrDefault("MINIO_ACCESS_KEY", minio.getAccessKey()));
        minio.setSecretKey(System.getenv().getOrDefault("MINIO_SECRET_KEY", minio.getSecretKey()));
        minio.setBucket(bucket);
        var client = MinioClient.builder().endpoint(minio.getEndpoint())
            .credentials(minio.getAccessKey(), minio.getSecretKey()).build();
        admin.execute("CREATE DATABASE " + schema);
        try (var server = SshServer.setUpDefaultServer();
             var second = SshServer.setUpDefaultServer();
             var context = new AnnotationConfigApplicationContext();
             var user = mockStatic(StpUtil.class)) {
            TenantContext.set("sftp_it");
            user.when(StpUtil::getLoginIdAsLong).thenReturn(7L);
            var session = mock(SaSession.class);
            user.when(StpUtil::getTokenSession).thenReturn(session);
            when(session.getString("username")).thenReturn("tester");
            setup(context, new JdbcTemplate(source), new VersionStorage(properties),
                start(server, home), start(second, destination));
            editAndRestore(home);
            resumeAndCopy(home);
            transferBetweenServers(home, destination);
            editLargeFile(home);
        } finally {
            TenantContext.clear();
            admin.execute("DROP DATABASE " + schema);
            if (client.bucketExists(io.minio.BucketExistsArgs.builder().bucket(bucket).build())) {
                for (var object : client.listObjects(ListObjectsArgs.builder().bucket(bucket).recursive(true).build())) {
                    client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(object.get().objectName()).build());
                }
                client.removeBucket(RemoveBucketArgs.builder().bucket(bucket).build());
            }
        }
    }

    private SftpConfig start(SshServer server, Path root) throws Exception {
        var password = UUID.randomUUID().toString();
        var key = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        server.setHost(HOST);
        server.setPort(0);
        server.setKeyPairProvider(KeyPairProvider.wrap(key));
        server.setFileSystemFactory(new VirtualFileSystemFactory(root));
        server.setSubsystemFactories(List.of(new SftpSubsystemFactory.Builder().build()));
        server.setPasswordAuthenticator((u, secret, s) -> password.equals(secret));
        server.start();
        return new SftpConfig(HOST, server.getPort(), "user", password, null, null,
            KeyUtils.getFingerPrint(key.getPublic()), "/", 10000, 10000);
    }

    private void setup(AnnotationConfigApplicationContext context, JdbcTemplate jdbc, VersionStorage storage,
                       SftpConfig config, SftpConfig second) throws Exception {
        String ddl = new ClassPathResource("db/migration/V119__customer_tools_sftp.sql").getContentAsString(UTF_8);
        // 此处只需要文件模块的表，完整的迁移和权限种子由连接集成测试覆盖。
        for (String sql : ddl.substring(ddl.indexOf("CREATE TABLE")).split(";")) {
            if (!sql.isBlank()) {
                jdbc.execute(sql);
            }
        }
        jdbc.execute("INSERT INTO tool_sftp_connection (id,tenant_id,owner_id,name,host,port,username,login_mode,"
            + "fingerprint,root_path,connect_timeout_ms,read_timeout_ms,date_mode) VALUES "
            + "(1,'sftp_it',7,'test','localhost',22,'user','PASSWORD','test','/',5000,5000,'MODIFIED'),"
            + "(2,'sftp_it',7,'target','localhost',23,'user','PASSWORD','target','/',5000,5000,'MODIFIED')");
        var connections = mock(SftpConnectionService.class);
        when(connections.require(eq(1L), any(SftpPermission[].class))).thenReturn(config);
        when(connections.require(eq(2L), any(SftpPermission[].class))).thenReturn(second);
        var access = new SftpAccess(connections, new SftpClient(Set.of(HOST)));
        var manager = new DataSourceTransactionManager(jdbc.getDataSource());
        context.registerBean(JdbcTemplate.class, () -> jdbc);
        context.registerBean(DataSourceTransactionManager.class, () -> manager);
        context.registerBean(TransactionTemplate.class, () -> new TransactionTemplate(manager));
        context.registerBean(SftpAccess.class, () -> access);
        context.registerBean(VersionStorage.class, () -> storage);
        context.register(Transactions.class, FileHistory.class, VersionedFiles.class, SftpFileReader.class,
            SftpOperations.class, SftpUploads.class);
        context.refresh();
        reader = context.getBean(SftpFileReader.class);
        operations = context.getBean(SftpOperations.class);
        uploads = context.getBean(SftpUploads.class);
    }

    private void editAndRestore(Path home) throws Exception {
        Files.writeString(home.resolve("repayment.csv"), "001,一\r\n");
        var before = reader.preview(1, PATH, null, FilePreview.Options.FIRST);
        var save = new VersionedFiles.Save(1, PATH, "002,二\n", "UTF-8", before.revision(), "修正", null, null, null, null);
        assertThat(operations.save(save).text()).isEqualTo("002,二\r\n");
        assertThatThrownBy(() -> operations.save(save)).isInstanceOf(SftpFailure.class).hasMessageContaining("修改");
        var versions = reader.versions(1, PATH);
        assertThat(versions).extracting(FileHistory.Version::publishStatus).containsOnly("SAVED");
        assertThat(versions).extracting(FileHistory.Version::versionNo).containsExactly(2, 1);
        var original = versions.get(1);
        assertThat(reader.preview(1, PATH, original.id(), FilePreview.Options.FIRST).text()).isEqualTo(before.text());
        assertThatThrownBy(() -> reader.preview(1, "/other", original.id(), FilePreview.Options.FIRST))
            .isInstanceOf(SftpFailure.class);
        var response = new MockHttpServletResponse();
        reader.download(1, PATH, original.id(), new SftpFileReader.Range(1, 2L, original.sizeBytes(), null), false, response);
        assertThat(response.getContentAsByteArray()).isEqualTo("01".getBytes(UTF_8));
        operations.restore(new VersionedFiles.Restore(1, PATH, original.id(), ""));
        assertThat(Files.readString(home.resolve("repayment.csv"))).isEqualTo(before.text());
        assertThat(reader.versions(1, PATH)).hasSize(3);
    }

    private void transferBetweenServers(Path home, Path destination) throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new SftpFileController(operations, reader, uploads)).build();
        mvc.perform(post("/api/sftp/transfer").accept("application/json").contentType("application/json").content("""
                {"connectionId":1,"path":"/copy.csv","targetConnectionId":2,
                 "target":"/remote.csv","move":false,"conflict":"skip"}
                """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data").value("/remote.csv"));
        assertThat(home.resolve("copy.csv")).exists();
        assertThat(home.resolve("remote.csv")).doesNotExist();
        assertThat(Files.readString(destination.resolve("remote.csv"))).isEqualTo("abcabc");
        mvc.perform(get("/api/sftp/preview").accept("application/json").param("connectionId", "2").param("path", "/remote.csv"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.text").value("abcabc"));
        operations.transfer(new SftpOperations.Transfer(2, "/remote.csv", 1, "/returned.csv", true, "skip"));
        assertThat(destination.resolve("remote.csv")).doesNotExist();
        assertThat(Files.readString(home.resolve("returned.csv"))).isEqualTo("abcabc");
    }

    private void editLargeFile(Path home) throws Exception {
        var file = home.resolve("large.txt");
        String original = "123456789\n".repeat(220_000);
        Files.writeString(file, original);
        var end = reader.preview(1, "/large.txt", null,
            new FilePreview.Options(original.length(), null, 0, 0, true));
        assertThat(end.more()).isFalse();
        assertThat(end.offset()).isGreaterThan(0);
        assertThat(end.text()).isEqualTo(original.substring((int) end.offset()));
        var patch = new VersionedFiles.Save(1, "/large.txt", end.text() + "END", end.charset(),
            end.revision(), "追加", end.offset(), end.nextOffset(), end.size(), end.modifiedAt());
        operations.save(patch);
        assertThat(Files.readString(file)).isEqualTo(original + "END");
        assertThatThrownBy(() -> operations.save(patch)).isInstanceOf(SftpFailure.class);
        assertThat(reader.versions(1, "/large.txt")).hasSize(2);
    }

    private void resumeAndCopy(Path home) throws Exception {
        var id = new SftpUploads.Upload(1, PATH, UUID.randomUUID().toString().replace("-", ""));
        var part = new MockMultipartFile("file", "abc".getBytes(UTF_8));
        assertThat(uploads.receive(id, 0, 6, "overwrite", part).done()).isFalse();
        assertThat(uploads.status(id)).isEqualTo(3);
        assertThatThrownBy(() -> uploads.receive(id, 0, 6, "overwrite", part)).isInstanceOf(SftpFailure.class);
        assertThat(uploads.receive(id, 3, 6, "overwrite", part).done()).isTrue();
        assertThat(uploads.receive(id, 3, 6, "overwrite", part).done()).isTrue();
        assertThat(reader.versions(1, PATH)).hasSize(4);
        assertThat(Files.readString(home.resolve("repayment.csv"))).isEqualTo("abcabc");
        assertThatThrownBy(() -> operations.transfer(new SftpOperations.Transfer(1, PATH, 2, PATH, true, "overwrite")))
            .isInstanceOf(SftpFailure.class).hasMessageContaining("不能覆盖");
        operations.transfer(new SftpOperations.Transfer(1, PATH, 1, "/copy.csv", false, "skip"));
        assertThat(Files.readString(home.resolve("copy.csv"))).isEqualTo("abcabc");
        operations.transfer(new SftpOperations.Transfer(1, PATH, 1, "/copy.csv", true, "skip"));
        assertThat(home.resolve("repayment.csv")).exists();
        operations.transfer(new SftpOperations.Transfer(1, PATH, 1, "/copy.csv", true, "rename"));
        assertThat(home.resolve("repayment.csv")).doesNotExist();
        assertThat(home.resolve("copy (1).csv")).exists();
        try (var entries = Files.list(home)) {
            assertThat(entries.toList()).hasSize(2);
        }
    }
}
