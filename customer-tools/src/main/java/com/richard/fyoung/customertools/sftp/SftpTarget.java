package com.richard.fyoung.customertools.sftp;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Set;

/** 登录和获取主机指纹都只连接已核验的数值 IP，防止连接时再次解析 DNS。 */
final class SftpTarget {
    private SftpTarget() {}

    static void validate(String host, int port, int timeoutMs) {
        if (host == null || host.length() > 253 || !host.matches("[a-zA-Z0-9.:-]+")) {
            throw new SftpFailure("请填写域名、IPv4 或 IPv6 地址，不包含协议、路径和端口");
        }
        if (port < 1 || port > 65535) {
            throw new SftpFailure("端口范围为 1 至 65535");
        }
        validateTimeout(timeoutMs);
    }

    static void validateTimeout(int timeoutMs) {
        if (timeoutMs < 1000 || timeoutMs > 120_000) {
            throw new SftpFailure("连接及读取超时需在 1000 至 120000 毫秒之间");
        }
    }

    static String resolve(String host, Set<String> allowedHosts) {
        try {
            InetAddress[] addresses = InetAddress.getAllByName(host);
            boolean trusted = allowedHosts.stream().anyMatch(host::equalsIgnoreCase);
            for (InetAddress address : addresses) {
                if (address.isAnyLocalAddress() || address.isLinkLocalAddress() || address.isMulticastAddress()) {
                    throw new SftpFailure("禁止连接本地未指定地址、链路本地地址或组播地址");
                }
                if (!trusted && restricted(address)) {
                    throw new SftpFailure("请先由管理员将该内网服务器加入 SFTP 白名单");
                }
            }
            return addresses[0].getHostAddress();
        } catch (UnknownHostException e) {
            throw new SftpFailure("SFTP 服务器域名解析失败，请检查主机名", e);
        }
    }

    private static boolean restricted(InetAddress address) {
        if (address.isLoopbackAddress() || address.isSiteLocalAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet6Address) {
            // 默认只放行全球单播，排除 6to4 过渡网段。
            return (bytes[0] & 0xe0) != 0x20 || (bytes[0] == 0x20 && bytes[1] == 0x02);
        }
        int first = Byte.toUnsignedInt(bytes[0]);
        int second = Byte.toUnsignedInt(bytes[1]);
        return first == 0 || first >= 240 || (first == 100 && second >= 64 && second < 128)
                || (first == 198 && (second == 18 || second == 19));
    }
}
