-- ============================================================
-- V1: 投资交易管理系统初始表结构
-- 约定：
--   1. 金额 DECIMAL(20,2)、份额 DECIMAL(26,8)、净值 DECIMAL(26,8)——禁用 float/double
--   2. 逻辑删除位 deleted，审计字段 creator/updater/create_time/update_time
--   3. 不使用物理外键，关联完整性由应用层保证（金融系统惯例，便于分库分表演进）
-- ============================================================

-- ----------------------------
-- 系统管理
-- ----------------------------
CREATE TABLE sys_user (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    username    VARCHAR(30)  NOT NULL COMMENT '登录账号',
    password    VARCHAR(100) NOT NULL COMMENT 'BCrypt 密码',
    nickname    VARCHAR(30)  NOT NULL COMMENT '姓名',
    mobile      VARCHAR(20)  NULL COMMENT '手机号',
    email       VARCHAR(50)  NULL COMMENT '邮箱',
    status      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-启用 1-停用',
    creator     VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '创建者',
    updater     VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '更新者',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-正常 1-删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_username (username)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '系统用户';

CREATE TABLE sys_role (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    name        VARCHAR(30)  NOT NULL COMMENT '角色名称',
    code        VARCHAR(50)  NOT NULL COMMENT '角色标识',
    sort        INT          NOT NULL DEFAULT 0 COMMENT '排序',
    status      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-启用 1-停用',
    remark      VARCHAR(200) NULL COMMENT '备注',
    creator     VARCHAR(64)  NOT NULL DEFAULT '',
    updater     VARCHAR(64)  NOT NULL DEFAULT '',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted     TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_code (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '角色';

CREATE TABLE sys_menu (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    name        VARCHAR(50)  NOT NULL COMMENT '菜单名称',
    permission  VARCHAR(100) NULL COMMENT '权限标识（按钮级）',
    type        CHAR(1)      NOT NULL COMMENT '类型：D-目录 M-菜单 B-按钮',
    parent_id   BIGINT       NOT NULL DEFAULT 0 COMMENT '父菜单 ID，顶级为 0',
    path        VARCHAR(100) NULL COMMENT '前端路由路径',
    component   VARCHAR(100) NULL COMMENT '前端组件路径',
    icon        VARCHAR(50)  NULL COMMENT '图标名',
    sort        INT          NOT NULL DEFAULT 0 COMMENT '排序',
    status      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-启用 1-停用',
    creator     VARCHAR(64)  NOT NULL DEFAULT '',
    updater     VARCHAR(64)  NOT NULL DEFAULT '',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted     TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '菜单与权限';

CREATE TABLE sys_user_role (
    user_id BIGINT NOT NULL COMMENT '用户 ID',
    role_id BIGINT NOT NULL COMMENT '角色 ID',
    PRIMARY KEY (user_id, role_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '用户-角色';

CREATE TABLE sys_role_menu (
    role_id BIGINT NOT NULL COMMENT '角色 ID',
    menu_id BIGINT NOT NULL COMMENT '菜单 ID',
    PRIMARY KEY (role_id, menu_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '角色-菜单';

CREATE TABLE sys_oper_log (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    user_id     BIGINT       NULL COMMENT '操作人 ID',
    username    VARCHAR(30)  NULL COMMENT '操作人账号',
    module      VARCHAR(30)  NOT NULL COMMENT '模块',
    operation   VARCHAR(50)  NOT NULL COMMENT '操作',
    method      VARCHAR(200) NULL COMMENT '方法',
    params      TEXT         NULL COMMENT '参数',
    result_code INT          NULL COMMENT '结果码',
    ip          VARCHAR(50)  NULL COMMENT '来源 IP',
    duration_ms INT          NULL COMMENT '耗时(ms)',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_user_id (user_id),
    KEY idx_create_time (create_time)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '操作日志';

-- ----------------------------
-- 客户管理
-- ----------------------------
CREATE TABLE customer (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    customer_no VARCHAR(20)  NOT NULL COMMENT '客户编号（C+流水）',
    name        VARCHAR(100) NOT NULL COMMENT '客户名称',
    type        TINYINT      NOT NULL DEFAULT 0 COMMENT '类型：0-个人 1-机构',
    cert_type   TINYINT      NOT NULL DEFAULT 0 COMMENT '证件类型：0-身份证 1-统一社会信用代码 2-护照',
    cert_no     VARCHAR(50)  NOT NULL COMMENT '证件号码',
    mobile      VARCHAR(20)  NULL COMMENT '手机号',
    email       VARCHAR(50)  NULL COMMENT '邮箱',
    risk_level  VARCHAR(5)   NOT NULL DEFAULT 'R2' COMMENT '风险等级：R1-R5',
    status      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-正常 1-冻结',
    remark      VARCHAR(200) NULL COMMENT '备注',
    creator     VARCHAR(64)  NOT NULL DEFAULT '',
    updater     VARCHAR(64)  NOT NULL DEFAULT '',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted     TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_customer_no (customer_no),
    KEY idx_name (name),
    KEY idx_status_type (status, type)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '客户';

CREATE TABLE customer_fund_account (
    id                BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    account_no        VARCHAR(30)   NOT NULL COMMENT '账户编号',
    customer_id       BIGINT        NOT NULL COMMENT '客户 ID',
    bank_name         VARCHAR(50)   NULL COMMENT '开户行',
    bank_account_no   VARCHAR(40)   NOT NULL COMMENT '银行账号',
    bank_account_name VARCHAR(100)  NOT NULL COMMENT '银行户名',
    balance           DECIMAL(20,2) NOT NULL DEFAULT 0 COMMENT '账户余额（元）',
    status            TINYINT       NOT NULL DEFAULT 0 COMMENT '状态：0-正常 1-冻结',
    creator           VARCHAR(64)   NOT NULL DEFAULT '',
    updater           VARCHAR(64)   NOT NULL DEFAULT '',
    create_time       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted           TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_account_no (account_no),
    KEY idx_customer_id (customer_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '客户资金账户';

-- ----------------------------
-- 产品管理
-- ----------------------------
CREATE TABLE product (
    id              BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    product_code    VARCHAR(10)   NOT NULL COMMENT '产品代码（6 位）',
    name            VARCHAR(100)  NOT NULL COMMENT '产品全称',
    short_name      VARCHAR(50)   NULL COMMENT '简称',
    type            TINYINT       NOT NULL DEFAULT 0 COMMENT '类型：0-股票型 1-债券型 2-混合型 3-货币型 4-指数型 5-QDII',
    risk_level      VARCHAR(5)    NOT NULL DEFAULT 'R2' COMMENT '风险等级：R1-R5',
    nav             DECIMAL(26,8) NOT NULL DEFAULT 1 COMMENT '最新单位净值',
    nav_acc         DECIMAL(26,8) NOT NULL DEFAULT 1 COMMENT '累计净值',
    nav_date        DATE          NULL COMMENT '净值日期',
    scale           DECIMAL(20,2) NOT NULL DEFAULT 0 COMMENT '产品规模（元）',
    manager         VARCHAR(50)   NULL COMMENT '基金经理',
    custodian       VARCHAR(50)   NULL COMMENT '托管人',
    fee_purchase    DECIMAL(6,4)  NOT NULL DEFAULT 0 COMMENT '申购费率（如 0.0150 = 1.5%）',
    fee_redeem      DECIMAL(6,4)  NOT NULL DEFAULT 0 COMMENT '赎回费率',
    fee_management  DECIMAL(6,4)  NOT NULL DEFAULT 0 COMMENT '管理费率',
    est_date        DATE          NULL COMMENT '成立日期',
    status          TINYINT       NOT NULL DEFAULT 0 COMMENT '状态：0-正常 1-暂停申购 2-清算中',
    remark          VARCHAR(200)  NULL COMMENT '备注',
    creator         VARCHAR(64)   NOT NULL DEFAULT '',
    updater         VARCHAR(64)   NOT NULL DEFAULT '',
    create_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted         TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_product_code (product_code),
    KEY idx_name (name),
    KEY idx_status_type (status, type)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '基金产品';

CREATE TABLE product_nav (
    id          BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    product_id  BIGINT        NOT NULL COMMENT '产品 ID',
    nav_date    DATE          NOT NULL COMMENT '净值日期',
    nav         DECIMAL(26,8) NOT NULL COMMENT '单位净值',
    nav_acc     DECIMAL(26,8) NOT NULL COMMENT '累计净值',
    creator     VARCHAR(64)   NOT NULL DEFAULT '',
    updater     VARCHAR(64)   NOT NULL DEFAULT '',
    create_time DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted     TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_product_date (product_id, nav_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '产品净值历史';

-- ----------------------------
-- 交易管理
-- ----------------------------
CREATE TABLE trade_order (
    id           BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    order_no     VARCHAR(30)   NOT NULL COMMENT '订单号（如 SG2026111500001）',
    biz_type     TINYINT       NOT NULL COMMENT '业务类型：0-申购 1-赎回',
    customer_id  BIGINT        NOT NULL COMMENT '客户 ID',
    customer_name VARCHAR(100) NOT NULL COMMENT '客户名称（冗余展示）',
    product_id   BIGINT        NOT NULL COMMENT '产品 ID',
    product_code VARCHAR(10)   NOT NULL COMMENT '产品代码（冗余）',
    product_name VARCHAR(100)  NOT NULL COMMENT '产品名称（冗余展示）',
    apply_date   DATE          NOT NULL COMMENT '申请日（T 日）',
    confirm_date DATE          NULL COMMENT '预计确认日（T+N）',
    amount       DECIMAL(20,2) NOT NULL COMMENT '申购金额 / 赎回金额',
    shares       DECIMAL(26,8) NULL COMMENT '份额（确认后回填；赎回为申请份额）',
    nav          DECIMAL(26,8) NULL COMMENT '适用净值（确认日回填）',
    fee          DECIMAL(20,2) NULL COMMENT '费用（确认时计算）',
    status       VARCHAR(20)   NOT NULL COMMENT '状态：SUBMIT-待缴款 PAID-已缴款 CONFIRMED-已确认 REGISTERED-已登记 COMPLETED-已完成 CANCELLED-已撤单',
    cancel_reason VARCHAR(200) NULL COMMENT '撤单原因',
    remark       VARCHAR(200)  NULL COMMENT '备注',
    creator      VARCHAR(64)   NOT NULL DEFAULT '',
    updater      VARCHAR(64)   NOT NULL DEFAULT '',
    create_time  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted      TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_order_no (order_no),
    KEY idx_customer (customer_id),
    KEY idx_product (product_id),
    KEY idx_status (status),
    KEY idx_apply_date (apply_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '交易订单';

CREATE TABLE trade_order_log (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    order_id    BIGINT       NOT NULL COMMENT '订单 ID',
    order_no    VARCHAR(30)  NOT NULL COMMENT '订单号',
    from_status VARCHAR(20)  NULL COMMENT '原状态',
    to_status   VARCHAR(20)  NOT NULL COMMENT '目标状态',
    action      VARCHAR(50)  NOT NULL COMMENT '动作：submit/pay_confirm/cancel/confirm/register/pay_out/arrive',
    operator    VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '操作人',
    remark      VARCHAR(200) NULL COMMENT '备注',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_order_id (order_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '订单状态流转日志';

-- ----------------------------
-- 资金清算
-- ----------------------------
CREATE TABLE settlement_bill (
    id            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    bill_no       VARCHAR(30)   NOT NULL COMMENT '单据号（JK-缴款 / FK-返款）',
    biz_type      TINYINT       NOT NULL COMMENT '类型：0-缴款单 1-返款单',
    source_type   TINYINT       NOT NULL DEFAULT 0 COMMENT '来源：0-交易订单 1-分红发放',
    order_id      BIGINT        NULL COMMENT '关联订单 ID',
    order_no      VARCHAR(30)   NULL COMMENT '关联订单号',
    dividend_detail_id BIGINT   NULL COMMENT '关联分红明细 ID（source_type=1）',
    customer_id   BIGINT        NOT NULL COMMENT '客户 ID',
    customer_name VARCHAR(100)  NOT NULL COMMENT '客户名称',
    amount        DECIMAL(20,2) NOT NULL COMMENT '金额',
    bank_name     VARCHAR(50)   NULL COMMENT '开户行',
    bank_account_no VARCHAR(40) NULL COMMENT '银行账号',
    status        VARCHAR(20)   NOT NULL COMMENT '状态：PENDING-待确认 ARRIVED-已到账 TRANSFERRED-已划出 COMPLETED-已完成 CANCELLED-已作废',
    confirm_time  DATETIME      NULL COMMENT '确认时间（到账/划出）',
    remark        VARCHAR(200)  NULL COMMENT '备注',
    creator       VARCHAR(64)   NOT NULL DEFAULT '',
    updater       VARCHAR(64)   NOT NULL DEFAULT '',
    create_time   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted       TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_bill_no (bill_no),
    KEY idx_order (order_id),
    KEY idx_status_type (biz_type, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '清算单据（缴款/返款）';

-- ----------------------------
-- 分红管理
-- ----------------------------
CREATE TABLE dividend_plan (
    id               BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    plan_no          VARCHAR(30)   NOT NULL COMMENT '方案编号（FH+日期+流水）',
    product_id       BIGINT        NOT NULL COMMENT '产品 ID',
    product_code     VARCHAR(10)   NOT NULL COMMENT '产品代码',
    product_name     VARCHAR(100)  NOT NULL COMMENT '产品名称',
    record_date      DATE          NOT NULL COMMENT '权益登记日',
    ex_nav_date      DATE          NOT NULL COMMENT '除息净值日（再投适用净值日）',
    pay_date         DATE          NOT NULL COMMENT '发放日',
    dividend_per_unit DECIMAL(26,8) NOT NULL COMMENT '每份额分红金额',
    total_amount     DECIMAL(20,2) NULL COMMENT '分红总额（生成明细后回填）',
    method           TINYINT       NOT NULL COMMENT '分红方式：0-现金分红 1-红利再投',
    status           VARCHAR(20)   NOT NULL COMMENT '状态：DRAFT-预案 ANNOUNCED-已公告 GENERATED-明细已生成 PAID-已发放',
    remark           VARCHAR(200)  NULL COMMENT '备注',
    creator          VARCHAR(64)   NOT NULL DEFAULT '',
    updater          VARCHAR(64)   NOT NULL DEFAULT '',
    create_time      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted          TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_plan_no (plan_no),
    KEY idx_product (product_id),
    KEY idx_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '分红方案';

CREATE TABLE dividend_detail (
    id              BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    plan_id         BIGINT        NOT NULL COMMENT '方案 ID',
    customer_id     BIGINT        NOT NULL COMMENT '客户 ID',
    customer_name   VARCHAR(100)  NOT NULL COMMENT '客户名称',
    holding_shares  DECIMAL(26,8) NOT NULL COMMENT '登记日持仓份额',
    dividend_amount DECIMAL(20,2) NOT NULL COMMENT '分红金额（现金=实发；再投=折算金额）',
    reinvest_shares DECIMAL(26,8) NULL COMMENT '再投新增份额（method=1）',
    reinvest_nav    DECIMAL(26,8) NULL COMMENT '再投适用净值（method=1）',
    status          VARCHAR(20)   NOT NULL DEFAULT 'PENDING' COMMENT '状态：PENDING-待发放 PAID-已发放',
    creator         VARCHAR(64)   NOT NULL DEFAULT '',
    updater         VARCHAR(64)   NOT NULL DEFAULT '',
    create_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted         TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_plan (plan_id),
    KEY idx_customer (customer_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '分红明细';

-- ----------------------------
-- 份额确认登记（TA）
-- ----------------------------
CREATE TABLE ta_confirm (
    id             BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    confirm_no     VARCHAR(30)   NOT NULL COMMENT '确认编号（TA+日期+流水）',
    order_id       BIGINT        NULL COMMENT '关联订单 ID（再投确认关联分红明细单据）',
    order_no       VARCHAR(30)   NULL COMMENT '关联订单号',
    biz_type       TINYINT       NOT NULL COMMENT '业务类型：0-申购确认 1-赎回确认 2-红利再投确认',
    customer_id    BIGINT        NOT NULL COMMENT '客户 ID',
    customer_name  VARCHAR(100)  NOT NULL COMMENT '客户名称',
    product_id     BIGINT        NOT NULL COMMENT '产品 ID',
    product_code   VARCHAR(10)   NOT NULL COMMENT '产品代码',
    product_name   VARCHAR(100)  NOT NULL COMMENT '产品名称',
    confirm_date   DATE          NOT NULL COMMENT '确认日（T+N）',
    nav            DECIMAL(26,8) NOT NULL COMMENT '确认净值',
    confirm_shares DECIMAL(26,8) NOT NULL COMMENT '确认份额（赎回为减少份额）',
    confirm_amount DECIMAL(20,2) NOT NULL COMMENT '确认金额',
    fee            DECIMAL(20,2) NULL COMMENT '费用',
    status         TINYINT       NOT NULL DEFAULT 0 COMMENT '状态：0-有效 1-已撤销',
    creator        VARCHAR(64)   NOT NULL DEFAULT '',
    updater        VARCHAR(64)   NOT NULL DEFAULT '',
    create_time    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted        TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_confirm_no (confirm_no),
    KEY idx_order (order_id),
    KEY idx_customer_product (customer_id, product_id),
    KEY idx_confirm_date (confirm_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT 'TA 确认记录';

CREATE TABLE share_ledger_entry (
    id           BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    customer_id  BIGINT        NOT NULL COMMENT '客户 ID',
    product_id   BIGINT        NOT NULL COMMENT '产品 ID',
    product_code VARCHAR(10)   NOT NULL COMMENT '产品代码',
    biz_type     TINYINT       NOT NULL COMMENT '业务类型：0-申购 1-赎回 2-分红再投 3-初始登记',
    confirm_no   VARCHAR(30)   NULL COMMENT '关联确认编号',
    biz_date     DATE          NOT NULL COMMENT '业务发生日',
    change_shares DECIMAL(26,8) NOT NULL COMMENT '份额变动（正-增加 负-减少）',
    nav          DECIMAL(26,8) NULL COMMENT '适用净值',
    amount       DECIMAL(20,2) NULL COMMENT '发生金额',
    after_shares DECIMAL(26,8) NOT NULL COMMENT '变动后份额',
    creator      VARCHAR(64)   NOT NULL DEFAULT '',
    updater      VARCHAR(64)   NOT NULL DEFAULT '',
    create_time  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted      TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_customer_product_date (customer_id, product_id, biz_date),
    KEY idx_confirm_no (confirm_no)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '份额台账分录（余额由分录推导，可重算）';

-- ----------------------------
-- 持仓
-- ----------------------------
CREATE TABLE holding (
    id           BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    customer_id  BIGINT        NOT NULL COMMENT '客户 ID',
    product_id   BIGINT        NOT NULL COMMENT '产品 ID',
    product_code VARCHAR(10)   NOT NULL COMMENT '产品代码',
    product_name VARCHAR(100)  NOT NULL COMMENT '产品名称',
    shares       DECIMAL(26,8) NOT NULL DEFAULT 0 COMMENT '持仓份额',
    cost_amount  DECIMAL(20,2) NOT NULL DEFAULT 0 COMMENT '持仓成本（确认金额含费）',
    nav          DECIMAL(26,8) NULL COMMENT '最新净值',
    market_value DECIMAL(20,2) NULL COMMENT '市值',
    profit       DECIMAL(20,2) NULL COMMENT '浮动盈亏（红涨绿跌）',
    profit_rate  DECIMAL(8,4)  NULL COMMENT '盈亏比例',
    creator      VARCHAR(64)   NOT NULL DEFAULT '',
    updater      VARCHAR(64)   NOT NULL DEFAULT '',
    create_time  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted      TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_customer (customer_id),
    KEY idx_product (product_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT '持仓（份额台账的汇总缓存，日终由分录重算校验）';
