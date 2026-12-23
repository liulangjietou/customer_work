package com.richard.fyoung.customerwork.data.ticket;

/**
 * 用户开启会话（新建或重开）的结果。
 *
 * @param ticket   未被占用时为本次开启的工单；被占用时为用户正在进行的那一张
 * @param occupied 用户已有另一个进行中的会话，本次没有开启
 * @author owlzhangfq@gmail.com
 */
public record SessionOpening(Ticket ticket, boolean occupied) {
}
