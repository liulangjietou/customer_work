package com.richard.fyoung.customeradmin.sftp.connection;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customeradmin.sftp.connection.entity.SftpConnection;
import com.richard.fyoung.customertools.sftp.SftpConfig;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.function.Function;

import static com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY;

/** 保存和测试共用同一凭据合并规则。敏感字段只接受输入，拦截器和诊断日志也不能回显。 */
public record SftpConnectionDraft(Long id, @Size(max = 128) String name,
        @Size(max = 128) String groupName, @Size(max = 500) String remark,
        @NotBlank @Size(max = 255) String host, int port, @NotBlank @Size(max = 128) String username,
        @NotNull LoginMode authType, @NotBlank @Size(max = 128) String fingerprint,
        @NotBlank @Size(max = 2048) String rootPath, int connectTimeoutMs, int readTimeoutMs,
        @NotNull DateMode dateMode, @Size(max = 2048) String dateTemplate,
        @JsonProperty(access = WRITE_ONLY) @Size(max = 2048) String password,
        @JsonProperty(access = WRITE_ONLY) @Size(max = 65536) String privateKey,
        @JsonProperty(access = WRITE_ONLY) @Size(max = 2048) String passphrase,
        @Size(max = 200) List<SftpGrant> grants) {

    public enum LoginMode { PASSWORD, RSA }
    public enum DateMode { MODIFIED, FILENAME, DIRECTORY }

    /** 连接 ID 关联别人已有的权限和历史版本，换服务器、账户或根目录必须建新连接。 */
    SftpConfig config(SftpConnection original, Function<String, String> decrypt) {
        if (original != null && !original.sameEndpoint(this)) {
            throw new BizException(ResultCode.PARAM_INVALID, "切换服务器、账户或根目录请复制为新连接");
        }
        boolean reuse = original != null && original.getLoginMode() == authType
            && original.getFingerprint().equals(fingerprint);
        String secret = null;
        String key = null;
        String phrase = null;
        if (authType == LoginMode.PASSWORD) {
            secret = reuse && blank(password) ? decrypt.apply(original.getPasswordCipher()) : password;
        } else {
            boolean keepKey = reuse && blank(privateKey);
            key = keepKey ? decrypt.apply(original.getPrivateKeyCipher()) : privateKey;
            if (!blank(passphrase)) {
                phrase = passphrase;
            } else if (keepKey && original.getPassphraseCipher() != null) {
                phrase = decrypt.apply(original.getPassphraseCipher());
            }
        }
        return new SftpConfig(host, port, username, secret, key, phrase, fingerprint,
            rootPath, connectTimeoutMs, readTimeoutMs);
    }

    private static boolean blank(String value) {
        return value == null || value.isEmpty();
    }

    @Override
    public String toString() {
        return "SftpConnectionDraft[redacted]";
    }
}
