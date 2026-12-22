package com.richard.fyoung.customerchannel.access.model;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 图片类型只认文件头。 */
class ChannelImageTest {

    @Test
    void of_shouldDetectSupportedFormats() {
        assertEquals("jpg", ChannelImage.of(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1}).extension());
        assertEquals("png", ChannelImage.of(new byte[] {(byte) 0x89, 'P', 'N', 'G'}).extension());
        assertEquals("bmp", ChannelImage.of("BM12".getBytes(StandardCharsets.US_ASCII)).extension());
        assertEquals("webp", ChannelImage.of("RIFF0000WEBP".getBytes(StandardCharsets.US_ASCII)).extension());
    }

    @Test
    void of_shouldRejectAnythingElse() {
        assertThrows(IllegalArgumentException.class, () -> ChannelImage.of(null));
        assertThrows(IllegalArgumentException.class, () -> ChannelImage.of(new byte[0]));
        assertThrows(IllegalArgumentException.class,
            () -> ChannelImage.of("RIFF0000WAVE".getBytes(StandardCharsets.US_ASCII)));
    }
}
