package com.richard.fyoung.customerwork.core.memory.mapper;

import org.apache.ibatis.annotations.Param;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.richard.fyoung.customerwork.core.memory.entity.HarnessMemoryDO;

/**
 * Harness 分层记忆 Mapper：继承 {@link BaseMapper} 复用单表 CRUD（查询 / 删除走 LambdaQueryWrapper），
 * {@link #upsert} 表达按 {@code scope_hash} 的 {@code INSERT ... ON DUPLICATE KEY UPDATE}。
 * @author owlzhangfq@gmail.com
 */
public interface HarnessMemoryMapper extends BaseMapper<HarnessMemoryDO> {

    /** 按 {@code uk_harness_memory_scope} upsert：同一主体的记忆始终只有一行，以最新一次为准。 */
    int upsert(HarnessMemoryDO record);

    /** 跨租户保留策略任务分批清理久未更新的记忆。调用方必须显式进入治理作用域。 */
    int deleteExpiredBefore(@Param("cutoffMs") long cutoffMs, @Param("limit") int limit);
}
