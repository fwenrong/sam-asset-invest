-- V15: 客户资金账户补充开户行联行号（开户行改用联行号下拉选择，顺带落库）
ALTER TABLE customer_fund_account
    ADD COLUMN bank_no VARCHAR(12) NULL COMMENT '开户行联行号' AFTER bank_name;
