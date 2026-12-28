package com.richard.fyoung.customertools.sftp;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;

/** 每次调用单独建链，认证材料和信任的服务器指纹不在用户之间共享。 */
public final class SftpClient {
    private final Set<String> allowedHosts;
    private final DirectoryCache cache = new DirectoryCache();

    public SftpClient(Set<String> allowedHosts) {
        this.allowedHosts = Set.copyOf(allowedHosts);
    }

    /** 获取候选指纹，仅完成密钥交换，不提供用户名、密码或私钥给服务端。 */
    public String fingerprint(String host, int port, int timeoutMs) {
        SftpTarget.validate(host, port, timeoutMs);
        PinnedHostKeys keys = new PinnedHostKeys(null);
        Session session = null;
        try {
            session = prepare(new JSch(), keys, "probe", host, port);
            session.connect(timeoutMs);
        } catch (JSchException e) {
            if (keys.observed() != null) {
                return keys.observed();
            }
            throw new SftpFailure("无法获取 SSH 主机指纹，请检查服务器地址、端口及网络", e);
        } finally {
            if (session != null) {
                session.disconnect();
            }
        }
        throw new SftpFailure("无法确认 SSH 主机指纹");
    }

    /** 临时测试连接不启用跨会话目录缓存。 */
    public SftpSession open(SftpConfig config) {
        return open(config, null);
    }

    /** 仅允许同租户、同连接、同远端根目录共享短时目录元数据。 */
    public SftpSession open(SftpConfig config, String cacheScope) {
        PinnedHostKeys keys = new PinnedHostKeys(config.fingerprint());
        Session session = null;
        boolean connected = false;
        try {
            JSch jsch = new JSch();
            session = prepare(jsch, keys, config.username(), config.host(), config.port());
            if (config.privateKey() != null && !config.privateKey().isBlank()) {
                loadKey(jsch, config);
                session.setConfig("PreferredAuthentications", "publickey");
            } else {
                session.setPassword(config.password());
                session.setConfig("PreferredAuthentications", "password");
            }
            session.setTimeout(config.readTimeoutMs());
            session.setServerAliveCountMax(0);
            session.connect(config.connectTimeoutMs());
            ChannelSftp channel = (ChannelSftp) session.openChannel("sftp");
            channel.connect(config.connectTimeoutMs());
            SftpSession opened = new SftpSession(session, channel, config, cache, cacheScope);
            connected = true;
            return opened;
        } catch (JSchException e) {
            if (keys.mismatch()) {
                throw new SftpFailure("SSH 主机指纹不匹配，请与服务器管理员核对后重试", e);
            }
            throw new SftpFailure("SFTP 连接失败，请检查网络、认证信息和服务端权限", e);
        } finally {
            if (session != null && !connected) {
                session.disconnect();
            }
        }
    }

    private Session prepare(JSch jsch, PinnedHostKeys keys, String username, String host, int port)
            throws JSchException {
        Session session = jsch.getSession(username, SftpTarget.resolve(host, allowedHosts), port);
        session.setHostKeyRepository(keys);
        session.setConfig("StrictHostKeyChecking", "yes");
        session.setConfig("MaxAuthTries", "1");
        return session;
    }

    private static void loadKey(JSch jsch, SftpConfig config) {
        byte[] key = config.privateKey().getBytes(StandardCharsets.UTF_8);
        byte[] passphrase = config.passphrase() == null ? null : config.passphrase().getBytes(StandardCharsets.UTF_8);
        try {
            jsch.addIdentity("sftp", key, null, passphrase);
        } catch (JSchException e) {
            throw new SftpFailure("无法读取私钥，请检查密钥格式或保护密码", e);
        } finally {
            Arrays.fill(key, (byte) 0);
            if (passphrase != null) {
                Arrays.fill(passphrase, (byte) 0);
            }
        }
    }
}
