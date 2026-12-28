package com.richard.fyoung.customeradmin.sftp.connection.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.richard.fyoung.customeradmin.sftp.connection.SftpConnectionDraft;
import com.richard.fyoung.customeradmin.sftp.connection.SftpConnectionDraft.DateMode;
import com.richard.fyoung.customeradmin.sftp.connection.SftpConnectionDraft.LoginMode;
import com.richard.fyoung.customertools.sftp.SftpConfig;
import lombok.Getter;
import lombok.Setter;

import java.util.Objects;
import java.util.function.Function;

/** 持久化对象不作为接口返回。认证方式变更时，必须把旧模式的凭据清空。 */
@Getter
@Setter
@TableName("tool_sftp_connection")
public class SftpConnection {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantId;
    private Long ownerId;
    private String name;
    private String groupName;
    private String remark;
    private String host;
    private Integer port;
    private String username;
    private LoginMode loginMode;
    private String fingerprint;
    private String rootPath;
    private Integer connectTimeoutMs;
    private Integer readTimeoutMs;
    private DateMode dateMode;
    private String dateTemplate;

    @JsonIgnore
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String passwordCipher;
    @JsonIgnore
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String privateKeyCipher;
    @JsonIgnore
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String passphraseCipher;

    /** 更换端点不得沿用已有凭据与授权。 */
    public boolean sameEndpoint(SftpConnectionDraft draft) {
        return host.equals(draft.host()) && port == draft.port() && username.equals(draft.username())
            && rootPath.equals(draft.rootPath());
    }

    /** 只接受完整校验过的登录参数，空凭据保持 SQL NULL。 */
    public void apply(SftpConnectionDraft draft, SftpConfig config, Function<String, String> encrypt) {
        name = draft.name().trim();
        groupName = Objects.toString(draft.groupName(), "").trim();
        remark = Objects.toString(draft.remark(), "");
        host = config.host();
        port = config.port();
        username = config.username();
        loginMode = draft.authType();
        fingerprint = config.fingerprint();
        rootPath = config.root();
        connectTimeoutMs = config.connectTimeoutMs();
        readTimeoutMs = config.readTimeoutMs();
        dateMode = draft.dateMode();
        dateTemplate = Objects.toString(draft.dateTemplate(), "");
        passwordCipher = config.password() == null ? null : encrypt.apply(config.password());
        privateKeyCipher = config.privateKey() == null ? null : encrypt.apply(config.privateKey());
        passphraseCipher = config.passphrase() == null ? null : encrypt.apply(config.passphrase());
    }

    /** 解密只在操作通过 ACL 校验后执行。 */
    public SftpConfig config(Function<String, String> decrypt) {
        return new SftpConfig(host, port, username,
            passwordCipher == null ? null : decrypt.apply(passwordCipher),
            privateKeyCipher == null ? null : decrypt.apply(privateKeyCipher),
            passphraseCipher == null ? null : decrypt.apply(passphraseCipher),
            fingerprint, rootPath, connectTimeoutMs, readTimeoutMs);
    }
}
