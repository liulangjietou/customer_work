package com.richard.fyoung.customerchannel.access.model;

import java.util.Arrays;

/**
 * 从渠道平台取回的一张图片。
 *
 * <p>平台返回的文件名与 Content-Type 都不可靠（微信甚至不给扩展名），类型一律按文件头判定；
 * 认不出的内容直接拒绝，不带着错误的扩展名往后传。</p>
 * @author owlzhangfq@gmail.com
 */
public record ChannelImage(byte[] data, String extension) {

    private static final int HEADER_BYTES = 12;

    public static ChannelImage of(byte[] data) {
        String extension = data == null ? null : detect(Arrays.copyOf(data, HEADER_BYTES));
        if (extension == null) {
            throw new IllegalArgumentException("channel image format is not supported");
        }
        return new ChannelImage(data, extension);
    }

    public String fileName() {
        return "image." + extension;
    }

    private static String detect(byte[] head) {
        if (startsWith(head, 0, 0xFF, 0xD8, 0xFF)) {
            return "jpg";
        }
        if (startsWith(head, 0, 0x89, 'P', 'N', 'G')) {
            return "png";
        }
        if (startsWith(head, 0, 'R', 'I', 'F', 'F') && startsWith(head, 8, 'W', 'E', 'B', 'P')) {
            return "webp";
        }
        return startsWith(head, 0, 'B', 'M') ? "bmp" : null;
    }

    private static boolean startsWith(byte[] head, int offset, int... expected) {
        for (int i = 0; i < expected.length; i++) {
            if ((head[offset + i] & 0xFF) != expected[i]) {
                return false;
            }
        }
        return true;
    }
}
