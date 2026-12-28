package com.richard.fyoung.customertools.sftp.preview;

import com.richard.fyoung.customertools.sftp.SftpFailure;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipInputStream;

/** Excel 只展示文件中已有的值，不执行公式或打开外部引用。 */
public record WorkbookPreview(List<String> sheets, List<List<String>> rows, boolean more) {
    public static final int MAX_BYTES = 12 * 1024 * 1024;
    private static final int MAX_EXPANDED_BYTES = 32 * 1024 * 1024;
    private static final int PAGE_ROWS = 200;
    private static final int MAX_COLUMNS = 512;
    private static final int MAX_CHARACTERS = 2_000_000;

    /** 限制解压后的总大小，避免用超高压缩率的工作簿耗尽堆。 */
    private static void checkExpansion(byte[] bytes) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            byte[] buffer = new byte[8192];
            int entries = 0;
            int total = 0;
            while (zip.getNextEntry() != null) {
                if (++entries > 4096) {
                    throw new SftpFailure("工作簿内部文件过多，请下载查看");
                }
                int n;
                while ((n = zip.read(buffer)) != -1) {
                    total += n;
                    if (total > MAX_EXPANDED_BYTES) {
                        throw new SftpFailure("工作簿展开后超过 32 MiB，请下载查看");
                    }
                }
            }
        }
    }

    /** 工作表索引、起始行号从零开始，单次最多显示一页。 */
    public static WorkbookPreview read(byte[] bytes, int sheetIndex, int firstRow) {
        if (bytes.length > MAX_BYTES || firstRow < 0 || firstRow > 1_048_575 || sheetIndex < 0) {
            throw new SftpFailure("工作簿超过 12 MiB 或分页参数不正确");
        }
        try {
            checkExpansion(bytes);
            try (Workbook book = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
                if (sheetIndex >= book.getNumberOfSheets()) {
                    throw new SftpFailure("工作表不存在");
                }
                List<String> names = new ArrayList<>();
                book.forEach(s -> names.add(s.getSheetName()));
                return page(book.getSheetAt(sheetIndex), firstRow, names);
            }
        } catch (SftpFailure e) {
            throw e;
        } catch (Exception e) {
            throw new SftpFailure("无法读取工作簿，请检查文件格式或是否设置了密码", e);
        }
    }

    private static WorkbookPreview page(Sheet sheet, int first, List<String> names) {
        DataFormatter format = new DataFormatter(Locale.CHINA);
        format.setUseCachedValuesForFormulaCells(true);
        int end = Math.min(sheet.getLastRowNum() + 1, first + PAGE_ROWS);
        if (sheet.getPhysicalNumberOfRows() == 0) {
            return new WorkbookPreview(names, List.of(), false);
        }
        List<List<String>> rows = new ArrayList<>();
        int characters = 0;
        for (int r = first; r < end; r++) {
            Row row = sheet.getRow(r);
            List<String> cells = new ArrayList<>();
            rows.add(cells);
            if (row == null) {
                continue;
            }
            if (row.getLastCellNum() > MAX_COLUMNS) {
                throw new SftpFailure("工作表超过 512 列，请下载查看");
            }
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String value = format.formatCellValue(row.getCell(c));
                characters += value.length();
                if (characters > MAX_CHARACTERS) {
                    throw new SftpFailure("当前页内容过多，请下载查看");
                }
                cells.add(value);
            }
        }
        return new WorkbookPreview(names, rows, end <= sheet.getLastRowNum());
    }
}
