package com.richard.fyoung.customerwork.core.support;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class QueryTermsTest {

    @Test
    void chineseIsSplitIntoPairsAndFunctionWordsAreDropped() {
        assertEquals(List.of("么退", "退货"), extract("怎么退货"));
        assertEquals(List.of(), extract("是这样的吗"));
    }

    @Test
    void latinWordsAndNumbersStayWhole() {
        assertEquals(List.of("iPhone15", "屏幕"), extract("iPhone15 屏幕"));
        assertEquals(List.of("Café"), extract("Café"));
    }

    @Test
    void punctuationSeparatesTermsAndNeverBecomesOne() {
        assertEquals(List.of("发票", "运费"), extract("发票，运费？"));
        assertEquals(List.of(), extract("%_'?"));
        assertEquals(List.of(), extract(null));
    }

    @Test
    void singleCharacterIsKeptOnlyWhenItCarriesMeaning() {
        assertEquals(List.of("退"), extract("退"));
        assertEquals(List.of(), extract("的"));
    }

    @Test
    void keyTermsLeaveOutFragmentsJoinedByFunctionWords() {
        assertEquals(List.of("七天", "退货"), List.copyOf(QueryTerms.extractKeyTerms("买了七天还可以退货吗")));
        assertEquals(List.of("好评"), List.copyOf(QueryTerms.extractKeyTerms("好评")));
    }

    private static List<String> extract(String query) {
        return List.copyOf(QueryTerms.extract(query));
    }
}
