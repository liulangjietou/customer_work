package com.richard.fyoung.customerwork.tool.backend;

import org.springframework.dao.DuplicateKeyException;
import com.richard.fyoung.customerwork.infra.transaction.CustomerWorkTransactionExecutor;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.richard.fyoung.customerwork.capability.aftersales.PendingWork;
import com.richard.fyoung.customerwork.capability.aftersales.PendingWorkPublisher;
import com.richard.fyoung.customerwork.data.order.OrderStatuses;
import com.richard.fyoung.customerwork.safety.security.AgentInvocationIdentity;
import com.richard.fyoung.customerwork.safety.subjectquota.QuotaSubjectType;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.richard.fyoung.customerwork.tool.backend.entity.InvoiceRequestDO;
import com.richard.fyoung.customerwork.tool.backend.entity.OrderDO;
import com.richard.fyoung.customerwork.tool.backend.entity.RefundDO;
import com.richard.fyoung.customerwork.tool.backend.mapper.InvoiceRequestMapper;
import com.richard.fyoung.customerwork.tool.backend.mapper.OrderMapper;
import com.richard.fyoung.customerwork.tool.backend.mapper.RefundMapper;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import static com.richard.fyoung.customerwork.capability.aftersales.AfterSalesStatuses.APPROVED;
import static com.richard.fyoung.customerwork.capability.aftersales.AfterSalesStatuses.COMPLETED;
import static com.richard.fyoung.customerwork.capability.aftersales.AfterSalesStatuses.DENIED;
import static com.richard.fyoung.customerwork.capability.aftersales.AfterSalesStatuses.INVOICE_ISSUED;
import static com.richard.fyoung.customerwork.capability.aftersales.AfterSalesStatuses.INVOICE_REJECTED;
import static com.richard.fyoung.customerwork.capability.aftersales.AfterSalesStatuses.PENDING;
import static com.richard.fyoung.customerwork.capability.aftersales.AfterSalesStatuses.TYPE_EXCHANGE;
import static com.richard.fyoung.customerwork.capability.aftersales.AfterSalesStatuses.TYPE_REFUND;
import static com.richard.fyoung.customerwork.capability.aftersales.AfterSalesStatuses.TYPE_RETURN;

/**
 * 真实订单的售后查询与申请：只允许已认证用户访问本租户自己的订单。
 *
 * <p>调用时冻结可信主体，延迟 SQL 执行时恢复租户；读写同时显式约束租户与订单用户，不依赖
 * 宿主是否安装租户插件。创建只登记待处理申请，数据库失败通过错误信号传播，不代表支付或通知已执行。</p>
 * @author owlzhangfq@gmail.com
 */
public class MybatisAfterSalesBackend implements AfterSalesBackend {

    private static final Logger log = LoggerFactory.getLogger(MybatisAfterSalesBackend.class);
    /** 单号随机后缀位数：同一毫秒内的并发申请（退款与退货前缀相同）不能撞主键。 */
    private static final int REFUND_NO_SUFFIX_LENGTH = 6;
    /** 输给并发请求后再读一次即可命中；多留一次应对原申请恰好在此刻有了结论。 */
    private static final int MAX_SUBMIT_ATTEMPTS = 3;
    private static final String TRUE_FLAG = "true";
    private static final String CODE_ELIGIBILITY = "AFTERSALES-BACKEND-ELIGIBILITY-FAIL";
    private static final String CODE_REFUND = "AFTERSALES-BACKEND-REFUND-FAIL";
    private static final String CODE_PROGRESS = "AFTERSALES-BACKEND-PROGRESS-FAIL";
    private static final String CODE_RETURN = "AFTERSALES-BACKEND-RETURN-FAIL";
    private static final String CODE_EXCHANGE = "AFTERSALES-BACKEND-EXCHANGE-FAIL";
    private static final String CODE_PRICE_PROTECTION = "AFTERSALES-BACKEND-PRICEPROTECT-FAIL";
    private static final String CODE_INVOICE = "AFTERSALES-BACKEND-INVOICE-FAIL";

    private final RefundMapper refundMapper;
    private final InvoiceRequestMapper invoiceRequestMapper;
    private final OrderMapper orderMapper;
    /** 可为 null：不发待办提醒。 */
    private final PendingWorkPublisher pendingWorkPublisher;
    private final CustomerWorkTransactionExecutor transactions;

