package com.richard.fyoung.customertools.sftp;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory;
import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 仅在回环地址启动随机端口，所有文件和密钥均为本次测试创建。 */
class SftpClientIntegrationTest {
    private static final String HOST = "127.0.0.1";
    private static final int TIMEOUT_MS = 10_000;
    private static final String ROOT = "/files";
    private final SftpClient client = new SftpClient(Set.of(HOST));
    private final AtomicInteger passwordAttempts = new AtomicInteger();
    private final String password = UUID.randomUUID().toString();
    private final SshServer server = SshServer.setUpDefaultServer();
    @TempDir
    Path home;
    private String fingerprint;
    private String keyFingerprint;

    @BeforeEach
    void start() throws Exception {
        Files.createDirectory(home.resolve("files"));
        var keyPair = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        fingerprint = KeyUtils.getFingerPrint(keyPair.getPublic());
        server.setHost(HOST);
        server.setPort(0);
        server.setKeyPairProvider(KeyPairProvider.wrap(keyPair));
        server.setFileSystemFactory(new VirtualFileSystemFactory(home));
        server.setSubsystemFactories(List.of(new SftpSubsystemFactory.Builder().build()));
        server.setPasswordAuthenticator((name, candidate, session) -> {
            passwordAttempts.incrementAndGet();
            return "user".equals(name) && password.equals(candidate);
        });
        server.setPublickeyAuthenticator((name, key, session) ->
                "user".equals(name) && KeyUtils.getFingerPrint(key).equals(keyFingerprint));
        server.start();
    }

    @AfterEach
    void stop() throws Exception {
        server.stop(true);
    }

    @Test
    void verifiesKeyBeforeSendingCredentials() {
        assertThat(client.fingerprint(HOST, server.getPort(), TIMEOUT_MS)).isEqualTo(fingerprint);
        assertThat(passwordAttempts.get()).isZero();
        assertThatThrownBy(() -> client.open(config("SHA256:" + "A".repeat(43))))
                .isInstanceOf(SftpFailure.class).hasMessageContaining("指纹不匹配");
        assertThat(passwordAttempts.get()).isZero();
        try (SftpSession session = client.open(config(fingerprint))) {
            assertThat(session.stat("/").directory()).isTrue();
        }
        assertThat(passwordAttempts.get()).isOne();
        assertThat(config(fingerprint).toString()).doesNotContain(password);
    }

    @Test
    void newHandshakesObservePolicyChangesOnTheSameClient() {
        var disabled = new SftpAllowlist(false, Set.of());
        var denied = new SftpAllowlist(true, Set.of());
        var current = new AtomicReference<>(disabled);
        var dynamic = new SftpClient(current::get);
        assertThat(dynamic.fingerprint(HOST, server.getPort(), TIMEOUT_MS)).isEqualTo(fingerprint);
        assertThatThrownBy(() -> dynamic.open(config("SHA256:" + "A".repeat(43))))
                .isInstanceOf(SftpFailure.class).hasMessageContaining("指纹不匹配");
        try (SftpSession existing = dynamic.open(config(fingerprint))) {
            current.set(denied);
            assertThatThrownBy(() -> dynamic.fingerprint(HOST, server.getPort(), TIMEOUT_MS))
                    .isInstanceOf(SftpFailure.class).hasMessageContaining("白名单");
            assertThatThrownBy(() -> dynamic.open(config(fingerprint)))
                    .isInstanceOf(SftpFailure.class).hasMessageContaining("白名单");
            assertThatThrownBy(() -> dynamic.open(config(fingerprint), "files"))
                    .isInstanceOf(SftpFailure.class).hasMessageContaining("白名单");
            assertThat(existing.stat("/").directory()).isTrue();
        }
        assertThat(passwordAttempts.get()).isOne();
        current.set(new SftpAllowlist(true, Set.of(HOST)));
        try (SftpSession allowed = dynamic.open(config(fingerprint), "files")) {
            assertThat(allowed.list("/")).isEmpty();
        }
        current.set(denied);
        assertThatThrownBy(() -> dynamic.open(config(fingerprint), "files")).hasMessageContaining("白名单");
        current.set(disabled);
        try (SftpSession reopened = dynamic.open(config(fingerprint), "files")) {
            assertThat(reopened.stat("/").directory()).isTrue();
        }
        assertThat(passwordAttempts.get()).isEqualTo(3);
        current.set(null);
        assertThatThrownBy(() -> dynamic.open(config(fingerprint))).isInstanceOf(SftpFailure.class);
        assertThatThrownBy(() -> new SftpClient(Set.of()).open(config(fingerprint))).hasMessageContaining("白名单");
    }

