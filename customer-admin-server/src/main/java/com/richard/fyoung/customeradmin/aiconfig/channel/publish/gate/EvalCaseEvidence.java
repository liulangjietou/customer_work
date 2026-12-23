package com.richard.fyoung.customeradmin.aiconfig.channel.publish.gate;

import java.util.Set;

/**
 * 一次评测运行的参评证据：要么能列出实际参评的用例，要么说明为什么无法核实。
 *
 * @param executedCaseIds 实际参评的用例 ID；无法核实时为空集合
 * @param failure         无法核实的原因；可以核实时为 null
 * @author owlzhangfq@gmail.com
 */
public record EvalCaseEvidence(Set<String> executedCaseIds, String failure) {

    public static EvalCaseEvidence verified(Set<String> executedCaseIds) {
        return new EvalCaseEvidence(Set.copyOf(executedCaseIds), null);
    }

    public static EvalCaseEvidence unverifiable(String failure) {
        return new EvalCaseEvidence(Set.of(), failure);
    }
}
