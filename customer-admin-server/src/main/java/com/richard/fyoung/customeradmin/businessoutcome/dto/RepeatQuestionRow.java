package com.richard.fyoung.customeradmin.businessoutcome.dto;

import lombok.Data;

/** 同一用户同一问题的提问统计：不同问题的个数，以及其中问过不止一次的个数。 */
@Data
public class RepeatQuestionRow {

    private Long askedQuestions;
    private Long repeatedQuestions;
}