    @Test
    void supportsPasswordProtectedRsaAndHomeDirectory() throws Exception {
        KeyPair key = KeyPair.genKeyPair(new JSch(), KeyPair.RSA, 2048);
        var pem = new ByteArrayOutputStream();
        key.writePrivateKey(pem, password.getBytes(UTF_8));
        keyFingerprint = "SHA256:" + java.util.Base64.getEncoder().withoutPadding().encodeToString(
                java.security.MessageDigest.getInstance("SHA-256").digest(key.getPublicKeyBlob()));
        key.dispose();
        SftpConfig rsa = new SftpConfig(HOST, server.getPort(), "user", null, pem.toString(UTF_8),
                password, fingerprint, ".", TIMEOUT_MS, TIMEOUT_MS);
        try (SftpSession session = client.open(rsa)) {
            assertThat(session.list("/")).extracting(SftpEntry::path).containsExactly("/files");
        }
        assertThat(passwordAttempts.get()).isZero();
    }

    @Test
    void resumesWritesAndReadsAndAtomicallyReplacesFileRetainingMode() throws Exception {
        try (SftpSession session = client.open(config(fingerprint))) {
            String temp = "/" + SftpPaths.TEMP_PREFIX + "upload";
            String file = "/账单.csv";
            session.write(temp, bytes("order,"), 0);
            assertThat(session.list("/")).isEmpty();
            assertThatThrownBy(() -> session.write(temp, bytes("x"), 5)).hasMessageContaining("续传");
            session.write(temp, bytes("amount"), 6);
            session.replace(temp, file);
            try (InputStream stream = session.read(file, 6)) {
                assertThat(new String(stream.readAllBytes(), UTF_8)).isEqualTo("amount");
            }
            assertThat(session.stat(file).size()).isEqualTo(12);
            assertThatThrownBy(() -> session.write(file, bytes("overwritten"), 0)).hasMessageContaining("已存在");
            session.chmod(file, 0640);
            session.write(temp, bytes("version2"), 0);
            session.replace(temp, file);
            assertThat(session.stat(file).permissions()).isEqualTo("640");
            assertThat(Files.readString(home.resolve("files/账单.csv"))).isEqualTo("version2");
            assertThat(session.stat(temp)).isNull();
            session.mkdir("/archive");
            assertThatThrownBy(() -> session.rename(file, "/archive")).hasMessageContaining("已存在");
            session.rename(file, "/archive/old.csv");
            assertThat(session.list("/archive")).extracting(SftpEntry::name).containsExactly("old.csv");
            assertThatThrownBy(() -> session.delete("/archive")).isInstanceOf(SftpFailure.class);
            session.delete("/archive/old.csv");
            session.delete("/archive");
            assertThat(session.list("/")).isEmpty();
        }
    }

    @Test
    void onlyAnEmptyReservedStagingFileCanResumeAtZero() throws Exception {
        String temp = "/" + SftpPaths.TEMP_PREFIX + "retry";
        try (SftpSession session = client.open(config(fingerprint))) {
            session.write(temp, bytes(""), 0);
            session.write(temp, bytes("retry"), 0);
            assertThat(session.stat(temp).size()).isEqualTo(5);
            assertThatThrownBy(() -> session.write(temp, bytes("replace"), 0)).isInstanceOf(SftpFailure.class);
            session.write("/empty.txt", bytes(""), 0);
            assertThatThrownBy(() -> session.write("/empty.txt", bytes("replace"), 0)).isInstanceOf(SftpFailure.class);
        }
    }

    @Test
    void streamsBeyondOneHundredMiBAndReadsOnlyTailOnResume() throws Exception {
        int chunkSize = 1024 * 1024;
        byte[] chunk = new byte[chunkSize];
        new java.util.Random(7).nextBytes(chunk);
        // 日常回归覆盖 100 MiB 以上，可用 -Dsftp.test.gib=true 单独验证 1 GiB 边界。
        int count = Boolean.getBoolean("sftp.test.gib") ? 1024 : 101;
        long offset = (long) count * chunkSize;
        var parts = java.util.stream.IntStream.range(0, count)
                .mapToObj(i -> new ByteArrayInputStream(chunk)).toList();
        try (SftpSession session = client.open(config(fingerprint));
             var stream = new java.io.SequenceInputStream(java.util.Collections.enumeration(parts))) {
            String path = "/large.dat";
            session.write(path, stream, 0);
            assertThat(session.stat(path).size()).isEqualTo(offset);
            session.write(path, bytes("tail"), offset);
            try (InputStream tail = session.read(path, offset - chunkSize)) {
                assertThat(tail.readNBytes(chunkSize)).isEqualTo(chunk);
                assertThat(new String(tail.readNBytes(4), UTF_8)).isEqualTo("tail");
                assertThat(tail.read()).isEqualTo(-1);
            }
        }
    }

