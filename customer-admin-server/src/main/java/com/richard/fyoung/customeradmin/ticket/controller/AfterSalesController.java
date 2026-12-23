package com.richard.fyoung.customeradmin.ticket.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.richard.fyoung.customeradmin.common.log.OperationLog;
import com.richard.fyoung.customeradmin.common.result.Result;
import com.richard.fyoung.customeradmin.ticket.client.CustomerWorkAfterSalesClient;
import com.richard.fyoung.customeradmin.ticket.dto.AfterSalesHandleRequest;
import com.richard.fyoung.customeradmin.ticket.dto.AfterSalesPageQuery;
import com.richard.fyoung.customeradmin.ticket.dto.AfterSalesPageResult;
import com.richard.fyoung.customeradmin.ticket.dto.AfterSalesRejectRequest;
import com.richard.fyoung.customeradmin.ticket.dto.AfterSalesRequestVO;
import com.richard.fyoung.customeradmin.ticket.dto.AfterSalesSummaryVO;
import com.richard.fyoung.customeradmin.ticket.dto.InvoiceIssueRequest;
import com.richard.fyoung.customeradmin.ticket.dto.InvoiceRequestVO;
import com.richard.fyoung.customeradmin.ticket.dto.RefundApprovalVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 售后处理台：退款审批、退货 / 换货等售后申请、发票申请，全部代理到 8080 的坐席接口。
 *
 * <p>退款审批单列权限点 {@code after-sales:approve}：它直接决定是否付款，不随日常处理权限一并授予。</p>
 * @author owlzhangfq@gmail.com
 */
@RestController
@RequestMapping("/api/ticket/after-sales")
public class AfterSalesController {

    private static final String TARGET = "after_sales_desk";

    private final CustomerWorkAfterSalesClient client;

    public AfterSalesController(CustomerWorkAfterSalesClient client) {
        this.client = client;
    }

    @SaCheckPermission("after-sales:view")
    @GetMapping("/summary")
    public Result<AfterSalesSummaryVO> summary() {
        return Result.success(client.summary());
    }

    @SaCheckPermission("after-sales:view")
    @GetMapping("/approvals")
    public Result<AfterSalesPageResult<RefundApprovalVO>> approvals(AfterSalesPageQuery query) {
        return Result.success(client.pageApprovals(query));
    }

    @SaCheckPermission("after-sales:approve")
    @OperationLog(operation = "通过退款审批", target = TARGET)
    @PostMapping("/approvals/{id}/approve")
    public Result<RefundApprovalVO> approve(@PathVariable String id,
                                            @Valid @RequestBody(required = false) AfterSalesHandleRequest request) {
        return Result.success(client.approve(id, request));
    }

    @SaCheckPermission("after-sales:approve")
    @OperationLog(operation = "拒绝退款审批", target = TARGET)
    @PostMapping("/approvals/{id}/deny")
    public Result<RefundApprovalVO> deny(@PathVariable String id, @Valid @RequestBody AfterSalesRejectRequest request) {
        return Result.success(client.deny(id, request));
    }

    @SaCheckPermission("after-sales:approve")
    @OperationLog(operation = "登记退款已付出", target = TARGET)
    @PostMapping("/approvals/{id}/confirm-execution")
    public Result<RefundApprovalVO> confirmExecution(@PathVariable String id) {
        return Result.success(client.confirmExecution(id));
    }

    @SaCheckPermission("after-sales:approve")
    @OperationLog(operation = "重新同步售后工单", target = TARGET)
    @PostMapping("/approvals/{id}/sync")
    public Result<RefundApprovalVO> syncWriteBack(@PathVariable String id) {
        return Result.success(client.syncWriteBack(id));
    }

    @SaCheckPermission("after-sales:view")
    @GetMapping("/requests")
    public Result<AfterSalesPageResult<AfterSalesRequestVO>> requests(AfterSalesPageQuery query) {
        return Result.success(client.pageRequests(query));
    }

    @SaCheckPermission("after-sales:handle")
    @OperationLog(operation = "通过售后申请", target = TARGET)
    @PostMapping("/requests/{refundNo}/approve")
    public Result<AfterSalesRequestVO> approveRequest(@PathVariable String refundNo,
                                                      @Valid @RequestBody(required = false) AfterSalesHandleRequest request) {
        return Result.success(client.approveRequest(refundNo, request));
    }

    @SaCheckPermission("after-sales:handle")
    @OperationLog(operation = "拒绝售后申请", target = TARGET)
    @PostMapping("/requests/{refundNo}/deny")
    public Result<AfterSalesRequestVO> denyRequest(@PathVariable String refundNo,
                                                   @Valid @RequestBody AfterSalesRejectRequest request) {
        return Result.success(client.denyRequest(refundNo, request));
    }

    @SaCheckPermission("after-sales:handle")
    @OperationLog(operation = "登记售后申请已完成", target = TARGET)
    @PostMapping("/requests/{refundNo}/complete")
    public Result<AfterSalesRequestVO> completeRequest(@PathVariable String refundNo,
                                                       @Valid @RequestBody(required = false) AfterSalesHandleRequest request) {
        return Result.success(client.completeRequest(refundNo, request));
    }

    @SaCheckPermission("after-sales:view")
    @GetMapping("/invoices")
    public Result<AfterSalesPageResult<InvoiceRequestVO>> invoices(AfterSalesPageQuery query) {
        return Result.success(client.pageInvoices(query));
    }

    @SaCheckPermission("after-sales:handle")
    @OperationLog(operation = "登记发票已开具", target = TARGET)
    @PostMapping("/invoices/{id}/issue")
    public Result<InvoiceRequestVO> issueInvoice(@PathVariable long id,
                                                 @Valid @RequestBody InvoiceIssueRequest request) {
        return Result.success(client.issueInvoice(id, request));
    }

    @SaCheckPermission("after-sales:handle")
    @OperationLog(operation = "驳回发票申请", target = TARGET)
    @PostMapping("/invoices/{id}/reject")
    public Result<InvoiceRequestVO> rejectInvoice(@PathVariable long id,
                                                  @Valid @RequestBody AfterSalesRejectRequest request) {
        return Result.success(client.rejectInvoice(id, request));
    }
}
