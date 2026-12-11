-- P0-3: 每日持仓快照表 holding_daily_snapshot
-- P0-4: 订单下单风控与适当性证据快照 risk_evidence_json

SET @db = DATABASE();

-- 1. trade_order 增加下单风控/适当性/费率规则证据快照字段
SET @sql = IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'trade_order' AND COLUMN_NAME = 'risk_evidence_json') = 0,
    'ALTER TABLE trade_order ADD COLUMN risk_evidence_json TEXT DEFAULT NULL COMMENT ''下单时触发的风险测评/适当性/限额/费率证据快照JSON''',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2. bank_gateway_channel 增加签名公钥与对账单端点配置说明扩展字段（非秘密公钥，私钥/密钥仍由环境变量注入）
SET @sql = IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'bank_gateway_channel' AND COLUMN_NAME = 'statement_path') = 0,
    'ALTER TABLE bank_gateway_channel ADD COLUMN statement_path VARCHAR(120) DEFAULT ''/statements'' COMMENT ''对账单拉取相对路径''',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3. 每日持仓快照表 holding_daily_snapshot
CREATE TABLE IF NOT EXISTS holding_daily_snapshot (
    id                BIGINT         AUTO_INCREMENT PRIMARY KEY,
    snapshot_date     DATE           NOT NULL COMMENT '快照归属交易日',
    customer_id       BIGINT         NOT NULL COMMENT '客户 ID',
    customer_name     VARCHAR(100)   NOT NULL COMMENT '客户名称',
    product_id        BIGINT         NOT NULL COMMENT '产品 ID',
    product_code      VARCHAR(32)    NOT NULL COMMENT '产品代码',
    product_name      VARCHAR(128)   NOT NULL COMMENT '产品名称',
    org_code          VARCHAR(32)    NOT NULL DEFAULT 'HQ' COMMENT '归属机构编码',
    shares            DECIMAL(26,8)  NOT NULL DEFAULT 0.00000000 COMMENT '总持有份额',
    frozen_shares     DECIMAL(26,8)  NOT NULL DEFAULT 0.00000000 COMMENT '冻结份额',
    available_shares  DECIMAL(26,8)  NOT NULL DEFAULT 0.00000000 COMMENT '可用份额',
    cost_amount       BIGINT         NOT NULL DEFAULT 0 COMMENT '持仓成本(分)',
    nav               DECIMAL(26,8)  NOT NULL DEFAULT 1.00000000 COMMENT '快照日适用单位净值',
    market_value      BIGINT         NOT NULL DEFAULT 0 COMMENT '快照市值(分)',
    unrealized_profit BIGINT         NOT NULL DEFAULT 0 COMMENT '浮动盈亏(分)',
    profit_rate       DECIMAL(10,2)  NOT NULL DEFAULT 0.00 COMMENT '浮动盈亏比例(%)',
    dividend_method   TINYINT        NOT NULL DEFAULT 0 COMMENT '分红方式：0-现金分红 1-红利再投',
    create_time       DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time       DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    creator           VARCHAR(64)    DEFAULT '',
    updater           VARCHAR(64)    DEFAULT '',
    deleted           TINYINT        NOT NULL DEFAULT 0,
    UNIQUE KEY uk_snap_date_cust_prod (snapshot_date, customer_id, product_id),
    KEY idx_snap_date_org (snapshot_date, org_code),
    KEY idx_snap_cust_date (customer_id, snapshot_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='每日日终持仓快照表';