    @Test
    void preventsSymlinkEscapeAndSpecialPaths() throws Exception {
        Files.createDirectory(home.resolve("outside"));
        Files.writeString(home.resolve("outside/no.txt"), "private");
        Files.createSymbolicLink(home.resolve("files/link"), Path.of("../outside"));
        try (SftpSession session = client.open(config(fingerprint))) {
            assertThat(session.list("/")).isEmpty();
            assertThatThrownBy(() -> session.read("/link/no.txt", 0)).isInstanceOf(SftpFailure.class);
            assertThatThrownBy(() -> session.write("/link/in.txt", bytes("x"), 0)).isInstanceOf(SftpFailure.class);
            assertThatThrownBy(() -> session.delete("/link/no.txt")).isInstanceOf(SftpFailure.class);
            assertThatThrownBy(() -> session.chmod("/", 0777)).isInstanceOf(SftpFailure.class);
            assertThatThrownBy(() -> session.delete("/")).isInstanceOf(SftpFailure.class);
        }
        assertThat(Files.readString(home.resolve("outside/no.txt"))).isEqualTo("private");
        assertThat(home.resolve("outside/in.txt")).doesNotExist();
    }

    @Test
    void copiedFileKeepsSourceTimeAfterRenameAndReplacement() throws Exception {
        try (SftpSession session = client.open(config(fingerprint))) {
            String temp = "/" + SftpPaths.TEMP_PREFIX + "copy";
            long millis = 1_703_012_345_987L;
            session.write(temp, bytes("first"), 0);
            session.setModifiedAt(temp, millis);
            session.rename(temp, "/copy.txt");
            assertThat(session.stat("/copy.txt").modifiedAt()).isEqualTo(1_703_012_345_000L);
            session.write(temp, bytes("second"), 0);
            session.setModifiedAt(temp, millis + 1000);
            session.replace(temp, "/copy.txt");
            assertThat(session.stat("/copy.txt").modifiedAt()).isEqualTo(1_703_012_346_000L);
            assertThatThrownBy(() -> session.setModifiedAt("/", millis)).isInstanceOf(SftpFailure.class);
            assertThatThrownBy(() -> session.setModifiedAt("/copy.txt", -1)).isInstanceOf(SftpFailure.class);
            assertThatThrownBy(() -> session.setModifiedAt("/copy.txt", 4_294_967_296_000L))
                    .isInstanceOf(SftpFailure.class);
        }
    }

    @Test
    void preflightsEverySubdirectoryBeforeDeletingAndRemovesChildrenFirst() throws Exception {
        Path tree = Files.createDirectories(home.resolve("files/tree"));
        Path nested = Files.createDirectories(tree.resolve("nested/deeper"));
        Path keep = Files.writeString(tree.resolve("keep.txt"), "keep");
        Path hidden = Files.writeString(nested.resolve(".hidden"), "hidden");
        Path outside = Files.writeString(home.resolve("outside.txt"), "private");
        try (SftpSession session = client.open(config(fingerprint), "one")) {
            assertThat(session.list("/tree", query(false)).total()).isEqualTo(2);
            Path link = Files.createSymbolicLink(nested.resolve("link"), Path.of("../../../../outside.txt"));
            assertThatThrownBy(() -> session.deleteTree("/tree")).isInstanceOf(SftpFailure.class);
            assertThat(keep).exists();
            assertThat(hidden).exists();
            assertThat(outside).exists();
            Files.delete(link);
            for (String name : List.of(SftpPaths.TEMP_PREFIX + "active", ".CW-SFTP-job", "a*.txt")) {
                Path unsupported = Files.createFile(nested.resolve(name));
                assertThatThrownBy(() -> session.deleteTree("/tree")).isInstanceOf(SftpFailure.class);
                assertThat(keep).exists();
                assertThat(hidden).exists();
                Files.delete(unsupported);
            }
            assertThatThrownBy(() -> session.deleteTree("/")).isInstanceOf(SftpFailure.class);
            session.deleteTree("/tree/keep.txt");
            assertThat(keep).doesNotExist();
            session.deleteTree("/tree");
            assertThat(tree).doesNotExist();
            assertThat(outside).exists();
        }
    }

    @Test
    void cacheIsPartitionedByScopeAndRefreshAndMutationEvict() throws Exception {
        try (SftpSession first = client.open(config(fingerprint), "one");
             SftpSession second = client.open(config(fingerprint), "two")) {
            assertThat(first.list("/", query(false)).total()).isZero();
            Files.createFile(home.resolve("files/latest.csv"));
            assertThat(first.list("/", query(false)).total()).isZero();
            assertThat(second.list("/", query(false)).total()).isOne();
            assertThat(first.list("/", query(true)).total()).isOne();
            first.delete("/latest.csv");
            assertThat(second.list("/", query(false)).total()).isZero();
        }
    }

    private static SftpQuery query(boolean refresh) {
        return new SftpQuery(null, null, null, null, null, null, null, null, true, true, 1, 25, refresh);
    }

    private SftpConfig config(String key) {
        return new SftpConfig(HOST, server.getPort(), "user", password, null, null,
                key, ROOT, TIMEOUT_MS, TIMEOUT_MS);
    }

    private static InputStream bytes(String value) {
        return new ByteArrayInputStream(value.getBytes(UTF_8));
    }
}
