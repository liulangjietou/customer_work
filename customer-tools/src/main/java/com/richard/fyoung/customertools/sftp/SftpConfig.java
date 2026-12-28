package com.richard.fyoung.customertools.sftp;

/** 一次认证的参数。敏感字段只在连接期间使用，不用于日志、列表缓存或响应。 */
public record SftpConfig(String host, int port, String username, String password,
                         String privateKey, String passphrase, String fingerprint,
                         String root, int connectTimeoutMs, int readTimeoutMs) {

    public SftpConfig {
        SftpTarget.validate(host, port, connectTimeoutMs);
        SftpTarget.validateTimeout(readTimeoutMs);
        if (username == null || username.isBlank() || username.indexOf(0) >= 0) {
            throw new SftpFailure("请填写有效的 SFTP 用户名");
        }
        if ((password == null || password.isEmpty()) == (privateKey == null || privateKey.isBlank())) {
            throw new SftpFailure("请在密码和 RSA 私钥中选择一种登录凭据");
        }
        if (fingerprint == null || !fingerprint.matches("SHA256:[A-Za-z0-9+/]{43}")) {
            throw new SftpFailure("请先核对并确认服务器的 SHA256 主机指纹");
        }
        if (!".".equals(root)) {
            root = SftpPaths.path(root);
        }
    }

    @Override
    public String toString() {
        return "SftpConfig[redacted]";
    }
}
