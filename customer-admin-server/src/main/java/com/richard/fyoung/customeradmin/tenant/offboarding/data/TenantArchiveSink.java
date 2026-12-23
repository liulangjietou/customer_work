package com.richard.fyoung.customeradmin.tenant.offboarding.data;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 归档内容的去向：写进 ZIP，或只计算摘要（擦除前核对数据是否变化）。 */
public abstract class TenantArchiveSink {

    /** 写一个条目并返回其字节数与摘要；同一时刻只允许写一个条目。 */
    public WrittenEntry write(String entryName, EntryWriter writer) throws IOException {
        MessageDigest digest = sha256();
        CountingOutputStream counting = new CountingOutputStream(openEntry(entryName));
        DigestOutputStream out = new DigestOutputStream(counting, digest);
        writer.writeTo(out);
        out.flush();
        closeEntry();
        return new WrittenEntry(counting.count, HexFormat.of().formatHex(digest.digest()));
    }

    protected abstract OutputStream openEntry(String entryName) throws IOException;

    protected abstract void closeEntry() throws IOException;

    public static TenantArchiveSink zip(ZipOutputStream zip) {
        return new TenantArchiveSink() {
            @Override
            protected OutputStream openEntry(String entryName) throws IOException {
                zip.putNextEntry(new ZipEntry(entryName));
                return zip;
            }

            @Override
            protected void closeEntry() throws IOException {
                zip.closeEntry();
            }
        };
    }

    public static TenantArchiveSink digestOnly() {
        return new TenantArchiveSink() {
            @Override
            protected OutputStream openEntry(String entryName) {
                return OutputStream.nullOutputStream();
            }

            @Override
            protected void closeEntry() {
                // 没有实际条目需要收尾。
            }
        };
    }

    public static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    public record WrittenEntry(long bytes, String sha256) {
    }

    /** 实现不得关闭传入的流。 */
    @FunctionalInterface
    public interface EntryWriter {
        void writeTo(OutputStream out) throws IOException;
    }

    private static final class CountingOutputStream extends FilterOutputStream {
        private long count;

        private CountingOutputStream(OutputStream out) {
            super(out);
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
            count += len;
        }
    }
}
