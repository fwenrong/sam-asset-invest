-- ============================================================================
-- V1（新基线后首个增量迁移）：交易日历管理（trade_calendar / trade_calendar_sync_log）
-- 说明：按幂等语义编写，无论目标库先执行旧版还是已含日历的新版 db/init，均可安全无错重入。
-- ============================================================================

CREATE TABLE IF NOT EXISTS `trade_calendar` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `cal_date`        DATE         NOT NULL COMMENT '自然日（YYYY-MM-DD）',
    `cal_year`        INT          NOT NULL COMMENT '年份（如 2026）',
    `day_of_week`     TINYINT      NOT NULL COMMENT '星期（1=周一 .. 7=周日）',
    `is_trading`      TINYINT      NOT NULL DEFAULT 0 COMMENT '是否交易日：0-非交易日 1-交易日（开市）',
    `is_last_week`    TINYINT      NOT NULL DEFAULT 0 COMMENT '是否本周最后交易日：0-否 1-是',
    `is_last_month`   TINYINT      NOT NULL DEFAULT 0 COMMENT '是否本月最后交易日：0-否 1-是',
    `is_last_quarter` TINYINT      NOT NULL DEFAULT 0 COMMENT '是否本季最后交易日：0-否 1-是',
    `is_last_year`    TINYINT      NOT NULL DEFAULT 0 COMMENT '是否本年最后交易日：0-否 1-是',
    `source`          VARCHAR(30)  NOT NULL DEFAULT 'init' COMMENT '来源：init-初始化 / ashareapi-自动同步 / manual-人工调整',
    `remark`          VARCHAR(200) NULL COMMENT '备注（休市原因/调整说明）',
    `creator`         VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`         VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`         TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_cal_date` (`cal_date`),
    KEY `idx_year_trading` (`cal_year`, `is_trading`, `cal_date`),
    KEY `idx_trading_date` (`is_trading`, `cal_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'A股交易日历';

CREATE TABLE IF NOT EXISTS `trade_calendar_sync_log` (
    `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `sync_year`    INT          NOT NULL COMMENT '同步年份',
    `trigger_type` VARCHAR(20)  NOT NULL COMMENT '触发方式：cron-定时 / bootstrap-启动引导 / manual-手工同步',
    `trading_days` INT          NOT NULL DEFAULT 0 COMMENT '本次更新交易日数',
    `success`      TINYINT      NOT NULL DEFAULT 0 COMMENT '0-失败或无数据 1-成功',
    `message`      VARCHAR(500) NULL COMMENT '结果说明/失败原因',
    `cost_ms`      INT          NULL COMMENT '耗时（毫秒）',
    `creator`      VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_year_time` (`sync_year`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '交易日历同步日志';

-- 系统管理下新增「交易日历」菜单（幂等）
INSERT INTO `sys_menu` (`name`, `permission`, `type`, `parent_id`, `path`, `component`, `icon`, `sort`, `status`, `creator`, `updater`)
SELECT '交易日历', NULL, 'M', p.`id`, '/system/calendar', 'system/calendar/index', 'Calendar', 5, 0, 'system', 'system'
FROM `sys_menu` p
WHERE p.`path` = '/system' AND p.`type` = 'D' AND p.`deleted` = 0
  AND NOT EXISTS (SELECT 1 FROM `sys_menu` e WHERE e.`path` = '/system/calendar' AND e.`deleted` = 0)
LIMIT 1;

-- 交易日历按钮权限（幂等）
INSERT INTO `sys_menu` (`name`, `permission`, `type`, `parent_id`, `sort`, `status`, `creator`, `updater`)
SELECT b.`name`, b.`permission`, 'B', m.`id`, b.`sort`, 0, 'system', 'system'
FROM `sys_menu` m
JOIN (
    SELECT '日历查询' AS `name`, 'system:calendar:query' AS `permission`, 1 AS `sort`
    UNION ALL SELECT '日历维护与同步', 'system:calendar:save', 2
) b
WHERE m.`path` = '/system/calendar' AND m.`type` = 'M' AND m.`deleted` = 0
  AND NOT EXISTS (SELECT 1 FROM `sys_menu` e WHERE e.`permission` = b.`permission` AND e.`deleted` = 0);

-- 绑定超级管理员角色（幂等）
INSERT IGNORE INTO `sys_role_menu` (`role_id`, `menu_id`)
SELECT 1, `id`
FROM `sys_menu`
WHERE `deleted` = 0
  AND (`path` = '/system/calendar' OR `permission` IN ('system:calendar:query', 'system:calendar:save'));
