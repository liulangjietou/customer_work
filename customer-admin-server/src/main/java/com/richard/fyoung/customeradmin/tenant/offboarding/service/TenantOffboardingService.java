package com.richard.fyoung.customeradmin.tenant.offboarding.service;

import com.richard.fyoung.customeradmin.aiconfig.channel.RuntimePublishProperties;
import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customeradmin.governance.change.GovernedChangeType;
import com.richard.fyoung.customeradmin.governance.change.dto.GovernedChangeVO;
import com.richard.fyoung.customeradmin.governance.change.service.GovernedChangeService;
import com.richard.fyoung.customeradmin.tenant.access.TenantAccessPublishProperties;
import com.richard.fyoung.customeradmin.tenant.access.TenantAccessPublishStatus;
import com.richard.fyoung.customeradmin.tenant.access.dto.TenantAccessDeliveryVO;
import com.richard.fyoung.customeradmin.tenant.dto.TenantVO;
import com.richard.fyoung.customeradmin.tenant.entity.TenantStatus;
import com.richard.fyoung.customeradmin.tenant.offboarding.TenantOffboardingProperties;
import com.richard.fyoung.customeradmin.tenant.offboarding.TenantOffboardingStatus;
import com.richard.fyoung.customeradmin.tenant.offboarding.dto.TenantOffboardingVO;
import com.richard.fyoung.customeradmin.tenant.offboarding.entity.TenantOffboardingItem;
import com.richard.fyoung.customeradmin.tenant.offboarding.entity.TenantOffboardingTask;
import com.richard.fyoung.customeradmin.tenant.offboarding.storage.TenantArchiveStorage;
import com.richard.fyoung.customeradmin.tenant.service.TenantService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 退租归档、交付确认与擦除申请的应用服务。 */
@Service
public class TenantOffboardingService {

    private static final Logger log = LoggerFactory.getLogger(TenantOffboardingService.class);

    private final TenantService tenantService;
    private final TenantAccessPublishProperties accessPublishProperties;
    private final RuntimePublishProperties runtimePublishProperties;
    private final TenantOffboardingTaskService taskService;
    private final TenantBillingSettlementGuard settlementGuard;
    private final TenantArchiveStorage archiveStorage;
    private final GovernedChangeService governedChangeService;
    private final TenantOffboardingProperties properties;

    public TenantOffboardingService(TenantService tenantService,
                                    TenantAccessPublishProperties accessPublishProperties,
                                    RuntimePublishProperties runtimePublishProperties,
                                    TenantOffboardingTaskService taskService,
                                    TenantBillingSettlementGuard settlementGuard,
                                    TenantArchiveStorage archiveStorage,
                                    GovernedChangeService governedChangeService,
                                    TenantOffboardingProperties properties) {
        this.tenantService = tenantService;
        this.accessPublishProperties = accessPublishProperties;
        this.runtimePublishProperties = runtimePublishProperties;
        this.taskService = taskService;
        this.settlementGuard = settlementGuard;
        this.archiveStorage = archiveStorage;
        this.governedChangeService = governedChangeService;
        this.properties = properties;
    }

    /** @return 尚未发起归档时为空 */
    public TenantOffboardingVO view(Long tenantId) {
        TenantOffboardingTask task = taskService.findActive(tenantService.get(tenantId).getTenantCode());
        return task == null ? null : toVO(task);
    }

    public TenantOffboardingVO startArchive(Long tenantId, Long operatorId, String operatorName) {
        TenantVO tenant = tenantService.get(tenantId);
        if (TenantStatus.parse(tenant.getStatus()) != TenantStatus.TERMINATED) {
            throw conflict("请先将租户退租，再归档数据");
        }
        requireAccessRevoked(tenantId);
        return toVO(taskService.create(tenant.getTenantCode(), operatorId, operatorName));
    }

    public ArchiveDownload download(Long tenantId) {
        TenantOffboardingTask task = requireActive(tenantId);
        if (!task.archiveAvailable(System.currentTimeMillis())) {
            throw conflict("归档包不存在或已到期，不能下载");
        }
        try {
            InputStream content = archiveStorage.open(task.getArchiveObject());
            taskService.recordDownload(task);
            return new ArchiveDownload(content, task.getArchiveBytes(),
                "tenant-" + task.getTenantId() + "-archive.zip");
        } catch (Exception e) {
            log.error("tenant archive open failed, code={}, taskId={}",
                "TENANT-OFFBOARDING-DOWNLOAD-FAIL", task.getId(), e);
            throw new BizException(ResultCode.SYSTEM_ERROR, "归档包读取失败，请稍后重试");
        }
    }

