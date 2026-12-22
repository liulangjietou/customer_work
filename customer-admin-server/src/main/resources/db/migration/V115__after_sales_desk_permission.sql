-- 售后处理台：退款审批、退货 / 换货申请、发票申请的统一入口，数据全部在客服端库，后台只作代理。
-- 退款审批直接决定是否付款，单列权限点；不给已有业务角色隐式授权，由管理员在角色权限中明确授予。
INSERT INTO `sys_permission` (`parent_id`, `perm_name`, `perm_code`, `type`, `path`, `icon`, `icon_type`, `sort`)
SELECT `p`.`id`, '售后处理', 'after-sales', 1, '/ticket/after-sales', 'RefreshLeft', 'library', 3
FROM `sys_permission` `p`
WHERE `p`.`perm_code` = 'ticket'
  AND NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `perm_code` = 'after-sales');

INSERT INTO `sys_permission` (`parent_id`, `perm_name`, `perm_code`, `type`, `sort`)
SELECT `p`.`id`, '查看售后处理', 'after-sales:view', 2, 1
FROM `sys_permission` `p`
WHERE `p`.`perm_code` = 'after-sales'
  AND NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `perm_code` = 'after-sales:view');

INSERT INTO `sys_permission` (`parent_id`, `perm_name`, `perm_code`, `type`, `sort`)
SELECT `p`.`id`, '处理售后申请与发票', 'after-sales:handle', 2, 2
FROM `sys_permission` `p`
WHERE `p`.`perm_code` = 'after-sales'
  AND NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `perm_code` = 'after-sales:handle');

INSERT INTO `sys_permission` (`parent_id`, `perm_name`, `perm_code`, `type`, `sort`)
SELECT `p`.`id`, '审批退款', 'after-sales:approve', 2, 3
FROM `sys_permission` `p`
WHERE `p`.`perm_code` = 'after-sales'
  AND NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `perm_code` = 'after-sales:approve');
