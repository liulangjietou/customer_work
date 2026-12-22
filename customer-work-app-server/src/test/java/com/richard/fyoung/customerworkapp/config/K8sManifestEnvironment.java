package com.richard.fyoung.customerworkapp.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.SpringApplicationJsonEnvironmentPostProcessor;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.util.DigestUtils;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 按 deploy/k8s 清单还原容器里的生产环境变量，叠加本模块的生产配置。
 *
 * <p>清单漏配一项不会有任何提示，只会在集群里表现为 Pod 反复重启；启动检查每加一条，清单也要跟着补。</p>
 */
final class K8sManifestEnvironment {

    private static final Path MANIFESTS = Path.of("../deploy/k8s");
    private static final Pattern PLACEHOLDER = Pattern.compile("REPLACE_[A-Z0-9_]+");
    private static final String MAIN_RESOURCES = "src/main/resources/";

    private K8sManifestEnvironment() {
    }

    static Set<String> variables() throws IOException {
        Set<String> names = new HashSet<>(section("10-configmap.yaml", "data").keySet());
        names.addAll(section("20-secret.example.yaml", "stringData").keySet());
        return names;
    }

    static StandardEnvironment load(Map<String, String> containerEnv) throws IOException {
        Map<String, Object> variables = new HashMap<>();
        variables.putAll(section("10-configmap.yaml", "data"));
        variables.putAll(section("20-secret.example.yaml", "stringData"));
        variables.putAll(containerEnv);
        variables.replaceAll((key, value) -> fillPlaceholders(String.valueOf(value)));

        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().forEach(source -> environment.getPropertySources().remove(source.getName()));
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource(
            StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
        new SpringApplicationJsonEnvironmentPostProcessor()
            .postProcessEnvironment(environment, new SpringApplication());
        // 走文件系统：测试类路径下可能有同名的精简配置遮蔽主配置
        for (String file : List.of("application-prod.yml", "application.yml")) {
            for (PropertySource<?> source : new YamlPropertySourceLoader()
                .load(file, new FileSystemResource(MAIN_RESOURCES + file))) {
                environment.getPropertySources().addLast(source);
            }
        }
        return environment;
    }

    /** 占位符是要部署人员填的，换成各不相同的合法值；32 个十六进制字符同时满足密钥长度要求。 */
    private static String fillPlaceholders(String value) {
        return PLACEHOLDER.matcher(value).replaceAll(match -> {
            String digest = DigestUtils.md5DigestAsHex(match.group().getBytes(StandardCharsets.UTF_8));
            return match.group().contains("SHA256_HEX") ? digest + digest : digest;
        });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> section(String file, String key) throws IOException {
        Map<String, Object> manifest = new Yaml().load(Files.readString(MANIFESTS.resolve(file)));
        return (Map<String, Object>) manifest.get(key);
    }
}
