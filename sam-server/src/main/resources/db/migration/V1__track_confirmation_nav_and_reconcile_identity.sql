ALTER TABLE product_nav
    ADD COLUMN source_code VARCHAR(32) NULL COMMENT '净值来源，NULL 为存量待核验';

ALTER TABLE ta_confirm
    ADD COLUMN product_nav_id BIGINT NULL COMMENT '所用正式净值记录';

ALTER TABLE bank_statement_reconcile
    ADD COLUMN replay_key CHAR(64) NULL COMMENT '对账来源幂等摘要',
    ADD COLUMN matched_replay_bill_id BIGINT GENERATED ALWAYS AS
        (CASE WHEN replay_key IS NOT NULL AND match_status = 'MATCHED' THEN bill_id END) VIRTUAL,
    ADD UNIQUE KEY uk_reconcile_replay (replay_key),
    ADD UNIQUE KEY uk_reconcile_matched_bill (matched_replay_bill_id);
