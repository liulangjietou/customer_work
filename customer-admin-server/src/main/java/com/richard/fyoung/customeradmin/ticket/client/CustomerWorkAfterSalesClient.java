package com.richard.fyoung.customeradmin.ticket.client;

import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customeradmin.ticket.dto.AfterSalesHandleRequest;
import com.richard.fyoung.customeradmin.ticket.dto.AfterSalesPageQuery;
import com.richard.fyoung.customeradmin.ticket.dto.AfterSalesPageResult;
import com.richard.fyoung.customeradmin.ticket.dto.AfterSalesRejectRequest;
import com.richard.fyoung.customeradmin.ticket.dto.AfterSalesRequestVO;
import com.richard.fyoung.customeradmin.ticket.dto.AfterSalesSummaryVO;
import com.richard.fyoung.customeradmin.ticket.dto.InvoiceIssueRequest;
import com.richard.fyoung.customeradmin.ticket.dto.InvoiceRequestVO;
import com.richard.fyoung.customeradmin.ticket.dto.RefundApprovalVO;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import java.util.Optional;

/**
 * 封装对 8080 售后处理台接口的调用；坐席身份与异常翻译与 {@link CustomerWorkTicketClient} 一致。
 * @author owlzhangfq@gmail.com
 */
@Component
public class CustomerWorkAfterSalesClient {

    private static final String BASE_PATH = "/api/customer/agent/after-sales";
    private static final String APPROVALS_PATH = BASE_PATH + "/approvals";
    private static final String REQUESTS_PATH = BASE_PATH + "/requests";
    private static final String INVOICES_PATH = BASE_PATH + "/invoices";

    private static final ParameterizedTypeReference<AfterSalesPageResult<RefundApprovalVO>> APPROVAL_PAGE =
        new ParameterizedTypeReference<>() {
        };
    private static final ParameterizedTypeReference<AfterSalesPageResult<AfterSalesRequestVO>> REQUEST_PAGE =
        new ParameterizedTypeReference<>() {
        };
    private static final ParameterizedTypeReference<AfterSalesPageResult<InvoiceRequestVO>> INVOICE_PAGE =
        new ParameterizedTypeReference<>() {
        };

    private final RestClient restClient;

    public CustomerWorkAfterSalesClient(RestClient customerWorkRestClient) {
        this.restClient = customerWorkRestClient;
    }

    public AfterSalesSummaryVO summary() {
        return CustomerWorkTicketClient.execute(() -> restClient.get().uri(BASE_PATH + "/summary")
            .retrieve().body(AfterSalesSummaryVO.class), ResultCode.AFTER_SALES_STATE_CONFLICT);
    }

    public AfterSalesPageResult<RefundApprovalVO> pageApprovals(AfterSalesPageQuery query) {
        return page(APPROVALS_PATH, query, APPROVAL_PAGE);
    }

    public RefundApprovalVO approve(String id, AfterSalesHandleRequest request) {
        return post(APPROVALS_PATH + "/{id}/approve", id, request, RefundApprovalVO.class);
    }

    public RefundApprovalVO deny(String id, AfterSalesRejectRequest request) {
        return post(APPROVALS_PATH + "/{id}/deny", id, request, RefundApprovalVO.class);
    }

    public RefundApprovalVO confirmExecution(String id) {
        return post(APPROVALS_PATH + "/{id}/confirm-execution", id, null, RefundApprovalVO.class);
    }

    public RefundApprovalVO syncWriteBack(String id) {
        return post(APPROVALS_PATH + "/{id}/sync", id, null, RefundApprovalVO.class);
    }

    public AfterSalesPageResult<AfterSalesRequestVO> pageRequests(AfterSalesPageQuery query) {
        return page(REQUESTS_PATH, query, REQUEST_PAGE);
    }

    public AfterSalesRequestVO approveRequest(String refundNo, AfterSalesHandleRequest request) {
        return post(REQUESTS_PATH + "/{id}/approve", refundNo, request, AfterSalesRequestVO.class);
    }

    public AfterSalesRequestVO denyRequest(String refundNo, AfterSalesRejectRequest request) {
        return post(REQUESTS_PATH + "/{id}/deny", refundNo, request, AfterSalesRequestVO.class);
    }

    public AfterSalesRequestVO completeRequest(String refundNo, AfterSalesHandleRequest request) {
        return post(REQUESTS_PATH + "/{id}/complete", refundNo, request, AfterSalesRequestVO.class);
    }

    public AfterSalesPageResult<InvoiceRequestVO> pageInvoices(AfterSalesPageQuery query) {
        return page(INVOICES_PATH, query, INVOICE_PAGE);
    }

    public InvoiceRequestVO issueInvoice(long id, InvoiceIssueRequest request) {
        return post(INVOICES_PATH + "/{id}/issue", id, request, InvoiceRequestVO.class);
    }

    public InvoiceRequestVO rejectInvoice(long id, AfterSalesRejectRequest request) {
        return post(INVOICES_PATH + "/{id}/reject", id, request, InvoiceRequestVO.class);
    }

    private <T> AfterSalesPageResult<T> page(String path, AfterSalesPageQuery query,
                                             ParameterizedTypeReference<AfterSalesPageResult<T>> type) {
        return CustomerWorkTicketClient.execute(() -> restClient.get()
            .uri(builder -> builder.path(path)
                .queryParamIfPresent("type", text(query.getType()))
                .queryParamIfPresent("status", text(query.getStatus()))
                .queryParamIfPresent("orderId", text(query.getOrderId()))
                .queryParam("page", query.getPageNum())
                .queryParam("size", query.getPageSize())
                .build())
            .retrieve().body(type), ResultCode.AFTER_SALES_STATE_CONFLICT);
    }

    private <T> T post(String path, Object id, Object body, Class<T> type) {
        return CustomerWorkTicketClient.execute(() -> {
            RestClient.RequestBodySpec spec = restClient.post().uri(path, id);
            if (body != null) {
                spec.body(body);
            }
            return spec.retrieve().body(type);
        }, ResultCode.AFTER_SALES_STATE_CONFLICT);
    }

    private static Optional<String> text(String value) {
        return Optional.ofNullable(value).filter(StringUtils::hasText);
    }
}
