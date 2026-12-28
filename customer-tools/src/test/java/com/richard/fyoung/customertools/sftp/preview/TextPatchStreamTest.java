package com.richard.fyoung.customertools.sftp.preview;

import com.richard.fyoung.customertools.sftp.SftpFailure;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.Arrays;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TextPatchStreamTest {
    @Test
    void splitMultibyteCharacterDoesNotEnterRevisionOfPreviousPage() throws Exception {
        byte[] original = "左A中右".getBytes(UTF_8);
        TextDocument page = TextDocument.decode(Arrays.copyOfRange(original, 3, 6), "UTF-8", false);
        assertThat(page.text()).isEqualTo("A");
        try (var stream = new TextPatchStream(new ByteArrayInputStream(original), 3, 3 + page.bytes(),
                page.revision(), "新内容", "UTF-8")) {
            assertThat(stream.readAllBytes()).isEqualTo("左新内容中右".getBytes(UTF_8));
        }
    }

    @Test
    void refusesChangedPageEvenWhenItsLengthIsTheSame() throws Exception {
        try (var stream = new TextPatchStream(new ByteArrayInputStream("old".getBytes(UTF_8)), 0, 3,
                TextDocument.sha256("123".getBytes(UTF_8)), "", "UTF-8")) {
            assertThatThrownBy(stream::readAllBytes).isInstanceOf(SftpFailure.class).hasMessageContaining("变动");
        }
    }
}
