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

-- 3. 补齐增量数据字典项（product_status 5/6、settle_status PROCESSING/BOUNCE_HOLD、ledger_biz_type 4/5/9）
INSERT INTO `sys_dict_data` (`dict_type_id`, `label`, `value`, `sort`, `remark`, `status`, `creator`, `updater`)
SELECT t.`id`, d.`label`, d.`value`, d.`sort`, d.`remark`, 0, 'system', 'system'
FROM `sys_dict_type` t
JOIN (
    SELECT 'product_status' AS `code`, '募集失败' AS `label`, '5' AS `value`, 6 AS `sort`, '未达成立门槛或中止募集，已触发退款' AS `remark`
    UNION ALL SELECT 'product_status', '已清盘', '6', 7, '全部份额已清算返款并归零终止'
    UNION ALL SELECT 'settle_status', '受理中', 'PROCESSING', 2, '多银行网关异步受理中（待Webhook或流水核销）'
    UNION ALL SELECT 'settle_status', '退票待追回', 'BOUNCE_HOLD', 6, '跨日退票客户余额不足待追回挂账'
    UNION ALL SELECT 'ledger_biz_type', '基金转出', '4', 5, '基金转换转出扣减份额'
    UNION ALL SELECT 'ledger_biz_type', '基金转入', '5', 6, '基金转换转入增加份额'
    UNION ALL SELECT 'ledger_biz_type', '基金清盘', '9', 10, '产品清盘份额清零与资产结算'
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

-- 8. P2-3 多法人独立财务账套、复式凭证、资金账户异常监控与反洗钱报送
SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_role' AND COLUMN_NAME = 'scope_book_codes') = 0,
    'ALTER TABLE `sys_role` ADD COLUMN `scope_book_codes` VARCHAR(255) NULL COMMENT ''允许访问的独立财务账套编码'' AFTER `scope_product_types`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'customer_fund_account' AND COLUMN_NAME = 'book_code') = 0,
    'ALTER TABLE `customer_fund_account` ADD COLUMN `book_code` VARCHAR(32) NOT NULL DEFAULT ''BOOK-HQ'' AFTER `verify_time`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'customer_fund_txn' AND COLUMN_NAME = 'book_code') = 0,
    'ALTER TABLE `customer_fund_txn` ADD COLUMN `book_code` VARCHAR(32) NOT NULL DEFAULT ''BOOK-HQ'' AFTER `bill_no`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'product' AND COLUMN_NAME = 'book_code') = 0,
    'ALTER TABLE `product` ADD COLUMN `book_code` VARCHAR(32) NOT NULL DEFAULT ''BOOK-HQ'' AFTER `org_code`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'settlement_bill' AND COLUMN_NAME = 'book_code') = 0,
    'ALTER TABLE `settlement_bill` ADD COLUMN `book_code` VARCHAR(32) NOT NULL DEFAULT ''BOOK-HQ'' AFTER `org_code`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bank_transaction' AND COLUMN_NAME = 'book_code') = 0,
    'ALTER TABLE `bank_transaction` ADD COLUMN `book_code` VARCHAR(32) NOT NULL DEFAULT ''BOOK-HQ'' AFTER `matched_time`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'product_fee_accrual' AND COLUMN_NAME = 'book_code') = 0,
    'ALTER TABLE `product_fee_accrual` ADD COLUMN `book_code` VARCHAR(32) NOT NULL DEFAULT ''BOOK-HQ'' AFTER `settled_time`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS `fin_ledger_book` (
    `id`                    BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `book_code`             VARCHAR(32)  NOT NULL COMMENT '独立账套编码',
    `book_name`             VARCHAR(100) NOT NULL COMMENT '账套名称',
    `org_code`              VARCHAR(32)  NOT NULL COMMENT '绑定法人机构编码',
    `legal_entity_name`     VARCHAR(150) NOT NULL COMMENT '法人机构全称',
    `unified_credit_code`   VARCHAR(32)  NULL,
    `pboc_org_code`         VARCHAR(32)  NULL,
    `base_currency`         VARCHAR(8)   NOT NULL DEFAULT 'CNY',
    `fiscal_year`           INT          NOT NULL DEFAULT 2026,
    `accounting_standard`   VARCHAR(32)  NOT NULL DEFAULT 'CAS_FUND',
    `aml_large_person_fen`  BIGINT       NOT NULL DEFAULT 50000000,
    `aml_large_inst_fen`    BIGINT       NOT NULL DEFAULT 200000000,
    `aml_split_window_hours` INT         NOT NULL DEFAULT 24,
    `aml_dormant_days`      INT          NOT NULL DEFAULT 90,
    `status`                TINYINT      NOT NULL DEFAULT 0,
    `remark`                VARCHAR(300) NULL,
    `creator`               VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`               VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`               TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_book_code` (`book_code`),
    KEY `idx_book_org` (`org_code`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '多法人独立财务账套主数据表';

CREATE TABLE IF NOT EXISTS `fin_voucher_entry` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `voucher_no`     VARCHAR(36)  NOT NULL,
    `book_code`      VARCHAR(32)  NOT NULL,
    `org_code`       VARCHAR(32)  NOT NULL,
    `biz_date`       DATE         NOT NULL,
    `voucher_type`   VARCHAR(32)  NOT NULL,
    `source_biz_no`  VARCHAR(40)  NOT NULL,
    `product_id`     BIGINT       NULL,
    `customer_id`    BIGINT       NULL,
    `subject_code`   VARCHAR(20)  NOT NULL,
    `subject_name`   VARCHAR(80)  NOT NULL,
    `dc_flag`        CHAR(1)      NOT NULL,
    `amount`         BIGINT       NOT NULL,
    `summary`        VARCHAR(240) NULL,
    `posted_by`      VARCHAR(64)  NOT NULL DEFAULT 'system',
    `creator`        VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`        VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`        TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_voucher_book_date` (`book_code`, `biz_date`),
    KEY `idx_voucher_source` (`source_biz_no`, `voucher_type`),
    KEY `idx_voucher_no` (`voucher_no`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '多账套复式记账财务凭证分录表';

CREATE TABLE IF NOT EXISTS `fund_account_anomaly` (
    `id`                    BIGINT       NOT NULL AUTO_INCREMENT,
    `anomaly_no`            VARCHAR(32)  NOT NULL,
    `dedup_key`             VARCHAR(96)  NOT NULL,
    `book_code`             VARCHAR(32)  NOT NULL DEFAULT 'BOOK-HQ',
    `org_code`              VARCHAR(32)  NOT NULL DEFAULT 'HQ',
    `customer_id`           BIGINT       NOT NULL,
    `customer_name`         VARCHAR(100) NOT NULL DEFAULT '',
    `fund_account_id`       BIGINT       NOT NULL,
    `account_no`            VARCHAR(30)  NOT NULL,
    `anomaly_type`          VARCHAR(32)  NOT NULL,
    `severity`              VARCHAR(16)  NOT NULL DEFAULT 'WARN',
    `trigger_amount_fen`    BIGINT       NOT NULL DEFAULT 0,
    `txn_count`             INT          NOT NULL DEFAULT 0,
    `window_hours`          INT          NOT NULL DEFAULT 24,
    `summary`               VARCHAR(400) NOT NULL,
    `evidence_json`         TEXT         NULL,
    `status`                VARCHAR(24)  NOT NULL DEFAULT 'OPEN',
    `related_alert_no`      VARCHAR(32)  NULL,
    `related_aml_report_no` VARCHAR(32)  NULL,
    `handled_by`            VARCHAR(64)  NULL,
    `handled_time`          DATETIME     NULL,
    `handle_remark`         VARCHAR(300) NULL,
    `creator`               VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`               VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`               TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_anomaly_no` (`anomaly_no`),
    UNIQUE KEY `uk_anomaly_dedup` (`dedup_key`),
    KEY `idx_anomaly_book_status` (`book_code`, `status`, `severity`),
    KEY `idx_anomaly_cust` (`customer_id`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '资金账户细粒度异常监控台账';

CREATE TABLE IF NOT EXISTS `aml_report_record` (
    `id`                BIGINT       NOT NULL AUTO_INCREMENT,
    `report_no`         VARCHAR(32)  NOT NULL,
    `report_type`       VARCHAR(16)  NOT NULL,
    `feature_code`      VARCHAR(32)  NOT NULL,
    `book_code`         VARCHAR(32)  NOT NULL DEFAULT 'BOOK-HQ',
    `org_code`          VARCHAR(32)  NOT NULL DEFAULT 'HQ',
    `pboc_org_code`     VARCHAR(32)  NULL,
    `legal_entity_name` VARCHAR(150) NULL,
    `report_date`       DATE         NOT NULL,
    `customer_id`       BIGINT       NOT NULL,
    `customer_name`     VARCHAR(100) NOT NULL,
    `customer_type`     TINYINT      NOT NULL DEFAULT 0,
    `cert_type`         TINYINT      NULL,
    `cert_no`           VARCHAR(64)  NULL,
    `account_no`        VARCHAR(40)  NULL,
    `total_amount_fen`  BIGINT       NOT NULL DEFAULT 0,
    `txn_count`         INT          NOT NULL DEFAULT 0,
    `risk_score`        INT          NOT NULL DEFAULT 50,
    `reason`            VARCHAR(500) NOT NULL,
    `detail_json`       LONGTEXT     NULL,
    `xml_content`       LONGTEXT     NULL,
    `xml_sha256`        VARCHAR(64)  NULL,
    `status`            VARCHAR(20)  NOT NULL DEFAULT 'DRAFT',
    `export_no`         VARCHAR(32)  NULL,
    `pboc_receipt_no`   VARCHAR(64)  NULL,
    `submitted_by`      VARCHAR(64)  NULL,
    `submitted_time`    DATETIME     NULL,
    `creator`           VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`           VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`           TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_aml_report_no` (`report_no`),
    KEY `idx_aml_book_date` (`book_code`, `report_date`, `report_type`),
    KEY `idx_aml_cust_type` (`customer_id`, `report_type`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '反洗钱大额与可疑交易监管报送台账';

INSERT INTO `fin_ledger_book`
    (`book_code`, `book_name`, `org_code`, `legal_entity_name`, `unified_credit_code`, `pboc_org_code`,
     `base_currency`, `fiscal_year`, `accounting_standard`, `aml_large_person_fen`, `aml_large_inst_fen`,
     `aml_split_window_hours`, `aml_dormant_days`, `status`, `remark`, `creator`, `updater`)
VALUES
    ('BOOK-HQ', '汇盈通总公司独立主账套', 'HQ', '汇盈通基金管理有限公司', '91310000SAMHQ0001A', 'F1000000000001',
     'CNY', 2026, 'CAS_FUND', 50000000, 200000000, 24, 90, 0, '系统默认主法人实体与独立核算财务账套', 'system', 'system')
ON DUPLICATE KEY UPDATE `book_name` = VALUES(`book_name`);

INSERT IGNORE INTO `alert_rule` (`rule_code`, `rule_name`, `category`, `severity`, `threshold_val`, `cooldown_minutes`, `notify_station`, `enabled`, `remark`) VALUES
    ('FUND_FAST_IN_OUT',  '客户资金账户快进快出异动',     'FUND_ANOMALY', 'CRITICAL', 10000000, 30, 1, 1, '短时间内大额充值后快速高比例提现而无真实投资留存'),
    ('FUND_SPLIT_TXN',    '资金账户拆分化整为零可疑交易', 'FUND_ANOMALY', 'CRITICAL', 3,        60, 1, 1, '单日多笔接近大额标准拆分交易'),
    ('FUND_DORMANT_WAKE', '睡眠资金账户突发大额异动',     'FUND_ANOMALY', 'WARN',     5000000,  60, 1, 1, '长期静默客户突然大额资金划转'),
    ('FUND_VERIFY_ABUSE', '四要素鉴权连续失败/频繁换卡',  'FUND_ANOMALY', 'WARN',     3,        30, 1, 1, '同资金账户短时间银行卡四要素认证连续失败');

INSERT IGNORE INTO `sys_menu` (`id`, `name`, `permission`, `type`, `parent_id`, `path`, `component`, `icon`, `sort`, `status`, `creator`, `updater`) VALUES
    (60, '多法人财务账套',   'system:book:query',      'M', 9,  '/system/books', 'system/books/index', 'Collection', 9,  0, 'system', 'system'),
    (61, '维护账套与财务总账', 'system:book:manage',     'B', 60, NULL,            NULL,                 NULL,         1,  0, 'system', 'system'),
    (62, '反洗钱合规报送',   'compliance:aml:query',   'M', 0,  '/aml',          'aml/index',          'Document',   10, 0, 'system', 'system'),
    (63, '反洗钱筛查与导出', 'compliance:aml:manage',  'B', 62, NULL,            NULL,                 NULL,         1,  0, 'system', 'system');

INSERT IGNORE INTO `sys_role_menu` (`role_id`, `menu_id`) VALUES
    (1, 60), (1, 61), (1, 62), (1, 63),
    (2, 62), (3, 60), (3, 62);

-- 9. 补齐 P0-3 / P0-4 / P1-4 / P1-5 存量库缺失表结构、字段、默认策略、规则与菜单（幂等）
SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_user' AND COLUMN_NAME = 'org_code') = 0,
    'ALTER TABLE `sys_user` ADD COLUMN `org_code` VARCHAR(32) NOT NULL DEFAULT ''HQ'' COMMENT ''所属机构编码'' AFTER `mfa_secret`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_role' AND COLUMN_NAME = 'data_scope') = 0,
    'ALTER TABLE `sys_role` ADD COLUMN `data_scope` VARCHAR(16) NOT NULL DEFAULT ''ALL'' COMMENT ''数据范围：ALL/ORG/SELF'' AFTER `status`, ADD COLUMN `scope_product_types` VARCHAR(100) NULL COMMENT ''允许访问的产品类型逗号分隔'' AFTER `data_scope`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'customer' AND COLUMN_NAME = 'org_code') = 0,
    'ALTER TABLE `customer` ADD COLUMN `org_code` VARCHAR(32) NOT NULL DEFAULT ''HQ'' COMMENT ''所属机构编码'' AFTER `ta_account_status`, ADD COLUMN `owner_user_id` BIGINT NULL COMMENT ''归属客户经理/经办人ID'' AFTER `org_code`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'product' AND COLUMN_NAME = 'org_code') = 0,
    'ALTER TABLE `product` ADD COLUMN `org_code` VARCHAR(32) NOT NULL DEFAULT ''HQ'' COMMENT ''所属机构编码'' AFTER `status`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'product_nav' AND COLUMN_NAME = 'version') = 0,
    'ALTER TABLE `product_nav` ADD COLUMN `version` INT NOT NULL DEFAULT 1 AFTER `source_code`, ADD COLUMN `corrected_flag` TINYINT NOT NULL DEFAULT 0 AFTER `version`, ADD COLUMN `correction_reason` VARCHAR(500) NULL AFTER `corrected_flag`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'trade_order' AND COLUMN_NAME = 'org_code') = 0,
    'ALTER TABLE `trade_order` ADD COLUMN `org_code` VARCHAR(32) NOT NULL DEFAULT ''HQ'' COMMENT ''业务机构编码'' AFTER `client_req_id`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'trade_order' AND COLUMN_NAME = 'risk_evidence_json') = 0,
    'ALTER TABLE `trade_order` ADD COLUMN `risk_evidence_json` TEXT NULL COMMENT ''下单风控与适当性证据快照JSON'' AFTER `org_code`',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS `approval_policy` (
    `id`                  BIGINT       NOT NULL AUTO_INCREMENT,
    `action_type`         VARCHAR(64)  NOT NULL,
    `action_name`         VARCHAR(128) NOT NULL,
    `dual_control`        TINYINT      NOT NULL DEFAULT 1,
    `strict_direct_block` TINYINT      NOT NULL DEFAULT 0,
    `amount_threshold`    BIGINT       NOT NULL DEFAULT 0,
    `remark`              VARCHAR(500) NULL,
    `create_time`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`             VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`             VARCHAR(64)  NOT NULL DEFAULT '',
    `deleted`             TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_approval_policy_action` (`action_type`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '高风险操作双人复核策略表';

CREATE TABLE IF NOT EXISTS `approval_request` (
    `id`               BIGINT        NOT NULL AUTO_INCREMENT,
    `request_no`       VARCHAR(32)   NOT NULL,
    `action_type`      VARCHAR(64)   NOT NULL,
    `biz_key`          VARCHAR(128)  NOT NULL,
    `biz_title`        VARCHAR(256)  NOT NULL,
    `org_code`         VARCHAR(32)   NOT NULL DEFAULT 'HQ',
    `product_type`     INT           NULL,
    `amount_fen`       BIGINT        NOT NULL DEFAULT 0,
    `reason`           VARCHAR(500)  NOT NULL,
    `payload_json`     LONGTEXT      NOT NULL,
    `before_value`     LONGTEXT      NULL,
    `after_value`      LONGTEXT      NULL,
    `status`           VARCHAR(24)   NOT NULL DEFAULT 'PENDING',
    `maker_user_id`    BIGINT        NOT NULL,
    `maker_username`   VARCHAR(64)   NOT NULL,
    `checker_user_id`  BIGINT        NULL,
    `checker_username` VARCHAR(64)   NULL,
    `checker_comment`  VARCHAR(500)  NULL,
    `checked_time`     DATETIME      NULL,
    `exec_result`      VARCHAR(1000) NULL,
    `create_time`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`          VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`          VARCHAR(64)   NOT NULL DEFAULT '',
    `deleted`          TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_approval_request_no` (`request_no`),
    KEY `idx_approval_status_type` (`status`, `action_type`),
    KEY `idx_approval_biz` (`action_type`, `biz_key`),
    KEY `idx_approval_org` (`org_code`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '高风险操作双人复核工单表';

CREATE TABLE IF NOT EXISTS `product_nav_correction` (
    `id`                     BIGINT        NOT NULL AUTO_INCREMENT,
    `correction_no`          VARCHAR(32)   NOT NULL,
    `product_id`             BIGINT        NOT NULL,
    `product_code`           VARCHAR(32)   NOT NULL,
    `product_name`           VARCHAR(128)  NOT NULL,
    `nav_date`               DATE          NOT NULL,
    `product_nav_id`         BIGINT        NOT NULL,
    `old_nav`                DECIMAL(26,8) NOT NULL,
    `new_nav`                DECIMAL(26,8) NOT NULL,
    `old_acc_nav`            DECIMAL(26,8) NULL,
    `new_acc_nav`            DECIMAL(26,8) NULL,
    `old_version`            INT           NOT NULL,
    `new_version`            INT           NOT NULL,
    `reason`                 VARCHAR(500)  NOT NULL,
    `approval_request_id`    BIGINT        NULL,
    `affected_order_count`   INT           NOT NULL DEFAULT 0,
    `total_share_delta`      DECIMAL(26,8) NOT NULL DEFAULT 0.00000000,
    `total_payout_delta_fen` BIGINT        NOT NULL DEFAULT 0,
    `detail_json`            LONGTEXT      NULL,
    `maker_username`         VARCHAR(64)   NOT NULL DEFAULT '',
    `checker_username`       VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`            DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`            DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`                VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`                VARCHAR(64)   NOT NULL DEFAULT '',
    `deleted`                TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_nav_correction_no` (`correction_no`),
    KEY `idx_nav_correction_product_date` (`product_id`, `nav_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '正式净值更正与差额重算台账表';

CREATE TABLE IF NOT EXISTS `holding_daily_snapshot` (
    `id`                BIGINT        NOT NULL AUTO_INCREMENT,
    `snapshot_date`     DATE          NOT NULL,
    `customer_id`       BIGINT        NOT NULL,
    `customer_name`     VARCHAR(100)  NOT NULL,
    `product_id`        BIGINT        NOT NULL,
    `product_code`      VARCHAR(32)   NOT NULL,
    `product_name`      VARCHAR(128)  NOT NULL,
    `org_code`          VARCHAR(32)   NOT NULL DEFAULT 'HQ',
    `shares`            DECIMAL(26,8) NOT NULL DEFAULT 0.00000000,
    `frozen_shares`     DECIMAL(26,8) NOT NULL DEFAULT 0.00000000,
    `available_shares`  DECIMAL(26,8) NOT NULL DEFAULT 0.00000000,
    `cost_amount`       BIGINT        NOT NULL DEFAULT 0,
    `nav`               DECIMAL(26,8) NOT NULL DEFAULT 1.00000000,
    `market_value`      BIGINT        NOT NULL DEFAULT 0,
    `unrealized_profit` BIGINT        NOT NULL DEFAULT 0,
    `profit_rate`       DECIMAL(10,2) NOT NULL DEFAULT 0.00,
    `dividend_method`   TINYINT       NOT NULL DEFAULT 0,
    `create_time`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`           VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`           VARCHAR(64)   NOT NULL DEFAULT '',
    `deleted`           TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_snap_date_cust_prod` (`snapshot_date`, `customer_id`, `product_id`),
    KEY `idx_snap_date_org` (`snapshot_date`, `org_code`),
    KEY `idx_snap_cust_date` (`customer_id`, `snapshot_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '每日日终持仓快照表';

CREATE TABLE IF NOT EXISTS `sys_realtime_event` (
    `id`           BIGINT       NOT NULL AUTO_INCREMENT,
    `event_no`     VARCHAR(32)  NOT NULL,
    `topic`        VARCHAR(24)  NOT NULL,
    `event_type`   VARCHAR(48)  NOT NULL,
    `severity`     VARCHAR(16)  NOT NULL DEFAULT 'INFO',
    `biz_no`       VARCHAR(64)  NULL,
    `org_code`     VARCHAR(32)  NOT NULL DEFAULT 'HQ',
    `title`        VARCHAR(200) NOT NULL,
    `detail`       VARCHAR(600) NULL,
    `target_path`  VARCHAR(120) NULL,
    `payload_json` TEXT         NULL,
    `create_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_rt_event_no` (`event_no`),
    KEY `idx_rt_topic_id` (`topic`, `id`),
    KEY `idx_rt_org_id` (`org_code`, `id`),
    KEY `idx_rt_time` (`create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '实时事件推送与游标补拉流水表';

CREATE TABLE IF NOT EXISTS `risk_rule_version` (
    `id`                     BIGINT       NOT NULL AUTO_INCREMENT,
    `rule_code`              VARCHAR(32)  NOT NULL,
    `rule_name`              VARCHAR(128) NOT NULL,
    `version_no`             INT          NOT NULL,
    `status`                 VARCHAR(16)  NOT NULL DEFAULT 'DRAFT',
    `single_order_limit_fen` BIGINT       NULL,
    `daily_cust_limit_fen`   BIGINT       NULL,
    `default_cooling_hours`  INT          NOT NULL DEFAULT 24,
    `forbid_cross_risk`      TINYINT      NOT NULL DEFAULT 0,
    `blacklist_block_mode`   VARCHAR(24)  NOT NULL DEFAULT 'PURCHASE_ONLY',
    `large_redeem_alert_fen` BIGINT       NOT NULL DEFAULT 50000000,
    `effective_from`         DATETIME     NULL,
    `published_by`           VARCHAR(64)  NULL,
    `published_time`         DATETIME     NULL,
    `remark`                 VARCHAR(300) NULL,
    `org_code`               VARCHAR(32)  NOT NULL DEFAULT 'HQ',
    `create_time`            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`                VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`                VARCHAR(64)  NOT NULL DEFAULT '',
    `deleted`                TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_risk_rule_ver` (`rule_code`, `version_no`),
    KEY `idx_risk_rule_status` (`rule_code`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '可运营风控规则版本表';

CREATE TABLE IF NOT EXISTS `risk_blacklist` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT,
    `blacklist_no`   VARCHAR(32)  NOT NULL,
    `target_type`    VARCHAR(24)  NOT NULL,
    `target_value`   VARCHAR(128) NOT NULL,
    `target_name`    VARCHAR(128) NULL,
    `risk_level`     VARCHAR(16)  NOT NULL DEFAULT 'HIGH',
    `source`         VARCHAR(32)  NOT NULL DEFAULT 'MANUAL',
    `reason`         VARCHAR(400) NOT NULL,
    `status`         TINYINT      NOT NULL DEFAULT 1,
    `expire_time`    DATETIME     NULL,
    `org_code`       VARCHAR(32)  NOT NULL DEFAULT 'HQ',
    `released_by`    VARCHAR(64)  NULL,
    `released_time`  DATETIME     NULL,
    `release_remark` VARCHAR(300) NULL,
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`        VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`        VARCHAR(64)  NOT NULL DEFAULT '',
    `deleted`        TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_blacklist_no` (`blacklist_no`),
    KEY `idx_bl_lookup` (`target_type`, `target_value`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '交易风控与反洗钱黑名单表';

CREATE TABLE IF NOT EXISTS `trade_risk_evidence` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT,
    `evidence_no`     VARCHAR(32)  NOT NULL,
    `order_id`        BIGINT       NULL,
    `order_no`        VARCHAR(32)  NULL,
    `biz_type`        TINYINT      NOT NULL,
    `customer_id`     BIGINT       NOT NULL,
    `customer_name`   VARCHAR(100) NULL,
    `product_id`      BIGINT       NOT NULL,
    `product_code`    VARCHAR(32)  NULL,
    `rule_version_id` BIGINT       NULL,
    `rule_version_no` INT          NULL,
    `decision`        VARCHAR(16)  NOT NULL,
    `blacklist_hit`   TINYINT      NOT NULL DEFAULT 0,
    `hit_reason`      VARCHAR(400) NULL,
    `evidence_json`   LONGTEXT     NOT NULL,
    `evidence_sha256` VARCHAR(64)  NOT NULL,
    `trace_id`        VARCHAR(64)  NULL,
    `org_code`        VARCHAR(32)  NOT NULL DEFAULT 'HQ',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `creator`         VARCHAR(64)  NOT NULL DEFAULT '',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_risk_ev_no` (`evidence_no`),
    KEY `idx_risk_ev_order` (`order_id`),
    KEY `idx_risk_ev_cust` (`customer_id`, `create_time`),
    KEY `idx_risk_ev_decision` (`decision`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '交易风控决策不可篡改证据留存表';

CREATE TABLE IF NOT EXISTS `alert_rule` (
    `id`               BIGINT       NOT NULL AUTO_INCREMENT,
    `rule_code`        VARCHAR(40)  NOT NULL,
    `rule_name`        VARCHAR(128) NOT NULL,
    `category`         VARCHAR(32)  NOT NULL,
    `severity`         VARCHAR(16)  NOT NULL DEFAULT 'WARN',
    `threshold_val`    BIGINT       NOT NULL DEFAULT 1,
    `cooldown_minutes` INT          NOT NULL DEFAULT 15,
    `webhook_url`      VARCHAR(300) NULL,
    `notify_station`   TINYINT      NOT NULL DEFAULT 1,
    `enabled`          TINYINT      NOT NULL DEFAULT 1,
    `remark`           VARCHAR(300) NULL,
    `create_time`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`          VARCHAR(64)  NOT NULL DEFAULT 'system',
    `updater`          VARCHAR(64)  NOT NULL DEFAULT 'system',
    `deleted`          TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_alert_rule_code` (`rule_code`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '盘中异常与风控告警规则表';

CREATE TABLE IF NOT EXISTS `alert_record` (
    `id`               BIGINT       NOT NULL AUTO_INCREMENT,
    `alert_no`         VARCHAR(32)  NOT NULL,
    `rule_code`        VARCHAR(40)  NOT NULL,
    `category`         VARCHAR(32)  NOT NULL,
    `severity`         VARCHAR(16)  NOT NULL DEFAULT 'WARN',
    `biz_key`          VARCHAR(128) NOT NULL,
    `org_code`         VARCHAR(32)  NOT NULL DEFAULT 'HQ',
    `title`            VARCHAR(200) NOT NULL,
    `content`          VARCHAR(600) NOT NULL,
    `payload_json`     TEXT         NULL,
    `status`           VARCHAR(16)  NOT NULL DEFAULT 'OPEN',
    `ack_by`           VARCHAR(64)  NULL,
    `ack_time`         DATETIME     NULL,
    `resolve_by`       VARCHAR(64)  NULL,
    `resolve_time`     DATETIME     NULL,
    `resolve_remark`   VARCHAR(300) NULL,
    `notify_status`    VARCHAR(24)  NOT NULL DEFAULT 'STATION_ONLY',
    `notify_error`     VARCHAR(300) NULL,
    `last_notify_time` DATETIME     NULL,
    `create_time`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`          VARCHAR(64)  NOT NULL DEFAULT 'system',
    `updater`          VARCHAR(64)  NOT NULL DEFAULT 'system',
    `deleted`          TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_alert_no` (`alert_no`),
    KEY `idx_alert_dedup` (`rule_code`, `biz_key`, `status`),
    KEY `idx_alert_status_org` (`status`, `org_code`, `id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '告警通知与处置记录表';

CREATE TABLE IF NOT EXISTS `export_record` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT,
    `export_no`   VARCHAR(32)  NOT NULL,
    `export_type` VARCHAR(32)  NOT NULL,
    `file_name`   VARCHAR(180) NOT NULL,
    `format`      VARCHAR(16)  NOT NULL DEFAULT 'CSV',
    `params_json` TEXT         NULL,
    `row_count`   INT          NOT NULL DEFAULT 0,
    `file_sha256` VARCHAR(64)  NOT NULL,
    `org_code`    VARCHAR(32)  NOT NULL DEFAULT 'HQ',
    `operator`    VARCHAR(64)  NOT NULL,
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_export_no` (`export_no`),
    KEY `idx_export_type_time` (`export_type`, `create_time`),
    KEY `idx_export_org` (`org_code`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '对账单与交易凭证导出审计台账表';

INSERT IGNORE INTO `sys_menu` (`id`, `name`, `permission`, `type`, `parent_id`, `path`, `component`, `icon`, `sort`, `status`, `creator`, `updater`) VALUES
    (48, '双人复核中心',   'system:approval:list',   'M', 9,  '/system/approval', 'system/approval/index', 'Stamp', 7, 0, 'system', 'system'),
    (49, '提交/查看复核',  'system:approval:submit', 'B', 48, NULL, NULL, NULL, 1, 0, 'system', 'system'),
    (50, '执行双人复核',   'system:approval:check',  'B', 48, NULL, NULL, NULL, 2, 0, 'system', 'system'),
    (51, '管理复核策略',   'system:approval:policy', 'B', 48, NULL, NULL, NULL, 3, 0, 'system', 'system'),
    (52, '正式净值更正',   'product:nav:correct',    'B', 3,  NULL, NULL, NULL, 4, 0, 'system', 'system'),
    (53, '盘中监控台',     'monitor:intraday:view',  'M', 0,  '/monitor',             'monitor/index',             'Monitor',            8, 0, 'system', 'system'),
    (54, '告警处置与规则', 'monitor:alert:manage',   'B', 53, NULL,                   NULL,                        NULL,                 1, 0, 'system', 'system'),
    (55, '导出记录查询',   'export:center:query',    'B', 56, NULL,                   NULL,                        NULL,                 1, 0, 'system', 'system'),
    (56, '对账单与凭证导出', 'export:center:query',  'M', 0,  '/export',              'export/index',              'Download',           9, 0, 'system', 'system'),
    (57, '生成导出文件',   'export:center:run',      'B', 56, NULL,                   NULL,                        NULL,                 2, 0, 'system', 'system'),
    (58, '风控规则与黑名单', 'trade:risk:query',     'M', 9,  '/system/risk-control', 'system/risk-control/index', 'WarnTriangleFilled', 8, 0, 'system', 'system'),
    (59, '维护风控规则与黑名单', 'trade:risk:manage', 'B', 58, NULL,                  NULL,                        NULL,                 1, 0, 'system', 'system');

INSERT IGNORE INTO `sys_role_menu` (`role_id`, `menu_id`) VALUES
    (1, 48), (1, 49), (1, 50), (1, 51), (1, 52), (1, 53), (1, 54), (1, 55), (1, 56), (1, 57), (1, 58), (1, 59),
    (2, 48), (2, 49), (2, 53), (2, 55), (2, 56), (2, 57), (2, 58),
    (3, 48), (3, 49), (3, 50), (3, 53), (3, 54), (3, 55), (3, 56), (3, 57),
    (4, 48), (4, 49), (4, 50), (4, 52), (4, 53), (4, 55), (4, 56), (4, 57);

INSERT IGNORE INTO `bank_gateway_channel`
    (`channel_code`, `channel_name`, `provider_type`, `bank_code`, `support_biz`, `async_mode`, `endpoint_url`, `merchant_id`, `sign_type`, `priority`, `enabled`, `remark`, `creator`, `updater`)
VALUES
    ('mock', '模拟即时划款通道（同步沙箱）', 'MOCK', NULL, 'ALL', 0, '', '', 'NONE', 10, 1, '默认同步即时通道', 'system', 'system'),
    ('offline-flow', '银行流水/对账单核销通道（异步）', 'OFFLINE_FLOW', NULL, 'PAYOUT,WITHHOLD,RECHARGE,WITHDRAW', 1, '', '', 'NONE', 20, 1, '导入银行流水/对账单自动核销或退票', 'system', 'system'),
    ('mock-async', '异步仿真银行网关（二阶段Webhook/退票测试）', 'MOCK', NULL, 'ALL', 1, '', '', 'HMAC_SHA256', 30, 1, '提交进入 PROCESSING，支持回调模拟到账/退票', 'system', 'system'),
    ('cmb-direct', '招商银行银企直联协议网关', 'HTTP_REST', 'CMB', 'ALL', 1, '', '', 'HMAC_SHA256', 40, 1, '招行银企直联/CBS网关', 'system', 'system'),
    ('icbc-direct', '工商银行银企直联（H2H协议网关）', 'HTTP_REST', 'ICBC', 'ALL', 1, '', '', 'HMAC_SHA256', 50, 1, '工行银企互联适配器', 'system', 'system'),
    ('alipay-gateway', '支付宝企业资金网关（沙箱/生产）', 'HTTP_REST', 'ALIPAY', 'RECHARGE,WITHDRAW,PAYOUT', 1, '', '', 'HMAC_SHA256', 60, 1, '支付宝企业转账网关', 'system', 'system');

INSERT IGNORE INTO `approval_policy` (`action_type`, `action_name`, `dual_control`, `strict_direct_block`, `amount_threshold`, `remark`) VALUES
    ('PAYOUT_RELEASE',        '高风险/大额赎回出款放行', 1, 0, 50000000, '单笔赎回出款超过50万元(50000000分)或严格模式下必须双人复核'),
    ('MANUAL_ARRIVAL_RESOLVE','银行未达账/错账人工处理', 1, 0, 0,        '银行对账单差异人工认领、挂账或手工核销'),
    ('NAV_CORRECTION',        '正式净值更正与差额重算', 1, 1, 0,        '已生效正式净值任何调整均必须经双人复核后联动重算订单与持仓'),
    ('TA_REVERSAL_ADJUST',    'TA 错账冲正与手工调账',  1, 0, 0,        '已登记确认份额或错账的人工冲正'),
    ('BANK_ACCOUNT_CHANGE',   '客户/产品银行账户变更',   1, 0, 0,        '变更客户或产品托管/募资银行账号、联行号'),
    ('DIVIDEND_LARGE_PAY',    '大额现金分红派息发放',   1, 0, 50000000, '分红方案现金派息总额超过50万元或严格模式下必须双人复核');

INSERT IGNORE INTO `risk_rule_version`
    (`rule_code`, `rule_name`, `version_no`, `status`, `single_order_limit_fen`, `daily_cust_limit_fen`,
     `default_cooling_hours`, `forbid_cross_risk`, `blacklist_block_mode`, `large_redeem_alert_fen`,
     `effective_from`, `published_by`, `published_time`, `remark`, `org_code`, `creator`, `updater`)
VALUES
    ('GLOBAL_TRADE_RISK', '全平台交易准入与适当性风控基线', 1, 'ACTIVE', NULL, NULL,
     24, 0, 'PURCHASE_ONLY', 50000000, NOW(), 'system', NOW(),
     '默认合规基线：支持按产品/全局设置限额、24h越级冷静期及黑名单拦截', 'HQ', 'system', 'system');

INSERT IGNORE INTO `alert_rule` (`rule_code`, `rule_name`, `category`, `severity`, `threshold_val`, `cooldown_minutes`, `notify_station`, `enabled`, `remark`) VALUES
    ('GW_PROCESSING_STUCK', '银行通道长时间滞留未回执',   'GATEWAY_STUCK',    'CRITICAL', 5,  15, 1, 1, 'PREPARED/PROCESSING 状态超过阈值分钟未确认终态'),
    ('GW_BOUNCE_OR_FAIL',   '银行扣款/出款退票或失败',      'GATEWAY_FAIL',     'CRITICAL', 1,  10, 1, 1, '当日发生银行退票或通道失败指令'),
    ('BANK_RECON_DIFF',     '银行对账单未平账差异',         'RECONCILE_DIFF',   'WARN',     1,  30, 1, 1, '存在未核销的 BANK_ONLY/SYS_ONLY/AMOUNT_MISMATCH 差异'),
    ('NAV_TODAY_MISSING',   '交易日正常产品缺失今日净值',   'NAV_MISSING',      'WARN',     1,  60, 1, 1, '交易日状态正常产品未录入当日净值'),
    ('APPROVAL_BACKLOG',    '双人复核工单积压待办',         'APPROVAL_BACKLOG', 'WARN',     3,  30, 1, 1, '待复核高风险工单达到或超过阈值'),
    ('RISK_BLACKLIST_HIT',  '交易风控/黑名单拦截事件',      'RISK_BLOCK',       'CRITICAL', 1,   5, 1, 1, '命中风控黑名单或全局硬限额拦截');

-- 10. 菜单体系重组为 7 大一级域 → 二级子目录 → 三级业务页面（幂等，保留原 ID 1..63 兼容存量授权）
INSERT IGNORE INTO `sys_menu` (`id`, `name`, `permission`, `type`, `parent_id`, `path`, `component`, `icon`, `sort`, `status`, `creator`, `updater`) VALUES
    (101, '客户与产品',       NULL,            'D', 0,   '/domain/master',       NULL,                  'Briefcase',       2, 0, 'system', 'system'),
    (102, '交易运营',         NULL,            'D', 0,   '/domain/trade',        NULL,                  'TrendCharts',     3, 0, 'system', 'system'),
    (103, '清算与登记',       NULL,            'D', 0,   '/domain/settlement',   NULL,                  'Money',           4, 0, 'system', 'system'),
    (104, '财务与报表',       NULL,            'D', 0,   '/domain/finance',      NULL,                  'DataAnalysis',    5, 0, 'system', 'system'),
    (105, '风控合规与监控',   NULL,            'D', 0,   '/domain/compliance',   NULL,                  'Lock',            6, 0, 'system', 'system'),
    (111, '客户中心',         NULL,            'D', 101, '/master/customer',     NULL,                  'User',            1, 0, 'system', 'system'),
    (112, '产品中心',         NULL,            'D', 101, '/master/product',      NULL,                  'Goods',           2, 0, 'system', 'system'),
    (113, '委托交易',         NULL,            'D', 102, '/trade-ops/orders',    NULL,                  'Tickets',         1, 0, 'system', 'system'),
    (114, '持仓与收益',       NULL,            'D', 102, '/trade-ops/holding',   NULL,                  'Wallet',          2, 0, 'system', 'system'),
    (115, '资金清算',         NULL,            'D', 103, '/settle-ops/funds',    NULL,                  'CreditCard',      1, 0, 'system', 'system'),
    (116, 'TA 份额登记',      NULL,            'D', 103, '/settle-ops/ta',       NULL,                  'Notebook',        2, 0, 'system', 'system'),
    (117, '账务核算',         NULL,            'D', 104, '/finance/books',       NULL,                  'Files',           1, 0, 'system', 'system'),
    (118, '报表导出',         NULL,            'D', 104, '/finance/export',      NULL,                  'Download',        2, 0, 'system', 'system'),
    (119, '净值走势查询',     'product:query', 'M', 112, '/dashboard/nav-trend', 'dashboard/nav-trend', 'TrendCharts',     2, 0, 'system', 'system'),
    (120, '实时监控',         NULL,            'D', 105, '/compliance/monitor',  NULL,                  'Monitor',         1, 0, 'system', 'system'),
    (121, '风控复核',         NULL,            'D', 105, '/compliance/risk',     NULL,                  'Stamp',           2, 0, 'system', 'system'),
    (122, '监管报送',         NULL,            'D', 105, '/compliance/report',   NULL,                  'Document',        3, 0, 'system', 'system'),
    (123, '组织权限',         NULL,            'D', 9,   '/system/org',          NULL,                  'Avatar',          1, 0, 'system', 'system'),
    (124, '基础参数',         NULL,            'D', 9,   '/system/config',       NULL,                  'Collection',      2, 0, 'system', 'system'),
    (125, '审计日志',         NULL,            'D', 9,   '/system/audit',        NULL,                  'DocumentChecked', 3, 0, 'system', 'system'),
    (130, '募集成败与清盘',   'product:lifecycle',     'B', 3,   NULL, NULL, NULL, 5, 0, 'system', 'system'),
    (131, '网关通道配置探活', 'settle:gateway:config', 'B', 6,   NULL, NULL, NULL, 4, 0, 'system', 'system'),
    (132, '跨日退票冲正追回', 'settle:bounce:reverse', 'B', 6,   NULL, NULL, NULL, 5, 0, 'system', 'system'),
    (133, '人工调账与红冲',   'ta:adjust',             'B', 8,   NULL, NULL, NULL, 3, 0, 'system', 'system'),
    (134, '日终批处理执行',   'ta:eod',                'B', 8,   NULL, NULL, NULL, 4, 0, 'system', 'system'),
    (135, 'OFD 报盘与 SFTP',  'ta:ofd',                'B', 8,   NULL, NULL, NULL, 5, 0, 'system', 'system'),
    (141, '银行流水',         'settle:query',          'M', 115, '/settlement?tab=flow',       'settlement/index', 'List',        2, 0, 'system', 'system'),
    (142, '三方对账单',       'settle:query',          'M', 115, '/settlement?tab=reconcile',  'settlement/index', 'Document',    3, 0, 'system', 'system'),
    (143, '资金网关',         'settle:query',          'M', 115, '/settlement?tab=gateway',    'settlement/index', 'Connection',  4, 0, 'system', 'system'),
    (144, '退票冲正凭证',     'settle:query',          'M', 115, '/settlement?tab=bounce',     'settlement/index', 'RefreshLeft', 5, 0, 'system', 'system'),
    (151, '份额台账',         'ta:query',              'M', 116, '/ta?tab=ledger',             'ta/index',         'Tickets',     2, 0, 'system', 'system'),
    (152, '巨额赎回记录',     'ta:query',              'M', 116, '/ta?tab=huge',               'ta/index',         'Warning',     3, 0, 'system', 'system'),
    (153, '货基收益结转',     'ta:query',              'M', 116, '/ta?tab=accrual',            'ta/index',         'Coin',        4, 0, 'system', 'system'),
    (154, '费用计提',         'ta:query',              'M', 116, '/ta?tab=feeAccrual',         'ta/index',         'Files',       5, 0, 'system', 'system'),
    (155, '日终批处理',       'ta:query',              'M', 116, '/ta?tab=eod',                'ta/index',         'Timer',       6, 0, 'system', 'system'),
    (156, 'OFD 报盘中心',     'ta:query',              'M', 116, '/ta?tab=ofd',                'ta/index',         'Upload',      7, 0, 'system', 'system'),
    (161, '资金账户异常',     'monitor:intraday:view', 'M', 120, '/monitor?tab=fundAnomalies', 'monitor/index',    'Warning',     2, 0, 'system', 'system'),
    (162, '告警通知台',       'monitor:intraday:view', 'M', 120, '/monitor?tab=alerts',        'monitor/index',    'Bell',        3, 0, 'system', 'system'),
    (163, '告警规则与Webhook','monitor:intraday:view', 'M', 120, '/monitor?tab=rules',         'monitor/index',    'Setting',     4, 0, 'system', 'system'),
    (164, 'SSE 实时事件流',   'monitor:intraday:view', 'M', 120, '/monitor?tab=stream',        'monitor/index',    'Connection',  5, 0, 'system', 'system');

UPDATE `sys_menu` SET `sort` = 7 WHERE `id` = 9;
UPDATE `sys_menu` SET `parent_id` = 111, `name` = '客户档案与资金账户', `sort` = 1 WHERE `id` = 2;
UPDATE `sys_menu` SET `parent_id` = 112, `name` = '基金产品与净值',     `sort` = 1 WHERE `id` = 3;
UPDATE `sys_menu` SET `parent_id` = 113, `name` = '申赎与基金转换',     `sort` = 1 WHERE `id` = 4;
UPDATE `sys_menu` SET `parent_id` = 113, `name` = '定投计划管理',       `sort` = 2 WHERE `id` = 45;
UPDATE `sys_menu` SET `parent_id` = 114, `name` = '客户持仓与快照',     `sort` = 1 WHERE `id` = 5;
UPDATE `sys_menu` SET `parent_id` = 114, `name` = '分红管理',           `sort` = 2 WHERE `id` = 7;
UPDATE `sys_menu` SET `parent_id` = 115, `name` = '缴款与返款单',       `permission` = 'settle:query', `path` = '/settlement?tab=purchase', `sort` = 1 WHERE `id` = 6;
UPDATE `sys_menu` SET `parent_id` = 116, `name` = '确认记录',           `permission` = 'ta:query',     `path` = '/ta?tab=confirm',          `sort` = 1 WHERE `id` = 8;
UPDATE `sys_menu` SET `parent_id` = 117, `name` = '多法人账套与凭证',   `sort` = 1 WHERE `id` = 60;
UPDATE `sys_menu` SET `parent_id` = 118, `name` = '对账单与凭证导出',   `sort` = 1 WHERE `id` = 56;
UPDATE `sys_menu` SET `parent_id` = 120, `name` = '盘中异常明细',       `path` = '/monitor?tab=anomalies', `sort` = 1 WHERE `id` = 53;
UPDATE `sys_menu` SET `parent_id` = 121, `name` = '双人复核中心',       `sort` = 1 WHERE `id` = 48;
UPDATE `sys_menu` SET `parent_id` = 121, `name` = '风控规则与黑名单',   `sort` = 2, `icon` = 'Warning' WHERE `id` = 58;
UPDATE `sys_menu` SET `parent_id` = 122, `name` = '反洗钱合规报送',     `sort` = 1 WHERE `id` = 62;
UPDATE `sys_menu` SET `parent_id` = 123, `sort` = 1 WHERE `id` = 10;
UPDATE `sys_menu` SET `parent_id` = 123, `sort` = 2 WHERE `id` = 11;
UPDATE `sys_menu` SET `parent_id` = 123, `sort` = 3 WHERE `id` = 12;
UPDATE `sys_menu` SET `parent_id` = 124, `sort` = 1 WHERE `id` = 36;
UPDATE `sys_menu` SET `parent_id` = 124, `sort` = 2 WHERE `id` = 40;
UPDATE `sys_menu` SET `parent_id` = 125, `sort` = 1 WHERE `id` = 43;

-- 新增合规风控岗与财务会计岗预设角色（幂等）
INSERT IGNORE INTO `sys_role` (`id`, `name`, `code`, `sort`, `status`, `remark`, `creator`, `updater`) VALUES
    (5, '合规风控岗', 'compliance_ops', 5, 0, '风控规则、黑名单、复核与AML', 'system', 'system'),
    (6, '财务会计岗', 'finance_ops',    6, 0, '多法人账套、凭证核算与报表',  'system', 'system');

-- 为存量内置角色与新增角色补齐全部祖先目录、Tab 菜单与细分按钮权限（幂等）
INSERT IGNORE INTO `sys_role_menu` (`role_id`, `menu_id`)
SELECT 1, `id` FROM `sys_menu` WHERE `deleted` = 0;

INSERT IGNORE INTO `sys_role_menu` (`role_id`, `menu_id`) VALUES
    (2, 101), (2, 102), (2, 104), (2, 105), (2, 111), (2, 112), (2, 113), (2, 114), (2, 118), (2, 119), (2, 120), (2, 121), (2, 122),
    (2, 161), (2, 162), (2, 163), (2, 164),
    (3, 101), (3, 102), (3, 103), (3, 104), (3, 105), (3, 111), (3, 112), (3, 113), (3, 114), (3, 115), (3, 117), (3, 118), (3, 119), (3, 120), (3, 121), (3, 122),
    (3, 131), (3, 132), (3, 141), (3, 142), (3, 143), (3, 144), (3, 161), (3, 162), (3, 163), (3, 164),
    (4, 101), (4, 102), (4, 103), (4, 104), (4, 105), (4, 111), (4, 112), (4, 113), (4, 114), (4, 116), (4, 118), (4, 119), (4, 120), (4, 121),
    (4, 7), (4, 23), (4, 34), (4, 130), (4, 133), (4, 134), (4, 135), (4, 151), (4, 152), (4, 153), (4, 154), (4, 155), (4, 156), (4, 161), (4, 162), (4, 163), (4, 164);

INSERT IGNORE INTO `sys_role_menu` (`role_id`, `menu_id`)
SELECT 5, `id` FROM `sys_menu`
WHERE `deleted` = 0
  AND (`id` IN (1, 9, 101, 102, 104, 105, 111, 112, 113, 114, 118, 120, 121, 122, 125, 2, 3, 119, 4, 5, 53, 161, 162, 163, 164, 56, 48, 58, 62, 43)
       OR `permission` IN ('customer:query', 'product:query', 'trade:query', 'holding:query', 'export:center:query', 'export:center:run', 'monitor:intraday:view', 'monitor:alert:manage', 'system:approval:list', 'system:approval:submit', 'system:approval:check', 'system:approval:policy', 'trade:risk:query', 'trade:risk:manage', 'compliance:aml:query', 'compliance:aml:manage', 'system:oper-log:query'));

INSERT IGNORE INTO `sys_role_menu` (`role_id`, `menu_id`)
SELECT 6, `id` FROM `sys_menu`
WHERE `deleted` = 0
  AND (`id` IN (1, 101, 102, 103, 104, 105, 111, 112, 113, 114, 115, 116, 117, 118, 121, 122, 2, 3, 119, 4, 5, 7, 6, 141, 142, 143, 144, 8, 151, 152, 153, 154, 155, 156, 60, 56, 48, 62)
       OR `permission` IN ('customer:query', 'product:query', 'trade:query', 'holding:query', 'dividend:query', 'settle:query', 'ta:query', 'system:book:query', 'system:book:manage', 'export:center:query', 'export:center:run', 'system:approval:list', 'system:approval:submit', 'system:approval:check', 'compliance:aml:query'));
