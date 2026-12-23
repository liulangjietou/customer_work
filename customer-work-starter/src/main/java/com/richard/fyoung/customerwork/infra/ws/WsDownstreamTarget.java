package com.richard.fyoung.customerwork.infra.ws;

/**
 * 下行广播的目标类型。
 *
 * <p>用户与坐席是两套 ID 空间，同一个 ID 值指的是不同的人——
 * 混用会把消息投递给错误的对象，这与主体配额那边 {@code USER} 与 {@code ADMIN_USER}
 * 必须分开是同一个理由。</p>
 *
 * @author owlzhangfq@gmail.com
 */
public enum WsDownstreamTarget {

    /** 终端用户连接。 */
    USER,

    /** 坐席连接。 */
    AGENT,

    /** 某租户的全部在线坐席，id 是租户键。新工单与售后待办必须到达每个副本上的坐席。 */
    TENANT_AGENTS,

    /** 用户在别的副本建立了新连接，本副本更早的连接应收尾；内容是建连次序而不是帧。 */
    USER_TAKEOVER,

    /** 坐席在别的副本建立了新连接，本副本更早的连接应收尾；内容是建连次序而不是帧。 */
    AGENT_TAKEOVER,

    /** 发送方有一段时间没能广播出去，请各副本通知自己的连接补拉记录；不携带 id 与帧内容。 */
    RESYNC
}
