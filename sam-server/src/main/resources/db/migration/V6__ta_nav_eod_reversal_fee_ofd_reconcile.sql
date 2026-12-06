-- ============================================================================
-- V6：TA 申请日净值精确匹配、日终批处理调度、红冲调账/费用日计提、OFD 报盘与三方银行对账
-- ============================================================================

-- 1. product 增加托管费率（用于产品日费用计提）
SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'fee_custodian');
SET @s = IF(@c = 0, 'ALTER TABLE `product` ADD COLUMN `fee_custodian` DECIMAL(6,4) NOT NULL DEFAULT 0.0020 COMMENT ''托管费率（年化，默认0.20%）'' AFTER `fee_management`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 2. ta_confirm 增加申请归属日、冲正原单号与红冲审计字段
SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ta_confirm' AND column_name = 'apply_date');
SET @s = IF(@c = 0, 'ALTER TABLE `ta_confirm` ADD COLUMN `apply_date` DATE NULL COMMENT ''申请归属日（用于匹配当日净值）'' AFTER `product_name`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ta_confirm' AND column_name = 'origin_confirm_no');
SET @s = IF(@c = 0, 'ALTER TABLE `ta_confirm` ADD COLUMN `origin_confirm_no` VARCHAR(30) NULL COMMENT ''红冲对应原确认编号'' AFTER `status`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ta_confirm' AND column_name = 'reverse_reason');
SET @s = IF(@c = 0, 'ALTER TABLE `ta_confirm` ADD COLUMN `reverse_reason` VARCHAR(200) NULL COMMENT ''冲正/调账原因'' AFTER `origin_confirm_no`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ta_confirm' AND column_name = 'reverse_time');
SET @s = IF(@c = 0, 'ALTER TABLE `ta_confirm` ADD COLUMN `reverse_time` DATETIME NULL COMMENT ''冲正时间'' AFTER `reverse_reason`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ta_confirm' AND column_name = 'reverse_operator');
SET @s = IF(@c = 0, 'ALTER TABLE `ta_confirm` ADD COLUMN `reverse_operator` VARCHAR(64) NULL COMMENT ''冲正操作人'' AFTER `reverse_time`', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 3. 日终批处理调度执行日志表
CREATE TABLE IF NOT EXISTS `eod_batch_log` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `batch_no`        VARCHAR(32)  NOT NULL COMMENT '批次流水号（EO+yyMMdd+8位流水）',
    `biz_date`        DATE         NOT NULL COMMENT '业务归属日',
    `step_code`       VARCHAR(32)  NOT NULL COMMENT '步骤：NAV_SYNC/AUTO_CANCEL_UNPAID/AUTO_CONFIRM/FEE_ACCRUAL/AUTO_RECONCILE/FULL_EOD',
    `trigger_type`    VARCHAR(16)  NOT NULL DEFAULT 'CRON' COMMENT '触发方式：CRON-定时调度 MANUAL-人工触发',
    `status`          VARCHAR(16)  NOT NULL COMMENT '结果：SUCCESS/PARTIAL/FAILED',
    `processed_count` INT          NOT NULL DEFAULT 0 COMMENT '处理总数',
    `success_count`   INT          NOT NULL DEFAULT 0 COMMENT '成功数',
    `failed_count`    INT          NOT NULL DEFAULT 0 COMMENT '失败/异常数',
    `summary`         VARCHAR(500) NULL COMMENT '执行摘要与异常明细',
    `cost_ms`         BIGINT       NOT NULL DEFAULT 0 COMMENT '耗时（毫秒）',
    `operator`        VARCHAR(64)  NOT NULL DEFAULT 'system' COMMENT '执行人',
    `creator`         VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`         VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`         TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_eod_batch_no` (`batch_no`),
    KEY `idx_eod_date_step` (`biz_date`, `step_code`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '日终批处理定时调度执行日志';

-- 4. 产品管理费/托管费日计提表
CREATE TABLE IF NOT EXISTS `product_fee_accrual` (
    `id`                   BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `product_id`           BIGINT        NOT NULL COMMENT '产品 ID',
    `product_code`         VARCHAR(10)   NOT NULL COMMENT '产品代码',
    `product_name`         VARCHAR(100)  NOT NULL COMMENT '产品名称',
    `accrual_date`         DATE          NOT NULL COMMENT '计提归属日',
    `total_shares`         DECIMAL(26,8) NOT NULL COMMENT '计提日产品总持仓份额',
    `nav`                  DECIMAL(26,8) NOT NULL COMMENT '计提日单位净值',
    `aum_fen`              BIGINT        NOT NULL COMMENT '资产净值规模（分）',
    `management_fee_rate`  DECIMAL(6,4)  NOT NULL COMMENT '年化管理费率',
    `custodian_fee_rate`   DECIMAL(6,4)  NOT NULL COMMENT '年化托管费率',
    `management_fee_fen`   BIGINT        NOT NULL COMMENT '当日计提管理费（分）',
    `custodian_fee_fen`    BIGINT        NOT NULL COMMENT '当日计提托管费（分）',
    `total_fee_fen`        BIGINT        NOT NULL COMMENT '当日计提合计（分）',
    `status`               VARCHAR(16)   NOT NULL DEFAULT 'ACCRUED' COMMENT '状态：ACCRUED-已计提 SETTLED-已划转',
    `remark`               VARCHAR(200)  NULL COMMENT '备注',
    `creator`              VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`              VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`              TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_fee_prod_date` (`product_id`, `accrual_date`),
    KEY `idx_fee_date` (`accrual_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '产品管理费与托管费日计提台账';

-- 5. 中登 / 外接 TA 报盘文件（OFD）交换记录
CREATE TABLE IF NOT EXISTS `ofd_exchange_log` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `batch_no`        VARCHAR(32)  NOT NULL COMMENT '报盘批次号（OF+yyMMdd+8位流水）',
    `file_type`       VARCHAR(8)   NOT NULL COMMENT '报盘文件类型：01-申赎申请报盘 02-份额确认回盘',
    `direction`       VARCHAR(16)  NOT NULL COMMENT '方向：EXPORT-导出 IMPORT-导入',
    `file_name`       VARCHAR(120) NOT NULL COMMENT 'OFD 文件名',
    `biz_date`        DATE         NOT NULL COMMENT '归属业务日',
    `record_count`    INT          NOT NULL DEFAULT 0 COMMENT '明细条数',
    `success_count`   INT          NOT NULL DEFAULT 0 COMMENT '成功处理数',
    `failed_count`    INT          NOT NULL DEFAULT 0 COMMENT '失败/差异数',
    `status`          VARCHAR(16)  NOT NULL COMMENT '状态：SUCCESS/PARTIAL/FAILED',
    `content_preview` TEXT         NULL COMMENT 'OFD 报文摘要/错误明细',
    `operator`        VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '操作人',
    `remark`          VARCHAR(300) NULL COMMENT '备注',
    `creator`         VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`         VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`         TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_ofd_batch_no` (`batch_no`),
    KEY `idx_ofd_date` (`biz_date`, `file_type`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '中登/外接TA OFD报盘导入导出日志';

-- 6. 三方银行对账单导入与自动勾兑表
CREATE TABLE IF NOT EXISTS `bank_statement_reconcile` (
    `id`                   BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `batch_no`             VARCHAR(32)  NOT NULL COMMENT '对账批次号（DZ+yyMMdd+8位流水）',
    `statement_date`       DATE         NOT NULL COMMENT '银行对账单日期',
    `bank_txn_no`          VARCHAR(64)  NULL COMMENT '银行流水号',
    `direction`            TINYINT      NULL COMMENT '方向：0-入金(收款) 1-出金(付款)',
    `bank_amount`          BIGINT       NULL COMMENT '银行侧金额（分）',
    `our_account_no`       VARCHAR(40)  NULL COMMENT '本方账号（产品募集户/专户）',
    `counter_account_no`   VARCHAR(40)  NULL COMMENT '对方账号',
    `counter_account_name` VARCHAR(100) NULL COMMENT '对方户名',
    `txn_time`             DATETIME     NULL COMMENT '银行发生时间',
    `summary`              VARCHAR(200) NULL COMMENT '银行摘要/附言（可含订单号/单据号）',
    `bill_id`              BIGINT       NULL COMMENT '匹配清算单据 ID',
    `bill_no`              VARCHAR(30)  NULL COMMENT '匹配清算单据号',
    `bill_amount`          BIGINT       NULL COMMENT '系统单据金额（分）',
    `bank_txn_id`          BIGINT       NULL COMMENT '关联系统 bank_transaction.id',
    `match_status`         VARCHAR(20)  NOT NULL COMMENT '勾兑状态：MATCHED/AMOUNT_MISMATCH/BANK_ONLY/SYS_ONLY',
    `resolved`             TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已平账处理：0-否 1-是',
    `resolve_remark`       VARCHAR(300) NULL COMMENT '人工平账/核销备注',
    `resolve_operator`     VARCHAR(64)  NULL COMMENT '核销操作人',
    `resolve_time`         DATETIME     NULL COMMENT '核销时间',
    `creator`              VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`              VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`              TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_reconcile_date_status` (`statement_date`, `match_status`),
    KEY `idx_reconcile_batch` (`batch_no`),
    KEY `idx_reconcile_bill` (`bill_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '三方银行对账单导入与自动勾兑明细';

-- 7. 数据字典补充：台账业务类型「冲正调账」
INSERT INTO `sys_dict_data` (`dict_type_id`, `label`, `value`, `sort`, `remark`, `status`, `creator`, `updater`)
SELECT t.`id`, '冲正调账', '8', 7, 'TA红冲及人工调账分录', 0, 'system', 'system'
FROM `sys_dict_type` t
WHERE t.`code` = 'ledger_biz_type' AND t.`deleted` = 0
  AND NOT EXISTS (SELECT 1 FROM `sys_dict_data` d WHERE d.`dict_type_id` = t.`id` AND d.`value` = '8' AND d.`deleted` = 0);
