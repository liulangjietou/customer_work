package com.richard.fyoung.customeradmin.sftp.connection;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.richard.fyoung.customeradmin.common.log.OperationLog;
import com.richard.fyoung.customeradmin.common.result.Result;
import com.richard.fyoung.customeradmin.sftp.connection.SftpActivity.Locations;
import com.richard.fyoung.customeradmin.sftp.connection.SftpActivity.Log;
import com.richard.fyoung.customeradmin.sftp.connection.SftpActivity.Subjects;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static com.richard.fyoung.customeradmin.sftp.connection.SftpConnectionService.CONFIGURE;

/** 管理端连接和个人目录入口。配置操作还需控制面身份，不能从连接授权推导配置权限。 */
@RestController
@RequestMapping("/api/sftp")
@SaCheckPermission(SftpConnectionController.VIEW)
@RequiredArgsConstructor
public class SftpConnectionController {
    static final String VIEW = "sftp:view";
    private final SftpConnectionService service;
    private final SftpAllowlistService allowlist;

    public record Target(String host, int port) {}
    public record Bookmark(long connectionId, String path) {}

    /** 仅控制面管理员可查看整个平台共用的内网白名单。 */
    @SaCheckPermission({VIEW, CONFIGURE})
    @GetMapping("/allowlist")
    public Result<SftpAllowlistService.Settings> allowlist() {
        return Result.success(allowlist.settings());
    }

    /** 开关与主机列表一并更新，下一次建链使用最新配置。 */
    @SaCheckPermission({VIEW, CONFIGURE})
    @OperationLog(operation = "更新 SFTP 内网白名单", target = "tool_sftp_allowlist")
    @PutMapping("/allowlist")
    public Result<SftpAllowlistService.Settings> saveAllowlist(@RequestBody @Valid SftpAllowlistService.Update request) {
        return Result.success(allowlist.save(request));
    }

    @GetMapping("/connections")
    public Result<List<SftpConnectionView>> list() {
        return Result.success(service.list());
    }

    @GetMapping("/subjects")
    public Result<Subjects> subjects() {
        return Result.success(service.subjects());
    }

    @SaCheckPermission({VIEW, CONFIGURE})
    @PostMapping("/connections/fingerprint")
    public Result<String> fingerprint(@RequestBody Target target) {
        return Result.success(service.fingerprint(target.host(), target.port()));
    }

    @SaCheckPermission({VIEW, CONFIGURE})
    @PostMapping("/connections/test")
    public Result<Void> test(@RequestBody @Valid SftpConnectionDraft request) {
        service.test(request);
        return Result.success();
    }

    @SaCheckPermission({VIEW, CONFIGURE})
    @PostMapping("/connections")
    public Result<SftpConnectionView> create(@RequestBody @Valid SftpConnectionDraft request) {
        return Result.success(service.save(null, request));
    }

    @SaCheckPermission({VIEW, CONFIGURE})
    @PutMapping("/connections/{id}")
    public Result<SftpConnectionView> update(@PathVariable long id, @RequestBody @Valid SftpConnectionDraft request) {
        return Result.success(service.save(id, request));
    }

    @PutMapping("/connections/{id}/grants")
    public Result<Void> share(@PathVariable long id, @RequestBody List<SftpGrant> grants) {
        service.share(id, grants);
        return Result.success();
    }

    @SaCheckPermission({VIEW, CONFIGURE})
    @DeleteMapping("/connections/{id}")
    public Result<Void> delete(@PathVariable long id) {
        service.delete(id);
        return Result.success();
    }

    @GetMapping("/locations")
    public Result<Locations> locations() {
        return Result.success(service.locations());
    }

    @PostMapping("/bookmarks")
    public Result<Void> bookmark(@RequestBody Bookmark bookmark) {
        service.bookmark(bookmark.connectionId(), bookmark.path());
        return Result.success();
    }

    @DeleteMapping("/bookmarks/{id}")
    public Result<Void> unbookmark(@PathVariable long id) {
        service.unbookmark(id);
        return Result.success();
    }

    @GetMapping("/connections/{id}/logs")
    public Result<List<Log>> logs(@PathVariable long id) {
        return Result.success(service.logs(id));
    }
}
