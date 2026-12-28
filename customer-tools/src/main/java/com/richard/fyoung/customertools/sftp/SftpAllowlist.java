package com.richard.fyoung.customertools.sftp;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** 一次建链使用同一份不可变策略。名单按用户填写的主机名或数字 IP 匹配，不把域名展开成地址。 */
public record SftpAllowlist(boolean enabled, Set<String> hosts) {
    public static final int MAX_HOSTS = 256;
    private static final Pattern LABEL = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");
    private static final Pattern OCTET = Pattern.compile("0|[1-9][0-9]{0,2}");

    /** 保存时只检查格式，内网域名不需要在配置页面所在环境能被解析。 */
    public SftpAllowlist {
        if (hosts == null) {
            throw new SftpFailure("请提供 SFTP 白名单，清空时请提交空列表");
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String host : hosts) {
            normalized.add(normalize(host));
            if (normalized.size() > MAX_HOSTS) {
                throw new SftpFailure("SFTP 白名单最多允许 " + MAX_HOSTS + " 个主机");
            }
        }
        hosts = Collections.unmodifiableSet(normalized);
    }

    boolean contains(String host) {
        return hosts.contains(normalize(host));
    }

    private static String normalize(String value) {
        if (value == null || value.isBlank()) {
            throw invalidHost();
        }
        String host = value.strip().toLowerCase(Locale.ROOT);
        if (host.length() > 253) {
            throw invalidHost();
        }
        if (host.indexOf(':') >= 0) {
            // 只有带冒号的纯数字 IPv6 字面量进入 JDK 的地址解析分支，不执行域名查询。
            if (!host.matches("[a-f0-9:.]+")) {
                throw invalidHost();
            }
            try {
                return InetAddress.getByName(host).getHostAddress();
            } catch (UnknownHostException e) {
                throw new SftpFailure("请填写有效的 IPv6 地址，不包含端口", e);
            }
        }
        if (host.matches("[0-9.]+")) {
            String[] parts = host.split("\\.", -1);
            if (parts.length != 4) {
                throw invalidHost();
            }
            for (String part : parts) {
                if (!OCTET.matcher(part).matches() || Integer.parseInt(part) > 255) {
                    throw invalidHost();
                }
            }
            return host;
        }
        String domain = host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
        for (String label : domain.split("\\.", -1)) {
            if (!LABEL.matcher(label).matches()) {
                throw invalidHost();
            }
        }
        return domain;
    }

    private static SftpFailure invalidHost() {
        return new SftpFailure("SFTP 白名单仅支持单个域名、IPv4 或 IPv6 地址，不包含协议、路径、端口和通配符");
    }
}
