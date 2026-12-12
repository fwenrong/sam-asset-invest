-- ============================================================================
-- SAM（Smart Asset Manage / 汇盈通）存量数据库幂等补齐脚本
--
-- 适用场景：
--   1. 本地或测试环境已提前执行过旧版 01_init_ddl.sql / 02_init_dml.sql 初始化 `sam_invest`，
--      需要原地补齐后续新增字段、索引与基础字典/审批策略而不丢失既有业务数据；
--   2. 新建空库依次执行 01_ -> 02_ -> 03_（如 Docker Compose / verify-all.mjs）时，
--      本脚本自动判定目标字段/索引/记录已存在并安全跳过（100% 幂等）。
-- ============================================================================

SET NAMES utf8mb4;

-- 1. product 募集失败与二阶段清盘字段
SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'product' AND COLUMN_NAME = 'min_establish_amount') = 0,
    'ALTER TABLE `product` ADD COLUMN `min_establish_amount` BIGINT NULL COMMENT ''最低成立募集规模（分，NULL 不限）'' AFTER `raise_interest_rate`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'product' AND COLUMN_NAME = 'min_establish_holders') = 0,
    'ALTER TABLE `product` ADD COLUMN `min_establish_holders` INT NULL COMMENT ''最低有效认购户数（NULL 不限）'' AFTER `min_establish_amount`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'product' AND COLUMN_NAME = 'raise_fail_reason') = 0,
    'ALTER TABLE `product` ADD COLUMN `raise_fail_reason` VARCHAR(300) NULL COMMENT ''募集失败原因'' AFTER `min_establish_holders`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'product' AND COLUMN_NAME = 'liquidate_date') = 0,
    'ALTER TABLE `product` ADD COLUMN `liquidate_date` DATE NULL COMMENT ''产品清盘基准日'' AFTER `raise_fail_reason`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'product' AND COLUMN_NAME = 'liquidate_reason') = 0,
    'ALTER TABLE `product` ADD COLUMN `liquidate_reason` VARCHAR(300) NULL COMMENT ''产品清盘原因'' AFTER `liquidate_date`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2. settlement_bill 幂等来源业务流水号与唯一索引
SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'settlement_bill' AND COLUMN_NAME = 'source_ref_no') = 0,
    'ALTER TABLE `settlement_bill` ADD COLUMN `source_ref_no` VARCHAR(36) NULL COMMENT ''幂等来源业务流水号（如清盘确认号或退款原单号）'' AFTER `source_type`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.STATISTICS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'settlement_bill' AND INDEX_NAME = 'uk_source_ref') = 0,
    'ALTER TABLE `settlement_bill` ADD UNIQUE KEY `uk_source_ref` (`source_type`, `source_ref_no`)',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3. 补齐增量数据字典项（product_status 5/6、settle_status PROCESSING、ledger_biz_type 9）
INSERT INTO `sys_dict_data` (`dict_type_id`, `label`, `value`, `sort`, `remark`, `status`, `creator`, `updater`)
SELECT t.`id`, d.`label`, d.`value`, d.`sort`, d.`remark`, 0, 'system', 'system'
FROM `sys_dict_type` t
JOIN (
    SELECT 'product_status' AS `code`, '募集失败' AS `label`, '5' AS `value`, 6 AS `sort`, '未达成立门槛或中止募集，已触发退款' AS `remark`
    UNION ALL SELECT 'product_status', '已清盘', '6', 7, '全部份额已清算返款并归零终止'
    UNION ALL SELECT 'settle_status', '受理中', 'PROCESSING', 2, '多银行网关异步受理中（待Webhook或流水核销）'
    UNION ALL SELECT 'ledger_biz_type', '基金清盘', '9', 8, '产品清盘份额清零与资产结算'
) d ON d.`code` = t.`code`
WHERE NOT EXISTS (
    SELECT 1 FROM `sys_dict_data` e
    WHERE e.`dict_type_id` = t.`id` AND e.`value` = d.`value` AND e.`deleted` = 0
);

-- 4. 补齐双人复核清盘策略
INSERT IGNORE INTO `approval_policy`
    (`action_type`, `action_name`, `dual_control`, `strict_direct_block`, `amount_threshold`, `remark`)
VALUES
    ('PRODUCT_LIQUIDATE', '产品清盘结算与返还', 1, 1, 0, '产品发起清盘结算全额份额并生成返款单，强制走双人复核');
