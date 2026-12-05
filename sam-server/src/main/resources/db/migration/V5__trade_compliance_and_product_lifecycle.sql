-- ============================================================================
-- V5：15:00收市截点、募集认购/封闭期/冷静期回访、巨额赎回处理、分红方式变更单、货币基金结转与T+0快赎
-- 字段命名与 sam-server/src/main/resources/db/init/01_init_ddl.sql 严格保持一致
-- ============================================================================

-- 1. product 扩展募集期、封闭期、冷静期、巨额赎回与货币基金/T+0快赎字段
SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'cooling_period_hours');
SET @s = IF(@c = 0, 'ALTER TABLE `product` ADD COLUMN `cooling_period_hours` INT NOT NULL DEFAULT 0 COMMENT ''越级申购冷静期小时数（0=不启用，推荐24）'' AFTER `forbid_mismatch`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'raise_start_date');
SET @s = IF(@c = 0, 'ALTER TABLE `product` ADD COLUMN `raise_start_date` DATE NULL COMMENT ''募集期起始日（认购受理起点）'' AFTER `est_date`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'raise_end_date');
SET @s = IF(@c = 0, 'ALTER TABLE `product` ADD COLUMN `raise_end_date` DATE NULL COMMENT ''募集期结束日'' AFTER `raise_start_date`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'closed_end_date');
SET @s = IF(@c = 0, 'ALTER TABLE `product` ADD COLUMN `closed_end_date` DATE NULL COMMENT ''封闭期截止日（该日前禁止申购与赎回）'' AFTER `raise_end_date`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'raise_interest_rate');
SET @s = IF(@c = 0, 'ALTER TABLE `product` ADD COLUMN `raise_interest_rate` DECIMAL(6,4) NOT NULL DEFAULT 0.0000 COMMENT ''募集期认购资金利息年化利率'' AFTER `closed_end_date`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'huge_redeem_enabled');
SET @s = IF(@c = 0, 'ALTER TABLE `product` ADD COLUMN `huge_redeem_enabled` TINYINT NOT NULL DEFAULT 0 COMMENT ''巨额赎回检查开关：0-关闭 1-启用'' AFTER `raise_interest_rate`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'huge_redeem_threshold');
SET @s = IF(@c = 0, 'ALTER TABLE `product` ADD COLUMN `huge_redeem_threshold` DECIMAL(6,4) NOT NULL DEFAULT 0.1000 COMMENT ''巨额赎回阈值（默认10%）'' AFTER `huge_redeem_enabled`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'huge_redeem_policy');
SET @s = IF(@c = 0, 'ALTER TABLE `product` ADD COLUMN `huge_redeem_policy` VARCHAR(10) NOT NULL DEFAULT ''DEFER'' COMMENT ''巨额赎回策略：DEFER/PRORATA/CANCEL'' AFTER `huge_redeem_threshold`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'quick_redeem_enabled');
SET @s = IF(@c = 0, 'ALTER TABLE `product` ADD COLUMN `quick_redeem_enabled` TINYINT NOT NULL DEFAULT 0 COMMENT ''T+0快速赎回开关（仅货币型type=3）'' AFTER `huge_redeem_policy`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'quick_redeem_daily_limit');
SET @s = IF(@c = 0, 'ALTER TABLE `product` ADD COLUMN `quick_redeem_daily_limit` BIGINT NULL COMMENT ''单客户单日T+0快速赎回限额（分）'' AFTER `quick_redeem_enabled`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'quick_redeem_advance_max');
SET @s = IF(@c = 0, 'ALTER TABLE `product` ADD COLUMN `quick_redeem_advance_max` BIGINT NULL COMMENT ''T+0垫资池总额度（分）'' AFTER `quick_redeem_daily_limit`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'quick_redeem_advance_balance');
SET @s = IF(@c = 0, 'ALTER TABLE `product` ADD COLUMN `quick_redeem_advance_balance` BIGINT NOT NULL DEFAULT 0 COMMENT ''T+0垫资池当前可用余额（分）'' AFTER `quick_redeem_advance_max`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'profit_10k');
SET @s = IF(@c = 0, 'ALTER TABLE `product` ADD COLUMN `profit_10k` DECIMAL(20,8) NULL COMMENT ''最新万份收益（元/万份，货币型）'' AFTER `quick_redeem_advance_balance`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'annualized_7d');
SET @s = IF(@c = 0, 'ALTER TABLE `product` ADD COLUMN `annualized_7d` DECIMAL(8,4) NULL COMMENT ''最新七日年化收益率（%，货币型）'' AFTER `profit_10k`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 2. product_nav 增加货币基金万份收益与七日年化字段
SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product_nav' AND column_name = 'profit_10k');
SET @s = IF(@c = 0, 'ALTER TABLE `product_nav` ADD COLUMN `profit_10k` DECIMAL(20,8) NULL COMMENT ''万份收益（元/万份）'' AFTER `nav_acc`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product_nav' AND column_name = 'annualized_7d');
SET @s = IF(@c = 0, 'ALTER TABLE `product_nav` ADD COLUMN `annualized_7d` DECIMAL(8,4) NULL COMMENT ''七日年化收益率（%）'' AFTER `profit_10k`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 3. trade_order 增加认购标识、冷静期回访、巨额赎回标记
SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND column_name = 'order_kind');
SET @s = IF(@c = 0, 'ALTER TABLE `trade_order` ADD COLUMN `order_kind` TINYINT NOT NULL DEFAULT 0 COMMENT ''订单类别：0-申购 1-认购（募集期）'' AFTER `redeem_mode`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND column_name = 'cooling_until');
SET @s = IF(@c = 0, 'ALTER TABLE `trade_order` ADD COLUMN `cooling_until` DATETIME NULL COMMENT ''适当性越级冷静期截止时间'' AFTER `client_req_id`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND column_name = 'callback_confirmed');
SET @s = IF(@c = 0, 'ALTER TABLE `trade_order` ADD COLUMN `callback_confirmed` TINYINT NOT NULL DEFAULT 0 COMMENT ''越级回访状态：0-无需回访 1-待回访冷静中 2-回访通过 3-回访拒绝'' AFTER `cooling_until`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND column_name = 'callback_time');
SET @s = IF(@c = 0, 'ALTER TABLE `trade_order` ADD COLUMN `callback_time` DATETIME NULL COMMENT ''回访确认时间'' AFTER `callback_confirmed`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND column_name = 'callback_operator');
SET @s = IF(@c = 0, 'ALTER TABLE `trade_order` ADD COLUMN `callback_operator` VARCHAR(64) NULL COMMENT ''回访确认操作人'' AFTER `callback_time`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND column_name = 'deferred_date');
SET @s = IF(@c = 0, 'ALTER TABLE `trade_order` ADD COLUMN `deferred_date` DATE NULL COMMENT ''巨额赎回顺延目标交易日'' AFTER `callback_operator`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND column_name = 'huge_flag');
SET @s = IF(@c = 0, 'ALTER TABLE `trade_order` ADD COLUMN `huge_flag` TINYINT NOT NULL DEFAULT 0 COMMENT ''巨额赎回处理标记：0-正常 1-已顺延 2-按比例部分确认 3-超额撤销'' AFTER `deferred_date`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND column_name = 'large_redeem_action');
SET @s = IF(@c = 0, 'ALTER TABLE `trade_order` ADD COLUMN `large_redeem_action` TINYINT NOT NULL DEFAULT 0 COMMENT ''巨额赎回客户意愿：0-顺延下一交易日 1-取消超额部分'' AFTER `huge_flag`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 4. holding 默认分红方式 & dividend_detail 客户分红方式快照
SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'holding' AND column_name = 'dividend_method');
SET @s = IF(@c = 0, 'ALTER TABLE `holding` ADD COLUMN `dividend_method` TINYINT NOT NULL DEFAULT 0 COMMENT ''默认分红方式：0-现金分红 1-红利再投'' AFTER `cost_amount`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'dividend_detail' AND column_name = 'method');
SET @s = IF(@c = 0, 'ALTER TABLE `dividend_detail` ADD COLUMN `method` TINYINT NULL COMMENT ''该客户分红方式：0-现金分红 1-红利再投（NULL=按方案）'' AFTER `dividend_amount`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 5. 巨额赎回决策表
CREATE TABLE IF NOT EXISTS `huge_redeem_decision` (
    `id`                     BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `product_id`             BIGINT        NOT NULL COMMENT '产品 ID',
    `product_code`           VARCHAR(10)   NOT NULL COMMENT '产品代码',
    `product_name`           VARCHAR(100)  NOT NULL COMMENT '产品名称',
    `trade_date`             DATE          NOT NULL COMMENT '交易归属日（T 日）',
    `prev_total_shares`      DECIMAL(26,8) NOT NULL COMMENT '上一日产品总份额',
    `redeem_applied_shares`  DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT '当日赎回申请折算份额合计',
    `purchase_applied_shares` DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT '当日申购申请折算份额合计',
    `net_redeem_shares`      DECIMAL(26,8) NOT NULL COMMENT '当日净赎回份额',
    `ratio`                  DECIMAL(8,4)  NOT NULL COMMENT '触发比例（%）',
    `threshold`              DECIMAL(6,4)  NOT NULL COMMENT '产品巨额赎回阈值',
    `policy`                 VARCHAR(10)   NOT NULL COMMENT '处理策略：DEFER/PRORATA/CANCEL',
    `quota_shares`           DECIMAL(26,8) NOT NULL COMMENT '当日可确认赎回份额上限',
    `confirm_ratio`          DECIMAL(8,6)  NULL COMMENT 'PRORATA 全局确认比例（0~1）',
    `confirmed_shares`       DECIMAL(26,8) NULL COMMENT '已确认份额合计',
    `deferred_shares`        DECIMAL(26,8) NULL COMMENT '顺延份额合计',
    `cancelled_shares`       DECIMAL(26,8) NULL COMMENT '撤销份额合计',
    `status`                 VARCHAR(16)   NOT NULL DEFAULT 'PENDING' COMMENT '状态：PENDING-待处理 PROCESSED-已处理',
    `operator`               VARCHAR(64)   NULL COMMENT '处理操作人',
    `remark`                 VARCHAR(200)  NULL COMMENT '备注',
    `creator`                VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`                VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`            DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`            DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`                TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_prod_date` (`product_id`, `trade_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '巨额赎回决策（单日净赎回超阈值时按策略处理）';

-- 6. 客户默认分红方式变更单表
CREATE TABLE IF NOT EXISTS `dividend_method_change` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `change_no`      VARCHAR(30)  NOT NULL COMMENT '变更单号（FM+yyMMdd+8位流水）',
    `customer_id`    BIGINT       NOT NULL COMMENT '客户 ID',
    `customer_name`  VARCHAR(100) NOT NULL COMMENT '客户名称',
    `product_id`     BIGINT       NOT NULL COMMENT '产品 ID',
    `product_code`   VARCHAR(10)  NOT NULL COMMENT '产品代码',
    `product_name`   VARCHAR(100) NOT NULL COMMENT '产品名称',
    `from_method`    TINYINT      NOT NULL COMMENT '原分红方式：0-现金 1-再投',
    `to_method`      TINYINT      NOT NULL COMMENT '目标分红方式：0-现金 1-再投',
    `effective_date` DATE         NOT NULL COMMENT '生效日（T+1交易日）',
    `status`         VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT '状态：PENDING-待生效 APPLIED-已生效 CANCELLED-已撤销',
    `applied_time`   DATETIME     NULL COMMENT '生效时间',
    `remark`         VARCHAR(200) NULL COMMENT '备注',
    `client_req_id`  VARCHAR(64)  NULL COMMENT '客户端幂等键',
    `creator`        VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`        VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`        TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_change_no` (`change_no`),
    UNIQUE KEY `uk_change_client_req` (`client_req_id`),
    KEY `idx_change_cust_prod` (`customer_id`, `product_id`, `status`),
    KEY `idx_change_status_date` (`status`, `effective_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '客户分红方式变更单（现金分红 ↔ 红利再投）';

-- 7. 货币基金每日收益结转表
CREATE TABLE IF NOT EXISTS `money_fund_accrual` (
    `id`             BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `product_id`     BIGINT        NOT NULL COMMENT '产品 ID',
    `customer_id`    BIGINT        NOT NULL COMMENT '客户 ID',
    `accrual_date`   DATE          NOT NULL COMMENT '结转日（收益归属日）',
    `holding_shares` DECIMAL(26,8) NOT NULL COMMENT '结转前持仓份额',
    `profit_10k`     DECIMAL(20,8) NOT NULL COMMENT '当日万份收益（元/万份）',
    `shares_gain`    DECIMAL(26,8) NOT NULL COMMENT '结转新增份额',
    `ledger_no`      VARCHAR(30)   NULL COMMENT '关联份额台账确认号',
    `creator`        VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`        VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`        TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_prod_cust_date` (`product_id`, `customer_id`, `accrual_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '货币基金每日收益结转（万份收益→份额）';

-- 8. 幂等补齐演示货币基金 910004
INSERT INTO `product` (
    `product_code`, `name`, `short_name`, `type`, `risk_level`, `forbid_mismatch`,
    `nav`, `nav_acc`, `nav_date`, `scale`, `manager`, `custodian`,
    `fee_purchase`, `fee_redeem`, `fee_management`, `est_date`,
    `quick_redeem_enabled`, `quick_redeem_daily_limit`, `quick_redeem_advance_max`, `quick_redeem_advance_balance`,
    `profit_10k`, `annualized_7d`, `status`, `creator`, `updater`
)
SELECT '910004', '汇盈现金宝货币市场基金', '汇盈现金宝', 3, 'R1', 0,
       1.00000000, 1.00000000, CURDATE(), 500000000, '孙嘉宁', '工商银行',
       0.0000, 0.0000, 0.0030, CURDATE(),
       1, 1000000, 100000000, 100000000,
       0.85000000, 3.1000, 0, 'system', 'system'
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `product` WHERE `product_code` = '910004' AND `deleted` = 0);

INSERT INTO `product_nav` (`product_id`, `nav_date`, `nav`, `nav_acc`, `profit_10k`, `annualized_7d`, `creator`, `updater`)
SELECT p.`id`, CURDATE(), 1.00000000, 1.00000000, 0.85000000, 3.1000, 'system', 'system'
FROM `product` p
WHERE p.`product_code` = '910004' AND p.`deleted` = 0
  AND NOT EXISTS (SELECT 1 FROM `product_nav` n WHERE n.`product_id` = p.`id` AND n.`nav_date` = CURDATE());

INSERT INTO `sys_dict_data` (`dict_type_id`, `label`, `value`, `sort`, `remark`, `status`, `creator`, `updater`)
SELECT t.`id`, '募集中', '3', 4, '募集期认购阶段', 0, 'system', 'system'
FROM `sys_dict_type` t
WHERE t.`code` = 'product_status' AND t.`deleted` = 0
  AND NOT EXISTS (SELECT 1 FROM `sys_dict_data` d WHERE d.`dict_type_id` = t.`id` AND d.`value` = '3' AND d.`deleted` = 0);

INSERT INTO `sys_dict_data` (`dict_type_id`, `label`, `value`, `sort`, `remark`, `status`, `creator`, `updater`)
SELECT t.`id`, '封闭期', '4', 5, '成立后封闭期内限申赎', 0, 'system', 'system'
FROM `sys_dict_type` t
WHERE t.`code` = 'product_status' AND t.`deleted` = 0
  AND NOT EXISTS (SELECT 1 FROM `sys_dict_data` d WHERE d.`dict_type_id` = t.`id` AND d.`value` = '4' AND d.`deleted` = 0);

INSERT INTO `sys_dict_data` (`dict_type_id`, `label`, `value`, `sort`, `remark`, `status`, `creator`, `updater`)
SELECT t.`id`, '货币收益结转', '6', 5, '货币基金万份收益每日结转', 0, 'system', 'system'
FROM `sys_dict_type` t
WHERE t.`code` = 'ledger_biz_type' AND t.`deleted` = 0
  AND NOT EXISTS (SELECT 1 FROM `sys_dict_data` d WHERE d.`dict_type_id` = t.`id` AND d.`value` = '6' AND d.`deleted` = 0);

INSERT INTO `sys_dict_data` (`dict_type_id`, `label`, `value`, `sort`, `remark`, `status`, `creator`, `updater`)
SELECT t.`id`, 'T+0快赎', '7', 6, '货币基金T+0快速赎回', 0, 'system', 'system'
FROM `sys_dict_type` t
WHERE t.`code` = 'ledger_biz_type' AND t.`deleted` = 0
  AND NOT EXISTS (SELECT 1 FROM `sys_dict_data` d WHERE d.`dict_type_id` = t.`id` AND d.`value` = '7' AND d.`deleted` = 0);
