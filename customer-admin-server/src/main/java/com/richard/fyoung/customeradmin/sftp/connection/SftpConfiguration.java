package com.richard.fyoung.customeradmin.sftp.connection;

import com.richard.fyoung.customertools.sftp.SftpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class SftpConfiguration {
    @Bean
    SftpClient sftpClient(SftpAllowlistService allowlist) {
        return new SftpClient(allowlist::currentPolicy);
    }
}
