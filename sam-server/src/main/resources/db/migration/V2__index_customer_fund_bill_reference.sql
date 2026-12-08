ALTER TABLE customer_fund_txn
    ADD KEY idx_fund_txn_bill_type (bill_no, biz_type, deleted);
