package com.richard.fyoung.customerwork.data.chatlog;

import com.richard.fyoung.customerwork.data.ticket.TicketActorType;
import java.util.List;
import java.util.Optional;

/**
 * 聊天消息存储 SPI（持久化扩展点）。
 *
 * <p>默认 {@link InMemoryChatMessageStore}；生产按 {@code customer-work.chat-log.store-mode=jdbc}
 * 切换为 {@link MybatisChatMessageStore}。历史查询支持基于自增主键的游标翻页（{@code beforeId}）。</p>
 * @author owlzhangfq@gmail.com
 */
public interface ChatMessageStore {

    /** 追加一条消息，返回回填了自增主键的副本。 */
    ChatMessage append(ChatMessage message);

    /** 按业务消息号精确查询，供下级资源归属校验。 */
    Optional<ChatMessage> findByMessageId(String messageId);

    /**
     * 查会话内某一方最近发出的一条消息，不受中间穿插了多少其他消息影响。
     *
     * @param beforeId 只看 id 小于该值的消息；{@code null} 表示从最新开始找
     */
    Optional<ChatMessage> findLatest(String sessionId, TicketActorType senderType, Long beforeId);

    /**
     * 查会话历史（游标翻页）。
     *
     * @param sessionId 会话
     * @param beforeId  游标：只取 id 小于该值的更早消息；{@code null} 表示取最新一页
     * @param limit     本页最大条数
     * @return 按 id 升序排列的该页消息
     */
    List<ChatMessage> findBySession(String sessionId, Long beforeId, int limit);

    /** 查工单历史（游标翻页，语义同 {@link #findBySession}）。 */
    List<ChatMessage> findByTicket(String ticketId, Long beforeId, int limit);
}
