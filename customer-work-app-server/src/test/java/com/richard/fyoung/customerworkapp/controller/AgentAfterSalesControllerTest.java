package com.richard.fyoung.customerworkapp.controller;

import com.richard.fyoung.customerwork.capability.aftersales.AfterSalesDeskService;
import com.richard.fyoung.customerwork.capability.approval.ApprovalRequest;
import com.richard.fyoung.customerwork.capability.approval.ApprovalStatus;
import com.richard.fyoung.customerwork.capability.approval.ApprovalType;
import com.richard.fyoung.customerwork.capability.approval.PendingApprovalService;
import com.richard.fyoung.customerwork.core.common.PageResult;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.observability.AuditSink;
import com.richard.fyoung.customerwork.safety.security.AgentAccessCredential;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.richard.fyoung.customerwork.tool.backend.entity.InvoiceRequestDO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.WebFluxTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 坐席售后端点切片测试：操作人与租户取自令牌、必填校验、状态码映射、审计留痕。
 * @author owlzhangfq@gmail.com
 */
@WebFluxTest(AgentAfterSalesController.class)
@Import({ControllerSecurityTestConfiguration.AgentAuth.class, AgentAfterSalesControllerTest.Cfg.class})
class AgentAfterSalesControllerTest {

    private static final String BASE = "/api/customer/agent/after-sales";
    private static final String SECRET = "agent-aftersales-secret";
    private static final String AGENT_ID = "agent-3";
    private static final String TENANT = "tenant-a";

    @TestConfiguration
    static class Cfg {
        @Bean
        CustomerWorkProperties customerWorkProperties() {
            CustomerWorkProperties props = new CustomerWorkProperties();
            props.getAgentAccess().setSecret(SECRET);
            return props;
        }
    }

    @Autowired
    private WebTestClient webTestClient;
    @MockBean
    private PendingApprovalService approvalService;
    @MockBean
    private AfterSalesDeskService deskService;
    @MockBean
    private AuditSink auditSink;

    @Test
    void approvals_shouldPageWithinTokenTenant() {
        ApprovalRequest request = new ApprovalRequest(
            "AP-1", ApprovalType.REFUND, "s1", "O-1", "299.00", "不想要", 1L, "RE1");
        when(approvalService.page(ApprovalStatus.PENDING, "O-1", 1, 100)).thenAnswer(invocation -> {
            assertEquals(TENANT, TenantContext.get());
            return new PageResult<>(1, List.of(request));
        });
        webTestClient.get().uri(BASE + "/approvals?status=PENDING&orderId=O-1&page=0&size=9999")
            .header("X-Agent-Token", token()).exchange()
            .expectStatus().isOk().expectBody()
            .jsonPath("$.total").isEqualTo(1)
            .jsonPath("$.items[0].refundNo").isEqualTo("RE1")
            .jsonPath("$.items[0].executionStatus").isEqualTo("NOT_APPLICABLE");
    }

    @Test
    void approve_shouldUseTokenIdentityAndAudit() {
        when(approvalService.approve("AP-1", AGENT_ID, "核实通过")).thenReturn(new ApprovalRequest(
            "AP-1", ApprovalType.REFUND, "s1", "O-1", "299.00", "不想要", 1L, "RE1"));
        post("/approvals/AP-1/approve?operator=someone-else", Map.of("note", " 核实通过 "))
            .expectStatus().isOk();
        verify(auditSink).record(eq("after-sales-decision"), argThat(fields ->
            AGENT_ID.equals(fields.get("operator")) && "AP-1".equals(fields.get("referenceNo"))));
    }

    /** 付款结果补写：只同步工单并留下操作人；工单状态与付款结果对不上时返回 409，等人工核对。 */
    @Test
    void syncWriteBack_shouldAudit_andMapMismatchTo409() {
        when(approvalService.syncWriteBack("AP-1")).thenReturn(new ApprovalRequest(
            "AP-1", ApprovalType.REFUND, "s1", "O-1", "299.00", "不想要", 1L, "RE1"));
        when(approvalService.syncWriteBack("AP-2")).thenThrow(new IllegalStateException("refund already denied"));

        post("/approvals/AP-1/sync", Map.of()).expectStatus().isOk();
        post("/approvals/AP-2/sync", Map.of()).expectStatus().isEqualTo(409);

        verify(auditSink).record(eq("after-sales-decision"), argThat(fields ->
            AGENT_ID.equals(fields.get("operator")) && "AP-1".equals(fields.get("referenceNo"))));
    }

    @Test
    void rejection_shouldRequireNote() {
        post("/approvals/AP-1/deny", Map.of("note", " ")).expectStatus().isBadRequest();
        post("/requests/RE1/deny", Map.of()).expectStatus().isBadRequest();
        post("/invoices/1/reject", Map.of()).expectStatus().isBadRequest();
        post("/invoices/1/issue", Map.of("invoiceNo", "")).expectStatus().isBadRequest();
        verifyNoInteractions(approvalService, deskService, auditSink);
    }

    @Test
    void handled_shouldMapTo409_missingTo404_disabledTo503() {
        when(deskService.isEnabled()).thenReturn(true);
        when(deskService.approve(eq("RE1"), any(), any())).thenThrow(new IllegalStateException("handled"));
        when(deskService.approve(eq("RE2"), any(), any())).thenThrow(new NoSuchElementException("missing"));
        post("/requests/RE1/approve", Map.of()).expectStatus().isEqualTo(409);
        post("/requests/RE2/approve", Map.of()).expectStatus().isNotFound();
        verifyNoInteractions(auditSink);
        when(deskService.isEnabled()).thenReturn(false);
        post("/requests/RE1/approve", Map.of()).expectStatus().isEqualTo(503);
    }

    @Test
    void issueInvoice_shouldReturnInvoiceNo() {
        InvoiceRequestDO invoice = new InvoiceRequestDO();
        invoice.setId(1L);
        invoice.setInvoiceNo("INV-1");
        when(deskService.isEnabled()).thenReturn(true);
        when(deskService.issueInvoice(1L, "INV-1", AGENT_ID, null)).thenReturn(invoice);
        post("/invoices/1/issue", Map.of("invoiceNo", "INV-1")).expectStatus().isOk()
            .expectBody().jsonPath("$.invoiceNo").isEqualTo("INV-1");
    }

    @Test
    void missingToken_shouldReturn401_andInvalidFilter400() {
        webTestClient.get().uri(BASE + "/summary").exchange().expectStatus().isUnauthorized();
        webTestClient.get().uri(BASE + "/requests?type=OTHER").header("X-Agent-Token", token())
            .exchange().expectStatus().isBadRequest();
    }

    private WebTestClient.ResponseSpec post(String path, Map<String, String> body) {
        return webTestClient.post().uri(BASE + path).header("X-Agent-Token", token()).bodyValue(body).exchange();
    }

    private static String token() {
        return AgentAccessCredential.sign(AGENT_ID, TENANT, System.currentTimeMillis() + 60_000, SECRET);
    }
}
