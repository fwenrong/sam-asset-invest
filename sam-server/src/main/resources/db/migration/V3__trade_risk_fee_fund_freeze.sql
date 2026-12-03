-- ============================================================================
-- V3：客户风险适当性校验、申赎限额与持仓规则、阶梯/惩罚性费率、资金账户实时联动与在途冻结份额控制
-- 说明：采用 MySQL 8.4 幂等动态 SQL 编写，兼容存量库升级与 db/init 新库基线。
-- ============================================================================

-- 1. customer 增加风险测评有效期、测评时间、专业投资者标识
SET @c_cust1 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'customer' AND column_name = 'risk_expire_date');
SET @s_cust1 = IF(@c_cust1 = 0, 'ALTER TABLE `customer` ADD COLUMN `risk_expire_date` DATE NULL COMMENT ''风险测评有效期（超过该日禁止申购高/匹配产品，需重新测评）'' AFTER `risk_level`', 'SELECT 1');
PREPARE st FROM @s_cust1; EXECUTE st; DEALLOCATE PREPARE st;

SET @c_cust2 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'customer' AND column_name = 'risk_assess_time');
SET @s_cust2 = IF(@c_cust2 = 0, 'ALTER TABLE `customer` ADD COLUMN `risk_assess_time` DATETIME NULL COMMENT ''最近风险测评时间'' AFTER `risk_expire_date`', 'SELECT 1');
PREPARE st FROM @s_cust2; EXECUTE st; DEALLOCATE PREPARE st;

SET @c_cust3 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'customer' AND column_name = 'professional_investor');
SET @s_cust3 = IF(@c_cust3 = 0, 'ALTER TABLE `customer` ADD COLUMN `professional_investor` TINYINT NOT NULL DEFAULT 0 COMMENT ''投资者类别：0-普通投资者 1-专业投资者'' AFTER `risk_assess_time`', 'SELECT 1');
PREPARE st FROM @s_cust3; EXECUTE st; DEALLOCATE PREPARE st;

UPDATE `customer`
SET `risk_expire_date` = COALESCE(`risk_expire_date`, '2028-12-31'),
    `risk_assess_time` = COALESCE(`risk_assess_time`, NOW())
WHERE `deleted` = 0;

-- 2. customer_fund_account 增加在途冻结余额，新增资金流水表 customer_fund_txn
SET @c_cfa1 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'customer_fund_account' AND column_name = 'frozen_balance');
SET @s_cfa1 = IF(@c_cfa1 = 0, 'ALTER TABLE `customer_fund_account` ADD COLUMN `frozen_balance` BIGINT NOT NULL DEFAULT 0 COMMENT ''在途冻结余额（分，待缴款申购占用）'' AFTER `balance`', 'SELECT 1');
PREPARE st FROM @s_cfa1; EXECUTE st; DEALLOCATE PREPARE st;

CREATE TABLE IF NOT EXISTS `customer_fund_txn` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `txn_no`         VARCHAR(36)  NOT NULL COMMENT '资金流水号',
    `account_id`     BIGINT       NOT NULL COMMENT '客户资金账户 ID',
    `customer_id`    BIGINT       NOT NULL COMMENT '客户 ID',
    `biz_type`       VARCHAR(30)  NOT NULL COMMENT '类型：PURCHASE_FREEZE/PURCHASE_UNFREEZE/PURCHASE_DEDUCT/REDEEM_INFLOW/DIVIDEND_INFLOW/RECHARGE/WITHDRAW',
    `amount`         BIGINT       NOT NULL COMMENT '变动金额（分，正数表示业务发生额）',
    `before_balance` BIGINT       NOT NULL COMMENT '变动前总余额（分）',
    `after_balance`  BIGINT       NOT NULL COMMENT '变动后总余额（分）',
    `before_frozen`  BIGINT       NOT NULL COMMENT '变动前冻结余额（分）',
    `after_frozen`   BIGINT       NOT NULL COMMENT '变动后冻结余额（分）',
    `order_no`       VARCHAR(30)  NULL COMMENT '关联订单号',
    `bill_no`        VARCHAR(30)  NULL COMMENT '关联清算单号',
    `remark`         VARCHAR(200) NULL COMMENT '摘要说明',
    `creator`        VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`        VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`        TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_fund_txn_no` (`txn_no`),
    KEY `idx_account_id` (`account_id`, `id`),
    KEY `idx_customer_id` (`customer_id`, `id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '客户资金账户变动流水';

