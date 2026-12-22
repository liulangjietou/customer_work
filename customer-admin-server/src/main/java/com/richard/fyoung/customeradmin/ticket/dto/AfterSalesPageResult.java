package com.richard.fyoung.customeradmin.ticket.dto;

import java.util.List;

/**
 * 售后处理台分页结果，沿用 8080 的 {@code total/items} 契约。
 *
 * @param <T> 行类型
 * @author owlzhangfq@gmail.com
 */
public record AfterSalesPageResult<T>(long total, List<T> items) {
}