    /** 以客户报回的摘要作为完整收到的凭据，而不是让平台人员自行勾选「已交付」。 */
    public TenantOffboardingVO confirmDelivery(Long tenantId, String sha256, String operatorName) {
        TenantOffboardingTask task = requireActive(tenantId);
        String reported = sha256.trim().toLowerCase(Locale.ROOT);
        if (!reported.equals(task.getArchiveSha256())) {
            throw new BizException(ResultCode.PARAM_INVALID, "客户报回的 SHA-256 与归档包不一致，请重新下载并核对");
        }
        taskService.confirmDelivery(task, reported, operatorName);
        return view(tenantId);
    }

    /** 提交擦除申请，由另一名管理员复核后才会执行。 */
    public GovernedChangeVO applyErase(Long tenantId, String reason, Long operatorId, String operatorName) {
        TenantOffboardingTask task = requireActive(tenantId);
        List<String> blockers = eraseBlockers(task);
        if (!blockers.isEmpty()) {
            throw conflict(String.join("；", blockers));
        }
        return governedChangeService.submit(GovernedChangeType.TENANT_ERASE,
            changeTarget(task),
            new TenantEraseCommand(task.getId(), task.getTenantId(), task.getArchiveSha256(), reason),
            operatorId, operatorName);
    }

    public TenantOffboardingVO retry(Long tenantId) {
        taskService.retry(requireActive(tenantId));
        return view(tenantId);
    }

    /** 撤权还没送达客服端时归档，会漏掉仍在写入的数据。 */
    private void requireAccessRevoked(Long tenantId) {
        if (!accessPublishProperties.deliveryEnabled(runtimePublishProperties)) {
            return;
        }
        TenantAccessDeliveryVO delivery = tenantService.latestAccessDelivery(tenantId);
        if (delivery == null || !TenantStatus.TERMINATED.name().equals(delivery.getTenantStatus())
            || !TenantAccessPublishStatus.PUBLISHED.name().equals(delivery.getStatus())) {
            throw conflict("访问撤权尚未送达客服端，请在「撤权投递」中确认后再归档");
        }
    }

    private static String changeTarget(TenantOffboardingTask task) {
        return "tenant-erase:" + task.getTenantId() + ":" + task.getId();
    }

    private List<String> eraseBlockers(TenantOffboardingTask task) {
        List<String> blockers = new ArrayList<>();
        if (task.currentStatus() != TenantOffboardingStatus.ARCHIVED) {
            blockers.add("归档尚未完成");
            return blockers;
        }
        long now = System.currentTimeMillis();
        if (!task.archiveAvailable(now)) {
            blockers.add("归档包已到期，请重新归档");
        }
        if (!task.delivered()) {
            blockers.add("尚未确认客户完整收到归档包");
        }
        long quietUntil = task.getCreatedAtMs()
            + Duration.ofMinutes(properties.getEraseQuietPeriodMinutes()).toMillis();
        if (now < quietUntil) {
            blockers.add("距可申请擦除还有 " + (Duration.ofMillis(quietUntil - now).toMinutes() + 1) + " 分钟");
        }
        if (governedChangeService.hasPending(GovernedChangeType.TENANT_ERASE, changeTarget(task))) {
            blockers.add("擦除申请已提交，等待另一名管理员复核");
        }
        LocalDate unsettled = settlementGuard.unsettledDate(task.getTenantId());
        if (unsettled != null) {
            blockers.add(unsettled + " 的账单尚未归集，请先在计费管理中归集");
        }
        return blockers;
    }

    private TenantOffboardingTask requireActive(Long tenantId) {
        TenantOffboardingTask task = taskService.findActive(tenantService.get(tenantId).getTenantCode());
        if (task == null) {
            throw conflict("该租户尚未发起归档");
        }
        return task;
    }

    private TenantOffboardingVO toVO(TenantOffboardingTask task) {
        TenantOffboardingVO vo = new TenantOffboardingVO();
        BeanUtils.copyProperties(task, vo);
        vo.setTaskId(task.getId());
        vo.setArchiveAvailable(task.archiveAvailable(System.currentTimeMillis()));
        vo.setItems(taskService.items(task.getId()).stream().map(this::toItem).toList());
        if (task.currentStatus() == TenantOffboardingStatus.ARCHIVED) {
            vo.setEraseBlockers(eraseBlockers(task));
        }
        return vo;
    }

    private TenantOffboardingVO.Item toItem(TenantOffboardingItem item) {
        TenantOffboardingVO.Item vo = new TenantOffboardingVO.Item();
        BeanUtils.copyProperties(item, vo);
        return vo;
    }

    private static BizException conflict(String message) {
        return new BizException(ResultCode.TENANT_OFFBOARDING_STATE_CONFLICT, message);
    }

    /** 内容流由响应写出后关闭。 */
    public record ArchiveDownload(InputStream content, long bytes, String filename) {
    }
}
