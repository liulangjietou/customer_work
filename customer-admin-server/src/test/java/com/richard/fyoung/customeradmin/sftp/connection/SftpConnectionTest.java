package com.richard.fyoung.customeradmin.sftp.connection;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customeradmin.common.crypto.AesGcmCryptoUtil;
import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.sftp.connection.entity.SftpConnection;
import com.richard.fyoung.customertools.sftp.SftpFailure;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static com.richard.fyoung.customeradmin.sftp.connection.SftpConnectionDraft.DateMode.DIRECTORY;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpConnectionDraft.LoginMode.PASSWORD;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpConnectionDraft.LoginMode.RSA;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.DOWNLOAD;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.EDIT;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.MANAGE;
import static com.richard.fyoung.customeradmin.sftp.connection.SftpPermission.READ;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SftpConnectionTest {
    static final String HOST = "sftp.example.invalid";
    static final String FINGERPRINT = "SHA256:" + "a".repeat(43);
    private final AesGcmCryptoUtil crypto = new AesGcmCryptoUtil("test-sftp-key-16");

    static SftpConnectionDraft draft(String host, String fingerprint, String password, String key, String phrase) {
        return new SftpConnectionDraft(null, "对账", "开发", "", host, 22, "operator",
            key == null ? PASSWORD : RSA, fingerprint, ".", 10000, 30000, DIRECTORY, "/{yyyyMMdd}/",
            password, key, phrase, List.of());
    }

    @Test
    void changingAuthModeClearsObsoleteCiphertextAndNeverSerializesCredentials() throws Exception {
        var original = draft(HOST, FINGERPRINT, "fixture-password", null, null);
        var row = new SftpConnection();
        row.apply(original, original.config(null, crypto::decrypt), crypto::encrypt);
        assertNotEquals(original.password(), row.getPasswordCipher());

        var edit = draft(HOST, FINGERPRINT, "", null, null);
        assertEquals(original.password(), edit.config(row, crypto::decrypt).password());

        var rsa = draft(HOST, FINGERPRINT, null, "fixture-key", "fixture-phrase");
        row.apply(rsa, rsa.config(row, crypto::decrypt), crypto::encrypt);
        assertNull(row.getPasswordCipher());
        assertNotEquals(rsa.privateKey(), row.getPrivateKeyCipher());
        assertNotEquals(rsa.passphrase(), row.getPassphraseCipher());
        assertEquals(rsa.privateKey(), row.config(crypto::decrypt).privateKey());
        assertEquals(rsa.passphrase(), draft(HOST, FINGERPRINT, null, "", "").config(row, crypto::decrypt).passphrase());
        assertNull(draft(HOST, FINGERPRINT, null, "different-key", "").config(row, crypto::decrypt).passphrase());

        var json = new ObjectMapper();
        assertFalse(json.writeValueAsString(row).contains("Cipher"));
        assertFalse(json.writeValueAsString(rsa).contains("fixture-"));
        assertFalse(rsa.toString().contains("fixture-"));
        assertEquals(rsa.privateKey(), json.readValue(json.writeValueAsString(rsa)
            .replaceFirst("[{]", "{\"privateKey\":\"fixture-key\","), SftpConnectionDraft.class).privateKey());
    }

    @Test
    void copiedEndpointOrChangedFingerprintCannotReuseSecrets() {
        var original = draft(HOST, FINGERPRINT, "fixture-password", null, null);
        var row = new SftpConnection();
        row.apply(original, original.config(null, crypto::decrypt), crypto::encrypt);
        var hostChange = draft("other.example.invalid", FINGERPRINT, "", null, null);
        assertThrows(BizException.class, () -> hostChange.config(row, crypto::decrypt));
        var keyChange = draft(HOST, "SHA256:" + "b".repeat(43), "", null, null);
        assertThrows(SftpFailure.class, () -> keyChange.config(row, crypto::decrypt));
    }

    @Test
    void customUserAndRoleRightsMergeWithoutExposingGrantList() {
        var row = new SftpConnection();
        row.setId(30L);
        row.setOwnerId(1L);
        row.setPort(22);
        row.setConnectTimeoutMs(10000);
        row.setReadTimeoutMs(30000);
        var grants = List.of(new SftpGrant(SftpGrant.Type.ROLE, 9, Set.of(EDIT)),
            new SftpGrant(SftpGrant.Type.USER, 2, Set.of(DOWNLOAD)),
            new SftpGrant(SftpGrant.Type.USER, 4, Set.of(MANAGE)));
        assertEquals(Set.of(), SftpAcl.view(row, 3, Set.of(), grants).permissions());
        var reader = SftpAcl.view(row, 2, Set.of(9L), grants);
        assertEquals(Set.of(READ, DOWNLOAD, EDIT), reader.permissions());
        assertEquals(List.of(), reader.grants());
        assertEquals(grants, SftpAcl.view(row, 4, Set.of(), grants).grants());
        assertEquals(EnumSet.allOf(SftpPermission.class), SftpAcl.view(row, 1, Set.of(), grants).permissions());
        assertEquals(EnumSet.allOf(SftpPermission.class), SftpAcl.view(row, 4, Set.of(), grants).permissions());
    }

    @Test
    void rejectsDuplicateAndCrossTenantGrants() {
        var choices = new SftpActivity.Subjects(List.of(new SftpActivity.Subject(1, "user")), List.of());
        var grant = new SftpGrant(SftpGrant.Type.USER, 1, Set.of(EDIT));
        assertThrows(BizException.class, () -> SftpAcl.validate(List.of(grant, grant), choices));
        var foreign = new SftpGrant(SftpGrant.Type.ROLE, 1, Set.of(EDIT));
        assertThrows(BizException.class, () -> SftpAcl.validate(List.of(foreign), choices));
    }
}
