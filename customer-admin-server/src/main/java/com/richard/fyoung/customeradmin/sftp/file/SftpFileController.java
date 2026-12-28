package com.richard.fyoung.customeradmin.sftp.file;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.richard.fyoung.customeradmin.common.result.Result;
import com.richard.fyoung.customertools.sftp.SftpPage;
import com.richard.fyoung.customertools.sftp.SftpQuery;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;

/** 文件流按字节输出，其他接口统一使用 Admin 的 Result 包装。 */
@RestController
@RequestMapping("/api/sftp")
@SaCheckPermission("sftp:view")
@RequiredArgsConstructor
public class SftpFileController {
    private final SftpOperations operations;
    private final SftpFileReader reader;
    private final SftpUploads uploads;

    @GetMapping("/list")
    public Result<SftpPage> list(@RequestParam long connectionId, @RequestParam String path,
            @RequestParam(required = false) String name, @RequestParam(required = false) String extension,
            @RequestParam(required = false) Long minSize, @RequestParam(required = false) Long maxSize,
            @RequestParam(required = false) String dateMode, @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "true") boolean descending, @RequestParam(defaultValue = "false") boolean hidden,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "100") int pageSize,
            @RequestParam(defaultValue = "false") boolean refresh) {
        return Result.success(operations.list(connectionId, path, new SftpQuery(name, extension, minSize, maxSize,
            dateMode, from, to, sort, descending, hidden, page, pageSize, refresh)));
    }

    @PostMapping("/action")
    public Result<Void> change(@RequestBody SftpOperations.Change change) {
        operations.change(change);
        return Result.success();
    }

    @GetMapping("/preview")
    public Result<FilePreview> preview(@RequestParam long connectionId, @RequestParam String path,
            @RequestParam(required = false) Long versionId, @RequestParam(defaultValue = "0") long offset,
            @RequestParam(required = false) String charset, @RequestParam(defaultValue = "0") int sheet,
            @RequestParam(defaultValue = "0") int row, @RequestParam(defaultValue = "false") boolean seek) {
        return Result.success(reader.preview(connectionId, path, versionId, new FilePreview.Options(offset, charset, sheet, row, seek)));
    }

    @GetMapping("/versions")
    public Result<List<FileHistory.Version>> versions(@RequestParam long connectionId, @RequestParam String path) {
        return Result.success(reader.versions(connectionId, path));
    }

    @PostMapping("/save")
    public Result<FilePreview> save(@RequestBody VersionedFiles.Save request) {
        return Result.success(operations.save(request));
    }

    @PostMapping("/restore")
    public Result<FilePreview> restore(@RequestBody VersionedFiles.Restore request) {
        return Result.success(operations.restore(request));
    }

    @PostMapping("/transfer")
    public Result<String> transfer(@RequestBody SftpOperations.Transfer request) {
        return Result.success(operations.transfer(request));
    }

    @GetMapping("/download")
    public void download(@RequestParam long connectionId, @RequestParam String path,
                         @RequestParam(required = false) Long versionId, @RequestParam(defaultValue = "0") long offset,
                         @RequestParam(required = false) Long length,
                         @RequestParam(required = false) Long expectedSize,
                         @RequestParam(required = false) Long expectedModifiedAt,
                         HttpServletResponse response) {
        reader.download(connectionId, path, versionId, new SftpFileReader.Range(offset, length, expectedSize, expectedModifiedAt), false, response);
    }

    @GetMapping("/media")
    public void media(@RequestParam long connectionId, @RequestParam String path,
                      @RequestParam(required = false) Long versionId, HttpServletResponse response) {
        reader.download(connectionId, path, versionId, SftpFileReader.Range.FULL, true, response);
    }

    @PostMapping("/upload")
    public Result<SftpUploads.Progress> upload(@RequestParam long connectionId, @RequestParam String path,
            @RequestParam String uploadId, @RequestParam long offset, @RequestParam long total,
            @RequestParam String conflict, @RequestParam MultipartFile file) {
        return Result.success(uploads.receive(new SftpUploads.Upload(connectionId, path, uploadId),
            offset, total, conflict, file));
    }

    @GetMapping("/upload/status")
    public Result<Long> status(@RequestParam long connectionId, @RequestParam String path,
                               @RequestParam String uploadId) {
        return Result.success(uploads.status(new SftpUploads.Upload(connectionId, path, uploadId)));
    }

    @PostMapping("/upload/cancel")
    public Result<Void> cancel(@RequestBody SftpUploads.Upload upload) {
        uploads.cancel(upload);
        return Result.success();
    }
}
