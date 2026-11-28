-- ============================================================
-- V12: 数据字典（sys_dict_type / sys_dict_data）
-- 目标：把散落在前端常量与表注释里的枚举值统一为可配置字典，
-- 管理页维护，业务表单按编码（code）取启用项渲染下拉。
-- 初始化种子 = 现行系统全部枚举口径（与 V1 注释 / 前端常量逐一对齐）。
-- ============================================================

-- 1. 字典类型表
CREATE TABLE sys_dict_type (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    name        VARCHAR(50)  NOT NULL COMMENT '字典名称',
    code        VARCHAR(50)  NOT NULL COMMENT '字典编码（业务取值契约键）',
    remark      VARCHAR(200) NULL COMMENT '备注',
    status      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-启用 1-停用',
    creator     VARCHAR(64)  NOT NULL DEFAULT '',
    updater     VARCHAR(64)  NOT NULL DEFAULT '',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted     TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_code (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '数据字典类型';

-- 2. 字典数据表（关联用 ID，不用物理外键；value 为字符串，由使用方转换类型）
CREATE TABLE sys_dict_data (
    id           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    dict_type_id BIGINT       NOT NULL COMMENT '所属字典类型 ID',
    label        VARCHAR(100) NOT NULL COMMENT '显示名称',
    value        VARCHAR(100) NOT NULL COMMENT '存储值',
    sort         INT          NOT NULL DEFAULT 0 COMMENT '排序（升序）',
    remark       VARCHAR(200) NULL COMMENT '备注',
    status       TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-启用 1-停用',
    creator      VARCHAR(64)  NOT NULL DEFAULT '',
    updater      VARCHAR(64)  NOT NULL DEFAULT '',
    create_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted      TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_dict_type (dict_type_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '数据字典项';

-- 3. 字典类型种子
INSERT INTO sys_dict_type (name, code, remark, status, creator, updater) VALUES
('客户类型',     'customer_type',    '客户个人/机构；customer.type',                    0, 'system', 'system'),
('证件类型',     'cert_type',        '客户证件；customer.cert_type',                    0, 'system', 'system'),
('风险等级',     'risk_level',       '客户/产品风险等级 R1-R5',                          0, 'system', 'system'),
('产品类型',     'product_type',     '产品投资类型；product.type',                      0, 'system', 'system'),
('产品状态',     'product_status',   '产品运营状态；product.status',                    0, 'system', 'system'),
('交易类型',     'trade_biz_type',   '申购/赎回；trade_order.biz_type、台账 biz_type(0/1)', 0, 'system', 'system'),
('订单状态',     'order_status',     '订单状态机；trade_order.status',                  0, 'system', 'system'),
('清算单类型',   'settle_biz_type',  '缴款单/返款单；settlement_bill.biz_type',         0, 'system', 'system'),
('清算状态',     'settle_status',    '清算单据状态机；settlement_bill.status',          0, 'system', 'system'),
('分红方式',     'dividend_method',  '现金分红/红利再投；dividend_plan.method',         0, 'system', 'system'),
('分红方案状态', 'dividend_status',  '分红方案状态链；dividend_plan.status',            0, 'system', 'system'),
('台账业务类型', 'ledger_biz_type',  '份额台账分录；share_ledger_entry.biz_type',       0, 'system', 'system'),
('通用启停状态', 'common_status',    '用户/角色/字典等启停语义（0-启用 1-停用）',        0, 'system', 'system');

-- 4. 字典项种子（与现行枚举口径完全一致，value 为字符串）
INSERT INTO sys_dict_data (dict_type_id, label, value, sort, remark, status, creator, updater)
SELECT t.id, d.label, d.value, d.sort, d.remark, 0, 'system', 'system'
FROM sys_dict_type t
JOIN (
    SELECT 'customer_type' AS code, '个人' AS label, '0' AS `value`, 1 AS sort, NULL AS remark
    UNION ALL SELECT 'customer_type', '机构', '1', 2, NULL
    UNION ALL SELECT 'cert_type', '身份证', '0', 1, NULL
    UNION ALL SELECT 'cert_type', '统一社会信用代码', '1', 2, NULL
    UNION ALL SELECT 'cert_type', '护照', '2', 3, NULL
    UNION ALL SELECT 'risk_level', 'R1', 'R1', 1, '保守型'
    UNION ALL SELECT 'risk_level', 'R2', 'R2', 2, '稳健型'
    UNION ALL SELECT 'risk_level', 'R3', 'R3', 3, '平衡型'
    UNION ALL SELECT 'risk_level', 'R4', 'R4', 4, '成长型'
    UNION ALL SELECT 'risk_level', 'R5', 'R5', 5, '激进型'
    UNION ALL SELECT 'product_type', '股票型', '0', 1, NULL
    UNION ALL SELECT 'product_type', '债券型', '1', 2, NULL
    UNION ALL SELECT 'product_type', '混合型', '2', 3, NULL
    UNION ALL SELECT 'product_type', '货币型', '3', 4, NULL
    UNION ALL SELECT 'product_type', '指数型', '4', 5, NULL
    UNION ALL SELECT 'product_type', 'QDII', '5', 6, NULL
    UNION ALL SELECT 'product_status', '正常', '0', 1, NULL
    UNION ALL SELECT 'product_status', '暂停申购', '1', 2, NULL
    UNION ALL SELECT 'product_status', '清算中', '2', 3, NULL
    UNION ALL SELECT 'trade_biz_type', '申购', '0', 1, NULL
    UNION ALL SELECT 'trade_biz_type', '赎回', '1', 2, NULL
    UNION ALL SELECT 'order_status', '待缴款', 'SUBMIT', 1, '申购链路亦称待确认（赎回）'
    UNION ALL SELECT 'order_status', '已缴款', 'PAID', 2, NULL
    UNION ALL SELECT 'order_status', '已确认', 'CONFIRMED', 3, NULL
    UNION ALL SELECT 'order_status', '已登记', 'REGISTERED', 4, NULL
    UNION ALL SELECT 'order_status', '已完成', 'COMPLETED', 5, NULL
    UNION ALL SELECT 'order_status', '已撤单', 'CANCELLED', 6, NULL
    UNION ALL SELECT 'settle_biz_type', '缴款单', '0', 1, NULL
    UNION ALL SELECT 'settle_biz_type', '返款单', '1', 2, NULL
    UNION ALL SELECT 'settle_status', '待确认', 'PENDING', 1, NULL
    UNION ALL SELECT 'settle_status', '已到账', 'ARRIVED', 2, NULL
    UNION ALL SELECT 'settle_status', '已划出', 'TRANSFERRED', 3, NULL
    UNION ALL SELECT 'settle_status', '已完成', 'COMPLETED', 4, NULL
    UNION ALL SELECT 'settle_status', '已作废', 'CANCELLED', 5, NULL
    UNION ALL SELECT 'dividend_method', '现金分红', '0', 1, NULL
    UNION ALL SELECT 'dividend_method', '红利再投', '1', 2, NULL
    UNION ALL SELECT 'dividend_status', '预案', 'DRAFT', 1, NULL
    UNION ALL SELECT 'dividend_status', '已公告', 'ANNOUNCED', 2, NULL
    UNION ALL SELECT 'dividend_status', '明细已生成', 'GENERATED', 3, NULL
    UNION ALL SELECT 'dividend_status', '已发放', 'PAID', 4, NULL
    UNION ALL SELECT 'ledger_biz_type', '申购', '0', 1, NULL
    UNION ALL SELECT 'ledger_biz_type', '赎回', '1', 2, NULL
    UNION ALL SELECT 'ledger_biz_type', '红利再投', '2', 3, NULL
    UNION ALL SELECT 'ledger_biz_type', '初始登记', '3', 4, NULL
    UNION ALL SELECT 'common_status', '启用', '0', 1, NULL
    UNION ALL SELECT 'common_status', '停用', '1', 2, NULL
) d ON d.code = t.code;

-- 5. 系统管理下新增「数据字典」菜单（父级 9 = 系统管理，V2 显式 ID）+ 按钮权限
INSERT INTO sys_menu (name, permission, type, parent_id, path, component, icon, sort, status, creator, updater)
VALUES ('数据字典', NULL, 'M', 9, '/system/dict', 'system/dict/index', 'Collection', 4, 0, 'system', 'system');

INSERT INTO sys_menu (name, permission, type, parent_id, sort, status, creator, updater)
SELECT b.name, b.permission, 'B', m.id, b.sort, 0, 'system', 'system'
FROM sys_menu m
CROSS JOIN (
    SELECT '字典查询' AS name, 'system:dict:query' AS permission, 1 AS sort
    UNION ALL SELECT '字典维护', 'system:dict:save', 2
) b
WHERE m.path = '/system/dict' AND m.type = 'M' AND m.deleted = 0;
