package com.richard.fyoung.customerwork.tool.backend.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.richard.fyoung.customerwork.tool.backend.entity.RefundDO;
import com.richard.fyoung.customerwork.tool.backend.entity.RefundDeskRow;
import org.apache.ibatis.annotations.Param;

/**
 * 售后工单 Mapper（由 {@code CustomerWorkPersistenceConfig} 的 {@code @MapperScan} 扫描绑定，不加 {@code @Mapper}）。
 *
 * <p>售后申请与状态查询在 SQL 中关联同租户、同用户的真实订单，不能只按订单号访问。</p>
 * @author owlzhangfq@gmail.com
 */
public interface RefundMapper extends BaseMapper<RefundDO> {

    /** 在同一条 SQL 中校验订单归属并创建申请；订单不可访问时返回 0。 */
    int insertForOwner(@Param("record") RefundDO record, @Param("userId") String userId);

    /** 查询认证用户自有订单的最近一笔工单状态，无记录返回 null。 */
    String queryLatestRefundStatus(@Param("tenantId") String tenantId, @Param("userId") String userId,
                                   @Param("orderId") String orderId, @Param("type") String type);

    /** 坐席处理台分页，附带关联审批单号；筛选条件均可为 null，新单在前。 */
    IPage<RefundDeskRow> pageForDesk(Page<RefundDeskRow> page, @Param("tenantId") String tenantId,
                                     @Param("type") String type, @Param("status") String status,
                                     @Param("orderId") String orderId);

    /** 待处理且没有审批单的工单数（有审批单的在审批列表里计数）。 */
    long countDirectPending(@Param("tenantId") String tenantId);

    /** 仅当工单仍处于期望状态时推进；返回 0 表示不存在或已被他人处理。 */
    int transition(@Param("tenantId") String tenantId, @Param("refundNo") String refundNo,
                   @Param("from") String from, @Param("to") String to, @Param("operator") String operator,
                   @Param("note") String note, @Param("handledAtMs") long handledAtMs);
}
