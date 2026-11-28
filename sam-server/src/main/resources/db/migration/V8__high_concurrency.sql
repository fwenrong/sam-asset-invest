-- ============================================================
-- V8: 百万级订单 / 百亿资金 高并发加固
--   1. biz_serial 号段表：原子取号替代 count+1 竞态（支持多实例分段）
--   2. trade_order 幂等键 client_req_id（防重复下单）+ 高频查询复合索引
--   3. holding 唯一约束（并发建户防重）
--   4. settlement_bill 防重唯一键（同订单单缴款/返款单、分红明细单返款单）
--   5. dividend_detail 防重唯一键
-- ============================================================

-- 1. 号段表
CREATE TABLE biz_serial (
    serial_key    VARCHAR(40) NOT NULL COMMENT '号段键：前缀+业务日期（如 SG261128）',
    current_value BIGINT      NOT NULL DEFAULT 0 COMMENT '当前已发最大值',
    PRIMARY KEY (serial_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '单号号段（SerialService 原子步进取号）';

-- 2. 订单幂等键 + 复合索引（清算/TA 扫描与客户维度查询是最高频路径）
ALTER TABLE trade_order
    ADD COLUMN client_req_id VARCHAR(64) NULL COMMENT '客户端幂等键（防重复下单）' AFTER remark,
    ADD UNIQUE KEY uk_client_req (client_req_id),
    ADD KEY idx_biz_status_date (biz_type, status, apply_date),
    ADD KEY idx_customer_status (customer_id, status);

-- 3. 持仓唯一约束
ALTER TABLE holding
    ADD UNIQUE KEY uk_customer_product (customer_id, product_id);

-- 4. 清算单据防重（order_id 为 NULL 的分红单不参与该键，由 uk_div_detail 保证）
ALTER TABLE settlement_bill
    ADD UNIQUE KEY uk_order_biz (order_id, biz_type),
    ADD UNIQUE KEY uk_div_detail (dividend_detail_id);

-- 5. 分红明细防重
ALTER TABLE dividend_detail
    ADD UNIQUE KEY uk_plan_customer (plan_id, customer_id);
