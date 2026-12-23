package com.richard.fyoung.customeradmin.improvement.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 客服库改进信号查询必须显式隔离租户，并只按精确发布 revision 统计曝光。 */
class ImprovementSignalMapperSqlTest {

    @Test
    void everyCrossDatabaseQuery_shouldBypassImplicitInterceptorAndCarryTenantPredicate()
        throws Exception {
        for (Method method : ImprovementSignalMapper.class.getDeclaredMethods()) {
            InterceptorIgnore ignore = method.getAnnotation(InterceptorIgnore.class);
            assertEquals("1", ignore.tenantLine(), method.getName());
            assertTrue(sql(method).replace("BINARY ", "").contains("tenant_id = #{tenantId}"), method.getName());
        }
    }

    private String sql(Method method) {
        return String.join(" ", Arrays.stream(method.getAnnotation(Select.class).value())
            .map(value -> value.replaceAll("\\s+", " ").trim())
            .toList());
    }
}
