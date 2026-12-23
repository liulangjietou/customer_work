package com.richard.fyoung.customeradmin.aiconfig.scheduledtask.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.richard.fyoung.customeradmin.aiconfig.scheduledtask.entity.AiScheduledTask;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 定时任务 Mapper。
 * @author owlzhangfq@gmail.com
 */
public interface AiScheduledTaskMapper extends BaseMapper<AiScheduledTask> {

    /** 任务所属租户是否已退租；退租后不再触发，否则会继续产生模型费用并改动待归档的数据。 */
    @InterceptorIgnore(tenantLine = "1")
    @Select("SELECT COUNT(*) FROM sys_tenant WHERE tenant_code = #{tenantId} AND status = 'TERMINATED'")
    int countTerminatedTenant(@Param("tenantId") String tenantId);
}
