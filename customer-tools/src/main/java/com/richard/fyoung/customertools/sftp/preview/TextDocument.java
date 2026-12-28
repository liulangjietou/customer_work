package com.richard.fyoung.customertools.sftp.preview;

import com.richard.fyoung.customertools.sftp.SftpFailure;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 严格转码，保留 BOM 和原始换行，不用问号代替不能编码的字符。 */
public record TextDocument(String text, String charset, int bytes, String revision) {
    public static final int EDIT_LIMIT = 2 * 1024 * 1024;
    public static final int PAGE_SIZE = 256 * 1024;

    private static final Pattern LINE_BREAK = Pattern.compile("\r\n?|\n");
    private static final Charset GB18030 = Charset.forName("GB18030");

    private static Charset encoding(String name) {
        return switch (name.toUpperCase(Locale.ROOT)) {
            case "UTF-8", "UTF8" -> StandardCharsets.UTF_8;
            case "GBK" -> Charset.forName("GBK");
            case "GB18030" -> GB18030;
            default -> throw new SftpFailure("仅支持 UTF-8、GBK 和 GB18030 编码");
        };
    }

    /** 一页尾部被切开的多字节字符留给下一页，返回实际消耗的字节数。 */
    public static TextDocument decode(byte[] data, String requested, boolean last) {
        boolean automatic = requested == null || requested.isBlank();
        Charset[] candidates = automatic ? new Charset[]{StandardCharsets.UTF_8, GB18030}
                : new Charset[]{encoding(requested)};
        for (byte b : data) {
            if (b == 0) {
                return null;
            }
        }
        for (Charset cs : candidates) {
            ByteBuffer in = ByteBuffer.wrap(data);
            CharBuffer out = CharBuffer.allocate(data.length);
            if (!cs.newDecoder().decode(in, out, last).isError() && (!last || !in.hasRemaining())) {
                // 边界处尚未解码的字节属于下一页，保存此页时不能把它们计入冲突校验。
                byte[] consumed = in.hasRemaining() ? Arrays.copyOf(data, in.position()) : data;
                return new TextDocument(out.flip().toString(), cs.name(), in.position(), sha256(consumed));
            }
        }
        if (!automatic) {
            throw new SftpFailure("无法按指定编码读取，请切换编码后重试");
        }
        return null;
    }

    /** 编辑仅允许完整且无损的文本；保留原文件的统一换行格式。 */
    public static byte[] encode(String text, String charset, byte[] original) {
        if (text == null || text.length() > EDIT_LIMIT || text.indexOf('\0') >= 0) {
            throw new SftpFailure("仅支持不超过 2 MiB 的文本编辑");
        }
        Charset cs = encoding(charset == null || charset.isBlank() ? "UTF-8" : charset);
        if (original != null) {
            TextDocument before = decode(original, cs.name(), true);
            if (before == null || !Arrays.equals(before.text().getBytes(cs), original)) {
                throw new SftpFailure("原文件无法无损转码，请下载后修改");
            }
            if (before.text().startsWith("\uFEFF") && !text.startsWith("\uFEFF")) {
                text = "\uFEFF" + text;
            }
            text = restoreLineEndings(text, before.text());
        }
        try {
            ByteBuffer buffer = cs.newEncoder().encode(CharBuffer.wrap(text));
            if (buffer.remaining() > EDIT_LIMIT) {
                throw new SftpFailure("编码后超过 2 MiB，请改用上传");
            }
            byte[] result = new byte[buffer.remaining()];
            buffer.get(result);
            return result;
        } catch (CharacterCodingException e) {
            throw new SftpFailure("内容包含当前编码无法表示的字符，未写入文件", e);
        }
    }

    /** 编辑器会归一化换行。按原文件逐行还原，新增行沿用最近的换行格式。 */
    private static String restoreLineEndings(String text, String original) {
        if (!original.contains("\r") && !original.contains("\n")) {
            return text;
        }
        Matcher old = LINE_BREAK.matcher(original);
        Matcher edited = LINE_BREAK.matcher(text);
        String separator = "\n";
        StringBuilder result = new StringBuilder(text.length());
        while (edited.find()) {
            if (old.find()) {
                separator = old.group();
            }
            edited.appendReplacement(result, separator);
        }
        return edited.appendTail(result).toString();
    }

    /** 传输和历史版本共用相同的内容摘要算法。 */
    public static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 短文件传字节数组直接计算十六进制版本标识。 */
    public static String sha256(byte[] bytes) {
        return HexFormat.of().formatHex(digest().digest(bytes));
    }
}
