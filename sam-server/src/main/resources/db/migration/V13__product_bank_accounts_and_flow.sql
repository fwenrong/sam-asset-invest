-- ============================================================
-- V13: 产品银行账户（募集户/产品专户）+ 银行流水自动匹配
--   1. product 录入募集账户（缴款入金）与产品专户（返款出金）
--   2. settlement_bill 冗余产品侧账户：缴款单=募集户（应入账），返款单=专户（出金）
--   3. bank_transaction 银行流水：出金流水按 金额+本方账户 自动匹配 TRANSFERRED 返款单，
--      匹配即确认到账；匹配不上转人工匹配
--   4. 清算岗新增按钮权限 settle:flow（流水登记与人工匹配）并绑定 settle_ops
-- ============================================================

-- 1. 产品双银行账户
ALTER TABLE product
    ADD COLUMN raise_bank_name           VARCHAR(50)  NULL COMMENT '募集账户开户行（缴款入金）' AFTER remark,
    ADD COLUMN raise_bank_account_no     VARCHAR(40)  NULL COMMENT '募集账户账号' AFTER raise_bank_name,
    ADD COLUMN raise_bank_account_name   VARCHAR(100) NULL COMMENT '募集账户户名' AFTER raise_bank_account_no,
    ADD COLUMN product_bank_name         VARCHAR(50)  NULL COMMENT '产品专户开户行（返款出金）' AFTER raise_bank_account_name,
    ADD COLUMN product_bank_account_no   VARCHAR(40)  NULL COMMENT '产品专户账号' AFTER product_bank_name,
    ADD COLUMN product_bank_account_name VARCHAR(100) NULL COMMENT '产品专户户名' AFTER product_bank_account_no;

-- 2. 清算单产品侧账户（客户侧账户沿用 bank_* 字段）
ALTER TABLE settlement_bill
    ADD COLUMN channel_bank_name     VARCHAR(50)  NULL COMMENT '产品侧开户行（缴款=募集户/返款=专户）' AFTER bank_account_no,
    ADD COLUMN channel_account_no    VARCHAR(40)  NULL COMMENT '产品侧账户账号（流水匹配键）' AFTER channel_bank_name,
    ADD COLUMN channel_account_name  VARCHAR(100) NULL COMMENT '产品侧账户户名' AFTER channel_account_no;

-- 3. 银行流水
CREATE TABLE bank_transaction (
    id                  BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    txn_no              VARCHAR(60)  NOT NULL COMMENT '银行流水号',
    direction           TINYINT      NOT NULL COMMENT '方向：0-入金 1-出金',
    amount              BIGINT       NOT NULL COMMENT '金额（分）',
    account_no          VARCHAR(40)  NULL COMMENT '本方账户账号（产品侧：募集户/专户）',
    counter_account_no  VARCHAR(40)  NULL COMMENT '对方账户账号（客户侧）',
    counter_account_name VARCHAR(100) NULL COMMENT '对方户名',
    product_id          BIGINT       NULL COMMENT '关联产品 ID',
    summary             VARCHAR(200) NULL COMMENT '摘要',
    txn_time            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '交易时间',
    channel             VARCHAR(30)  NOT NULL DEFAULT 'manual' COMMENT '来源：manual-人工登记 / 通道名',
    status              VARCHAR(20)  NOT NULL DEFAULT 'UNMATCHED' COMMENT '匹配状态：UNMATCHED-待匹配 MATCHED-已匹配',
    bill_id             BIGINT       NULL COMMENT '匹配到的清算单据 ID',
    matched_time        DATETIME     NULL COMMENT '匹配时间',
    creator             VARCHAR(64)  NOT NULL DEFAULT '',
    updater             VARCHAR(64)  NOT NULL DEFAULT '',
    create_time         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted             TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_txn_no (txn_no),
    KEY idx_account_status (account_no, status),
    KEY idx_bill (bill_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '银行流水（缴款/返款对账）';

-- 4. 清算岗按钮权限：流水登记与人工匹配（绑定 settle_ops，复用 V7 绑定方式）
INSERT INTO sys_menu (name, permission, type, parent_id, sort, status, creator, updater) VALUES
('流水登记与匹配', 'settle:flow', 'B', 6, 3, 0, 'system', 'system');

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT 3, id FROM sys_menu WHERE permission = 'settle:flow' AND deleted = 0;
