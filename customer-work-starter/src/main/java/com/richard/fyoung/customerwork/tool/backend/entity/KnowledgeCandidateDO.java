package com.richard.fyoung.customerwork.tool.backend.entity;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 常见问题的检索候选：条目本身加上它命中了多少个检索词。
 * @author owlzhangfq@gmail.com
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class KnowledgeCandidateDO extends KnowledgeDO {

    /** 关键词、标题、正文合起来命中的检索词个数。 */
    private int matchedTerms;
}
