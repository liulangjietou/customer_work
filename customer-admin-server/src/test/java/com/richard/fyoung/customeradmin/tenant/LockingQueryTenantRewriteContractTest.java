package com.richard.fyoung.customeradmin.tenant;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.richard.fyoung.customerwork.safety.tenant.TenantInterceptors;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.w3c.dom.Element;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * 加锁查询经租户拦截器改写后必须仍是合法 SQL。
 *
 * <p>拦截器重新拼装语句时会把 {@code LIMIT n FOR UPDATE} 写成 {@code FOR UPDATE LIMIT n}，MySQL 直接报语法错误。
 * 只跑原始 SQL 的 Mapper 测试照不出来，运行时配置 ACK 与 SLO 告警都因此在多租户模式下整体失效过。
 * 唯一键已保证至多一行时不要写 {@code LIMIT}。</p>
 */
class LockingQueryTenantRewriteContractTest {

    private static final Pattern ILLEGAL_ORDER = Pattern.compile("FOR UPDATE\\s+LIMIT", Pattern.CASE_INSENSITIVE);
    private static final Set<String> IGNORED_FLAGS = Set.of("1", "true", "on");

    @Test
    void lockingQueries_shouldRemainValidAfterTenantRewrite() throws Exception {
        var interceptor = TenantInterceptors.build("tenant_id", List.of());
        var resolver = new PathMatchingResourcePatternResolver();
        List<String> violations = new ArrayList<>();
        int checked = 0;
        for (String location : List.of("classpath*:mapper/*.xml", "classpath*:customerwork/mapper/*.xml")) {
            for (Resource resource : resolver.getResources(location)) {
                for (Element select : selects(resource)) {
                    String sql = select.getTextContent().replaceAll("[#$]\\{[^}]+}", "?");
                    if (!sql.toUpperCase(Locale.ROOT).contains("FOR UPDATE") || skipsTenantRewrite(select)) {
                        continue;
                    }
                    checked++;
                    String rewritten = TenantContext.callWith("tenant-a", () -> interceptor.parserSingle(sql, null));
                    if (ILLEGAL_ORDER.matcher(rewritten).find()) {
                        violations.add(resource.getFilename() + "#" + select.getAttribute("id"));
                    }
                }
            }
        }
        assertFalse(checked == 0, "没有扫描到任何加锁查询，说明扫描路径已失效");
        assertEquals(List.of(), violations);
    }

    /** 显式声明 {@code @InterceptorIgnore(tenantLine)} 的语句线上不经过改写，自行负责租户条件。 */
    private static boolean skipsTenantRewrite(Element select) throws ClassNotFoundException {
        Class<?> mapper = Class.forName(((Element) select.getParentNode()).getAttribute("namespace"));
        return Arrays.stream(mapper.getMethods())
            .filter(method -> method.getName().equals(select.getAttribute("id")))
            .map(method -> method.getAnnotation(InterceptorIgnore.class))
            .anyMatch(ignore -> ignore != null && IGNORED_FLAGS.contains(ignore.tenantLine()));
    }

    private static List<Element> selects(Resource resource) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        // 不联网加载 MyBatis DTD
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        List<Element> elements = new ArrayList<>();
        try (InputStream input = resource.getInputStream()) {
            var nodes = factory.newDocumentBuilder().parse(input).getElementsByTagName("select");
            for (int i = 0; i < nodes.getLength(); i++) {
                Element select = (Element) nodes.item(i);
                // 公共列清单片段不影响子句顺序，用 * 占位
                var includes = select.getElementsByTagName("include");
                for (int j = 0; j < includes.getLength(); j++) {
                    includes.item(j).setTextContent("*");
                }
                elements.add(select);
            }
        }
        return elements;
    }
}