    public MybatisAfterSalesBackend(RefundMapper refundMapper, InvoiceRequestMapper invoiceRequestMapper,
                                    OrderMapper orderMapper) {
        this(refundMapper, invoiceRequestMapper, orderMapper, null, CustomerWorkTransactionExecutor.DIRECT);
    }

    public MybatisAfterSalesBackend(RefundMapper refundMapper, InvoiceRequestMapper invoiceRequestMapper,
                                    OrderMapper orderMapper, PendingWorkPublisher pendingWorkPublisher,
                                    CustomerWorkTransactionExecutor transactions) {
        this.transactions = transactions;
        this.pendingWorkPublisher = pendingWorkPublisher;
        this.refundMapper = refundMapper;
        this.invoiceRequestMapper = invoiceRequestMapper;
        this.orderMapper = orderMapper;
    }

    /** 在自有订单范围内沿用现有七天与订单终态规则。 */
    @Override
    public Mono<String> checkRefundEligibility(String orderId, String withinSevenDays) {
        return execute(orderId, CODE_ELIGIBILITY, identity -> {
            OrderDO order = requireOwnedOrder(identity, orderId);
            String status = order.getStatus();
            if (OrderStatuses.REFUNDED.equals(status) || OrderStatuses.CANCELLED.equals(status)) {
                return "订单 " + orderId + " 当前状态为" + status + "，不可重复退款。";
            }
            if (!TRUE_FLAG.equalsIgnoreCase(withinSevenDays)) {
                return "订单 " + orderId + " 已超出七天无理由期，不满足无理由退款条件。";
            }
            return "订单 " + orderId + " 满足七天无理由退款条件，可发起退款申请。";
        });
    }

    /** 为真实自有订单创建待人工复核的退款申请，不执行支付。 */
    @Override
    public Mono<String> submitRefund(String orderId, String amount, String reason) {
        return submitRefundApplication(RefundApplication.of(AgentInvocationIdentity.capture(), orderId, amount, reason),
            RefundSubmission::message);
    }

    /**
     * 退款单与审批登记在同一事务完成：登记失败不会留下没有审批的退款单，重试也只得到同一笔。
     * 退款待办由审批单发出提醒，这里不重复提醒。
     */
    @Override
    public <T> Mono<T> submitRefundApplication(RefundApplication application,
                                               Function<RefundSubmission, T> registration) {
        return execute(application.orderId(), CODE_REFUND,
            identity -> submitOnce(identity, application, registration));
    }

    @Override
    public Mono<RefundSubmission> submitRefundApplication(RefundApplication application) {
        return submitRefundApplication(application, Function.identity());
    }

