package com.richard.fyoung.customertools.sftp;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SftpAllowlistTest {
    @Test
    void normalizesWithoutResolvingDomainsAndKeepsAnImmutableSnapshot() {
        var input = new LinkedHashSet<>(List.of(" FTP.Invalid. ", "ftp.invalid", "10.1.2.3", "10.1.2.3 ",
                "::1", "0:0:0:0:0:0:0:1", "Node-1"));
        SftpAllowlist list = new SftpAllowlist(true, input);
        input.clear();
        assertThat(list.hosts()).containsExactly("ftp.invalid", "10.1.2.3", "0:0:0:0:0:0:0:1", "node-1");
        assertThat(list.contains("FTP.Invalid")).isTrue();
        assertThat(list.contains("other.ftp.invalid")).isFalse();
        assertThatThrownBy(() -> list.hosts().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsMalformedEntriesAndAddressDecorations() {
        for (String host : List.of("", "  ", "sftp://abc", "ftp:22", "abc.invalid:22", "127.0.0.1:22",
                "abc/path", "*.abc", "a b", "a..b", "-bad.example", "abc-.example", "ftp_host",
                "x".repeat(64) + ".example", "a.".repeat(126) + "ab", "127.1", "192.168.0.256",
                "010.0.0.1", "192.168.0.0/16", "[::1]:22", "::1%1", "fd00:::2", "dead:beef")) {
            assertThatThrownBy(() -> new SftpAllowlist(true, Set.of(host)))
                    .as("Invalid host %s", host).isInstanceOf(SftpFailure.class);
        }
        assertThatThrownBy(() -> new SftpAllowlist(true, null)).isInstanceOf(SftpFailure.class);
        assertThatThrownBy(() -> new SftpAllowlist(true, Collections.singleton(null))).isInstanceOf(SftpFailure.class);
    }

    @Test
    void limitsUniqueHostsAfterNormalization() {
        var names = new LinkedHashSet<String>();
        for (int i = 0; i < 256; i++) {
            names.add("node-" + i);
        }
        names.add("NODE-0");
        assertThat(new SftpAllowlist(false, names).hosts()).hasSize(256);
        names.add("another");
        assertThatThrownBy(() -> new SftpAllowlist(true, names)).isInstanceOf(SftpFailure.class);
    }

    @Test
    void disabledSkipsMembershipButStillRejectsForbiddenAddresses() {
        var disabled = new SftpAllowlist(false, Set.of());
        var strict = new SftpAllowlist(true, Set.of());
        assertThat(SftpTarget.resolve("10.0.0.1", disabled)).isEqualTo("10.0.0.1");
        assertThat(SftpTarget.resolve("::1", disabled)).isEqualTo("0:0:0:0:0:0:0:1");
        assertThat(SftpTarget.resolve("8.8.8.8", strict)).isEqualTo("8.8.8.8");
        for (String address : List.of("169.254.169.254", "fe80::1", "0.0.0.0", "::", "224.0.0.1")) {
            assertThatThrownBy(() -> SftpTarget.resolve(address, disabled)).isInstanceOf(SftpFailure.class);
        }
    }
}
