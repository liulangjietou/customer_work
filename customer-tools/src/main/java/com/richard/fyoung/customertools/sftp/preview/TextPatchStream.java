package com.richard.fyoung.customertools.sftp.preview;

import com.richard.fyoung.customertools.sftp.SftpFailure;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/** 只在内存中保留被替换的一页，原文前后部分按原字节通过，不经过字符转码。 */
public final class TextPatchStream extends InputStream {
    private final InputStream source;
    private final int oldLength;
    private final String revision;
    private final String text;
    private final String charset;
    private long prefix;
    private ByteArrayInputStream replacement;

    public TextPatchStream(InputStream source, long offset, long nextOffset, String revision,
                           String text, String charset) {
        if (offset < 0 || nextOffset <= offset || nextOffset - offset > TextDocument.PAGE_SIZE) {
            throw new SftpFailure("编辑范围无效，请重新打开文件");
        }
        this.source = source;
        this.prefix = offset;
        this.oldLength = (int) (nextOffset - offset);
        this.revision = revision;
        this.text = text;
        this.charset = charset;
    }

    @Override
    public int read(byte[] bytes, int off, int len) throws IOException {
        Objects.checkFromIndexSize(off, len, bytes.length);
        if (len == 0) {
            return 0;
        }
        if (prefix > 0) {
            int count = source.read(bytes, off, (int) Math.min(prefix, len));
            if (count < 0) {
                throw new SftpFailure("原文件已截短，请重新打开");
            }
            prefix -= count;
            return count;
        }
        if (replacement == null) {
            byte[] original = source.readNBytes(oldLength);
            if (original.length != oldLength || !TextDocument.sha256(original).equals(revision)) {
                throw new SftpFailure("原文已变动，请重新打开文件并对比");
            }
            replacement = new ByteArrayInputStream(TextDocument.encode(text, charset, original));
        }
        return replacement.available() > 0 ? replacement.read(bytes, off, len) : source.read(bytes, off, len);
    }

    @Override
    public int read() throws IOException {
        byte[] single = new byte[1];
        return read(single, 0, 1) < 0 ? -1 : Byte.toUnsignedInt(single[0]);
    }

    @Override
    public void close() throws IOException {
        source.close();
    }
}
