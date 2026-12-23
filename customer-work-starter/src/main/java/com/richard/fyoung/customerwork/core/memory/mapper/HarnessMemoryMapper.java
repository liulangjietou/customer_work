package com.richard.fyoung.customerwork.core.memory.mapper;

import org.apache.ibatis.annotations.Param;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.richard.fyoung.customerwork.core.memory.entity.HarnessMemoryDO;

/**
 * Harness 分层记忆 Mapper：继承 {@link BaseMapper} 复用单表 CRUD（查询 / 删除走 LambdaQueryWrapper），
 * 带版本条件的写入与清除在 XML 里表达。
 * @author owlzhangfq@gmail.com
 */
public interface HarnessMemoryMapper extends BaseMapper<HarnessMemoryDO> {

    /** 仅当版本仍为 {@code expectedVersion} 时更新，返回 0 表示已被其它副本改过。 */
    int updateIfVersion(@Param("record") HarnessMemoryDO record, @Param("expectedVersion") long expectedVersion);

    /** 清空内容与冲突记录并提升版本；没有记录时插入一条空记录。 */
    int erase(HarnessMemoryDO record);

    /** 跨租户保留策略任务分批清理久未更新的记忆。调用方必须显式进入治理作用域。 */
    int deleteExpiredBefore(@Param("cutoffMs") long cutoffMs, @Param("limit") int limit);
}
