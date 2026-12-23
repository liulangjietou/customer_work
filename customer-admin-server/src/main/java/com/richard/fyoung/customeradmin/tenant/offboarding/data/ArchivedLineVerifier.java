package com.richard.fyoung.customeradmin.tenant.offboarding.data;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 逐行核对现有数据是否都已在归档包里。
 *
 * <p>整体摘要变了不等于有数据没交付：保留期清理会在归档后继续删旧记录。
 * 被删掉的行客户已经拿到，只有新增或改动过的行才说明归档过期。</p>
 */
public class ArchivedLineVerifier extends TenantArchiveSink {

    private final Map<String, Set<String>> archivedLines;
    private final Set<String> drifted = new TreeSet<>();

    private ArchivedLineVerifier(Map<String, Set<String>> archivedLines) {
        this.archivedLines = archivedLines;
    }

    /** 从归档包读入指定条目的逐行摘要；只读取需要核对的条目，避免整包进内存。 */
    public static ArchivedLineVerifier load(InputStream archive, Set<String> entryNames) throws IOException {
        Map<String, Set<String>> lines = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(archive)) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entryNames.contains(entry.getName())) {
                    Set<String> digests = new HashSet<>();
                    zip.transferTo(new LineDigestStream(digests::add));
                    lines.put(entry.getName(), digests);
                }
            }
        }
        return new ArchivedLineVerifier(lines);
    }

    /** 含有未归档行的条目。 */
    public Set<String> drifted() {
        return drifted;
    }

    @Override
    protected OutputStream openEntry(String entryName) {
        Set<String> known = archivedLines.get(entryName);
        return known == null ? OutputStream.nullOutputStream() : new LineDigestStream(line -> {
            if (!known.contains(line)) {
                drifted.add(entryName);
            }
        });
    }

    @Override
    protected void closeEntry() {
        // 每行都以换行结束，没有残留内容需要处理。
    }

    private static final class LineDigestStream extends OutputStream {
        private final MessageDigest digest = sha256();
        private final Consumer<String> lines;

        private LineDigestStream(Consumer<String> lines) {
            this.lines = lines;
        }

        @Override
        public void write(int b) {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) {
            int start = offset;
            for (int i = offset; i < offset + length; i++) {
                if (bytes[i] == '\n') {
                    digest.update(bytes, start, i - start);
                    lines.accept(HexFormat.of().formatHex(digest.digest()));
                    start = i + 1;
                }
            }
            digest.update(bytes, start, offset + length - start);
        }
    }
}
