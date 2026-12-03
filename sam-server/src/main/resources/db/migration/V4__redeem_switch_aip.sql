-- ============================================================================
-- V4：按份额赎回与全额清仓、基金转换订单、定投计划与执行记录
-- 说明：采用 MySQL 8.4 幂等动态 SQL 编写，兼容存量升级与 db/init 新库基线。
-- ============================================================================

-- 1. trade_order 增加 redeem_mode（0-按金额 1-按份额 2-全额清仓）
SET @c_to_rm = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND column_name = 'redeem_mode');
SET @s_to_rm = IF(@c_to_rm = 0, 'ALTER TABLE `trade_order` ADD COLUMN `redeem_mode` TINYINT NOT NULL DEFAULT 0 COMMENT ''赎回模式：0-按金额 1-按份额 2-全额清仓'' AFTER `biz_type`', 'SELECT 1');
PREPARE st FROM @s_to_rm; EXECUTE st; DEALLOCATE PREPARE st;

-- 2. 基金转换订单表
CREATE TABLE IF NOT EXISTS `fund_switch_order` (
    `id`                BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `switch_no`         VARCHAR(30)   NOT NULL COMMENT '转换单号（ZH+yyMMdd+8位流水）',
    `customer_id`       BIGINT        NOT NULL COMMENT '客户 ID',
    `customer_name`     VARCHAR(100)  NOT NULL COMMENT '客户名称',
    `from_product_id`   BIGINT        NOT NULL COMMENT '转出产品 ID',
    `from_product_code` VARCHAR(10)   NOT NULL COMMENT '转出产品代码',
    `from_product_name` VARCHAR(100)  NOT NULL COMMENT '转出产品名称',
    `to_product_id`     BIGINT        NOT NULL COMMENT '转入产品 ID',
    `to_product_code`   VARCHAR(10)   NOT NULL COMMENT '转入产品代码',
    `to_product_name`   VARCHAR(100)  NOT NULL COMMENT '转入产品名称',
    `switch_mode`       TINYINT       NOT NULL DEFAULT 0 COMMENT '转换方式：0-按份额 1-全额转出',
    `switch_shares`     DECIMAL(26,8) NOT NULL COMMENT '转出份额',
    `frozen_shares`     DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT '在途冻结转出份额',
    `apply_date`        DATE          NOT NULL COMMENT '申请日（T 日）',
    `confirm_date`      DATE          NULL COMMENT '预计/实际确认日（T+1）',
    `from_nav`          DECIMAL(26,8) NULL COMMENT '转出确认净值',
    `to_nav`            DECIMAL(26,8) NULL COMMENT '转入确认净值',
    `out_amount`        BIGINT        NULL COMMENT '转出总金额（分）',
    `out_fee`           BIGINT        NULL COMMENT '转出赎回费（分）',
    `in_fee`            BIGINT        NULL COMMENT '转入申购补差费（分）',
    `in_net_amount`     BIGINT        NULL COMMENT '实际转入净额（分）',
    `in_shares`         DECIMAL(26,8) NULL COMMENT '确认转入份额',
    `fee_remark`        VARCHAR(160)  NULL COMMENT '费率适用说明',
    `status`            VARCHAR(20)   NOT NULL COMMENT '状态：SUBMIT-待确认 CONFIRMED-已确认 CANCELLED-已撤单',
    `cancel_reason`     VARCHAR(200)  NULL COMMENT '撤单原因',
    `remark`            VARCHAR(200)  NULL COMMENT '备注',
    `client_req_id`     VARCHAR(64)   NULL COMMENT '客户端幂等键',
    `creator`           VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`           VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`           TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_switch_no` (`switch_no`),
    UNIQUE KEY `uk_switch_client_req` (`client_req_id`),
    KEY `idx_switch_customer` (`customer_id`, `status`),
    KEY `idx_switch_status_id` (`status`, `id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '基金转换订单';

-- 3. 定投计划与执行记录表
CREATE TABLE IF NOT EXISTS `aip_plan` (
    `id`                    BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `plan_no`               VARCHAR(30)  NOT NULL COMMENT '计划编号（DT+yyMMdd+8位流水）',
    `customer_id`           BIGINT       NOT NULL COMMENT '客户 ID',
    `customer_name`         VARCHAR(100) NOT NULL COMMENT '客户名称',
    `product_id`            BIGINT       NOT NULL COMMENT '产品 ID',
    `product_code`          VARCHAR(10)  NOT NULL COMMENT '产品代码',
    `product_name`          VARCHAR(100) NOT NULL COMMENT '产品名称',
    `fund_account_id`       BIGINT       NULL COMMENT '指定扣款资金账户（空则取主户）',
    `amount`                BIGINT       NOT NULL COMMENT '每期定投金额（分）',
    `cycle_type`            VARCHAR(16)  NOT NULL COMMENT '定投周期：DAILY-每日 WEEKLY-每周 MONTHLY-每月',
    `cycle_value`           INT          NOT NULL DEFAULT 1 COMMENT '周期值：WEEKLY=1..7; MONTHLY=1..28; DAILY=1',
    `next_exec_date`        DATE         NOT NULL COMMENT '下一交易扣款日',
    `last_exec_date`        DATE         NULL COMMENT '最近执行日期',
    `status`                VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE-定投中 PAUSED-已暂停 TERMINATED-已终止',
    `total_count`           INT          NOT NULL DEFAULT 0 COMMENT '累计成功期数',
    `total_amount`          BIGINT       NOT NULL DEFAULT 0 COMMENT '累计成功金额（分）',
    `fail_count`            INT          NOT NULL DEFAULT 0 COMMENT '连续失败次数',
    `last_exec_status`      VARCHAR(20)  NULL COMMENT '最近执行状态',
    `last_exec_msg`         VARCHAR(200) NULL COMMENT '最近执行说明',
    `confirm_risk_mismatch` TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已签署风险确认：0-否 1-是',
    `remark`                VARCHAR(200) NULL COMMENT '备注',
    `creator`               VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`               VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`               TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_aip_plan_no` (`plan_no`),
    KEY `idx_aip_cust` (`customer_id`, `status`),
    KEY `idx_aip_due` (`status`, `next_exec_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '基金定投计划';

CREATE TABLE IF NOT EXISTS `aip_exec_log` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `plan_id`     BIGINT       NOT NULL COMMENT '定投计划 ID',
    `plan_no`     VARCHAR(30)  NOT NULL COMMENT '定投计划编号',
    `exec_date`   DATE         NOT NULL COMMENT '执行日期',
    `status`      VARCHAR(16)  NOT NULL COMMENT '执行结果：SUCCESS/FAILED',
    `order_id`    BIGINT       NULL COMMENT '生成申购订单 ID',
    `order_no`    VARCHAR(30)  NULL COMMENT '生成申购订单号',
    `amount`      BIGINT       NOT NULL COMMENT '扣款金额（分）',
    `message`     VARCHAR(200) NULL COMMENT '结果说明',
    `creator`     VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`     VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`     TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_aip_log_plan` (`plan_id`, `id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '定投计划扣款执行日志';

-- 4. 菜单与权限：新增顶级业务菜单「定投计划」（/aip）及按钮权限，并授予 super_admin 与 trade_ops
INSERT INTO `sys_menu` (`name`, `permission`, `type`, `parent_id`, `path`, `component`, `icon`, `sort`, `status`, `creator`, `updater`)
SELECT '定投计划', NULL, 'M', 0, '/aip', 'aip/index', 'Timer', 4, 0, 'system', 'system'
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `sys_menu` WHERE `path` = '/aip' AND `deleted` = 0);

INSERT INTO `sys_menu` (`name`, `permission`, `type`, `parent_id`, `sort`, `status`, `creator`, `updater`)
SELECT '定投查询', 'trade:aip:query', 'B', m.`id`, 1, 0, 'system', 'system'
FROM `sys_menu` m
WHERE m.`path` = '/aip' AND m.`deleted` = 0
  AND NOT EXISTS (SELECT 1 FROM `sys_menu` e WHERE e.`permission` = 'trade:aip:query' AND e.`deleted` = 0)
LIMIT 1;

INSERT INTO `sys_menu` (`name`, `permission`, `type`, `parent_id`, `sort`, `status`, `creator`, `updater`)
SELECT '定投维护与执行', 'trade:aip:save', 'B', m.`id`, 2, 0, 'system', 'system'
FROM `sys_menu` m
WHERE m.`path` = '/aip' AND m.`deleted` = 0
  AND NOT EXISTS (SELECT 1 FROM `sys_menu` e WHERE e.`permission` = 'trade:aip:save' AND e.`deleted` = 0)
LIMIT 1;

INSERT IGNORE INTO `sys_role_menu` (`role_id`, `menu_id`)
SELECT 1, `id` FROM `sys_menu`
WHERE `deleted` = 0 AND (`path` = '/aip' OR `permission` IN ('trade:aip:query', 'trade:aip:save'));

INSERT IGNORE INTO `sys_role_menu` (`role_id`, `menu_id`)
SELECT 2, `id` FROM `sys_menu`
WHERE `deleted` = 0 AND (`path` = '/aip' OR `permission` IN ('trade:aip:query', 'trade:aip:save'));
