package com.richard.fyoung.customertools.sftp.preview;

import com.richard.fyoung.customertools.sftp.SftpFailure;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkbookPreviewTest {
    @Test
    void xlsAndXlsxUseFormattedCacheAndHandleBlankCellsAndRows() throws IOException {
        for (boolean xlsx : new boolean[]{false, true}) {
            byte[] file;
            try (Workbook book = xlsx ? new XSSFWorkbook() : new HSSFWorkbook()) {
                book.createSheet("汇总");
                var sheet = book.createSheet("还款");
                var row = sheet.createRow(0);
                row.createCell(0).setCellValue("000000000000000001");
                var number = row.createCell(2);
                number.setCellValue(123.4);
                var format = book.createCellStyle();
                format.setDataFormat(book.createDataFormat().getFormat("0.00"));
                number.setCellStyle(format);
                var formula = row.createCell(3);
                formula.setCellFormula("C1+1");
                formula.setCellValue(99);
                sheet.createRow(200).createCell(0).setCellValue("下一页");
                file = save(book);
            }
            WorkbookPreview first = WorkbookPreview.read(file, 1, 0);
            assertThat(first.sheets()).containsExactly("汇总", "还款");
            assertThat(first.rows()).hasSize(200);
            assertThat(first.rows().get(0)).containsExactly("000000000000000001", "", "123.40", "99");
            assertThat(first.rows().get(1)).isEmpty();
            assertThat(first.more()).isTrue();
            WorkbookPreview next = WorkbookPreview.read(file, 1, 200);
            assertThat(next.rows()).containsExactly(List.of("下一页"));
            assertThat(next.more()).isFalse();
            assertThatThrownBy(() -> WorkbookPreview.read(file, 2, 0)).isInstanceOf(SftpFailure.class);
        }
    }

    @Test
    void rejectsCorruptFilesAndTooManyColumns() throws IOException {
        assertThatThrownBy(() -> WorkbookPreview.read(new byte[]{1}, 0, 0)).isInstanceOf(SftpFailure.class);
        try (var workbook = new XSSFWorkbook()) {
            workbook.createSheet().createRow(0).createCell(512).setCellValue("超出限制");
            byte[] file = save(workbook);
            assertThatThrownBy(() -> WorkbookPreview.read(file, 0, 0))
                    .isInstanceOf(SftpFailure.class).hasMessageContaining("512");
        }
    }

    @Test
    void checksTotalExpandedSizeBeforeOpeningWorkbook() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("test.xml"));
            byte[] block = new byte[1024 * 1024];
            for (int i = 0; i < 33; i++) {
                zip.write(block);
            }
        }
        assertThatThrownBy(() -> WorkbookPreview.read(bytes.toByteArray(), 0, 0))
                .isInstanceOf(SftpFailure.class).hasMessageContaining("32 MiB");
    }

    private static byte[] save(Workbook book) throws IOException {
        var bytes = new ByteArrayOutputStream();
        book.write(bytes);
        return bytes.toByteArray();
    }
}
