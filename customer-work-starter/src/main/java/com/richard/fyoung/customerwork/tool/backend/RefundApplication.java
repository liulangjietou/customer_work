package com.richard.fyoung.customerwork.tool.backend;

import com.richard.fyoung.customerwork.safety.security.AgentInvocationIdentity;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 一次退款申请。
 *
 * <p>{@code requestNo} 由申请人与申请内容得出：响应丢失后用同样的内容重试得到同一个请求号，后端据此返回
 * 已受理的那一笔；同一订单退不同金额或因不同原因再退一笔，请求号不同，照常受理。
 * 请求号只在申请仍待处理期间有效，已有结论后可以用同样的内容重新申请。</p>
 *
 * @param requestNo 业务请求号（64 位十六进制）
 * @author owlzhangfq@gmail.com
 */
public record RefundApplication(String requestNo, String orderId, String amount, String reason) {

    /** 分隔各字段，避免拼接后不同内容得到同一个串。 */
    private static final String FIELD_DELIMITER = "\u001f";

    /** 由可信调用身份与申请内容生成；身份缺失时仅按内容区分，归属仍由后端校验。 */
    public static RefundApplication of(AgentInvocationIdentity identity, String orderId, String amount, String reason) {
        String applicant = identity == null ? "" : String.join(FIELD_DELIMITER,
            String.valueOf(identity.tenantId()), String.valueOf(identity.subjectType()),
            String.valueOf(identity.subjectId()));
        String content = String.join(FIELD_DELIMITER, applicant, String.valueOf(orderId),
            normalizeAmount(amount), normalizeReason(reason));
        return new RefundApplication(sha256(content), orderId, amount, reason);
    }

    /** 299、299.0 与 299.00 是同一金额。 */
    private static String normalizeAmount(String amount) {
        if (!StringUtils.hasText(amount)) {
            return "";
        }
        try {
            return new BigDecimal(amount.trim()).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException e) {
            return amount.trim();
        }
    }

    private static String normalizeReason(String reason) {
        return reason == null ? "" : reason.trim().replaceAll("\\s+", " ");
    }

    private static String sha256(String content) {
        try {
            return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
