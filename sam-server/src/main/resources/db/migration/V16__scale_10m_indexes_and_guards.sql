-- ============================================================
-- V16: 千万级并发与海量数据覆盖索引加固
--   1. trade_order: 游标扫描索引 (status, biz_type, id) + 日聚合覆盖索引
--   2. settlement_bill: 聚合覆盖索引 + 流水匹配索引
--   3. holding: 产品分红游标索引 + 日终核对覆盖索引
--   4. share_ledger_entry: 台账聚合覆盖索引（避免全表回表）
--   5. ta_confirm: 单日汇总覆盖索引
--   6. dividend_detail: 游标发放扫描索引
-- ============================================================

-- 1. trade_order
ALTER TABLE trade_order
    ADD KEY idx_status_biz_id (status, biz_type, id),
    ADD KEY idx_deleted_apply_biz_status (deleted, apply_date, status, biz_type, amount);

-- 2. settlement_bill
ALTER TABLE settlement_bill
    ADD KEY idx_deleted_biz_status_amt (deleted, biz_type, status, amount),
    ADD KEY idx_biz_status_amt_acc (biz_type, status, amount, channel_account_no, id);

-- 3. holding
ALTER TABLE holding
    ADD KEY idx_product_shares_id (product_id, shares, id),
    ADD KEY idx_deleted_cust_prod_shares (deleted, customer_id, product_id, shares);

-- 4. share_ledger_entry
ALTER TABLE share_ledger_entry
    ADD KEY idx_deleted_cust_prod_shares (deleted, customer_id, product_id, change_shares);

-- 5. ta_confirm
ALTER TABLE ta_confirm
    ADD KEY idx_date_deleted_cov (confirm_date, deleted, confirm_shares, confirm_amount, fee);

-- 6. dividend_detail
ALTER TABLE dividend_detail
    ADD KEY idx_plan_status_id (plan_id, status, id);
