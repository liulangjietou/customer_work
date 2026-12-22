package com.richard.fyoung.customerwork.capability.assist;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customerwork.infra.diagnostics.SessionDiagnostic;
import com.richard.fyoung.customerwork.observability.AuditRecord;

import java.util.List;

/**
 * 工单对应会话里智能体的处理过程，供坐席判断它做到了哪一步。
 *
 * <p>只给出步骤类型、时间和工具名。审计原文含工具入参、答复正文与内部报错，不下发给浏览器。</p>
 *
 * @param dialogStage 当前对话阶段；读取失败时为 {@code null}
 * @param recorded    是否保存了处理过程；{@code false} 表示系统没有开启记录，而不是没有处理过
 * @param complete    各项是否都读取成功
 * @param steps       最近的步骤，最新在前
 * @author owlzhangfq@gmail.com
 */
public record TicketExecutionView(String ticketId, String dialogStage, boolean recorded, boolean complete,
                                  List<Step> steps) {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 单个步骤；{@code tool} 仅在涉及工具时有值。 */
    public record Step(String type, String tool, long createdAtMs) {
    }

    public static TicketExecutionView of(String ticketId, SessionDiagnostic diagnostic) {
        return new TicketExecutionView(ticketId, diagnostic.getDialogStage(), diagnostic.isAuditAvailable(),
            diagnostic.getDegradedSources().isEmpty(),
            diagnostic.getRecentAudit().stream().map(TicketExecutionView::toStep).toList());
    }

    private static Step toStep(AuditRecord record) {
        return new Step(record.eventType(), toolName(record.eventData()), record.createdAtMs());
    }

    private static String toolName(String eventData) {
        if (eventData == null) {
            return null;
        }
        try {
            JsonNode tool = MAPPER.readTree(eventData).path("tool");
            return tool.isTextual() ? tool.asText() : null;
        } catch (Exception e) {
            // 单条记录损坏时仍展示步骤本身
            return null;
        }
    }
}
