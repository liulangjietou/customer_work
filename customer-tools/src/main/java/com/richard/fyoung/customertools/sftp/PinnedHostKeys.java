package com.richard.fyoung.customertools.sftp;

import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.UserInfo;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/** 仅对本次握手生效。探测时也拒绝密钥，让 JSch 在进入用户认证前停止。 */
final class PinnedHostKeys implements HostKeyRepository {
    private final String expected;
    private String observed;

    PinnedHostKeys(String expected) {
        this.expected = expected;
    }

    @Override
    public int check(String host, byte[] key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key);
            observed = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest);
            return observed.equals(expected) ? OK : CHANGED;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    String observed() {
        return observed;
    }

    boolean mismatch() {
        return observed != null && !observed.equals(expected);
    }

    @Override public HostKey[] getHostKey() { return new HostKey[0]; }
    @Override public HostKey[] getHostKey(String host, String type) { return getHostKey(); }
    @Override public String getKnownHostsRepositoryID() { return "pinned"; }
    @Override public void add(HostKey hostKey, UserInfo userInfo) { throw new UnsupportedOperationException(); }
    @Override public void remove(String host, String type) { throw new UnsupportedOperationException(); }
    @Override public void remove(String host, String type, byte[] key) { throw new UnsupportedOperationException(); }
}
