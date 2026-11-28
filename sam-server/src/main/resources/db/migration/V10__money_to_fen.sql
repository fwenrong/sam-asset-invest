-- V10: 金额单位全面改为"分"（BIGINT/Long）
--
-- 设计规约（AGENTS.md 代码约定 1）：
--   金额字段一律 BIGINT 存储、单位"分"，Java 一律 Long；
--   份额/净值/每份额分红等"单位值"保持 DECIMAL(26,8) + BigDecimal；费率保持 DECIMAL(6,4)。
--
-- 迁移顺序：先在 DECIMAL(20,2)（元）状态下 UPDATE ×100 转为分，再 MODIFY 为 BIGINT，
-- 保证存量数据无损（元两位小数 ×100 = 精确整数分）。已发布迁移不可修改，故本迁移不改 V1/V2。

-- 1. 存量金额元 → 分（×100；NULL 保持 NULL）
UPDATE customer_fund_account SET balance = balance * 100;
UPDATE product                SET scale  = scale * 100;
UPDATE trade_order            SET amount = amount * 100, fee = fee * 100;
UPDATE settlement_bill        SET amount = amount * 100;
UPDATE dividend_plan          SET total_amount = total_amount * 100;
UPDATE dividend_detail        SET dividend_amount = dividend_amount * 100;
UPDATE ta_confirm             SET confirm_amount = confirm_amount * 100, fee = fee * 100;
UPDATE share_ledger_entry     SET amount = amount * 100;
UPDATE holding                SET cost_amount = cost_amount * 100, market_value = market_value * 100, profit = profit * 100;

-- 2. 列类型 DECIMAL(20,2) 元 → BIGINT 分
ALTER TABLE customer_fund_account
    MODIFY COLUMN balance BIGINT NOT NULL DEFAULT 0 COMMENT '账户余额（分）';
ALTER TABLE product
    MODIFY COLUMN scale BIGINT NOT NULL DEFAULT 0 COMMENT '产品规模（分）';
ALTER TABLE trade_order
    MODIFY COLUMN amount BIGINT NOT NULL COMMENT '申购/赎回金额（分）',
    MODIFY COLUMN fee    BIGINT NULL COMMENT '费用（确认时计算，分）';
ALTER TABLE settlement_bill
    MODIFY COLUMN amount BIGINT NOT NULL COMMENT '金额（分）';
ALTER TABLE dividend_plan
    MODIFY COLUMN total_amount BIGINT NULL COMMENT '分红总额（生成明细后回填，分）';
ALTER TABLE dividend_detail
    MODIFY COLUMN dividend_amount BIGINT NOT NULL COMMENT '分红金额（现金=实发；再投=折算金额，分）';
ALTER TABLE ta_confirm
    MODIFY COLUMN confirm_amount BIGINT NOT NULL COMMENT '确认金额（分）',
    MODIFY COLUMN fee            BIGINT NULL COMMENT '费用（分）';
ALTER TABLE share_ledger_entry
    MODIFY COLUMN amount BIGINT NULL COMMENT '发生金额（分）';
ALTER TABLE holding
    MODIFY COLUMN cost_amount  BIGINT NOT NULL DEFAULT 0 COMMENT '持仓成本（确认金额含费，分）',
    MODIFY COLUMN market_value BIGINT NULL COMMENT '市值（分）',
    MODIFY COLUMN profit       BIGINT NULL COMMENT '浮动盈亏（红涨绿跌，分）';