-- 3. product 增加适当性拦截开关与限额/持仓规则字段
SET @c_p1 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'forbid_mismatch');
SET @s_p1 = IF(@c_p1 = 0, 'ALTER TABLE `product` ADD COLUMN `forbid_mismatch` TINYINT NOT NULL DEFAULT 1 COMMENT ''适当性越级策略：1-严格拦截 0-弹窗确认后允许'' AFTER `risk_level`', 'SELECT 1');
PREPARE st FROM @s_p1; EXECUTE st; DEALLOCATE PREPARE st;

SET @c_p2 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'min_purchase_amount');
SET @s_p2 = IF(@c_p2 = 0, 'ALTER TABLE `product` ADD COLUMN `min_purchase_amount` BIGINT NOT NULL DEFAULT 10000 COMMENT ''最低首次申购金额（分，默认100元）'' AFTER `fee_management`', 'SELECT 1');
PREPARE st FROM @s_p2; EXECUTE st; DEALLOCATE PREPARE st;

SET @c_p3 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'min_add_purchase_amount');
SET @s_p3 = IF(@c_p3 = 0, 'ALTER TABLE `product` ADD COLUMN `min_add_purchase_amount` BIGINT NOT NULL DEFAULT 10000 COMMENT ''最低追加申购金额（分，默认100元）'' AFTER `min_purchase_amount`', 'SELECT 1');
PREPARE st FROM @s_p3; EXECUTE st; DEALLOCATE PREPARE st;

SET @c_p4 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'max_single_purchase_amount');
SET @s_p4 = IF(@c_p4 = 0, 'ALTER TABLE `product` ADD COLUMN `max_single_purchase_amount` BIGINT NULL COMMENT ''单笔申购上限（分，NULL不限）'' AFTER `min_add_purchase_amount`', 'SELECT 1');
PREPARE st FROM @s_p4; EXECUTE st; DEALLOCATE PREPARE st;

SET @c_p5 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'daily_purchase_limit');
SET @s_p5 = IF(@c_p5 = 0, 'ALTER TABLE `product` ADD COLUMN `daily_purchase_limit` BIGINT NULL COMMENT ''单客户单日累计申购上限（分，NULL不限）'' AFTER `max_single_purchase_amount`', 'SELECT 1');
PREPARE st FROM @s_p5; EXECUTE st; DEALLOCATE PREPARE st;

SET @c_p6 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'max_holding_amount');
SET @s_p6 = IF(@c_p6 = 0, 'ALTER TABLE `product` ADD COLUMN `max_holding_amount` BIGINT NULL COMMENT ''单客户最大持有上限（分，NULL不限）'' AFTER `daily_purchase_limit`', 'SELECT 1');
PREPARE st FROM @s_p6; EXECUTE st; DEALLOCATE PREPARE st;

SET @c_p7 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'min_redeem_shares');
SET @s_p7 = IF(@c_p7 = 0, 'ALTER TABLE `product` ADD COLUMN `min_redeem_shares` DECIMAL(26,8) NOT NULL DEFAULT 1.00000000 COMMENT ''最低赎回份额（默认1份）'' AFTER `max_holding_amount`', 'SELECT 1');
PREPARE st FROM @s_p7; EXECUTE st; DEALLOCATE PREPARE st;

SET @c_p8 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'min_holding_shares');
SET @s_p8 = IF(@c_p8 = 0, 'ALTER TABLE `product` ADD COLUMN `min_holding_shares` DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT ''最低保留持仓份额（部分赎回后剩余不能低于该值）'' AFTER `min_redeem_shares`', 'SELECT 1');
PREPARE st FROM @s_p8; EXECUTE st; DEALLOCATE PREPARE st;

