package com.richard.fyoung.customeradmin.sftp.file;

import com.richard.fyoung.customertools.sftp.SftpFailure;
import com.richard.fyoung.customertools.sftp.preview.TextDocument;
import com.richard.fyoung.customertools.sftp.preview.WorkbookPreview;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

record FilePreview(String kind, long size, long modifiedAt, long offset, long nextOffset, String charset,
                   String text, String revision, boolean editable, List<String> sheets,
                   List<List<String>> rows, boolean more) {
    static final int MEDIA_LIMIT = 32 * 1024 * 1024;
    record Options(long offset, String charset, int sheet, int row, boolean seek) {
        static final Options FIRST = new Options(0, null, 0, 0, false);
    }

    static String mediaType(String path) {
        return switch (extension(path)) {
            case "jpg", "jpeg" -> "image/jpeg";
            case "png" -> "image/png";
            case "webp" -> "image/webp";
            case "gif" -> "image/gif";
            case "pdf" -> "application/pdf";
            default -> null;
        };
    }

    static boolean workbook(String path) {
        return List.of("xls", "xlsx").contains(extension(path));
    }

    private static String extension(String path) {
        return path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    }

    static FilePreview read(String path, long size, long time, Options options, boolean current, InputStream in)
            throws IOException {
        long start = options.offset();
        if (start < 0 || start > size) {
            throw new SftpFailure("文件偏移无效，请刷新后重试");
        }
        String media = mediaType(path);
        if (media != null) {
            return simple(size > MEDIA_LIMIT ? "binary" : media.startsWith("image/") ? "image" : "pdf", size, time);
        }
        if (workbook(path)) {
            if (size > WorkbookPreview.MAX_BYTES || start != 0) {
                return simple("binary", size, time);
            }
            WorkbookPreview book = WorkbookPreview.read(in.readNBytes((int) size), options.sheet(), options.row());
            return new FilePreview("excel", size, time, 0, size, "", "", "", false,
                book.sheets(), book.rows(), book.more());
        }
        if (options.seek()) {
            in = new BufferedInputStream(in);
            start = lineStart(in, seekStart(options, size), size);
        }
        boolean whole = size <= TextDocument.EDIT_LIMIT && start == 0;
        int length = whole ? (int) size : (int) Math.min(size - start, TextDocument.PAGE_SIZE);
        byte[] page = in.readNBytes(length);
        if (page.length != length) {
            throw new SftpFailure("读取期间文件已变化，请刷新");
        }
        // 尽量让 CSV 和对账文本的一行在同一页；超长行仍按字节分页，避免无限读。
        if (start + length < size) {
            for (int i = page.length - 1; i >= 0; i--) {
                if (page[i] == '\n') {
                    page = Arrays.copyOf(page, i + 1);
                    break;
                }
            }
        }
        TextDocument doc = TextDocument.decode(page, options.charset(), start + page.length == size);
        if (doc == null) {
            return simple("binary", size, time);
        }
        long next = start + doc.bytes();
        return new FilePreview("text", size, time, start, next, doc.charset(), doc.text(), doc.revision(),
            current && size <= SftpUploads.MAX_BYTES && (whole || size > TextDocument.EDIT_LIMIT && doc.bytes() > 0), List.of(), List.of(), next < size);
    }

    static long seekStart(Options options, long size) {
        if (!options.seek()) {
            return options.offset();
        }
        return Math.max(0, Math.min(options.offset(), size - TextDocument.PAGE_SIZE));
    }

    /** 从目标位置后第一行开始，末段从距文件结尾一页处寻找行首。 */
    private static long lineStart(InputStream in, long target, long size) throws IOException {
        if (target == 0) {
            return 0;
        }
        long limit = Math.min(target + TextDocument.PAGE_SIZE, size - 1);
        for (long pos = target; pos < limit; pos++) {
            if (in.read() == '\n') {
                return pos + 1;
            }
        }
        throw new SftpFailure("附近没有可定位的完整行，请使用上一段或下一段");
    }

    private static FilePreview simple(String kind, long size, long time) {
        return new FilePreview(kind, size, time, 0, size, "", "", "", false, List.of(), List.of(), false);
    }
}
