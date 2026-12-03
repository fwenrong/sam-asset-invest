-- ============================================================================
-- V2（新基线后增量迁移）：操作审计日志菜单 + 用户安全策略字段（密码有效期 / MFA）
-- 说明：采用 MySQL 8.4 幂等动态 SQL 编写，兼容旧版与新版 db/init 基线库。
-- ============================================================================

-- 1. sys_user 安全策略字段：密码更新时间、首次/重置强制改密标记、MFA 开关与密钥
SET @c1 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'sys_user' AND column_name = 'password_update_time');
SET @s1 = IF(@c1 = 0, 'ALTER TABLE `sys_user` ADD COLUMN `password_update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT ''密码最后修改时间'' AFTER `status`', 'SELECT 1');
PREPARE stmt1 FROM @s1; EXECUTE stmt1; DEALLOCATE PREPARE stmt1;

SET @c2 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'sys_user' AND column_name = 'must_change_password');
SET @s2 = IF(@c2 = 0, 'ALTER TABLE `sys_user` ADD COLUMN `must_change_password` TINYINT NOT NULL DEFAULT 0 COMMENT ''是否必须改密：0-否 1-是'' AFTER `password_update_time`', 'SELECT 1');
PREPARE stmt2 FROM @s2; EXECUTE stmt2; DEALLOCATE PREPARE stmt2;

SET @c3 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'sys_user' AND column_name = 'mfa_enabled');
SET @s3 = IF(@c3 = 0, 'ALTER TABLE `sys_user` ADD COLUMN `mfa_enabled` TINYINT NOT NULL DEFAULT 0 COMMENT ''是否开启 MFA（TOTP）：0-否 1-是'' AFTER `must_change_password`', 'SELECT 1');
PREPARE stmt3 FROM @s3; EXECUTE stmt3; DEALLOCATE PREPARE stmt3;

SET @c4 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'sys_user' AND column_name = 'mfa_secret');
SET @s4 = IF(@c4 = 0, 'ALTER TABLE `sys_user` ADD COLUMN `mfa_secret` VARCHAR(64) NULL COMMENT ''TOTP Base32 密钥'' AFTER `mfa_enabled`', 'SELECT 1');
PREPARE stmt4 FROM @s4; EXECUTE stmt4; DEALLOCATE PREPARE stmt4;

-- 2. sys_oper_log 模块与结果索引（幂等）
SET @i1 = (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'sys_oper_log' AND index_name = 'idx_module_result');
SET @si1 = IF(@i1 = 0, 'ALTER TABLE `sys_oper_log` ADD KEY `idx_module_result` (`module`, `result_code`, `create_time`)', 'SELECT 1');
PREPARE stmt5 FROM @si1; EXECUTE stmt5; DEALLOCATE PREPARE stmt5;

-- 3. 系统管理下新增「操作日志」菜单与按钮权限（幂等）
INSERT INTO `sys_menu` (`name`, `permission`, `type`, `parent_id`, `path`, `component`, `icon`, `sort`, `status`, `creator`, `updater`)
SELECT '操作日志', NULL, 'M', p.`id`, '/system/oper-log', 'system/oper-log/index', 'Document', 6, 0, 'system', 'system'
FROM `sys_menu` p
WHERE p.`path` = '/system' AND p.`type` = 'D' AND p.`deleted` = 0
  AND NOT EXISTS (SELECT 1 FROM `sys_menu` e WHERE e.`path` = '/system/oper-log' AND e.`deleted` = 0)
LIMIT 1;

INSERT INTO `sys_menu` (`name`, `permission`, `type`, `parent_id`, `sort`, `status`, `creator`, `updater`)
SELECT '日志查询', 'system:oper-log:query', 'B', m.`id`, 1, 0, 'system', 'system'
FROM `sys_menu` m
WHERE m.`path` = '/system/oper-log' AND m.`type` = 'M' AND m.`deleted` = 0
  AND NOT EXISTS (SELECT 1 FROM `sys_menu` e WHERE e.`permission` = 'system:oper-log:query' AND e.`deleted` = 0)
LIMIT 1;

INSERT IGNORE INTO `sys_role_menu` (`role_id`, `menu_id`)
SELECT 1, `id`
FROM `sys_menu`
WHERE `deleted` = 0
  AND (`path` = '/system/oper-log' OR `permission` = 'system:oper-log:query');
