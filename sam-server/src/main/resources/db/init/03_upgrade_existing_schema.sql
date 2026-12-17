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

-- 5. 中登 TA 账户登记状态与 OFD 标准协议/SFTP 扩展字段
SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'customer' AND COLUMN_NAME = 'ta_account_no') = 0,
    'ALTER TABLE `customer` ADD COLUMN `ta_account_no` VARCHAR(32) NULL COMMENT ''中登基金账号（TAAccountID）'' AFTER `status`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'customer' AND COLUMN_NAME = 'ta_account_status') = 0,
    'ALTER TABLE `customer` ADD COLUMN `ta_account_status` VARCHAR(20) NOT NULL DEFAULT ''UNOPENED'' COMMENT ''TA账户状态：UNOPENED/OPEN_SENT/OPENED/CLOSE_SENT/CLOSED'' AFTER `ta_account_no`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ofd_exchange_log' AND COLUMN_NAME = 'format_type') = 0,
    'ALTER TABLE `ofd_exchange_log` ADD COLUMN `format_type` VARCHAR(16) NOT NULL DEFAULT ''PIPE'' COMMENT ''报文格式：PIPE/FIXED_GBK/INDEX'' AFTER `direction`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ofd_exchange_log' AND COLUMN_NAME = 'channel_mode') = 0,
    'ALTER TABLE `ofd_exchange_log` ADD COLUMN `channel_mode` VARCHAR(16) NOT NULL DEFAULT ''MANUAL'' COMMENT ''交换通道：MANUAL/HTTP/SFTP/LOCAL_DIR'' AFTER `format_type`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ofd_exchange_log' AND COLUMN_NAME = 'checksum') = 0,
    'ALTER TABLE `ofd_exchange_log` ADD COLUMN `checksum` VARCHAR(64) NULL COMMENT ''文件 SHA-256 校验摘要'' AFTER `status`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 6. P1-3 销售服务费、费用划付闭环、货基未付收益结转、分红税务与除息校核
SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'product' AND COLUMN_NAME = 'share_class') = 0,
    'ALTER TABLE `product` ADD COLUMN `share_class` VARCHAR(8) NOT NULL DEFAULT ''A'' COMMENT ''份额类别：A/B/C'' AFTER `type`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'product' AND COLUMN_NAME = 'fee_sales_service') = 0,
    'ALTER TABLE `product` ADD COLUMN `fee_sales_service` DECIMAL(6,4) NOT NULL DEFAULT 0.0000 COMMENT ''年化销售服务费率（C类份额）'' AFTER `fee_custodian`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'product_fee_accrual' AND COLUMN_NAME = 'sales_service_fee_rate') = 0,
    'ALTER TABLE `product_fee_accrual` ADD COLUMN `sales_service_fee_rate` DECIMAL(6,4) NOT NULL DEFAULT 0.0000 COMMENT ''年化销售服务费率'' AFTER `custodian_fee_rate`, ADD COLUMN `sales_service_fee_fen` BIGINT NOT NULL DEFAULT 0 COMMENT ''当日计提销售服务费（分）'' AFTER `custodian_fee_fen`, ADD COLUMN `settlement_bill_no` VARCHAR(32) NULL COMMENT ''汇总划付清算单号'' AFTER `status`, ADD COLUMN `settled_time` DATETIME NULL COMMENT ''财务划付核销时间'' AFTER `settlement_bill_no`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'settlement_bill' AND COLUMN_NAME = 'product_id') = 0,
    'ALTER TABLE `settlement_bill` ADD COLUMN `product_id` BIGINT NULL COMMENT ''关联产品 ID'' AFTER `source_ref_no`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'holding' AND COLUMN_NAME = 'unpaid_yield') = 0,
    'ALTER TABLE `holding` ADD COLUMN `unpaid_yield` DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT ''货币基金未付收益'' AFTER `frozen_shares`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'money_fund_accrual' AND COLUMN_NAME = 'accrual_mode') = 0,
    'ALTER TABLE `money_fund_accrual` ADD COLUMN `accrual_mode` VARCHAR(16) NOT NULL DEFAULT ''DAILY_CARRY'' AFTER `shares_gain`, ADD COLUMN `settled_flag` TINYINT NOT NULL DEFAULT 1 AFTER `accrual_mode`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.STATISTICS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'money_fund_accrual' AND INDEX_NAME = 'uk_prod_cust_date') > 0,
    'ALTER TABLE `money_fund_accrual` DROP INDEX `uk_prod_cust_date`, ADD UNIQUE KEY `uk_prod_cust_date_mode` (`product_id`, `customer_id`, `accrual_date`, `accrual_mode`)',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'dividend_plan' AND COLUMN_NAME = 'tax_withhold_enabled') = 0,
    'ALTER TABLE `dividend_plan` ADD COLUMN `tax_withhold_enabled` TINYINT NOT NULL DEFAULT 0 AFTER `dividend_per_unit`, ADD COLUMN `personal_tax_rate` DECIMAL(6,4) NOT NULL DEFAULT 0.2000 AFTER `tax_withhold_enabled`, ADD COLUMN `institution_tax_rate` DECIMAL(6,4) NOT NULL DEFAULT 0.0000 AFTER `personal_tax_rate`, ADD COLUMN `total_gross_amount` BIGINT NULL AFTER `institution_tax_rate`, ADD COLUMN `total_tax_amount` BIGINT NULL AFTER `total_gross_amount`, ADD COLUMN `pre_ex_nav` DECIMAL(26,8) NULL AFTER `total_amount`, ADD COLUMN `ex_nav` DECIMAL(26,8) NULL AFTER `pre_ex_nav`, ADD COLUMN `xd_check_status` VARCHAR(20) NOT NULL DEFAULT ''PENDING'' AFTER `ex_nav`, ADD COLUMN `xd_check_remark` VARCHAR(300) NULL AFTER `xd_check_status`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'dividend_detail' AND COLUMN_NAME = 'gross_dividend_amount') = 0,
    'ALTER TABLE `dividend_detail` ADD COLUMN `customer_type` TINYINT NOT NULL DEFAULT 0 AFTER `holding_shares`, ADD COLUMN `gross_dividend_amount` BIGINT NOT NULL DEFAULT 0 AFTER `customer_type`, ADD COLUMN `tax_rate` DECIMAL(6,4) NOT NULL DEFAULT 0.0000 AFTER `gross_dividend_amount`, ADD COLUMN `tax_amount` BIGINT NOT NULL DEFAULT 0 AFTER `tax_rate`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 7. P1-6 跨日退票冲正凭证表、settlement_bill 退票计数与银联四要素通道
SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'settlement_bill' AND COLUMN_NAME = 'bounce_count') = 0,
    'ALTER TABLE `settlement_bill` ADD COLUMN `bounce_count` INT NOT NULL DEFAULT 0 COMMENT ''退票冲正次数'' AFTER `bounce_time`, ADD COLUMN `last_reversal_no` VARCHAR(32) NULL COMMENT ''最近退票冲正凭证号'' AFTER `bounce_count`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS `settlement_bounce_reversal` (
    `id`                    BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `reversal_no`           VARCHAR(32)  NOT NULL COMMENT '退票冲正凭证号',
    `bill_id`               BIGINT       NOT NULL COMMENT '原清算单据 ID',
    `bill_no`               VARCHAR(30)  NOT NULL COMMENT '原清算单据号',
    `biz_type`              TINYINT      NOT NULL COMMENT '单据类型：0-缴款 1-返款',
    `source_type`           TINYINT      NOT NULL DEFAULT 0 COMMENT '来源',
    `order_id`              BIGINT       NULL COMMENT '关联订单 ID',
    `order_no`              VARCHAR(30)  NULL COMMENT '关联订单号',
    `customer_id`           BIGINT       NOT NULL DEFAULT 0 COMMENT '客户 ID',
    `customer_name`         VARCHAR(100) NOT NULL DEFAULT '' COMMENT '客户或收款方名称',
    `product_id`            BIGINT       NULL COMMENT '关联产品 ID',
    `amount`                BIGINT       NOT NULL COMMENT '退票金额（分）',
    `orig_bill_status`      VARCHAR(20)  NOT NULL COMMENT '退票前单据状态',
    `cross_day_flag`        TINYINT      NOT NULL DEFAULT 0 COMMENT '是否跨日/终态退票',
    `gateway_txn_no`        VARCHAR(32)  NULL COMMENT '关联原网关流水号',
    `orig_bank_txn_no`      VARCHAR(60)  NULL COMMENT '关联原银行出账流水号',
    `reversal_bank_txn_no`  VARCHAR(60)  NULL COMMENT '自动生成的银行冲正回流流水号',
    `fund_reversal_txn_no`  VARCHAR(32)  NULL COMMENT '自动生成的客户资金账务回冲流水号',
    `order_rolled_back`     TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已回退订单状态',
    `fee_rolled_back`       TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已回退产品费用核销状态',
    `bounce_channel`        VARCHAR(40)  NULL COMMENT '退票来源',
    `bounce_reason`         VARCHAR(300) NULL COMMENT '退票原因',
    `status`                VARCHAR(24)  NOT NULL DEFAULT 'COMPLETED' COMMENT '冲正状态：COMPLETED / CLAWBACK_PENDING',
    `org_code`              VARCHAR(32)  NOT NULL DEFAULT 'HQ' COMMENT '所属机构编码',
    `bounce_time`           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '退票冲正时间',
    `operator_name`         VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '经办人',
    `creator`               VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`               VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`               TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_reversal_no` (`reversal_no`),
    KEY `idx_bounce_bill` (`bill_id`, `bounce_time`),
    KEY `idx_bounce_status` (`status`, `cross_day_flag`),
    KEY `idx_orig_bank_txn` (`orig_bank_txn_no`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '清算返款退票冲正凭证与账务回冲台账';

INSERT INTO `bank_gateway_channel`
    (`channel_code`, `channel_name`, `provider_type`, `bank_code`, `support_biz`, `async_mode`, `endpoint_url`, `merchant_id`, `sign_type`, `priority`, `enabled`, `remark`, `creator`, `updater`)
VALUES
    ('unionpay-verify4', '银联/三方实名四要素认证通道', 'UNIONPAY_VERIFY4', 'UNIONPAY', 'VERIFY4', 0, '', '', 'RSA_SHA256', 70, 1, '独立银行卡四要素实名鉴权通道（支持敏感字段 AES-GCM 加密与 RSA2 签名），通过 SAM_GATEWAY_UNIONPAY_* 注入凭据', 'system', 'system')
ON DUPLICATE KEY UPDATE `channel_name` = VALUES(`channel_name`), `provider_type` = VALUES(`provider_type`);
