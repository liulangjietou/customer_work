package com.richard.fyoung.customeradmin.sftp.connection;

import com.richard.fyoung.customertools.sftp.SftpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;
import java.util.stream.Collectors;

@Configuration(proxyBeanMethods = false)
class SftpConfiguration {
    /** 仅显式配置的内网服务器放行，配置不随用户提交的远程地址变化。 */
    @Bean
    SftpClient sftpClient(@Value("${admin.sftp.allowed-hosts:}") String hosts) {
        return new SftpClient(Arrays.stream(hosts.split(",")).map(String::trim)
            .filter(host -> !host.isEmpty()).collect(Collectors.toSet()));
    }
}
