package com.richard.fyoung.customeradmin.tenant.offboarding.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 退租数据清单中的一项（一张表或一组对象）。 */
@Data
@TableName("sys_tenant_offboarding_item")
public class TenantOffboardingItem {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantId;
    private String taskId;
    private String storeName;
    private String itemName;
    private String disposition;
    private Long archivedCount;
    private Long archivedBytes;
    private String archivedSha256;
    private Long residualCount;
    private String note;
}
