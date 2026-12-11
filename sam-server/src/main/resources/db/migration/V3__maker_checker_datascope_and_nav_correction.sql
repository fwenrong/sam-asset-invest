-- P0-1: 双人复核（Maker-Checker）、组织/业务数据权限隔离、操作日志前后快照
-- P0-2: 正式净值更正（NAV Correction）与关联订单差额重算

SET @db = DATABASE();

-- 1. sys_user 增加 org_code（所属机构）
SET @sql = IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'sys_user' AND COLUMN_NAME = 'org_code') = 0,
    'ALTER TABLE sys_user ADD COLUMN org_code VARCHAR(32) NOT NULL DEFAULT ''HQ'' COMMENT ''所属机构编码''',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2. sys_role 增加 data_scope 与 scope_product_types
SET @sql = IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'sys_role' AND COLUMN_NAME = 'data_scope') = 0,
    'ALTER TABLE sys_role ADD COLUMN data_scope VARCHAR(16) NOT NULL DEFAULT ''ALL'' COMMENT ''数据权限范围: ALL=全机构, ORG=本机构, SELF=仅本人''',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'sys_role' AND COLUMN_NAME = 'scope_product_types') = 0,
    'ALTER TABLE sys_role ADD COLUMN scope_product_types VARCHAR(64) DEFAULT NULL COMMENT ''允许访问的产品类型逗号分隔(空表示全部)''',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3. sys_oper_log 增加 before_value 与 after_value
SET @sql = IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'sys_oper_log' AND COLUMN_NAME = 'before_value') = 0,
    'ALTER TABLE sys_oper_log ADD COLUMN before_value TEXT COMMENT ''变更前快照(JSON)''',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'sys_oper_log' AND COLUMN_NAME = 'after_value') = 0,
    'ALTER TABLE sys_oper_log ADD COLUMN after_value TEXT COMMENT ''变更后快照(JSON)''',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 4. 核心业务表增加 org_code / owner_user_id（用于机构与本人数据权限隔离）
SET @sql = IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'customer' AND COLUMN_NAME = 'org_code') = 0,
    'ALTER TABLE customer ADD COLUMN org_code VARCHAR(32) NOT NULL DEFAULT ''HQ'' COMMENT ''所属机构编码''',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'customer' AND COLUMN_NAME = 'owner_user_id') = 0,
    'ALTER TABLE customer ADD COLUMN owner_user_id BIGINT DEFAULT 1 COMMENT ''归属客户经理/经办人ID''',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'product' AND COLUMN_NAME = 'org_code') = 0,
    'ALTER TABLE product ADD COLUMN org_code VARCHAR(32) NOT NULL DEFAULT ''HQ'' COMMENT ''发行/管理机构编码''',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'trade_order' AND COLUMN_NAME = 'org_code') = 0,
    'ALTER TABLE trade_order ADD COLUMN org_code VARCHAR(32) NOT NULL DEFAULT ''HQ'' COMMENT ''业务机构编码''',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'settlement_bill' AND COLUMN_NAME = 'org_code') = 0,
    'ALTER TABLE settlement_bill ADD COLUMN org_code VARCHAR(32) NOT NULL DEFAULT ''HQ'' COMMENT ''清算机构编码''',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 5. product_nav 增加 version / corrected_flag / correction_reason（P0-2 正式净值更正）
SET @sql = IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'product_nav' AND COLUMN_NAME = 'version') = 0,
    'ALTER TABLE product_nav ADD COLUMN version INT NOT NULL DEFAULT 1 COMMENT ''净值版本号''',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'product_nav' AND COLUMN_NAME = 'corrected_flag') = 0,
    'ALTER TABLE product_nav ADD COLUMN corrected_flag TINYINT NOT NULL DEFAULT 0 COMMENT ''是否经历过正式净值更正: 0否 1是''',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'product_nav' AND COLUMN_NAME = 'correction_reason') = 0,
    'ALTER TABLE product_nav ADD COLUMN correction_reason VARCHAR(500) DEFAULT NULL COMMENT ''最近一次净值更正原因''',
    'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 6. 复核策略配置表 approval_policy