    /** 并发的同一请求由唯一键裁决：输的一方整体回滚，再读到已提交的那一笔。 */
    private <T> T submitOnce(AgentInvocationIdentity identity, RefundApplication application,
                             Function<RefundSubmission, T> registration) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transactions.execute(() -> registration.apply(findOrCreateRefund(identity, application)));
            } catch (DuplicateKeyException e) {
                if (attempt == MAX_SUBMIT_ATTEMPTS) {
                    throw e;
                }
                log.info("refund application raced with the same request, orderId={}, attempt={}",
                    application.orderId(), attempt);
            }
        }
    }

    private RefundSubmission findOrCreateRefund(AgentInvocationIdentity identity, RefundApplication application) {
        RefundDO existing = refundMapper.selectOne(new QueryWrapper<RefundDO>()
            .eq("tenant_id", TenantContext.require()).eq("request_no", application.requestNo()));
        if (existing != null) {
            return new RefundSubmission(existing.getRefundNo(), "相同内容的退款申请已经登记过，沿用退款工单 "
                + describeRefund(existing) + "。当前状态：待人工复核，没有重复创建。"
                + "如果是同一订单的另一笔退款，请说明具体商品或原因后再提交。");
        }
        RefundDO record = insertRefund(identity, application.orderId(), TYPE_REFUND, toDecimal(application.amount()),
            application.reason(), null, application.requestNo());
        return new RefundSubmission(record.getRefundNo(), "已生成退款工单 " + describeRefund(record)
            + "。当前状态：待人工复核。");
    }

    private static String describeRefund(RefundDO record) {
        String amount = record.getAmount() == null ? "未确认" : record.getAmount().toPlainString() + " 元";
        return record.getRefundNo() + "：订单=" + record.getOrderId() + "，金额=" + amount
            + "，原因=" + record.getReason();
    }

    /** 读取自有订单各类售后申请的最近一笔状态；审核通过不等于资金到账。 */
    @Override
    public Mono<String> queryRefundProgress(String orderId) {
        return execute(orderId, CODE_PROGRESS, identity -> {
            requireOwnedOrder(identity, orderId);
            String refund = latestStatus(identity, orderId, TYPE_REFUND);
            StringBuilder reply = new StringBuilder(refund == null
                ? "未查询到订单 " + orderId + " 的退款记录。"
                : "订单 " + orderId + " 的退款进度：" + describe(refund,
                    "审核通过，到账情况尚未确认。", "已处理完成，款项已付出，到账时间以支付渠道为准。"));
            String returned = latestStatus(identity, orderId, TYPE_RETURN);
            if (returned != null) {
                reply.append("退货申请：").append(describe(returned, "审核通过，等待退回商品验收。", "已处理完成。"));
            }
            String exchanged = latestStatus(identity, orderId, TYPE_EXCHANGE);
            if (exchanged != null) {
                reply.append("换货申请：").append(describe(exchanged, "审核通过，等待安排换货。", "已处理完成。"));
            }
            String invoice = invoiceRequestMapper.queryLatestStatus(
                TenantContext.require(), identity.subjectId(), orderId);
            if (invoice != null) {
                reply.append("发票申请：").append(switch (invoice) {
                    case PENDING -> "待处理。";
                    case INVOICE_ISSUED -> "已开具。";
                    case INVOICE_REJECTED -> "未通过，可联系人工客服了解原因。";
                    default -> "当前状态为 " + invoice + "。";
                });
            }
            return reply.toString();
        });
    }

    private String latestStatus(AgentInvocationIdentity identity, String orderId, String type) {
        return refundMapper.queryLatestRefundStatus(TenantContext.require(), identity.subjectId(), orderId, type);
    }

    private static String describe(String status, String approved, String completed) {
        return switch (status) {
            case PENDING -> "待人工复核。";
            case APPROVED -> approved;
            case COMPLETED -> completed;
            case DENIED -> "审核未通过。";
            default -> "当前状态为 " + status + "。";
        };
    }

    private void notifyPending(PendingWork.Kind kind, String referenceNo, String orderId, long createdAtMs) {
        if (pendingWorkPublisher != null) {
            pendingWorkPublisher.pending(new PendingWork(kind, referenceNo, orderId, createdAtMs));
        }
    }

    /** 只创建自有订单的退货申请，不承诺寄回期限或通知已经发送。 */
    @Override
    public Mono<String> submitReturn(String orderId, String reason) {
        return execute(orderId, CODE_RETURN, identity -> {
            RefundDO record = insertRefund(identity, orderId, TYPE_RETURN, null, reason, null, null);
            notifyPending(PendingWork.Kind.RETURN, record.getRefundNo(), orderId, record.getCreatedAtMs());
            return "已生成退货工单 " + record.getRefundNo() + "：订单=" + orderId
                + "，原因=" + reason + "。当前状态：待人工复核。";
        });
    }

    /** 记录换货诉求与目标规格，不把申请当成库存确认或发货。 */
    @Override
    public Mono<String> submitExchange(String orderId, String reason, String newSpec) {
        return execute(orderId, CODE_EXCHANGE, identity -> {
            RefundDO record = insertRefund(identity, orderId, TYPE_EXCHANGE, null, reason, newSpec, null);
            notifyPending(PendingWork.Kind.EXCHANGE, record.getRefundNo(), orderId, record.getCreatedAtMs());
            return "已生成换货工单 " + record.getRefundNo() + "：订单=" + orderId
                + "，申请换为「" + newSpec + "」，原因=" + reason + "。当前状态：待人工复核。";
        });
    }

    /** 只返回已经读取的订单金额，价格变动与价保资格尚无可核实的数据。 */
    @Override
    public Mono<String> checkPriceProtection(String orderId) {
        return execute(orderId, CODE_PRICE_PROTECTION, identity -> {
            OrderDO order = requireOwnedOrder(identity, orderId);
            return "订单 " + orderId + " 下单金额 " + order.getAmount().toPlainString()
                + " 元。是否符合价保条件尚未确认，需核实价格与适用规则。";
        });
    }

    /** 为真实自有订单创建待处理的发票申请，不代表发票已开具或邮件已发送。 */
    @Override
    public Mono<String> requestInvoice(String orderId, String invoiceTitle) {
        return execute(orderId, CODE_INVOICE, identity -> {
            InvoiceRequestDO record = new InvoiceRequestDO();
            record.setTenantId(TenantContext.require());
            record.setOrderId(orderId);
            record.setInvoiceTitle(invoiceTitle);
            record.setStatus(PENDING);
            record.setCreatedAtMs(System.currentTimeMillis());
            if (invoiceRequestMapper.insertForOwner(record, identity.subjectId()) != 1) {
                throw orderUnavailable();
            }
            notifyPending(PendingWork.Kind.INVOICE, String.valueOf(record.getId()), orderId, record.getCreatedAtMs());
            return "已受理订单 " + orderId + " 的发票申请，抬头=「" + invoiceTitle + "」。当前状态：待处理。";
        });
    }

    /**
     * 七个公共入口共用的身份边界：调用时捕获，订阅时使用，不读取订阅线程可能残留的其他身份。
     * USER 以外的主体缺少订单用户授权事实；不能把 API Key 指纹或后台用户 ID 当作订单用户。
     */
    private <T> Mono<T> execute(String orderId, String errorCode, Function<AgentInvocationIdentity, T> action) {
        AgentInvocationIdentity identity = AgentInvocationIdentity.capture();
        return Mono.fromSupplier(() -> {
            if (identity == null || !identity.authenticated() || identity.subjectType() != QuotaSubjectType.USER
                || !TenantContext.isValidTenantId(identity.tenantId()) || !StringUtils.hasText(identity.subjectId())) {
                throw new SecurityException("authenticated order user identity is required");
            }
            return TenantContext.callWith(identity.tenantId(), () -> action.apply(identity));
        }).doOnError(error -> log.error("aftersales operation failed, errorCode={}, orderId={}", errorCode, orderId, error))
            // 工具执行器会解包根异常；原始原因只保留在服务端日志，避免 SQL 与库内数据进入模型结果。
            .onErrorMap(DataAccessException.class,
                error -> new IllegalStateException("售后服务暂时不可用，请稍后重试。"));
    }

    private OrderDO requireOwnedOrder(AgentInvocationIdentity identity, String orderId) {
        OrderDO order = orderMapper.findOwned(TenantContext.require(), identity.subjectId(), orderId);
        if (order == null) {
            throw orderUnavailable();
        }
        return order;
    }

    /** 订单归属校验与写入由同一条 SQL 完成；影响行数为零不能报告创建成功。 */
    private RefundDO insertRefund(AgentInvocationIdentity identity, String orderId, String type,
                                  BigDecimal amount, String reason, String newSpec, String requestNo) {
        RefundDO record = new RefundDO();
        record.setTenantId(TenantContext.require());
        record.setRefundNo(type.substring(0, 2) + System.currentTimeMillis()
            + UUID.randomUUID().toString().substring(0, REFUND_NO_SUFFIX_LENGTH).toUpperCase(Locale.ROOT));
        record.setOrderId(orderId);
        record.setType(type);
        record.setStatus(PENDING);
        record.setAmount(amount);
        record.setReason(reason);
        record.setNewSpec(newSpec);
        record.setRequestNo(requestNo);
        record.setCreatedAtMs(System.currentTimeMillis());
        if (refundMapper.insertForOwner(record, identity.subjectId()) != 1) {
            throw orderUnavailable();
        }
        return record;
    }

    private static NoSuchElementException orderUnavailable() {
        return new NoSuchElementException("order not found or not owned by the authenticated user");
    }

    /** 沿用现有金额输入契约：未确认或非数值金额保存为空，不在权限修复中增加退款政策。 */
    private static BigDecimal toDecimal(String amount) {
        if (!StringUtils.hasText(amount)) {
            return null;
        }
        try {
            return new BigDecimal(amount.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
