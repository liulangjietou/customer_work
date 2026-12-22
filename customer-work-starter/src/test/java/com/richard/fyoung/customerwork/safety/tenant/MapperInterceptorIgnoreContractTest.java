package com.richard.fyoung.customerwork.safety.tenant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Mapper 默认方法调用带 {@code @InterceptorIgnore} 的方法时，自身也必须标注。
 *
 * <p>MyBatis-Plus 新版在执行默认方法期间会先放入该方法自己的忽略策略，没有标注就放入空策略，
 * 内部方法上的标注随之失效且不报错：本该跨租户的查询被悄悄加上租户条件，或因 SQL 无法改写而失败。</p>
 *
 * @author owlzhangfq@gmail.com
 */
class MapperInterceptorIgnoreContractTest {

    private static final List<String> SOURCE_ROOTS = List.of(
        "customer-work-starter/src/main/java", "customer-admin-server/src/main/java");

    /** 方法声明：可选的一段注解、可选的 default、返回类型、方法名。 */
    private static final Pattern METHOD = Pattern.compile(
        "(?m)^    (?<annotations>(?:@[^\\n]*\\n(?:     +[^\\n]*\\n)*    )*)(?<default>default )?"
            + "[\\w.<>\\[\\], ?]+ (?<name>\\w+)\\(");

    @Test
    @DisplayName("默认方法不会让内部方法的忽略标注失效")
    void defaultMethodsMustCarryTheIgnoreOfWhatTheyCall() throws IOException {
        List<String> offenders = new ArrayList<>();
        int annotatedMethods = 0;
        for (Path file : mapperSources()) {
            String source = Files.readString(file);
            annotatedMethods += ignoredMethods(source).size();
            offendersIn(source).forEach(name -> offenders.add(file.getFileName() + "#" + name));
        }
        assertTrue(annotatedMethods >= 20, "只扫描到 " + annotatedMethods + " 个带标注的方法，扫描规则可能失效了");
        assertEquals(List.of(), offenders, "以下默认方法需要补上与内部方法相同的 @InterceptorIgnore");
    }

    @Test
    @DisplayName("扫描规则能识别漏标的默认方法")
    void scannerDetectsMissingAnnotation() {
        String inner = "    @InterceptorIgnore(tenantLine = \"true\")\n    List<A> inner(String q);\n";
        String outer = "    default List<A> outer(String q) {\n        return inner(q);\n    }\n";
        assertEquals(List.of("outer"), offendersIn(outer + inner));
        assertEquals(List.of(), offendersIn("    @InterceptorIgnore(tenantLine = \"true\")\n" + outer + inner));
    }

    private static List<String> offendersIn(String source) {
        Set<String> ignored = ignoredMethods(source);
        List<String> offenders = new ArrayList<>();
        Matcher matcher = METHOD.matcher(source);
        while (matcher.find()) {
            if (matcher.group("default") == null || ignored.contains(matcher.group("name"))) {
                continue;
            }
            String body = source.substring(matcher.end(), source.indexOf("\n    }", matcher.end()));
            if (ignored.stream().anyMatch(name -> Pattern.compile("\\b" + name + "\\(").matcher(body).find())) {
                offenders.add(matcher.group("name"));
            }
        }
        return offenders;
    }

    private static Set<String> ignoredMethods(String source) {
        Set<String> names = new LinkedHashSet<>();
        Matcher matcher = METHOD.matcher(source);
        while (matcher.find()) {
            if (matcher.group("annotations").contains("@InterceptorIgnore")) {
                names.add(matcher.group("name"));
            }
        }
        return names;
    }

    private static List<Path> mapperSources() throws IOException {
        List<Path> files = new ArrayList<>();
        for (String root : SOURCE_ROOTS) {
            Path path = Files.exists(Path.of(root)) ? Path.of(root) : Path.of("..").resolve(root);
            try (Stream<Path> stream = Files.walk(path)) {
                stream.filter(file -> file.toString().endsWith("Mapper.java")).forEach(files::add);
            }
        }
        return files;
    }
}
