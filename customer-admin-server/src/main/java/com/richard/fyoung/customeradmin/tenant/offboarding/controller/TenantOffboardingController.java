package com.richard.fyoung.customeradmin.tenant.offboarding.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.stp.StpUtil;
import com.richard.fyoung.customeradmin.common.log.OperationLog;
import com.richard.fyoung.customeradmin.common.result.Result;
import com.richard.fyoung.customeradmin.governance.change.dto.GovernedChangeVO;
import com.richard.fyoung.customeradmin.tenant.CrossTenantAuthority;
import com.richard.fyoung.customeradmin.tenant.offboarding.dto.DeliveryConfirmRequest;
import com.richard.fyoung.customeradmin.tenant.offboarding.dto.EraseApplyRequest;
import com.richard.fyoung.customeradmin.tenant.offboarding.dto.TenantOffboardingVO;
import com.richard.fyoung.customeradmin.tenant.offboarding.service.TenantOffboardingService;
import jakarta.validation.Valid;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 退租归档与擦除；控制面专属，每个方法在权限点之外再校验一次跨租户能力。 */
@RestController
@RequestMapping("/api/tenant/{id}/offboarding")
public class TenantOffboardingController {

    private final TenantOffboardingService offboardingService;
    private final CrossTenantAuthority crossTenantAuthority;

    public TenantOffboardingController(TenantOffboardingService offboardingService,
                                       CrossTenantAuthority crossTenantAuthority) {
        this.offboardingService = offboardingService;
        this.crossTenantAuthority = crossTenantAuthority;
    }

    @SaCheckPermission("tenant:view")
    @GetMapping
    public Result<TenantOffboardingVO> view(@PathVariable Long id) {
        crossTenantAuthority.requireCurrentUserAuthority();
        return Result.success(offboardingService.view(id));
    }

    @SaCheckPermission("tenant:offboard")
    @OperationLog(operation = "发起退租归档", target = "sys_tenant_offboarding_task")
    @PostMapping("/archive")
    public Result<TenantOffboardingVO> archive(@PathVariable Long id) {
        crossTenantAuthority.requireCurrentUserAuthority();
        return Result.success(offboardingService.startArchive(id, StpUtil.getLoginIdAsLong(), currentUsername()));
    }

    /** 归档包含租户全部业务数据，是独立的数据出口，单独授权并逐次记录。 */
    @SaCheckPermission("tenant:archive-download")
    @OperationLog(operation = "下载退租归档", target = "sys_tenant_offboarding_task")
    @GetMapping("/archive/download")
    public ResponseEntity<InputStreamResource> download(@PathVariable Long id) {
        crossTenantAuthority.requireCurrentUserAuthority();
        TenantOffboardingService.ArchiveDownload download = offboardingService.download(id);
        return ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .contentLength(download.bytes())
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .header(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename(download.filename()).build().toString())
            .body(new InputStreamResource(download.content()));
    }

    @SaCheckPermission("tenant:offboard")
    @OperationLog(operation = "确认退租归档交付", target = "sys_tenant_offboarding_task")
    @PostMapping("/delivery")
    public Result<TenantOffboardingVO> confirmDelivery(@PathVariable Long id,
                                                       @Valid @RequestBody DeliveryConfirmRequest request) {
        crossTenantAuthority.requireCurrentUserAuthority();
        return Result.success(offboardingService.confirmDelivery(id, request.sha256(), currentUsername()));
    }

    @SaCheckPermission("tenant:offboard")
    @OperationLog(operation = "申请擦除退租数据", target = "sys_tenant_offboarding_task")
    @PostMapping("/erase")
    public Result<GovernedChangeVO> applyErase(@PathVariable Long id,
                                               @Valid @RequestBody EraseApplyRequest request) {
        crossTenantAuthority.requireCurrentUserAuthority();
        return Result.success(offboardingService.applyErase(
            id, request.reason(), StpUtil.getLoginIdAsLong(), currentUsername()));
    }

    @SaCheckPermission("tenant:offboard")
    @OperationLog(operation = "重试退租任务", target = "sys_tenant_offboarding_task")
    @PostMapping("/retry")
    public Result<TenantOffboardingVO> retry(@PathVariable Long id) {
        crossTenantAuthority.requireCurrentUserAuthority();
        return Result.success(offboardingService.retry(id));
    }

    private String currentUsername() {
        return StpUtil.getTokenSession().getString("username");
    }
}