-- 4. 产品阶梯费率与赎回惩罚性费率表
CREATE TABLE IF NOT EXISTS `product_fee_tier` (
    `id`            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `product_id`    BIGINT        NOT NULL COMMENT '产品 ID',
    `biz_type`      TINYINT       NOT NULL COMMENT '业务类型：0-申购金额阶梯 1-赎回持有期阶梯',
    `threshold_min` BIGINT        NOT NULL COMMENT '区间下限（含）：申购=金额(分)；赎回=持有自然日(天)',
    `threshold_max` BIGINT        NULL COMMENT '区间上限（不含，NULL表示上不封顶）',
    `fee_rate`      DECIMAL(6,4)  NOT NULL COMMENT '适用费率（如 0.0150 = 1.50%）',
    `is_punitive`   TINYINT       NOT NULL DEFAULT 0 COMMENT '是否惩罚性费率：0-否 1-是（如<7天1.50%）',
    `remark`        VARCHAR(120)  NULL COMMENT '档位说明',
    `creator`       VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`       VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`       TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_prod_biz_min` (`product_id`, `biz_type`, `threshold_min`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '产品阶梯费率与惩罚性赎回费率配置';

-- 为演示产品 910001 / 910002 / 910003 幂等写入阶梯费率种子规则
INSERT INTO `product_fee_tier` (`product_id`, `biz_type`, `threshold_min`, `threshold_max`, `fee_rate`, `is_punitive`, `remark`, `creator`, `updater`)
SELECT p.`id`, d.`biz_type`, d.`threshold_min`, d.`threshold_max`, d.`fee_rate`, d.`is_punitive`, d.`remark`, 'system', 'system'
FROM `product` p
JOIN (
    SELECT '910001' AS `code`, 0 AS `biz_type`, 0 AS `threshold_min`, 100000000 AS `threshold_max`, 0.0150 AS `fee_rate`, 0 AS `is_punitive`, '申购金额 < 100万元 标准费率' AS `remark`
    UNION ALL SELECT '910001', 0, 100000000, 500000000, 0.0100, 0, '100万 <= 申购金额 < 500万元 优惠费率'
    UNION ALL SELECT '910001', 0, 500000000, NULL,      0.0050, 0, '申购金额 >= 500万元 机构/大额阶梯费率'
    UNION ALL SELECT '910001', 1, 0,         7,         0.0150, 1, '持有 < 7天 短期惩罚性赎回费率（1.50%）'
    UNION ALL SELECT '910001', 1, 7,         365,       0.0050, 0, '持有 7天~364天 标准赎回费率'
    UNION ALL SELECT '910001', 1, 365,       NULL,      0.0000, 0, '持有 >= 365天 免赎回费'
    UNION ALL SELECT '910002', 0, 0,         100000000, 0.0080, 0, '申购金额 < 100万元 标准费率'
    UNION ALL SELECT '910002', 0, 100000000, 500000000, 0.0050, 0, '100万 <= 申购金额 < 500万元 优惠费率'
    UNION ALL SELECT '910002', 0, 500000000, NULL,      0.0020, 0, '申购金额 >= 500万元 机构/大额阶梯费率'
    UNION ALL SELECT '910002', 1, 0,         7,         0.0150, 1, '持有 < 7天 短期惩罚性赎回费率（1.50%）'
    UNION ALL SELECT '910002', 1, 7,         NULL,      0.0000, 0, '债券型持有 >= 7天 免赎回费'
    UNION ALL SELECT '910003', 0, 0,         100000000, 0.0120, 0, '申购金额 < 100万元 标准费率'
    UNION ALL SELECT '910003', 0, 100000000, 500000000, 0.0080, 0, '100万 <= 申购金额 < 500万元 优惠费率'
    UNION ALL SELECT '910003', 0, 500000000, NULL,      0.0040, 0, '申购金额 >= 500万元 机构/大额阶梯费率'
    UNION ALL SELECT '910003', 1, 0,         7,         0.0150, 1, '持有 < 7天 短期惩罚性赎回费率（1.50%）'
    UNION ALL SELECT '910003', 1, 7,         30,        0.0075, 0, '持有 7~29天 短期赎回费率'
    UNION ALL SELECT '910003', 1, 30,        365,       0.0050, 0, '持有 30~364天 标准赎回费率'
    UNION ALL SELECT '910003', 1, 365,       NULL,      0.0000, 0, '持有 >= 365天 免赎回费'
) d ON d.`code` = p.`product_code`
WHERE p.`deleted` = 0
  AND NOT EXISTS (SELECT 1 FROM `product_fee_tier` t WHERE t.`product_id` = p.`id` AND t.`deleted` = 0);

-- 5. trade_order 增加资金账户、冻结份额、适用费率与费率说明
SET @c_to1 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND column_name = 'fund_account_id');
SET @s_to1 = IF(@c_to1 = 0, 'ALTER TABLE `trade_order` ADD COLUMN `fund_account_id` BIGINT NULL COMMENT ''联动资金账户 ID'' AFTER `product_name`', 'SELECT 1');
PREPARE st FROM @s_to1; EXECUTE st; DEALLOCATE PREPARE st;

SET @c_to2 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND column_name = 'frozen_shares');
SET @s_to2 = IF(@c_to2 = 0, 'ALTER TABLE `trade_order` ADD COLUMN `frozen_shares` DECIMAL(26,8) NULL COMMENT ''赎回下单时在途冻结的估算份额'' AFTER `shares`', 'SELECT 1');
PREPARE st FROM @s_to2; EXECUTE st; DEALLOCATE PREPARE st;

SET @c_to3 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND column_name = 'applied_fee_rate');
SET @s_to3 = IF(@c_to3 = 0, 'ALTER TABLE `trade_order` ADD COLUMN `applied_fee_rate` DECIMAL(6,4) NULL COMMENT ''实际适用费率'' AFTER `fee`', 'SELECT 1');
PREPARE st FROM @s_to3; EXECUTE st; DEALLOCATE PREPARE st;

SET @c_to4 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND column_name = 'fee_remark');
SET @s_to4 = IF(@c_to4 = 0, 'ALTER TABLE `trade_order` ADD COLUMN `fee_remark` VARCHAR(120) NULL COMMENT ''费率适用说明（阶梯/惩罚性）'' AFTER `applied_fee_rate`', 'SELECT 1');
PREPARE st FROM @s_to4; EXECUTE st; DEALLOCATE PREPARE st;

-- 6. ta_confirm 增加适用费率与费率说明
SET @c_ta1 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ta_confirm' AND column_name = 'applied_fee_rate');
SET @s_ta1 = IF(@c_ta1 = 0, 'ALTER TABLE `ta_confirm` ADD COLUMN `applied_fee_rate` DECIMAL(6,4) NULL COMMENT ''实际适用费率'' AFTER `fee`', 'SELECT 1');
PREPARE st FROM @s_ta1; EXECUTE st; DEALLOCATE PREPARE st;

SET @c_ta2 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ta_confirm' AND column_name = 'fee_remark');
SET @s_ta2 = IF(@c_ta2 = 0, 'ALTER TABLE `ta_confirm` ADD COLUMN `fee_remark` VARCHAR(120) NULL COMMENT ''费率适用说明'' AFTER `applied_fee_rate`', 'SELECT 1');
PREPARE st FROM @s_ta2; EXECUTE st; DEALLOCATE PREPARE st;

-- 7. holding 增加在途冻结份额，并新增 holding_lot（FIFO 持仓批次，用于精准计算持有天数与惩罚性赎回费）
SET @c_h1 = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'holding' AND column_name = 'frozen_shares');
SET @s_h1 = IF(@c_h1 = 0, 'ALTER TABLE `holding` ADD COLUMN `frozen_shares` DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT ''在途冻结份额（待确认赎回订单占用）'' AFTER `shares`', 'SELECT 1');
PREPARE st FROM @s_h1; EXECUTE st; DEALLOCATE PREPARE st;

CREATE TABLE IF NOT EXISTS `holding_lot` (
    `id`               BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `customer_id`      BIGINT        NOT NULL COMMENT '客户 ID',
    `product_id`       BIGINT        NOT NULL COMMENT '产品 ID',
    `confirm_no`       VARCHAR(30)   NOT NULL COMMENT '来源确认号',
    `biz_date`         DATE          NOT NULL COMMENT '起息/确认日期（持有期起算日）',
    `initial_shares`   DECIMAL(26,8) NOT NULL COMMENT '初始登记份额',
    `remaining_shares` DECIMAL(26,8) NOT NULL COMMENT '当前剩余份额',
    `creator`          VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`          VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`          TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_cust_prod_fifo` (`customer_id`, `product_id`, `biz_date`, `id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '持仓份额批次（FIFO 先进先出持有期核算）';

-- 回填存量正持仓的初始批次，使历史持仓立即具备持有天数核算基准
INSERT INTO `holding_lot` (`customer_id`, `product_id`, `confirm_no`, `biz_date`, `initial_shares`, `remaining_shares`, `creator`, `updater`)
SELECT h.`customer_id`,
       h.`product_id`,
       CONCAT('INIT-', h.`customer_id`, '-', h.`product_id`),
       COALESCE(
               (SELECT MIN(e.`biz_date`)
                FROM `share_ledger_entry` e
                WHERE e.`customer_id` = h.`customer_id`
                  AND e.`product_id` = h.`product_id`
                  AND e.`change_shares` > 0
                  AND e.`deleted` = 0),
               CURDATE()
       ),
       h.`shares`,
       h.`shares`,
       'system',
       'system'
FROM `holding` h
WHERE h.`deleted` = 0
  AND h.`shares` > 0
  AND NOT EXISTS (
      SELECT 1 FROM `holding_lot` l
      WHERE l.`customer_id` = h.`customer_id`
        AND l.`product_id` = h.`product_id`
        AND l.`deleted` = 0
  );
