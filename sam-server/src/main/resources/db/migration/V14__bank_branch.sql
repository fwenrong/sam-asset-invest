-- ============================================================
-- V14: 银行联行号基础数据（CNAPS 行号）
--   来源：广发银行网银联行号下载（每日凌晨 2 点增量同步），文件为 GBK 全量快照：
--   首行 NIBS+日期+序号 为数据版本；每行 = 12 位联行号 + 机构全称
--   总行识别：机构纯名称行（无省/市/区/县/分行/支行/营业部等后缀），
--   分支按「行别（联行号前 3 位）+ 总行简称前缀」归属
-- ============================================================

-- 1. 联行号明细表
CREATE TABLE bank_branch (
    id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    bank_no        VARCHAR(12)  NOT NULL COMMENT '联行号（12 位，特殊总行为 4 位）',
    bank_name      VARCHAR(120) NOT NULL COMMENT '机构全称',
    bank_code      CHAR(3)      NOT NULL COMMENT '银行编码（联行号前 3 位，行别）',
    city_code      CHAR(4)      NULL COMMENT '城市区域码（联行号 4-7 位）',
    is_head        TINYINT      NOT NULL DEFAULT 0 COMMENT '是否法人总行/独立机构（总行下拉数据源）',
    short_name     VARCHAR(120) NULL COMMENT '法人简称（总行行：去除法人后缀，分支按此前缀归属）',
    status         TINYINT      NOT NULL DEFAULT 0 COMMENT '0-有效 1-停用（增量同步中被移除）',
    source_version VARCHAR(40)  NULL COMMENT '数据版本（NIBS 序列）',
    creator        VARCHAR(64)  NOT NULL DEFAULT '',
    updater        VARCHAR(64)  NOT NULL DEFAULT '',
    create_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted        TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_bank_no (bank_no),
    KEY idx_bank_code (bank_code),
    KEY idx_head (is_head, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '银行联行号（CNAPS）基础数据';

-- 2. 同步日志
CREATE TABLE bank_sync_log (
    id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    trigger_type   VARCHAR(20)  NOT NULL COMMENT '触发方式：url-定时下载 / import-手工导入 / bootstrap-启动引导',
    version        VARCHAR(40)  NULL COMMENT '数据版本（NIBS 序列）',
    total_rows     INT          NOT NULL DEFAULT 0 COMMENT '文件机构行数',
    inserted_count INT          NOT NULL DEFAULT 0 COMMENT '新增',
    updated_count  INT          NOT NULL DEFAULT 0 COMMENT '更新',
    disabled_count INT          NOT NULL DEFAULT 0 COMMENT '停用（文件中已移除）',
    success        TINYINT      NOT NULL DEFAULT 0 COMMENT '0-失败 1-成功',
    message        VARCHAR(500) NULL COMMENT '备注/失败原因',
    cost_ms        INT          NULL COMMENT '耗时（毫秒）',
    creator        VARCHAR(64)  NOT NULL DEFAULT '',
    create_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_trigger_time (create_time)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '银行联行号同步日志';

-- 3. 产品账户补充联行号（开户行下拉选中的机构）
ALTER TABLE product
    ADD COLUMN raise_bank_no  VARCHAR(12) NULL COMMENT '募集账户联行号' AFTER raise_bank_account_name,
    ADD COLUMN product_bank_no VARCHAR(12) NULL COMMENT '产品专户联行号' AFTER product_bank_account_name;
