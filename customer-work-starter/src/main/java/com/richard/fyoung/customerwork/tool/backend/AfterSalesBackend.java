package com.richard.fyoung.customerwork.tool.backend;

import reactor.core.publisher.Mono;

import java.util.function.Function;

/**
 * 售后后端（扩展点）：对接你自己的退款规则引擎 / 工单系统。
 * 默认 {@link MockAfterSalesBackend}；提供自定义 Bean 即可覆盖。
 *
 * <p>真实业务实现必须在方法调用时保存可信调用身份，并在延迟执行时按该身份校验订单归属。
 * 创建方法只有完成真实持久化后才可返回成功文本；权限拒绝、写入失败必须通过
 * {@link Mono#error(Throwable)} 传递，调用方据此决定是否登记审批，不能解析文本判断成功。
 * 返回内容只描述已发生的动作；审批通过不等于退款到账。</p>
 * @author owlzhangfq@gmail.com
 */
public interface AfterSalesBackend {

    /** 校验订单是否满足退款条件。 */
    Mono<String> checkRefundEligibility(String orderId, String withinSevenDays);

    /** 发起退款（生产应只生成待人工确认工单，不直接打款）。 */
    Mono<String> submitRefund(String orderId, String amount, String reason);

    /**
     * 发起退款并给出工单号，使审批结论能够回写到该工单。
     * 默认沿用 {@link #submitRefund}、不带工单号；会持久化工单的实现应覆盖本方法，
     * 把 {@link RefundApplication#requestNo()} 与受理结果一起保存，并对同一请求号只受理一次。
     */
    default Mono<RefundSubmission> submitRefundApplication(RefundApplication application) {
        return submitRefund(application.orderId(), application.amount(), application.reason())
            .map(message -> new RefundSubmission(null, message));
    }

    /**
     * 按请求号查询仍待处理的受理结果；没有受理过或已有结论时返回空。
     *
     * <p>独立业务系统应实现它：受理成功但响应丢失、或随后登记审批失败时，重试靠它找回原来那一笔，
     * 否则会留下一张没有审批的退款单，并再生成一张新的。</p>
     */
    default Mono<RefundSubmission> findRefundSubmission(String requestNo) {
        return Mono.empty();
    }

    /**
     * 受理退款并登记后续动作（如人工审批）。
     *
     * <p>默认实现面向独立业务系统：两边不在同一个库，做不到同时成功，因此先按请求号找回已受理的结果，
     * 没有才受理；登记失败会让调用方看到错误，重试时补上登记。与登记动作同库的实现应覆盖本方法，
     * 在一个事务里完成两者。{@code registration} 可能随重试再次执行，须按工单号幂等。</p>
     */
    default <T> Mono<T> submitRefundApplication(RefundApplication application,
                                                Function<RefundSubmission, T> registration) {
        // 两个后端方法都在此刻调用以取得可信身份，真正的受理仍延迟到查询为空时
        Mono<RefundSubmission> submission = submitRefundApplication(application);
        return findRefundSubmission(application.requestNo()).switchIfEmpty(submission).map(registration);
    }

    /** 查询该订单退款、退货、换货与发票申请的处理进度。 */
    Mono<String> queryRefundProgress(String orderId);

    /** 提交退货申请（生成退货工单）。 */
    Mono<String> submitReturn(String orderId, String reason);

    /** 提交换货申请（生成换货工单）。 */
    Mono<String> submitExchange(String orderId, String reason, String newSpec);

    /** 查询订单价保核验信息；没有实际价格及规则依据时，不得声称已完成核验或补差。 */
    Mono<String> checkPriceProtection(String orderId);

    /** 申请/重开发票。 */
    Mono<String> requestInvoice(String orderId, String invoiceTitle);
}
