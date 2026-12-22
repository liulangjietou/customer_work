package com.richard.fyoung.customeradmin.ticket.client;

import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customeradmin.ticket.dto.OrderDetailVO;
import com.richard.fyoung.customeradmin.ticket.dto.OrderPageQuery;
import com.richard.fyoung.customeradmin.ticket.dto.OrderPageResult;
import com.richard.fyoung.customeradmin.ticket.dto.TicketMessageVO;
import com.richard.fyoung.customeradmin.ticket.dto.TicketPageQuery;
import com.richard.fyoung.customeradmin.ticket.dto.TicketPageResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * {@link CustomerWorkTicketClient} 单测：用 {@link MockRestServiceServer} mock 8080 坐席 API，
 * 覆盖 200 正常解析、409→{@link ResultCode#TICKET_STATE_CONFLICT}、连接异常→
 * {@link ResultCode#CUSTOMER_WORK_UNAVAILABLE}。
 * @author owlzhangfq@gmail.com
 */
class CustomerWorkTicketClientTest {

    private static final String BASE_URL = "http://localhost:8080";

    private MockRestServiceServer server;
    private CustomerWorkTicketClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new CustomerWorkTicketClient(builder.build());
    }

    @Test
    void page_shouldParse200Body() {
        server.expect(requestTo(containsString("/api/customer/agent/tickets?")))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess(
                "{\"total\":2,\"items\":[{\"id\":\"TK-1001\",\"status\":\"OPEN\",\"assignee\":\"alice\"}]}",
                MediaType.APPLICATION_JSON));

        TicketPageQuery query = new TicketPageQuery();
        query.setStatus("OPEN");
        TicketPageResult result = client.page(query);

        assertEquals(2, result.getTotal());
        assertEquals(1, result.getItems().size());
        assertEquals("TK-1001", result.getItems().get(0).getId());
        assertEquals("OPEN", result.getItems().get(0).getStatus());
        assertEquals("alice", result.getItems().get(0).getAssignee());
        server.verify();
    }

    @Test
    void assistMustReadTicketScopedEvidenceWithoutPosting() {
        server.expect(requestTo(BASE_URL + "/api/customer/agent/tickets/TK-1/assist"))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess("""
                {"ticketId":"TK-1","summary":{"oneLineSummary":"用户咨询进度","userIntent":"查询进度",
                "emotion":null,"triedSolutions":[],"pendingIssues":[],"suggestedNextStep":"先查证",
                "suggestedReply":"我会先核对记录","fromModel":false,
                "evidence":{"version":"summary-v1:a","generatedAtMs":1789000000000,"historyLimit":30,
                "truncated":false,"sources":[{"id":12,"messageId":"message-12","senderType":"USER",
                "excerpt":"退款进度如何","createdAtMs":1789000000000,"truncated":false}]}}}
                """, MediaType.APPLICATION_JSON));
        var result = client.assist("TK-1");
        assertEquals("TK-1", result.ticketId());
        assertEquals("summary-v1:a", result.summary().evidence().version());
        assertEquals("退款进度如何", result.summary().evidence().sources().get(0).excerpt());
        assertEquals(false, result.summary().fromModel());
        server.verify();
    }

    @Test
    void executionMustReadTicketScopedSteps() {
        server.expect(requestTo(BASE_URL + "/api/customer/agent/tickets/TK-1/execution"))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess("""
                {"ticketId":"TK-1","dialogStage":"PROCESSING","recorded":true,"complete":true,
                "steps":[{"type":"tool-call","tool":"queryOrder","createdAtMs":1}]}
                """, MediaType.APPLICATION_JSON));
        var result = client.execution("TK-1");
        assertEquals("PROCESSING", result.dialogStage());
        assertEquals("queryOrder", result.steps().get(0).tool());
        server.verify();
    }

    @Test
    void messages_shouldParse200JsonArray() {
        server.expect(requestTo(containsString("/api/customer/agent/tickets/TK-1007/messages")))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess(
                "[{\"id\":10,\"ticketId\":\"TK-1007\",\"senderType\":\"USER\",\"content\":\"hi\"}]",
                MediaType.APPLICATION_JSON));

        List<TicketMessageVO> messages = client.messages("TK-1007", null, 20);

        assertEquals(1, messages.size());
        assertEquals(10L, messages.get(0).getId());
        assertEquals("TK-1007", messages.get(0).getTicketId());
        assertEquals("USER", messages.get(0).getSenderType());
        server.verify();
    }

    @Test
    void claim_shouldMapConflictToBizException() {
        server.expect(requestTo(containsString("/api/customer/agent/tickets/TK-1005/claim")))
            .andExpect(method(HttpMethod.POST))
            .andRespond(withStatus(HttpStatus.CONFLICT));

        BizException ex = assertThrows(BizException.class, () -> client.claim("TK-1005"));
        assertEquals(ResultCode.TICKET_STATE_CONFLICT, ex.getResultCode());
        server.verify();
    }

    @Test
    void replyKeepsClientIdentityAndReturnsSavedCursor() {
        server.expect(requestTo(BASE_URL + "/api/customer/agent/tickets/TK-1/reply"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.content()
                .json("{\"content\":\"原始回复\",\"clientMsgId\":\"reply-1\"}"))
            .andRespond(withSuccess("{\"id\":31,\"messageId\":\"REQ-31\",\"content\":\"原始回复\"}", MediaType.APPLICATION_JSON));
        TicketMessageVO saved = client.reply("TK-1", "原始回复", "reply-1");
        assertEquals(31L, saved.getId());
        assertEquals("REQ-31", saved.getMessageId());
        server.verify();
    }

    @Test
    void receiptKeepsMissingSeparateFromFailedRead() {
        server.expect(requestTo(BASE_URL + "/api/customer/agent/tickets/TK-1/receipts/reply-1"))
            .andRespond(withSuccess("{\"clientMsgId\":\"reply-1\",\"message\":null}", MediaType.APPLICATION_JSON));
        org.junit.jupiter.api.Assertions.assertNull(client.receipt("TK-1", "reply-1").message());
        server.verify();
        server.reset();
        server.expect(requestTo(BASE_URL + "/api/customer/agent/tickets/TK-1/receipts/reply-1"))
            .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        assertEquals(ResultCode.CUSTOMER_WORK_UNAVAILABLE,
            assertThrows(BizException.class, () -> client.receipt("TK-1", "reply-1")).getResultCode());
        server.verify();
    }

    @Test
    void replyDeniedByAssigneeGuardRemainsForbidden() {
        server.expect(requestTo(BASE_URL + "/api/customer/agent/tickets/TK-1/reply"))
            .andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertEquals(ResultCode.FORBIDDEN,
            assertThrows(BizException.class, () -> client.reply("TK-1", "hello", "reply-1")).getResultCode());
    }

    @Test
    void pageOrders_shouldParse200Body() {
        server.expect(requestTo(containsString("/api/customer/agent/orders?")))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess(
                "{\"total\":1,\"items\":[{\"orderId\":\"O-1\",\"username\":\"alice\",\"amount\":\"299.00\","
                    + "\"status\":\"待发货\"}]}",
                MediaType.APPLICATION_JSON));

        OrderPageQuery query = new OrderPageQuery();
        query.setUsername("alice");
        OrderPageResult result = client.pageOrders(query);

        assertEquals(1, result.getTotal());
        assertEquals("O-1", result.getItems().get(0).getOrderId());
        assertEquals("alice", result.getItems().get(0).getUsername());
        assertEquals("299.00", result.getItems().get(0).getAmount());
        server.verify();
    }

    @Test
    void orderDetail_shouldMapNotFoundToBizException() {
        server.expect(requestTo(containsString("/api/customer/agent/orders/O-404")))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withStatus(HttpStatus.NOT_FOUND));

        BizException ex = assertThrows(BizException.class, () -> client.orderDetail("O-404"));
        assertEquals(ResultCode.ORDER_NOT_FOUND, ex.getResultCode());
        server.verify();
    }

    @Test
    void orderDetail_shouldParse200Body() {
        server.expect(requestTo(containsString("/api/customer/agent/orders/O-1")))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess(
                "{\"orderId\":\"O-1\",\"logisticsTrace\":\"[已揽收]\",\"status\":\"已发货\"}",
                MediaType.APPLICATION_JSON));

        OrderDetailVO detail = client.orderDetail("O-1");
        assertEquals("O-1", detail.getOrderId());
        assertEquals("[已揽收]", detail.getLogisticsTrace());
        server.verify();
    }

    @Test
    void cancelOrder_shouldMapConflictToBizException() {
        server.expect(requestTo(containsString("/api/customer/agent/orders/O-1/cancel")))
            .andExpect(method(HttpMethod.POST))
            .andRespond(withStatus(HttpStatus.CONFLICT));

        BizException ex = assertThrows(BizException.class, () -> client.cancelOrder("O-1", "太晚"));
        assertEquals(ResultCode.ORDER_STATE_CONFLICT, ex.getResultCode());
        server.verify();
    }

    @Test
    void modifyOrderAddress_shouldMapNotFoundToBizException() {
        server.expect(requestTo(containsString("/api/customer/agent/orders/O-404/modify-address")))
            .andExpect(method(HttpMethod.POST))
            .andRespond(withStatus(HttpStatus.NOT_FOUND));

        BizException ex = assertThrows(BizException.class, () -> client.modifyOrderAddress("O-404", "x"));
        assertEquals(ResultCode.ORDER_NOT_FOUND, ex.getResultCode());
        server.verify();
    }

    @Test
    void detail_shouldMapConnectionFailureToBizException() {
        server.expect(requestTo(containsString("/api/customer/agent/tickets/TK-1009")))
            .andRespond(request -> {
                throw new IOException("connection refused");
            });

        BizException ex = assertThrows(BizException.class, () -> client.detail("TK-1009"));
        assertEquals(ResultCode.CUSTOMER_WORK_UNAVAILABLE, ex.getResultCode());
        server.verify();
    }
}
