package com.richard.fyoung.customertools.sftp.preview;

import com.richard.fyoung.customertools.sftp.SftpFailure;
import org.junit.jupiter.api.Test;

import java.nio.charset.Charset;
import java.util.Arrays;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TextDocumentTest {
    @Test
    void preservesBomAndTheOriginalLineSeparatorAcrossEditorNormalization() {
        for (String end : new String[]{"\r\n", "\n", "\r"}) {
            byte[] original = ("\uFEFF订单" + end + "01").getBytes(UTF_8);
            for (String editor : new String[]{"订单\r\n02", "订单\n02"}) {
                byte[] saved = TextDocument.encode(editor, "UTF-8", original);
                assertThat(new String(saved, UTF_8)).isEqualTo("\uFEFF订单" + end + "02");
                TextDocument updated = TextDocument.decode(saved, null, true);
                assertThat(updated.revision()).isNotEqualTo(TextDocument.decode(original, null, true).revision());
            }
        }
    }

    @Test
    void preservesMixedLineEndingsByPosition() {
        byte[] original = "a\r\nb\nc\rd".getBytes(UTF_8);
        byte[] result = TextDocument.encode("a\nx\nc\nd\ne", "UTF-8", original);
        assertThat(new String(result, UTF_8)).isEqualTo("a\r\nx\nc\rd\re");
    }

    @Test
    void keepsGbkAndGb18030AndRejectsUnrepresentableCharacters() {
        Charset gbk = Charset.forName("GBK");
        byte[] original = "中文|01".getBytes(gbk);
        assertThat(TextDocument.decode(original, null, true).text()).isEqualTo("中文|01");
        assertThat(TextDocument.encode("中文|02", "gbk", original)).isEqualTo("中文|02".getBytes(gbk));
        assertThatThrownBy(() -> TextDocument.encode("文😀", "GBK", original)).isInstanceOf(SftpFailure.class);
        byte[] saved = TextDocument.encode("文😀", "GB18030", original);
        assertThat(TextDocument.decode(saved, "GB18030", true).text()).isEqualTo("文😀");
    }

    @Test
    void dropsNoCharacterWhenSplittingUtf8AndGb18030MidSequence() {
        for (String encoding : new String[]{"UTF-8", "GB18030"}) {
            byte[] source = "1😀2".getBytes(Charset.forName(encoding));
            for (int split = 2; split < 5; split++) {
                TextDocument head = TextDocument.decode(Arrays.copyOf(source, split), encoding, false);
                assertThat(head.bytes()).isOne();
                TextDocument rest = TextDocument.decode(Arrays.copyOfRange(source, head.bytes(), source.length),
                        encoding, true);
                assertThat(head.text() + rest.text()).isEqualTo("1😀2");
            }
        }
    }

    @Test
    void blocksBinaryInvalidAndOversizedEdits() {
        byte[] binary = {1, 0, 2};
        assertThat(TextDocument.decode(binary, null, true)).isNull();
        assertThatThrownBy(() -> TextDocument.encode("abc", null, binary)).isInstanceOf(SftpFailure.class);
        assertThatThrownBy(() -> TextDocument.encode("a\0b", null, null)).isInstanceOf(SftpFailure.class);
        assertThatThrownBy(() -> TextDocument.decode(new byte[]{-1}, "UTF-8", true)).isInstanceOf(SftpFailure.class);
        assertThatThrownBy(() -> TextDocument.decode(binary, "unknown", true)).isInstanceOf(SftpFailure.class);
        assertThatThrownBy(() -> TextDocument.encode("字".repeat(TextDocument.EDIT_LIMIT / 2), "UTF-8", null))
                .isInstanceOf(SftpFailure.class);
        assertThat(TextDocument.decode(new byte[0], null, true).text()).isEmpty();
    }
}