CREATE TABLE IF NOT EXISTS approval_policy (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    action_type         VARCHAR(64)  NOT NULL COMMENT '动作类型编码',
    action_name         VARCHAR(128) NOT NULL COMMENT '动作名称',
    dual_control        TINYINT      NOT NULL DEFAULT 1 COMMENT '是否启用双人复核: 1是 0否',
    strict_direct_block TINYINT      NOT NULL DEFAULT 0 COMMENT '是否禁止无复核单直接生效: 1严禁直连 0仅大额/配置触发',
    amount_threshold    BIGINT       NOT NULL DEFAULT 0 COMMENT '金额阈值(分, 0表示不限金额均需复核)',
    remark              VARCHAR(500) DEFAULT NULL,
    create_time         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    creator             VARCHAR(64)  DEFAULT '',
    updater             VARCHAR(64)  DEFAULT '',
    deleted             TINYINT      NOT NULL DEFAULT 0,
    UNIQUE KEY uk_approval_policy_action (action_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='高风险操作双人复核策略表';

-- 7. 复核工单表 approval_request
CREATE TABLE IF NOT EXISTS approval_request (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_no      VARCHAR(32)  NOT NULL COMMENT '复核工单号 SP...',
    action_type     VARCHAR(64)  NOT NULL COMMENT '动作类型编码',
    biz_key         VARCHAR(128) NOT NULL COMMENT '业务对象唯一键(用于防重复提交)',
    biz_title       VARCHAR(256) NOT NULL COMMENT '业务摘要',
    org_code        VARCHAR(32)  NOT NULL DEFAULT 'HQ' COMMENT '所属机构编码',
    product_type    INT          DEFAULT NULL COMMENT '关联产品类型(用于产品线范围校验)',
    amount_fen      BIGINT       NOT NULL DEFAULT 0 COMMENT '涉及金额(分)',
    reason          VARCHAR(500) NOT NULL COMMENT '经办人提交原因',
    payload_json    LONGTEXT     NOT NULL COMMENT '执行载荷JSON',
    before_value    LONGTEXT     DEFAULT NULL COMMENT '提交前快照JSON',
    after_value     LONGTEXT     DEFAULT NULL COMMENT '复核执行后快照JSON',
    status          VARCHAR(24)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/APPROVED/REJECTED/CANCELLED/FAILED',
    maker_user_id   BIGINT       NOT NULL COMMENT '经办人用户ID',
    maker_username  VARCHAR(64)  NOT NULL COMMENT '经办人账号',
    checker_user_id BIGINT       DEFAULT NULL COMMENT '复核人用户ID(必须!=maker_user_id)',
    checker_username VARCHAR(64) DEFAULT NULL COMMENT '复核人账号',
    checker_comment VARCHAR(500) DEFAULT NULL COMMENT '复核意见',
    checked_time    DATETIME     DEFAULT NULL COMMENT '复核时间',
    exec_result     VARCHAR(1000) DEFAULT NULL COMMENT '执行结果摘要',
    create_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    creator         VARCHAR(64)  DEFAULT '',
    updater         VARCHAR(64)  DEFAULT '',
    deleted         TINYINT      NOT NULL DEFAULT 0,
    UNIQUE KEY uk_approval_request_no (request_no),
    KEY idx_approval_status_type (status, action_type),
    KEY idx_approval_biz (action_type, biz_key),
    KEY idx_approval_org (org_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='高风险操作双人复核工单表';

-- 8. 正式净值更正与关联订单差额重算台账表 product_nav_correction
CREATE TABLE IF NOT EXISTS product_nav_correction (
    id                    BIGINT AUTO_INCREMENT PRIMARY KEY,
    correction_no         VARCHAR(32)    NOT NULL COMMENT '更正流水号 NC...',
    product_id            BIGINT         NOT NULL COMMENT '产品ID',
    product_code          VARCHAR(32)    NOT NULL COMMENT '产品代码',
    product_name          VARCHAR(128)   NOT NULL COMMENT '产品名称',
    nav_date              DATE           NOT NULL COMMENT '净值归属日期',
    product_nav_id        BIGINT         NOT NULL COMMENT 'product_nav主键ID',
    old_nav               DECIMAL(26,8)  NOT NULL COMMENT '更正前单位净值',
    new_nav               DECIMAL(26,8)  NOT NULL COMMENT '更正后单位净值',
    old_acc_nav           DECIMAL(26,8)  DEFAULT NULL COMMENT '更正前累计净值',
    new_acc_nav           DECIMAL(26,8)  DEFAULT NULL COMMENT '更正后累计净值',
    old_version           INT            NOT NULL COMMENT '更正前版本号',
    new_version           INT            NOT NULL COMMENT '更正后版本号',
    reason                VARCHAR(500)   NOT NULL COMMENT '更正原因',
    approval_request_id   BIGINT         DEFAULT NULL COMMENT '关联双人复核工单ID',
    affected_order_count  INT            NOT NULL DEFAULT 0 COMMENT '受影响已确认订单数',
    total_share_delta     DECIMAL(26,8)  NOT NULL DEFAULT 0.00000000 COMMENT '份额净变动合计(正增负减)',
    total_payout_delta_fen BIGINT        NOT NULL DEFAULT 0 COMMENT '赎回/现金差额合计(分,正需补款负需回扣)',
    detail_json           LONGTEXT       DEFAULT NULL COMMENT '逐笔重算明细JSON',
    maker_username        VARCHAR(64)    NOT NULL DEFAULT '' COMMENT '提交人',
    checker_username      VARCHAR(64)    NOT NULL DEFAULT '' COMMENT '复核人',
    create_time           DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time           DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    creator               VARCHAR(64)    DEFAULT '',
    updater               VARCHAR(64)    DEFAULT '',
    deleted               TINYINT        NOT NULL DEFAULT 0,
    UNIQUE KEY uk_nav_correction_no (correction_no),
    KEY idx_nav_correction_product_date (product_id, nav_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='正式净值更正与差额重算台账表';

-- 9. 初始化 6 类高风险复核策略（NAV_CORRECTION 默认强制双人复核禁止直连；其余支持大额门槛与严格模式开关）
INSERT IGNORE INTO approval_policy (action_type, action_name, dual_control, strict_direct_block, amount_threshold, remark) VALUES
('PAYOUT_RELEASE',        '高风险/大额赎回出款放行', 1, 0, 50000000, '单笔赎回出款超过50万元(50000000分)或严格模式下必须双人复核'),
('MANUAL_ARRIVAL_RESOLVE','银行未达账/错账人工处理', 1, 0, 0,        '银行对账单差异人工认领、挂账或手工核销'),
('NAV_CORRECTION',        '正式净值更正与差额重算', 1, 1, 0,        '已生效正式净值任何调整均必须经双人复核后联动重算订单与持仓'),
('TA_REVERSAL_ADJUST',    'TA 错账冲正与手工调账',  1, 0, 0,        '已登记确认份额或错账的人工冲正'),
('BANK_ACCOUNT_CHANGE',   '客户/产品银行账户变更',   1, 0, 0,        '变更客户或产品托管/募资银行账号、联行号'),
('DIVIDEND_LARGE_PAY',    '大额现金分红派息发放',   1, 0, 50000000, '分红方案现金派息总额超过50万元或严格模式下必须双人复核');

-- 10. 补充菜单与权限（复核中心 /system/approval 及 正式净值更正按钮；避开已有 id 1..47）
INSERT IGNORE INTO sys_menu (`id`, `name`, `permission`, `type`, `parent_id`, `path`, `component`, `icon`, `sort`, `status`, `creator`, `updater`) VALUES
(48, '双人复核中心',   'system:approval:list',   'M', 9,  '/system/approval', 'system/approval/index', 'Stamp', 7, 0, 'system', 'system'),
(49, '提交/查看复核',  'system:approval:submit', 'B', 48, NULL, NULL, NULL, 1, 0, 'system', 'system'),
(50, '执行双人复核',   'system:approval:check',  'B', 48, NULL, NULL, NULL, 2, 0, 'system', 'system'),
(51, '管理复核策略',   'system:approval:policy', 'B', 48, NULL, NULL, NULL, 3, 0, 'system', 'system'),
(52, '正式净值更正',   'product:nav:correct',    'B', 3,  NULL, NULL, NULL, 4, 0, 'system', 'system');

-- 给 super_admin(1)、交易岗(2)、清算岗(3)、TA 岗(4) 按岗位分配提交/复核权限
INSERT IGNORE INTO sys_role_menu (role_id, menu_id) VALUES
(1, 48), (1, 49), (1, 50), (1, 51), (1, 52),
(2, 48), (2, 49),
(3, 48), (3, 49), (3, 50),
(4, 48), (4, 49), (4, 50), (4, 52);
