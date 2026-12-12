-- ============================================================================
-- SAM（Smart Asset Manage / 汇盈通）金融机构基金运营系统 —— 上线初始化 DDL 脚本
--
-- 说明：
--   1. 由基础表结构及 V1 ~ V5 全部演化整理合并而成，已包含最终表结构、字段调整与全部索引（共 53 张表）。
--   2. 金额字段统一使用 BIGINT 存储（单位：分），份额/净值使用 DECIMAL(26,8)，费率使用 DECIMAL(6,4)。
--   3. 本文件仅包含表结构定义（DDL）；初始化数据见同目录 02_init_dml.sql。
--   4. 未硬编码 USE 库名，便于按环境指定目标库执行；如需建库可参考下方示例：
--        CREATE DATABASE IF NOT EXISTS `sam_invest`
--          DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
--        USE `sam_invest`;
--   5. 建议生产流程：新库执行 db/init/ 初始化；后续版本变更放置于 db/migration/（V1 起）。
-- ============================================================================

SET NAMES utf8mb4;

-- ============================================================================
-- 一、系统管理与 RBAC 权限（6 张表）
-- ============================================================================

CREATE TABLE `sys_user` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `username`    VARCHAR(30)  NOT NULL COMMENT '登录账号',
    `password`    VARCHAR(100) NOT NULL COMMENT 'BCrypt 密码',
    `nickname`    VARCHAR(30)  NOT NULL COMMENT '姓名',
    `mobile`      VARCHAR(20)  NULL COMMENT '手机号',
    `email`       VARCHAR(50)  NULL COMMENT '邮箱',
    `status`               TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-启用 1-停用',
    `password_update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '密码最后修改时间',
    `must_change_password` TINYINT      NOT NULL DEFAULT 0 COMMENT '是否必须改密：0-否 1-是',
    `mfa_enabled`          TINYINT      NOT NULL DEFAULT 0 COMMENT '是否开启 MFA（TOTP）：0-否 1-是',
    `mfa_secret`           VARCHAR(64)  NULL COMMENT 'TOTP Base32 密钥',
    `org_code`             VARCHAR(32)  NOT NULL DEFAULT 'HQ' COMMENT '所属机构编码',
    `creator`              VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '创建者',
    `updater`     VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '更新者',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-正常 1-删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_username` (`username`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '系统用户';

CREATE TABLE `sys_role` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `name`        VARCHAR(30)  NOT NULL COMMENT '角色名称',
    `code`        VARCHAR(50)  NOT NULL COMMENT '角色标识',
    `sort`        INT          NOT NULL DEFAULT 0 COMMENT '排序',
    `status`      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-启用 1-停用',
    `data_scope`  VARCHAR(16)  NOT NULL DEFAULT 'ALL' COMMENT '数据权限范围：ALL-全机构 ORG-本机构 SELF-仅本人',
    `scope_product_types` VARCHAR(64) NULL COMMENT '允许访问的产品类型逗号分隔（空表示全部）',
    `remark`      VARCHAR(200) NULL COMMENT '备注',
    `creator`     VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`     VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`     TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_code` (`code`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '角色';

CREATE TABLE `sys_menu` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `name`        VARCHAR(50)  NOT NULL COMMENT '菜单名称',
    `permission`  VARCHAR(100) NULL COMMENT '权限标识（按钮级）',
    `type`        CHAR(1)      NOT NULL COMMENT '类型：D-目录 M-菜单 B-按钮',
    `parent_id`   BIGINT       NOT NULL DEFAULT 0 COMMENT '父菜单 ID，顶级为 0',
    `path`        VARCHAR(100) NULL COMMENT '前端路由路径',
    `component`   VARCHAR(100) NULL COMMENT '前端组件路径',
    `icon`        VARCHAR(50)  NULL COMMENT '图标名',
    `sort`        INT          NOT NULL DEFAULT 0 COMMENT '排序',
    `status`      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-启用 1-停用',
    `creator`     VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`     VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`     TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '菜单与权限';

CREATE TABLE `sys_user_role` (
    `user_id` BIGINT NOT NULL COMMENT '用户 ID',
    `role_id` BIGINT NOT NULL COMMENT '角色 ID',
    PRIMARY KEY (`user_id`, `role_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '用户-角色';

CREATE TABLE `sys_role_menu` (
    `role_id` BIGINT NOT NULL COMMENT '角色 ID',
    `menu_id` BIGINT NOT NULL COMMENT '菜单 ID',
    PRIMARY KEY (`role_id`, `menu_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '角色-菜单';

CREATE TABLE `sys_oper_log` (
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`     BIGINT      NULL COMMENT '操作人 ID',
    `username`    VARCHAR(30) NULL COMMENT '操作人账号',
    `module`      VARCHAR(30) NOT NULL COMMENT '模块',
    `operation`   VARCHAR(50) NOT NULL COMMENT '操作',
    `method`      VARCHAR(200) NULL COMMENT '方法',
    `params`      TEXT        NULL COMMENT '参数',
    `before_value` TEXT       NULL COMMENT '变更前快照(JSON)',
    `after_value`  TEXT       NULL COMMENT '变更后快照(JSON)',
    `result_code` INT         NULL COMMENT '结果码',
    `ip`          VARCHAR(50) NULL COMMENT '来源 IP',
    `duration_ms` INT         NULL COMMENT '耗时(ms)',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_create_time` (`create_time`),
    KEY `idx_module_result` (`module`, `result_code`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '操作日志';

-- ============================================================================
-- 二、数据字典（2 张表）
-- ============================================================================

CREATE TABLE `sys_dict_type` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `name`        VARCHAR(50)  NOT NULL COMMENT '字典名称',
    `code`        VARCHAR(50)  NOT NULL COMMENT '字典编码（业务取值契约键）',
    `remark`      VARCHAR(200) NULL COMMENT '备注',
    `status`      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-启用 1-停用',
    `creator`     VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`     VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`     TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_code` (`code`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '数据字典类型';

CREATE TABLE `sys_dict_data` (
    `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `dict_type_id` BIGINT       NOT NULL COMMENT '所属字典类型 ID',
    `label`        VARCHAR(100) NOT NULL COMMENT '显示名称',
    `value`        VARCHAR(100) NOT NULL COMMENT '存储值',
    `sort`         INT          NOT NULL DEFAULT 0 COMMENT '排序（升序）',
    `remark`       VARCHAR(200) NULL COMMENT '备注',
    `status`       TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-启用 1-停用',
    `creator`      VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`      VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`      TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_dict_type` (`dict_type_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '数据字典项';

-- ============================================================================
-- 三、银行联行号基础数据（2 张表）
-- ============================================================================

CREATE TABLE `bank_branch` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `bank_no`        VARCHAR(12)  NOT NULL COMMENT '联行号（12 位，特殊总行为 4 位）',
    `bank_name`      VARCHAR(120) NOT NULL COMMENT '机构全称',
    `bank_code`      CHAR(3)      NOT NULL COMMENT '银行编码（联行号前 3 位，行别）',
    `city_code`      CHAR(4)      NULL COMMENT '城市区域码（联行号 4-7 位）',
    `is_head`        TINYINT      NOT NULL DEFAULT 0 COMMENT '是否法人总行/独立机构（总行下拉数据源）',
    `short_name`     VARCHAR(120) NULL COMMENT '法人简称（总行行：去除法人后缀，分支按此前缀归属）',
    `status`         TINYINT      NOT NULL DEFAULT 0 COMMENT '0-有效 1-停用（增量同步中被移除）',
    `source_version` VARCHAR(40)  NULL COMMENT '数据版本（NIBS 序列）',
    `creator`        VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`        VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`        TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_bank_no` (`bank_no`),
    KEY `idx_bank_code` (`bank_code`),
    KEY `idx_head` (`is_head`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '银行联行号（CNAPS）基础数据';

CREATE TABLE `bank_sync_log` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `trigger_type`   VARCHAR(20)  NOT NULL COMMENT '触发方式：url-定时下载 / import-手工导入 / bootstrap-启动引导',
    `version`        VARCHAR(40)  NULL COMMENT '数据版本（NIBS 序列）',
    `total_rows`     INT          NOT NULL DEFAULT 0 COMMENT '文件机构行数',
    `inserted_count` INT          NOT NULL DEFAULT 0 COMMENT '新增',
    `updated_count`  INT          NOT NULL DEFAULT 0 COMMENT '更新',
    `disabled_count` INT          NOT NULL DEFAULT 0 COMMENT '停用（文件中已移除）',
    `success`        TINYINT      NOT NULL DEFAULT 0 COMMENT '0-失败 1-成功',
    `message`        VARCHAR(500) NULL COMMENT '备注/失败原因',
    `cost_ms`        INT          NULL COMMENT '耗时（毫秒）',
    `creator`        VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_trigger_time` (`create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '银行联行号同步日志';

-- ============================================================================
-- 三（续）、A股交易日历（2 张表）
-- ============================================================================

CREATE TABLE `trade_calendar` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `cal_date`        DATE         NOT NULL COMMENT '自然日（YYYY-MM-DD）',
    `cal_year`        INT          NOT NULL COMMENT '年份（如 2026）',
    `day_of_week`     TINYINT      NOT NULL COMMENT '星期（1=周一 .. 7=周日）',
    `is_trading`      TINYINT      NOT NULL DEFAULT 0 COMMENT '是否交易日：0-非交易日 1-交易日（开市）',
    `is_last_week`    TINYINT      NOT NULL DEFAULT 0 COMMENT '是否本周最后交易日：0-否 1-是',
    `is_last_month`   TINYINT      NOT NULL DEFAULT 0 COMMENT '是否本月最后交易日：0-否 1-是',
    `is_last_quarter` TINYINT      NOT NULL DEFAULT 0 COMMENT '是否本季最后交易日：0-否 1-是',
    `is_last_year`    TINYINT      NOT NULL DEFAULT 0 COMMENT '是否本年最后交易日：0-否 1-是',
    `source`          VARCHAR(30)  NOT NULL DEFAULT 'init' COMMENT '来源：init-初始化 / ashareapi-自动同步 / manual-人工调整',
    `remark`          VARCHAR(200) NULL COMMENT '备注（休市原因/调整说明）',
    `creator`         VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`         VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`         TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_cal_date` (`cal_date`),
    KEY `idx_year_trading` (`cal_year`, `is_trading`, `cal_date`),
    KEY `idx_trading_date` (`is_trading`, `cal_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'A股交易日历';

CREATE TABLE `trade_calendar_sync_log` (
    `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `sync_year`    INT          NOT NULL COMMENT '同步年份',
    `trigger_type` VARCHAR(20)  NOT NULL COMMENT '触发方式：cron-定时 / bootstrap-启动引导 / manual-手工同步',
    `trading_days` INT          NOT NULL DEFAULT 0 COMMENT '本次更新交易日数',
    `success`      TINYINT      NOT NULL DEFAULT 0 COMMENT '0-失败或无数据 1-成功',
    `message`      VARCHAR(500) NULL COMMENT '结果说明/失败原因',
    `cost_ms`      INT          NULL COMMENT '耗时（毫秒）',
    `creator`      VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_year_time` (`sync_year`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '交易日历同步日志';

-- ============================================================================
-- 四、业务单号号段（1 张表）
-- ============================================================================

CREATE TABLE `biz_serial` (
    `serial_key`    VARCHAR(40) NOT NULL COMMENT '号段键：前缀+业务日期（如 SG261128）',
    `current_value` BIGINT      NOT NULL DEFAULT 0 COMMENT '当前已发最大值',
    PRIMARY KEY (`serial_key`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '单号号段（SerialService 原子步进取号）';

-- ============================================================================
-- 五、客户与资金账户（3 张表）
-- ============================================================================

CREATE TABLE `customer` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `customer_no` VARCHAR(20)  NOT NULL COMMENT '客户编号（C+流水）',
    `name`        VARCHAR(100) NOT NULL COMMENT '客户名称',
    `type`        TINYINT      NOT NULL DEFAULT 0 COMMENT '类型：0-个人 1-机构',
    `cert_type`   TINYINT      NOT NULL DEFAULT 0 COMMENT '证件类型：0-身份证 1-统一社会信用代码 2-护照',
    `cert_no`     VARCHAR(50)  NOT NULL COMMENT '证件号码',
    `mobile`      VARCHAR(20)  NULL COMMENT '手机号',
    `email`       VARCHAR(50)  NULL COMMENT '邮箱',
    `risk_level`            VARCHAR(5)   NOT NULL DEFAULT 'R2' COMMENT '风险等级：R1-R5',
    `risk_expire_date`      DATE         NULL COMMENT '风险测评有效期（超过该日禁止申购，需重新测评）',
    `org_code`              VARCHAR(32)  NOT NULL DEFAULT 'HQ' COMMENT '所属机构编码',
    `owner_user_id`         BIGINT       DEFAULT 1 COMMENT '归属客户经理/经办人 ID',
    `risk_assess_time`      DATETIME     NULL COMMENT '最近风险测评时间',
    `professional_investor` TINYINT      NOT NULL DEFAULT 0 COMMENT '投资者类别：0-普通投资者 1-专业投资者',
    `status`                TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-正常 1-冻结',
    `remark`      VARCHAR(200) NULL COMMENT '备注',
    `creator`     VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`     VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`     TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_customer_no` (`customer_no`),
    KEY `idx_name` (`name`),
    KEY `idx_status_type` (`status`, `type`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '客户';

CREATE TABLE `customer_fund_account` (
    `id`                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `account_no`        VARCHAR(30)  NOT NULL COMMENT '账户编号',
    `customer_id`       BIGINT       NOT NULL COMMENT '客户 ID',
    `bank_name`         VARCHAR(50)  NULL COMMENT '开户行',
    `bank_no`           VARCHAR(12)  NULL COMMENT '开户行联行号',
    `bank_account_no`   VARCHAR(40)  NOT NULL COMMENT '银行账号',
    `bank_account_name` VARCHAR(100) NOT NULL COMMENT '银行户名',
    `balance`           BIGINT       NOT NULL DEFAULT 0 COMMENT '账户余额（分）',
    `frozen_balance`    BIGINT       NOT NULL DEFAULT 0 COMMENT '在途冻结余额（分，待缴款申购占用）',
    `status`            TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-正常 1-冻结',
    `verify_status`     TINYINT      NOT NULL DEFAULT 0 COMMENT '四要素认证状态：0-未认证 1-已认证 2-认证失败',
    `verify_mobile`     VARCHAR(20)  NULL COMMENT '银行预留手机号',
    `verify_channel`    VARCHAR(32)  NULL COMMENT '最近认证通道编码',
    `verify_time`       DATETIME     NULL COMMENT '最近认证时间',
    `creator`           VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`           VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`           TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_account_no` (`account_no`),
    KEY `idx_customer_id` (`customer_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '客户资金账户';

CREATE TABLE `customer_fund_txn` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `txn_no`         VARCHAR(36)  NOT NULL COMMENT '资金流水号',
    `account_id`     BIGINT       NOT NULL COMMENT '客户资金账户 ID',
    `customer_id`    BIGINT       NOT NULL COMMENT '客户 ID',
    `biz_type`       VARCHAR(30)  NOT NULL COMMENT '类型：PURCHASE_FREEZE/PURCHASE_UNFREEZE/PURCHASE_DEDUCT/REDEEM_INFLOW/DIVIDEND_INFLOW/RECHARGE/WITHDRAW',
    `amount`         BIGINT       NOT NULL COMMENT '变动金额（分，正数表示业务发生额）',
    `before_balance` BIGINT       NOT NULL COMMENT '变动前总余额（分）',
    `after_balance`  BIGINT       NOT NULL COMMENT '变动后总余额（分）',
    `before_frozen`  BIGINT       NOT NULL COMMENT '变动前冻结余额（分）',
    `after_frozen`   BIGINT       NOT NULL COMMENT '变动后冻结余额（分）',
    `order_no`       VARCHAR(30)  NULL COMMENT '关联订单号',
    `bill_no`        VARCHAR(30)  NULL COMMENT '关联清算单号',
    `remark`         VARCHAR(200) NULL COMMENT '摘要说明',
    `creator`        VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`        VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`        TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_fund_txn_no` (`txn_no`),
    KEY `idx_account_id` (`account_id`, `id`),
    KEY `idx_customer_id` (`customer_id`, `id`),
    KEY `idx_fund_txn_bill_type` (`bill_no`, `biz_type`, `deleted`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '客户资金账户变动流水';

-- ============================================================================
-- 六、基金产品、净值与阶梯费率（3 张表）
-- ============================================================================

CREATE TABLE `product` (
    `id`                        BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `product_code`              VARCHAR(10)   NOT NULL COMMENT '产品代码（6 位）',
    `name`                      VARCHAR(100)  NOT NULL COMMENT '产品全称',
    `short_name`                VARCHAR(50)   NULL COMMENT '简称',
    `type`                      TINYINT       NOT NULL DEFAULT 0 COMMENT '类型：0-股票型 1-债券型 2-混合型 3-货币型 4-指数型 5-QDII',
    `risk_level`                VARCHAR(5)    NOT NULL DEFAULT 'R2' COMMENT '风险等级：R1-R5',
    `forbid_mismatch`           TINYINT       NOT NULL DEFAULT 1 COMMENT '适当性越级策略：1-严格拦截 0-弹窗确认后允许',
    `cooling_period_hours`      INT           NOT NULL DEFAULT 0 COMMENT '越级申购冷静期小时数（0=不启用，推荐24）',
    `nav`                       DECIMAL(26,8) NOT NULL DEFAULT 1.00000000 COMMENT '最新单位净值',
    `nav_acc`                   DECIMAL(26,8) NOT NULL DEFAULT 1.00000000 COMMENT '累计净值',
    `nav_date`                  DATE          NULL COMMENT '净值日期',
    `scale`                     BIGINT        NOT NULL DEFAULT 0 COMMENT '产品规模（分）',
    `manager`                   VARCHAR(50)   NULL COMMENT '基金经理',
    `custodian`                 VARCHAR(50)   NULL COMMENT '托管人',
    `fee_purchase`              DECIMAL(6,4)  NOT NULL DEFAULT 0.0000 COMMENT '申购费率（如 0.0150 = 1.5%）',
    `fee_redeem`                DECIMAL(6,4)  NOT NULL DEFAULT 0.0000 COMMENT '赎回费率',
    `fee_management`            DECIMAL(6,4)  NOT NULL DEFAULT 0.0000 COMMENT '管理费率',
    `fee_custodian`             DECIMAL(6,4)  NOT NULL DEFAULT 0.0020 COMMENT '托管费率（年化，默认0.20%）',
    `min_purchase_amount`       BIGINT        NOT NULL DEFAULT 10000 COMMENT '最低首次申购金额（分，默认100元）',
    `min_add_purchase_amount`   BIGINT        NOT NULL DEFAULT 10000 COMMENT '最低追加申购金额（分，默认100元）',
    `max_single_purchase_amount` BIGINT       NULL COMMENT '单笔申购上限（分，NULL不限）',
    `daily_purchase_limit`      BIGINT        NULL COMMENT '单客户单日累计申购上限（分，NULL不限）',
    `max_holding_amount`        BIGINT        NULL COMMENT '单客户最大持有上限（分，NULL不限）',
    `min_redeem_shares`         DECIMAL(26,8) NOT NULL DEFAULT 1.00000000 COMMENT '最低赎回份额（默认1份）',
    `min_holding_shares`        DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT '最低保留持仓份额（部分赎回后剩余不能低于该值）',
    `est_date`                  DATE          NULL COMMENT '成立日期',
    `raise_start_date`          DATE          NULL COMMENT '募集期起始日（认购受理起点）',
    `raise_end_date`            DATE          NULL COMMENT '募集期结束日（此后申购转为普通申购）',
    `closed_end_date`           DATE          NULL COMMENT '封闭期截止日（该日前禁止申购与赎回）',
    `raise_interest_rate`       DECIMAL(6,4)  NOT NULL DEFAULT 0.0000 COMMENT '募集期认购资金利息年化利率（成立日折算份额）',
    `min_establish_amount`      BIGINT        NULL COMMENT '最低成立募集规模（分，NULL 不限）',
    `min_establish_holders`     INT           NULL COMMENT '最低有效认购户数（NULL 不限）',
    `raise_fail_reason`         VARCHAR(300)  NULL COMMENT '募集失败原因',
    `liquidate_date`            DATE          NULL COMMENT '产品清盘基准日',
    `liquidate_reason`          VARCHAR(300)  NULL COMMENT '产品清盘原因',
    `huge_redeem_enabled`       TINYINT       NOT NULL DEFAULT 0 COMMENT '巨额赎回检查开关：0-关闭 1-启用',
    `huge_redeem_threshold`     DECIMAL(6,4)  NOT NULL DEFAULT 0.1000 COMMENT '巨额赎回阈值：单日净赎回/上一日总份额（默认 10%）',
    `huge_redeem_policy`        VARCHAR(10)   NOT NULL DEFAULT 'DEFER' COMMENT '巨额赎回策略：DEFER-超额整单顺延 PRORATA-按比例确认 CANCEL-超额整单撤销',
    `quick_redeem_enabled`      TINYINT       NOT NULL DEFAULT 0 COMMENT 'T+0 快速赎回开关（仅货币型 type=3 生效）',
    `quick_redeem_daily_limit`  BIGINT        NULL COMMENT '单客户单日 T+0 快速赎回限额（分，NULL 不限）',
    `quick_redeem_advance_max`  BIGINT        NULL COMMENT 'T+0 垫资池总额度（分，NULL 不限）',
    `quick_redeem_advance_balance` BIGINT     NOT NULL DEFAULT 0 COMMENT 'T+0 垫资池当前余额（分，下单即垫付扣减、产品专户出金后回补）',
    `profit_10k`                DECIMAL(20,8) NULL COMMENT '最新万份收益（元/万份，货币型）',
    `annualized_7d`             DECIMAL(8,4)  NULL COMMENT '最新七日年化收益率（%，货币型）',
    `status`                    TINYINT       NOT NULL DEFAULT 0 COMMENT '状态：0-正常 1-暂停申购 2-清算中 3-募集中 4-封闭期 5-募集失败 6-已清盘',
    `remark`                    VARCHAR(200)  NULL COMMENT '备注',
    `raise_bank_name`           VARCHAR(50)   NULL COMMENT '募集账户开户行（缴款入金）',
    `raise_bank_account_no`     VARCHAR(40)   NULL COMMENT '募集账户账号',
    `raise_bank_account_name`   VARCHAR(100)  NULL COMMENT '募集账户户名',
    `raise_bank_no`             VARCHAR(12)   NULL COMMENT '募集账户联行号',
    `product_bank_name`         VARCHAR(50)   NULL COMMENT '产品专户开户行（返款出金）',
    `product_bank_account_no`   VARCHAR(40)   NULL COMMENT '产品专户账号',
    `product_bank_account_name` VARCHAR(100)  NULL COMMENT '产品专户户名',
    `product_bank_no`           VARCHAR(12)   NULL COMMENT '产品专户联行号',
    `org_code`                  VARCHAR(32)   NOT NULL DEFAULT 'HQ' COMMENT '发行/管理机构编码',
    `creator`                   VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`                   VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`               DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`               DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`                   TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_product_code` (`product_code`),
    KEY `idx_name` (`name`),
    KEY `idx_status_type` (`status`, `type`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '基金产品';

CREATE TABLE `product_nav` (
    `id`          BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `product_id`  BIGINT        NOT NULL COMMENT '产品 ID',
    `nav_date`    DATE          NOT NULL COMMENT '净值日期',
    `nav`         DECIMAL(26,8) NOT NULL COMMENT '单位净值',
    `nav_acc`     DECIMAL(26,8) NOT NULL COMMENT '累计净值',
    `profit_10k`  DECIMAL(20,8) NULL COMMENT '万份收益（元/万份）',
    `annualized_7d` DECIMAL(8,4) NULL COMMENT '七日年化收益率（%）',
    `source_code` VARCHAR(32)   NULL COMMENT '净值来源，NULL 为存量待核验',
    `version`     INT           NOT NULL DEFAULT 1 COMMENT '净值版本号',
    `corrected_flag` TINYINT    NOT NULL DEFAULT 0 COMMENT '是否经历过正式净值更正：0-否 1-是',
    `correction_reason` VARCHAR(500) NULL COMMENT '最近一次净值更正原因',
    `creator`     VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`     VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time` DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`     TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_product_date` (`product_id`, `nav_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '产品净值历史';

CREATE TABLE `product_fee_tier` (
    `id`            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `product_id`    BIGINT        NOT NULL COMMENT '产品 ID',
    `biz_type`      TINYINT       NOT NULL COMMENT '业务类型：0-申购金额阶梯 1-赎回持有期阶梯',
    `threshold_min` BIGINT        NOT NULL COMMENT '区间下限（含）：申购=金额(分)；赎回=持有自然日(天)',
    `threshold_max` BIGINT        NULL COMMENT '区间上限（不含，NULL表示上不封顶）',
    `fee_rate`      DECIMAL(6,4)  NOT NULL COMMENT '适用费率（如 0.0150 = 1.50%）',
    `is_punitive`   TINYINT       NOT NULL DEFAULT 0 COMMENT '是否惩罚性费率：0-否 1-是（如<7天1.50%）',
    `remark`        VARCHAR(120)  NULL COMMENT '档位说明',
    `creator`       VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`       VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`       TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_prod_biz_min` (`product_id`, `biz_type`, `threshold_min`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '产品阶梯费率与惩罚性赎回费率配置';

-- ============================================================================
-- 七、交易订单、流转日志、基金转换与定投计划（5 张表）
-- ============================================================================

CREATE TABLE `trade_order` (
    `id`            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `order_no`      VARCHAR(30)   NOT NULL COMMENT '订单号（如 SG2026111500001）',
    `biz_type`      TINYINT       NOT NULL COMMENT '业务类型：0-申购 1-赎回',
    `redeem_mode`   TINYINT       NOT NULL DEFAULT 0 COMMENT '赎回模式：0-按金额 1-按份额 2-全额清仓 3-T+0快速赎回（货币型）',
    `order_kind`    TINYINT       NOT NULL DEFAULT 0 COMMENT '订单类别：0-申购 1-认购（募集期，产品成立日统一按面值折算）',
    `customer_id`   BIGINT        NOT NULL COMMENT '客户 ID',
    `customer_name` VARCHAR(100)  NOT NULL COMMENT '客户名称（冗余展示）',
    `product_id`    BIGINT        NOT NULL COMMENT '产品 ID',
    `product_code`  VARCHAR(10)   NOT NULL COMMENT '产品代码（冗余）',
    `product_name`  VARCHAR(100)  NOT NULL COMMENT '产品名称（冗余展示）',
    `fund_account_id` BIGINT      NULL COMMENT '联动资金账户 ID',
    `apply_date`    DATE          NOT NULL COMMENT '申请日（T 日）',
    `confirm_date`  DATE          NULL COMMENT '预计确认日（T+N）',
    `amount`        BIGINT        NOT NULL COMMENT '申购/赎回金额（分）',
    `shares`        DECIMAL(26,8) NULL COMMENT '份额（确认后回填；赎回为申请份额）',
    `frozen_shares` DECIMAL(26,8) NULL COMMENT '赎回下单时在途冻结的估算份额',
    `nav`           DECIMAL(26,8) NULL COMMENT '适用净值（确认日回填）',
    `fee`           BIGINT        NULL COMMENT '费用（确认时计算，分）',
    `applied_fee_rate` DECIMAL(6,4) NULL COMMENT '实际适用费率',
    `fee_remark`    VARCHAR(120)  NULL COMMENT '费率适用说明（阶梯/惩罚性）',
    `status`        VARCHAR(20)   NOT NULL COMMENT '状态：SUBMIT-待缴款 PAID-已缴款 CONFIRMED-已确认 REGISTERED-已登记 COMPLETED-已完成 CANCELLED-已撤单',
    `cancel_reason` VARCHAR(200)  NULL COMMENT '撤单原因',
    `remark`        VARCHAR(200)  NULL COMMENT '备注',
    `client_req_id` VARCHAR(64)   NULL COMMENT '客户端幂等键（防重复下单）',
    `org_code`      VARCHAR(32)   NOT NULL DEFAULT 'HQ' COMMENT '业务机构编码',
    `risk_evidence_json` TEXT     NULL COMMENT '下单风控与适当性证据快照JSON',
    `cooling_until`       DATETIME  NULL COMMENT '适当性越级冷静期截止时间（下单+24h）',
    `callback_confirmed`  TINYINT   NOT NULL DEFAULT 0 COMMENT '越级申购回访：0-待回访 1-回访通过 2-回访拒绝',
    `callback_time`       DATETIME  NULL COMMENT '回访确认时间',
    `callback_operator`   VARCHAR(64) NULL COMMENT '回访确认操作人',
    `deferred_date`       DATE      NULL COMMENT '巨额赎回顺延目标交易日（DEFER 策略未确认部分）',
    `huge_flag`           TINYINT   NOT NULL DEFAULT 0 COMMENT '巨额赎回处理标记：0-正常 1-顺延 2-按比例部分确认 3-超额撤销',
    `large_redeem_action` TINYINT   NOT NULL DEFAULT 0 COMMENT '巨额赎回客户意愿：0-顺延下一交易日 1-取消超额部分',
    `creator`       VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`       VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`       TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_order_no` (`order_no`),
    UNIQUE KEY `uk_client_req` (`client_req_id`),
    KEY `idx_customer` (`customer_id`),
    KEY `idx_product` (`product_id`),
    KEY `idx_status` (`status`),
    KEY `idx_apply_date` (`apply_date`),
    KEY `idx_biz_status_date` (`biz_type`, `status`, `apply_date`),
    KEY `idx_customer_status` (`customer_id`, `status`),
    KEY `idx_status_biz_id` (`status`, `biz_type`, `id`),
    KEY `idx_deleted_apply_biz_status` (`deleted`, `apply_date`, `status`, `biz_type`, `amount`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '交易订单';

CREATE TABLE `trade_order_log` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `order_id`    BIGINT       NOT NULL COMMENT '订单 ID',
    `order_no`    VARCHAR(30)  NOT NULL COMMENT '订单号',
    `from_status` VARCHAR(20)  NULL COMMENT '原状态',
    `to_status`   VARCHAR(20)  NOT NULL COMMENT '目标状态',
    `action`      VARCHAR(50)  NOT NULL COMMENT '动作：submit/pay_confirm/cancel/confirm/register/pay_out/arrive',
    `operator`    VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '操作人',
    `remark`      VARCHAR(200) NULL COMMENT '备注',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_order_id` (`order_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '订单状态流转日志';

CREATE TABLE `fund_switch_order` (
    `id`                BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `switch_no`         VARCHAR(30)   NOT NULL COMMENT '转换单号（ZH+yyMMdd+8位流水）',
    `customer_id`       BIGINT        NOT NULL COMMENT '客户 ID',
    `customer_name`     VARCHAR(100)  NOT NULL COMMENT '客户名称',
    `from_product_id`   BIGINT        NOT NULL COMMENT '转出产品 ID',
    `from_product_code` VARCHAR(10)   NOT NULL COMMENT '转出产品代码',
    `from_product_name` VARCHAR(100)  NOT NULL COMMENT '转出产品名称',
    `to_product_id`     BIGINT        NOT NULL COMMENT '转入产品 ID',
    `to_product_code`   VARCHAR(10)   NOT NULL COMMENT '转入产品代码',
    `to_product_name`   VARCHAR(100)  NOT NULL COMMENT '转入产品名称',
    `switch_mode`       TINYINT       NOT NULL DEFAULT 0 COMMENT '转换方式：0-按份额 1-全额转出',
    `switch_shares`     DECIMAL(26,8) NOT NULL COMMENT '转出份额',
    `frozen_shares`     DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT '在途冻结转出份额',
    `apply_date`        DATE          NOT NULL COMMENT '申请日（T 日）',
    `confirm_date`      DATE          NULL COMMENT '预计/实际确认日（T+1）',
    `from_nav`          DECIMAL(26,8) NULL COMMENT '转出确认净值',
    `to_nav`            DECIMAL(26,8) NULL COMMENT '转入确认净值',
    `out_amount`        BIGINT        NULL COMMENT '转出总金额（分）',
    `out_fee`           BIGINT        NULL COMMENT '转出赎回费（分）',
    `in_fee`            BIGINT        NULL COMMENT '转入申购补差费（分）',
    `in_net_amount`     BIGINT        NULL COMMENT '实际转入净额（分）',
    `in_shares`         DECIMAL(26,8) NULL COMMENT '确认转入份额',
    `fee_remark`        VARCHAR(160)  NULL COMMENT '费率适用说明',
    `status`            VARCHAR(20)   NOT NULL COMMENT '状态：SUBMIT-待确认 CONFIRMED-已确认 CANCELLED-已撤单',
    `cancel_reason`     VARCHAR(200)  NULL COMMENT '撤单原因',
    `remark`            VARCHAR(200)  NULL COMMENT '备注',
    `client_req_id`     VARCHAR(64)   NULL COMMENT '客户端幂等键',
    `creator`           VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`           VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`           TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_switch_no` (`switch_no`),
    UNIQUE KEY `uk_switch_client_req` (`client_req_id`),
    KEY `idx_switch_customer` (`customer_id`, `status`),
    KEY `idx_switch_status_id` (`status`, `id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '基金转换订单';

CREATE TABLE `aip_plan` (
    `id`                    BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `plan_no`               VARCHAR(30)  NOT NULL COMMENT '计划编号（DT+yyMMdd+8位流水）',
    `customer_id`           BIGINT       NOT NULL COMMENT '客户 ID',
    `customer_name`         VARCHAR(100) NOT NULL COMMENT '客户名称',
    `product_id`            BIGINT       NOT NULL COMMENT '产品 ID',
    `product_code`          VARCHAR(10)  NOT NULL COMMENT '产品代码',
    `product_name`          VARCHAR(100) NOT NULL COMMENT '产品名称',
    `fund_account_id`       BIGINT       NULL COMMENT '指定扣款资金账户',
    `amount`                BIGINT       NOT NULL COMMENT '每期定投金额（分）',
    `cycle_type`            VARCHAR(16)  NOT NULL COMMENT '定投周期：DAILY-每日 WEEKLY-每周 MONTHLY-每月',
    `cycle_value`           INT          NOT NULL DEFAULT 1 COMMENT '周期值：WEEKLY=1..7; MONTHLY=1..28; DAILY=1',
    `next_exec_date`        DATE         NOT NULL COMMENT '下一交易扣款日',
    `last_exec_date`        DATE         NULL COMMENT '最近执行日期',
    `status`                VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE-定投中 PAUSED-已暂停 TERMINATED-已终止',
    `total_count`           INT          NOT NULL DEFAULT 0 COMMENT '累计成功期数',
    `total_amount`          BIGINT       NOT NULL DEFAULT 0 COMMENT '累计成功金额（分）',
    `fail_count`            INT          NOT NULL DEFAULT 0 COMMENT '连续失败次数',
    `last_exec_status`      VARCHAR(20)  NULL COMMENT '最近执行状态',
    `last_exec_msg`         VARCHAR(200) NULL COMMENT '最近执行说明',
    `confirm_risk_mismatch` TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已签署风险确认：0-否 1-是',
    `remark`                VARCHAR(200) NULL COMMENT '备注',
    `creator`               VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`               VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`               TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_aip_plan_no` (`plan_no`),
    KEY `idx_aip_cust` (`customer_id`, `status`),
    KEY `idx_aip_due` (`status`, `next_exec_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '基金定投计划';

CREATE TABLE `aip_exec_log` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `plan_id`     BIGINT       NOT NULL COMMENT '定投计划 ID',
    `plan_no`     VARCHAR(30)  NOT NULL COMMENT '定投计划编号',
    `exec_date`   DATE         NOT NULL COMMENT '执行日期',
    `status`      VARCHAR(16)  NOT NULL COMMENT '执行结果：SUCCESS/FAILED',
    `order_id`    BIGINT       NULL COMMENT '生成申购订单 ID',
    `order_no`    VARCHAR(30)  NULL COMMENT '生成申购订单号',
    `amount`      BIGINT       NOT NULL COMMENT '扣款金额（分）',
    `message`     VARCHAR(200) NULL COMMENT '结果说明',
    `creator`     VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`     VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`     TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_aip_log_plan` (`plan_id`, `id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '定投计划扣款执行日志';

-- ============================================================================
-- 八、资金清算与银行流水（2 张表）
-- ============================================================================

CREATE TABLE `settlement_bill` (
    `id`                   BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `bill_no`              VARCHAR(30)  NOT NULL COMMENT '单据号（JK-缴款 / FK-返款）',
    `biz_type`             TINYINT      NOT NULL COMMENT '类型：0-缴款单 1-返款单',
    `source_type`          TINYINT      NOT NULL DEFAULT 0 COMMENT '来源：0-交易订单 1-分红发放 2-募集失败退款 3-产品清盘返款',
    `order_id`             BIGINT       NULL COMMENT '关联订单 ID',
    `order_no`             VARCHAR(30)  NULL COMMENT '关联订单号',
    `dividend_detail_id`   BIGINT       NULL COMMENT '关联分红明细 ID（source_type=1）',
    `source_ref_no`        VARCHAR(36)  NULL COMMENT '幂等来源业务流水号（如清盘确认号或退款原单号）',
    `customer_id`          BIGINT       NOT NULL COMMENT '客户 ID',
    `customer_name`        VARCHAR(100) NOT NULL COMMENT '客户名称',
    `amount`               BIGINT       NOT NULL COMMENT '金额（分）',
    `bank_name`            VARCHAR(50)  NULL COMMENT '开户行',
    `bank_account_no`      VARCHAR(40)  NULL COMMENT '银行账号',
    `channel_bank_name`    VARCHAR(50)  NULL COMMENT '产品侧开户行（缴款=募集户/返款=专户）',
    `channel_account_no`   VARCHAR(40)  NULL COMMENT '产品侧账户账号（流水匹配键）',
    `channel_account_name` VARCHAR(100) NULL COMMENT '产品侧账户户名',
    `status`               VARCHAR(20)  NOT NULL COMMENT '状态：PENDING-待确认 PROCESSING-异步受理中 ARRIVED-已到账 TRANSFERRED-已划出 COMPLETED-已完成 CANCELLED-已作废',
    `channel_name`         VARCHAR(30)  NULL COMMENT '划款通道名称',
    `channel_code`         VARCHAR(32)  NULL COMMENT '资金网关通道编码',
    `channel_txn_no`       VARCHAR(60)  NULL COMMENT '通道流水号',
    `async_flag`           TINYINT      NOT NULL DEFAULT 0 COMMENT '是否异步二阶段：0-同步 1-异步受理中',
    `confirm_time`         DATETIME     NULL COMMENT '确认时间（到账/划出）',
    `fail_reason`          VARCHAR(300) NULL COMMENT '退票/失败原因',
    `bounce_time`          DATETIME     NULL COMMENT '退票/回退时间',
    `remark`               VARCHAR(200) NULL COMMENT '备注',
    `org_code`             VARCHAR(32)  NOT NULL DEFAULT 'HQ' COMMENT '清算机构编码',
    `creator`              VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`              VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`              TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_bill_no` (`bill_no`),
    UNIQUE KEY `uk_order_biz` (`order_id`, `biz_type`),
    UNIQUE KEY `uk_div_detail` (`dividend_detail_id`),
    UNIQUE KEY `uk_source_ref` (`source_type`, `source_ref_no`),
    KEY `idx_order` (`order_id`),
    KEY `idx_status_type` (`biz_type`, `status`),
    KEY `idx_deleted_biz_status_amt` (`deleted`, `biz_type`, `status`, `amount`),
    KEY `idx_biz_status_amt_acc` (`biz_type`, `status`, `amount`, `channel_account_no`, `id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '清算单据（缴款/返款）';

CREATE TABLE `bank_transaction` (
    `id`                   BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `txn_no`               VARCHAR(60)  NOT NULL COMMENT '银行流水号',
    `direction`            TINYINT      NOT NULL COMMENT '方向：0-入金 1-出金',
    `amount`               BIGINT       NOT NULL COMMENT '金额（分）',
    `account_no`           VARCHAR(40)  NULL COMMENT '本方账户账号（产品侧：募集户/专户）',
    `counter_account_no`   VARCHAR(40)  NULL COMMENT '对方账户账号（客户侧）',
    `counter_account_name` VARCHAR(100) NULL COMMENT '对方户名',
    `product_id`           BIGINT       NULL COMMENT '关联产品 ID',
    `summary`              VARCHAR(200) NULL COMMENT '摘要',
    `txn_time`             DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '交易时间',
    `channel`              VARCHAR(30)  NOT NULL DEFAULT 'manual' COMMENT '来源：manual-人工登记 / 通道名',
    `status`               VARCHAR(20)  NOT NULL DEFAULT 'UNMATCHED' COMMENT '匹配状态：UNMATCHED-待匹配 MATCHED-已匹配',
    `bill_id`              BIGINT       NULL COMMENT '匹配到的清算单据 ID',
    `matched_time`         DATETIME     NULL COMMENT '匹配时间',
    `creator`              VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`              VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`              TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_txn_no` (`txn_no`),
    KEY `idx_account_status` (`account_no`, `status`),
    KEY `idx_bill` (`bill_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '银行流水（缴款/返款对账）';

-- ============================================================================
-- 九、分红方案与明细（2 张表）
-- ============================================================================

CREATE TABLE `dividend_plan` (
    `id`                BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `plan_no`           VARCHAR(30)   NOT NULL COMMENT '方案编号（FH+日期+流水）',
    `product_id`        BIGINT        NOT NULL COMMENT '产品 ID',
    `product_code`      VARCHAR(10)   NOT NULL COMMENT '产品代码',
    `product_name`      VARCHAR(100)  NOT NULL COMMENT '产品名称',
    `record_date`       DATE          NOT NULL COMMENT '权益登记日',
    `ex_nav_date`       DATE          NOT NULL COMMENT '除息净值日（再投适用净值日）',
    `pay_date`          DATE          NOT NULL COMMENT '发放日',
    `dividend_per_unit` DECIMAL(26,8) NOT NULL COMMENT '每份额分红金额',
    `total_amount`      BIGINT        NULL COMMENT '分红总额（生成明细后回填，分）',
    `method`            TINYINT       NOT NULL COMMENT '分红方式：0-现金分红 1-红利再投',
    `status`            VARCHAR(20)   NOT NULL COMMENT '状态：DRAFT-预案 ANNOUNCED-已公告 GENERATED-明细已生成 PAID-已发放',
    `remark`            VARCHAR(200)  NULL COMMENT '备注',
    `creator`           VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`           VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`           TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_plan_no` (`plan_no`),
    KEY `idx_product` (`product_id`),
    KEY `idx_status` (`status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '分红方案';

CREATE TABLE `dividend_detail` (
    `id`              BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `plan_id`         BIGINT        NOT NULL COMMENT '方案 ID',
    `customer_id`     BIGINT        NOT NULL COMMENT '客户 ID',
    `customer_name`   VARCHAR(100)  NOT NULL COMMENT '客户名称',
    `holding_shares`  DECIMAL(26,8) NOT NULL COMMENT '登记日持仓份额',
    `dividend_amount` BIGINT        NOT NULL COMMENT '分红金额（现金=实发；再投=折算金额，分）',
    `method`          TINYINT       NULL COMMENT '该客户分红方式：0-现金分红 1-红利再投（生成明细时落定，NULL=按方案）',
    `reinvest_shares` DECIMAL(26,8) NULL COMMENT '再投新增份额（method=1）',
    `reinvest_nav`    DECIMAL(26,8) NULL COMMENT '再投适用净值（method=1）',
    `status`          VARCHAR(20)   NOT NULL DEFAULT 'PENDING' COMMENT '状态：PENDING-待发放 PAID-已发放',
    `creator`         VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`         VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`         TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_plan_customer` (`plan_id`, `customer_id`),
    KEY `idx_plan` (`plan_id`),
    KEY `idx_customer` (`customer_id`),
    KEY `idx_plan_status_id` (`plan_id`, `status`, `id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '分红明细';

-- ============================================================================
-- 十、TA 份额登记与持仓批次（4 张表）
-- ============================================================================

CREATE TABLE `ta_confirm` (
    `id`             BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `confirm_no`     VARCHAR(30)   NOT NULL COMMENT '确认编号（TA+日期+流水）',
    `order_id`       BIGINT        NULL COMMENT '关联订单 ID（再投确认关联分红明细单据）',
    `order_no`       VARCHAR(30)   NULL COMMENT '关联订单号',
    `biz_type`       TINYINT       NOT NULL COMMENT '业务类型：0-申购确认 1-赎回确认 2-红利再投确认 4-转出 5-转入 6-货币收益 7-快赎 8-红冲 9-基金清盘',
    `customer_id`    BIGINT        NOT NULL COMMENT '客户 ID',
    `customer_name`  VARCHAR(100)  NOT NULL COMMENT '客户名称',
    `product_id`     BIGINT        NOT NULL COMMENT '产品 ID',
    `product_code`   VARCHAR(10)   NOT NULL COMMENT '产品代码',
    `product_name`   VARCHAR(100)  NOT NULL COMMENT '产品名称',
    `apply_date`     DATE          NULL COMMENT '申请归属日（用于匹配当日净值）',
    `product_nav_id` BIGINT        NULL COMMENT '所用正式净值记录',
    `confirm_date`   DATE          NOT NULL COMMENT '确认日（T+N）',
    `nav`            DECIMAL(26,8) NOT NULL COMMENT '确认净值',
    `confirm_shares` DECIMAL(26,8) NOT NULL COMMENT '确认份额（赎回为减少份额）',
    `confirm_amount`   BIGINT        NOT NULL COMMENT '确认金额（分）',
    `fee`              BIGINT        NULL COMMENT '费用（分）',
    `applied_fee_rate` DECIMAL(6,4)  NULL COMMENT '实际适用费率',
    `fee_remark`       VARCHAR(120)  NULL COMMENT '费率适用说明',
    `status`           TINYINT       NOT NULL DEFAULT 0 COMMENT '状态：0-有效 1-已冲正 2-红冲单',
    `origin_confirm_no` VARCHAR(30)  NULL COMMENT '红冲对应原确认编号',
    `reverse_reason`   VARCHAR(200)  NULL COMMENT '冲正/调账原因',
    `reverse_time`     DATETIME      NULL COMMENT '冲正时间',
    `reverse_operator` VARCHAR(64)   NULL COMMENT '冲正操作人',
    `creator`        VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`        VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`        TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_confirm_no` (`confirm_no`),
    KEY `idx_order` (`order_id`),
    KEY `idx_customer_product` (`customer_id`, `product_id`),
    KEY `idx_confirm_date` (`confirm_date`),
    KEY `idx_date_deleted_cov` (`confirm_date`, `deleted`, `confirm_shares`, `confirm_amount`, `fee`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'TA 确认记录';

CREATE TABLE `share_ledger_entry` (
    `id`            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `customer_id`   BIGINT        NOT NULL COMMENT '客户 ID',
    `product_id`    BIGINT        NOT NULL COMMENT '产品 ID',
    `product_code`  VARCHAR(10)   NOT NULL COMMENT '产品代码',
    `biz_type`      TINYINT       NOT NULL COMMENT '业务类型：0-申购 1-赎回 2-分红再投 3-初始登记 4-转出 5-转入 6-货币收益 7-快赎 8-红冲 9-基金清盘',
    `confirm_no`    VARCHAR(30)   NULL COMMENT '关联确认编号',
    `biz_date`      DATE          NOT NULL COMMENT '业务发生日',
    `change_shares` DECIMAL(26,8) NOT NULL COMMENT '份额变动（正-增加 负-减少）',
    `nav`           DECIMAL(26,8) NULL COMMENT '适用净值',
    `amount`        BIGINT        NULL COMMENT '发生金额（分）',
    `after_shares`  DECIMAL(26,8) NOT NULL COMMENT '变动后份额',
    `creator`       VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`       VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`       TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_customer_product_date` (`customer_id`, `product_id`, `biz_date`),
    KEY `idx_confirm_no` (`confirm_no`),
    KEY `idx_deleted_cust_prod_shares` (`deleted`, `customer_id`, `product_id`, `change_shares`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '份额台账分录（余额由分录推导，可重算）';

CREATE TABLE `holding` (
    `id`           BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `customer_id`  BIGINT        NOT NULL COMMENT '客户 ID',
    `product_id`   BIGINT        NOT NULL COMMENT '产品 ID',
    `product_code` VARCHAR(10)   NOT NULL COMMENT '产品代码',
    `product_name` VARCHAR(100)  NOT NULL COMMENT '产品名称',
    `shares`        DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT '持仓份额',
    `frozen_shares` DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT '在途冻结份额（待确认赎回订单占用）',
    `cost_amount`   BIGINT        NOT NULL DEFAULT 0 COMMENT '持仓成本（确认金额含费，分）',
    `dividend_method` TINYINT     NOT NULL DEFAULT 0 COMMENT '默认分红方式：0-现金分红 1-红利再投',
    `nav`          DECIMAL(26,8) NULL COMMENT '最新净值',
    `market_value` BIGINT        NULL COMMENT '市值（分）',
    `profit`       BIGINT        NULL COMMENT '浮动盈亏（红涨绿跌，分）',
    `profit_rate`  DECIMAL(8,4)  NULL COMMENT '盈亏比例',
    `creator`      VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`      VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`      TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_customer_product` (`customer_id`, `product_id`),
    KEY `idx_customer` (`customer_id`),
    KEY `idx_product` (`product_id`),
    KEY `idx_product_shares_id` (`product_id`, `shares`, `id`),
    KEY `idx_deleted_cust_prod_shares` (`deleted`, `customer_id`, `product_id`, `shares`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '持仓（份额台账的汇总缓存，日终由分录重算校验）';

CREATE TABLE `holding_lot` (
    `id`               BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `customer_id`      BIGINT        NOT NULL COMMENT '客户 ID',
    `product_id`       BIGINT        NOT NULL COMMENT '产品 ID',
    `confirm_no`       VARCHAR(30)   NOT NULL COMMENT '来源确认号',
    `biz_date`         DATE          NOT NULL COMMENT '起息/确认日期（持有期起算日）',
    `initial_shares`   DECIMAL(26,8) NOT NULL COMMENT '初始登记份额',
    `remaining_shares` DECIMAL(26,8) NOT NULL COMMENT '当前剩余份额',
    `creator`          VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`          VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`          TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_cust_prod_fifo` (`customer_id`, `product_id`, `biz_date`, `id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '持仓份额批次（FIFO 先进先出持有期核算）';

-- ============================================================================
-- 十一、交易合规深化（巨额赎回 / 分红方式变更 / 货币基金结转，3 张表）
-- ============================================================================

CREATE TABLE `huge_redeem_decision` (
    `id`                     BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `product_id`             BIGINT        NOT NULL COMMENT '产品 ID',
    `product_code`           VARCHAR(10)   NOT NULL COMMENT '产品代码',
    `product_name`           VARCHAR(100)  NOT NULL COMMENT '产品名称',
    `trade_date`             DATE          NOT NULL COMMENT '交易归属日（T 日）',
    `prev_total_shares`      DECIMAL(26,8) NOT NULL COMMENT '上一日产品总份额（TA 确认基准）',
    `redeem_applied_shares`  DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT '当日赎回申请折算份额合计',
    `purchase_applied_shares` DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT '当日申购申请折算份额合计（净赎回抵减）',
    `net_redeem_shares`      DECIMAL(26,8) NOT NULL COMMENT '当日净赎回份额（赎回-申购）',
    `ratio`                  DECIMAL(8,4)  NOT NULL COMMENT '触发比例（净赎回/总份额，%）',
    `threshold`              DECIMAL(6,4)  NOT NULL COMMENT '产品巨额赎回阈值',
    `policy`                 VARCHAR(10)   NOT NULL COMMENT '处理策略：DEFER/PRORATA/CANCEL',
    `quota_shares`           DECIMAL(26,8) NOT NULL COMMENT '当日可确认赎回份额上限（阈值×总份额+申购抵减）',
    `confirm_ratio`          DECIMAL(8,6)  NULL COMMENT 'PRORATA 全局确认比例（0~1）',
    `confirmed_shares`       DECIMAL(26,8) NULL COMMENT '已确认份额合计',
    `deferred_shares`        DECIMAL(26,8) NULL COMMENT '顺延份额合计',
    `cancelled_shares`       DECIMAL(26,8) NULL COMMENT '撤销份额合计',
    `status`                 VARCHAR(16)   NOT NULL DEFAULT 'PENDING' COMMENT '状态：PENDING-待处理 PROCESSED-已处理',
    `operator`               VARCHAR(64)   NULL COMMENT '处理操作人（TA 批量确认）',
    `remark`                 VARCHAR(200)  NULL COMMENT '备注',
    `creator`                VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`                VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`            DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`            DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`                TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_prod_date` (`product_id`, `trade_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '巨额赎回决策（单日净赎回超阈值时按策略处理）';

CREATE TABLE `dividend_method_change` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `change_no`      VARCHAR(30)  NOT NULL COMMENT '变更单号（FM+yyMMdd+流水）',
    `customer_id`    BIGINT       NOT NULL COMMENT '客户 ID',
    `customer_name`  VARCHAR(100) NOT NULL COMMENT '客户名称',
    `product_id`     BIGINT       NOT NULL COMMENT '产品 ID',
    `product_code`   VARCHAR(10)  NOT NULL COMMENT '产品代码',
    `product_name`   VARCHAR(100) NOT NULL COMMENT '产品名称',
    `from_method`    TINYINT      NOT NULL COMMENT '原分红方式：0-现金 1-再投',
    `to_method`      TINYINT      NOT NULL COMMENT '目标分红方式：0-现金 1-再投',
    `effective_date` DATE         NOT NULL COMMENT '生效日（提交次日交易日生效）',
    `status`         VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT '状态：PENDING-待生效 APPLIED-已生效 CANCELLED-已撤销',
    `applied_time`   DATETIME     NULL COMMENT '生效时间',
    `remark`         VARCHAR(200) NULL COMMENT '备注',
    `client_req_id`  VARCHAR(64)  NULL COMMENT '客户端幂等键',
    `creator`        VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`        VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`        TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_change_no` (`change_no`),
    UNIQUE KEY `uk_change_client_req` (`client_req_id`),
    KEY `idx_change_cust_prod` (`customer_id`, `product_id`, `status`),
    KEY `idx_change_status_date` (`status`, `effective_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '客户分红方式变更单（现金分红 ↔ 红利再投）';

CREATE TABLE `money_fund_accrual` (
    `id`             BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `product_id`     BIGINT        NOT NULL COMMENT '产品 ID',
    `customer_id`    BIGINT        NOT NULL COMMENT '客户 ID',
    `accrual_date`   DATE          NOT NULL COMMENT '结转日（收益归属日）',
    `holding_shares` DECIMAL(26,8) NOT NULL COMMENT '结转前持仓份额',
    `profit_10k`     DECIMAL(20,8) NOT NULL COMMENT '当日万份收益（元/万份）',
    `shares_gain`    DECIMAL(26,8) NOT NULL COMMENT '结转新增份额',
    `ledger_no`      VARCHAR(30)   NULL COMMENT '关联份额台账确认号',
    `creator`        VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`        VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`        TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_prod_cust_date` (`product_id`, `customer_id`, `accrual_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '货币基金每日收益结转（万份收益→份额）';

-- ============================================================================
-- 十二、日终批处理、产品费用计提、OFD 报盘与三方对账（4 张表）
-- ============================================================================

CREATE TABLE `eod_batch_log` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `batch_no`        VARCHAR(32)  NOT NULL COMMENT '批次流水号（EO+yyMMdd+8位流水）',
    `biz_date`        DATE         NOT NULL COMMENT '业务归属日',
    `step_code`       VARCHAR(32)  NOT NULL COMMENT '步骤：NAV_SYNC/AUTO_CANCEL_UNPAID/AUTO_CONFIRM/FEE_ACCRUAL/AUTO_RECONCILE/FULL_EOD',
    `trigger_type`    VARCHAR(16)  NOT NULL DEFAULT 'CRON' COMMENT '触发方式：CRON-定时调度 MANUAL-人工触发',
    `status`          VARCHAR(16)  NOT NULL COMMENT '结果：SUCCESS/PARTIAL/FAILED',
    `processed_count` INT          NOT NULL DEFAULT 0 COMMENT '处理总数',
    `success_count`   INT          NOT NULL DEFAULT 0 COMMENT '成功数',
    `failed_count`    INT          NOT NULL DEFAULT 0 COMMENT '失败/异常数',
    `summary`         VARCHAR(500) NULL COMMENT '执行摘要与异常明细',
    `cost_ms`         BIGINT       NOT NULL DEFAULT 0 COMMENT '耗时（毫秒）',
    `operator`        VARCHAR(64)  NOT NULL DEFAULT 'system' COMMENT '执行人',
    `creator`         VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`         VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`         TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_eod_batch_no` (`batch_no`),
    KEY `idx_eod_date_step` (`biz_date`, `step_code`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '日终批处理定时调度执行日志';

CREATE TABLE `product_fee_accrual` (
    `id`                   BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `product_id`           BIGINT        NOT NULL COMMENT '产品 ID',
    `product_code`         VARCHAR(10)   NOT NULL COMMENT '产品代码',
    `product_name`         VARCHAR(100)  NOT NULL COMMENT '产品名称',
    `accrual_date`         DATE          NOT NULL COMMENT '计提归属日',
    `total_shares`         DECIMAL(26,8) NOT NULL COMMENT '计提日产品总持仓份额',
    `nav`                  DECIMAL(26,8) NOT NULL COMMENT '计提日单位净值',
    `aum_fen`              BIGINT        NOT NULL COMMENT '资产净值规模（分）',
    `management_fee_rate`  DECIMAL(6,4)  NOT NULL COMMENT '年化管理费率',
    `custodian_fee_rate`   DECIMAL(6,4)  NOT NULL COMMENT '年化托管费率',
    `management_fee_fen`   BIGINT        NOT NULL COMMENT '当日计提管理费（分）',
    `custodian_fee_fen`    BIGINT        NOT NULL COMMENT '当日计提托管费（分）',
    `total_fee_fen`        BIGINT        NOT NULL COMMENT '当日计提合计（分）',
    `status`               VARCHAR(16)   NOT NULL DEFAULT 'ACCRUED' COMMENT '状态：ACCRUED-已计提 SETTLED-已划转',
    `remark`               VARCHAR(200)  NULL COMMENT '备注',
    `creator`              VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`              VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time`          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`              TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_fee_prod_date` (`product_id`, `accrual_date`),
    KEY `idx_fee_date` (`accrual_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '产品管理费与托管费日计提台账';

CREATE TABLE `ofd_exchange_log` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `batch_no`        VARCHAR(32)  NOT NULL COMMENT '报盘批次号（OF+yyMMdd+8位流水）',
    `file_type`       VARCHAR(8)   NOT NULL COMMENT '报盘文件类型：01-申赎申请报盘 02-份额确认回盘',
    `direction`       VARCHAR(16)  NOT NULL COMMENT '方向：EXPORT-导出 IMPORT-导入',
    `file_name`       VARCHAR(120) NOT NULL COMMENT 'OFD 文件名',
    `biz_date`        DATE         NOT NULL COMMENT '归属业务日',
    `record_count`    INT          NOT NULL DEFAULT 0 COMMENT '明细条数',
    `success_count`   INT          NOT NULL DEFAULT 0 COMMENT '成功处理数',
    `failed_count`    INT          NOT NULL DEFAULT 0 COMMENT '失败/差异数',
    `status`          VARCHAR(16)  NOT NULL COMMENT '状态：SUCCESS/PARTIAL/FAILED',
    `content_preview` TEXT         NULL COMMENT 'OFD 报文摘要/错误明细',
    `operator`        VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '操作人',
    `remark`          VARCHAR(300) NULL COMMENT '备注',
    `creator`         VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`         VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`         TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_ofd_batch_no` (`batch_no`),
    KEY `idx_ofd_date` (`biz_date`, `file_type`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '中登/外接TA OFD报盘导入导出日志';

CREATE TABLE `bank_statement_reconcile` (
    `id`                   BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `batch_no`             VARCHAR(32)  NOT NULL COMMENT '对账批次号（DZ+yyMMdd+8位流水）',
    `statement_date`       DATE         NOT NULL COMMENT '银行对账单日期',
    `bank_txn_no`          VARCHAR(64)  NULL COMMENT '银行流水号',
    `direction`            TINYINT      NULL COMMENT '方向：0-入金(收款) 1-出金(付款)',
    `bank_amount`          BIGINT       NULL COMMENT '银行侧金额（分）',
    `our_account_no`       VARCHAR(40)  NULL COMMENT '本方账号（产品募集户/专户）',
    `counter_account_no`   VARCHAR(40)  NULL COMMENT '对方账号',
    `counter_account_name` VARCHAR(100) NULL COMMENT '对方户名',
    `txn_time`             DATETIME     NULL COMMENT '银行发生时间',
    `summary`              VARCHAR(200) NULL COMMENT '银行摘要/附言（可含订单号/单据号）',
    `bill_id`              BIGINT       NULL COMMENT '匹配清算单据 ID',
    `bill_no`              VARCHAR(30)  NULL COMMENT '匹配清算单据号',
    `bill_amount`          BIGINT       NULL COMMENT '系统单据金额（分）',
    `bank_txn_id`          BIGINT       NULL COMMENT '关联系统 bank_transaction.id',
    `match_status`         VARCHAR(20)  NOT NULL COMMENT '勾兑状态：MATCHED/AMOUNT_MISMATCH/BANK_ONLY/SYS_ONLY',
    `resolved`             TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已平账处理：0-否 1-是',
    `resolve_remark`       VARCHAR(300) NULL COMMENT '人工平账/核销备注',
    `resolve_operator`     VARCHAR(64)  NULL COMMENT '核销操作人',
    `resolve_time`         DATETIME     NULL COMMENT '核销时间',
    `replay_key`             CHAR(64)     NULL COMMENT '对账来源幂等摘要',
    `matched_replay_bill_id` BIGINT GENERATED ALWAYS AS (CASE WHEN `replay_key` IS NOT NULL AND `match_status` = 'MATCHED' THEN `bill_id` END) VIRTUAL,
    `creator`              VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`              VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`              TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_reconcile_date_status` (`statement_date`, `match_status`),
    KEY `idx_reconcile_batch` (`batch_no`),
    KEY `idx_reconcile_bill` (`bill_id`),
    UNIQUE KEY `uk_reconcile_replay` (`replay_key`),
    UNIQUE KEY `uk_reconcile_matched_bill` (`matched_replay_bill_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '三方银行对账单导入与自动勾兑明细';

-- ============================================================================
-- 十三、多银行资金网关与银行卡四要素实名认证（3 张表）
-- ============================================================================

CREATE TABLE `bank_gateway_channel` (
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `channel_code`  VARCHAR(32)  NOT NULL COMMENT '通道编码（唯一）',
    `channel_name`  VARCHAR(80)  NOT NULL COMMENT '通道名称',
    `provider_type` VARCHAR(24)  NOT NULL COMMENT '适配器类型：MOCK / OFFLINE_FLOW / HTTP_REST',
    `bank_code`     VARCHAR(20)  NULL COMMENT '适配银行编码（如 CMB/ICBC/ALIPAY，为空表示通用）',
    `support_biz`   VARCHAR(120) NOT NULL DEFAULT 'ALL' COMMENT '支持业务：ALL/WITHHOLD/PAYOUT/RECHARGE/WITHDRAW/VERIFY4',
    `async_mode`    TINYINT      NOT NULL DEFAULT 1 COMMENT '是否二阶段异步：0-同步即时 1-异步PROCESSING',
    `endpoint_url`  VARCHAR(255) NULL COMMENT '外部网关基地址（可留空由配置文件注入）',
    `merchant_id`   VARCHAR(64)  NULL COMMENT '商户号/企业客户号',
    `sign_type`     VARCHAR(20)  NOT NULL DEFAULT 'HMAC_SHA256' COMMENT '签名方式：NONE/HMAC_SHA256/RSA2',
    `priority`      INT          NOT NULL DEFAULT 100 COMMENT '路由优先级（数字越小越优先）',
    `statement_path` VARCHAR(120) NOT NULL DEFAULT '/statements' COMMENT '对账单拉取相对路径',
    `enabled`       TINYINT      NOT NULL DEFAULT 1 COMMENT '是否启用：0-停用 1-启用',
    `remark`        VARCHAR(255) NULL COMMENT '说明',
    `creator`       VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`       VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`       TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_gw_channel_code` (`channel_code`),
    KEY `idx_gw_channel_priority` (`enabled`, `priority`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '多银行资金网关通道配置';

CREATE TABLE `bank_gateway_txn` (
    `id`               BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `gateway_txn_no`   VARCHAR(32)  NOT NULL COMMENT '网关流水号（GW+yyMMdd+8位流水）',
    `client_req_id`    VARCHAR(64)  NULL COMMENT '幂等请求号',
    `biz_type`         VARCHAR(24)  NOT NULL COMMENT '业务类型：BILL_PAYOUT/BILL_WITHHOLD/CUSTOMER_RECHARGE/CUSTOMER_WITHDRAW',
    `ref_id`           BIGINT       NULL COMMENT '关联业务主键（bill_id 或 fund_account_id）',
    `ref_no`           VARCHAR(40)  NULL COMMENT '关联业务单号（bill_no 或 account_no）',
    `customer_id`      BIGINT       NOT NULL COMMENT '客户 ID',
    `customer_name`    VARCHAR(100) NULL COMMENT '客户名称',
    `fund_account_id`  BIGINT       NULL COMMENT '客户资金账户 ID',
    `channel_code`     VARCHAR(32)  NOT NULL COMMENT '网关通道编码',
    `provider_txn_no`  VARCHAR(80)  NULL COMMENT '银行/三方通道返回流水号',
    `amount`           BIGINT       NOT NULL COMMENT '金额（分）',
    `bank_name`        VARCHAR(50)  NULL COMMENT '客户开户行',
    `bank_account_no`  VARCHAR(40)  NULL COMMENT '客户银行账号',
    `our_account_no`   VARCHAR(40)  NULL COMMENT '本方银行账号',
    `status`           VARCHAR(20)  NOT NULL COMMENT '状态：PROCESSING/SUCCESS/BOUNCED/FAILED',
    `fail_reason`      VARCHAR(300) NULL COMMENT '失败或退票原因',
    `request_payload`  TEXT         NULL COMMENT '请求报文摘要',
    `callback_payload` TEXT         NULL COMMENT '异步回调或查证报文摘要',
    `notify_count`     INT          NOT NULL DEFAULT 0 COMMENT '收到异步回调次数',
    `submitted_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '受理提交时间',
    `settled_time`     DATETIME     NULL COMMENT '终态确认/退票时间',
    `remark`           VARCHAR(255) NULL COMMENT '备注',
    `creator`          VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`          VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`          TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_gw_txn_no` (`gateway_txn_no`),
    UNIQUE KEY `uk_gw_client_req` (`client_req_id`),
    KEY `idx_gw_ref` (`biz_type`, `ref_id`),
    KEY `idx_gw_status` (`status`, `channel_code`),
    KEY `idx_gw_provider_txn` (`provider_txn_no`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '资金网关交易流水与异步回调台账';

CREATE TABLE `bank_card_verify_log` (
    `id`                  BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `verify_no`           VARCHAR(32)  NOT NULL COMMENT '认证流水号（YZ+yyMMdd+8位流水）',
    `customer_id`         BIGINT       NOT NULL COMMENT '客户 ID',
    `fund_account_id`     BIGINT       NOT NULL COMMENT '资金账户 ID',
    `channel_code`        VARCHAR(32)  NOT NULL COMMENT '认证通道编码',
    `account_name`        VARCHAR(100) NOT NULL COMMENT '持卡人户名',
    `id_no_masked`        VARCHAR(32)  NOT NULL COMMENT '脱敏证件号',
    `bank_account_masked` VARCHAR(40)  NOT NULL COMMENT '脱敏银行卡号',
    `mobile_masked`       VARCHAR(20)  NOT NULL COMMENT '脱敏手机号',
    `status`              TINYINT      NOT NULL COMMENT '认证结果：1-通过 2-未通过',
    `fail_reason`         VARCHAR(200) NULL COMMENT '失败原因',
    `provider_trace_no`   VARCHAR(80)  NULL COMMENT '通道认证追踪号',
    `verify_time`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '认证时间',
    `creator`             VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`             VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`             TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_verify_no` (`verify_no`),
    KEY `idx_verify_account` (`fund_account_id`, `verify_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '银行卡四要素实名认证记录';

CREATE TABLE `approval_policy` (
    `id`                  BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `action_type`         VARCHAR(64)  NOT NULL COMMENT '动作类型编码',
    `action_name`         VARCHAR(128) NOT NULL COMMENT '动作名称',
    `dual_control`        TINYINT      NOT NULL DEFAULT 1 COMMENT '是否启用双人复核：1-是 0-否',
    `strict_direct_block` TINYINT      NOT NULL DEFAULT 0 COMMENT '是否严禁无复核直连：1-严禁直连 0-按门槛或模式控制',
    `amount_threshold`    BIGINT       NOT NULL DEFAULT 0 COMMENT '金额阈值（分，0 表示不限金额均需复核）',
    `remark`              VARCHAR(500) NULL COMMENT '备注',
    `create_time`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`             VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`             VARCHAR(64)  NOT NULL DEFAULT '',
    `deleted`             TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_approval_policy_action` (`action_type`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '高风险操作双人复核策略表';

CREATE TABLE `approval_request` (
    `id`               BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `request_no`       VARCHAR(32)   NOT NULL COMMENT '复核工单号（SP+yyMMdd+6位流水）',
    `action_type`      VARCHAR(64)   NOT NULL COMMENT '动作类型编码',
    `biz_key`          VARCHAR(128)  NOT NULL COMMENT '业务对象唯一键',
    `biz_title`        VARCHAR(256)  NOT NULL COMMENT '业务摘要',
    `org_code`         VARCHAR(32)   NOT NULL DEFAULT 'HQ' COMMENT '所属机构编码',
    `product_type`     INT           NULL COMMENT '关联产品类型',
    `amount_fen`       BIGINT        NOT NULL DEFAULT 0 COMMENT '涉及金额（分）',
    `reason`           VARCHAR(500)  NOT NULL COMMENT '经办人提交原因',
    `payload_json`     LONGTEXT      NOT NULL COMMENT '执行载荷 JSON',
    `before_value`     LONGTEXT      NULL COMMENT '提交前快照 JSON',
    `after_value`      LONGTEXT      NULL COMMENT '复核执行后快照 JSON',
    `status`           VARCHAR(24)   NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/APPROVED/REJECTED/CANCELLED/FAILED',
    `maker_user_id`    BIGINT        NOT NULL COMMENT '经办人用户 ID',
    `maker_username`   VARCHAR(64)   NOT NULL COMMENT '经办人账号',
    `checker_user_id`  BIGINT        NULL COMMENT '复核人用户 ID（必须 != maker_user_id）',
    `checker_username` VARCHAR(64)   NULL COMMENT '复核人账号',
    `checker_comment`  VARCHAR(500)  NULL COMMENT '复核意见',
    `checked_time`     DATETIME      NULL COMMENT '复核时间',
    `exec_result`      VARCHAR(1000) NULL COMMENT '执行结果摘要',
    `create_time`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`          VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`          VARCHAR(64)   NOT NULL DEFAULT '',
    `deleted`          TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_approval_request_no` (`request_no`),
    KEY `idx_approval_status_type` (`status`, `action_type`),
    KEY `idx_approval_biz` (`action_type`, `biz_key`),
    KEY `idx_approval_org` (`org_code`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '高风险操作双人复核工单表';

CREATE TABLE `product_nav_correction` (
    `id`                     BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `correction_no`          VARCHAR(32)   NOT NULL COMMENT '更正流水号（NC+yyMMdd+6位流水）',
    `product_id`             BIGINT        NOT NULL COMMENT '产品 ID',
    `product_code`           VARCHAR(32)   NOT NULL COMMENT '产品代码',
    `product_name`           VARCHAR(128)  NOT NULL COMMENT '产品名称',
    `nav_date`               DATE          NOT NULL COMMENT '净值归属日期',
    `product_nav_id`         BIGINT        NOT NULL COMMENT 'product_nav 主键 ID',
    `old_nav`                DECIMAL(26,8) NOT NULL COMMENT '更正前单位净值',
    `new_nav`                DECIMAL(26,8) NOT NULL COMMENT '更正后单位净值',
    `old_acc_nav`            DECIMAL(26,8) NULL COMMENT '更正前累计净值',
    `new_acc_nav`            DECIMAL(26,8) NULL COMMENT '更正后累计净值',
    `old_version`            INT           NOT NULL COMMENT '更正前版本号',
    `new_version`            INT           NOT NULL COMMENT '更正后版本号',
    `reason`                 VARCHAR(500)  NOT NULL COMMENT '更正原因',
    `approval_request_id`    BIGINT        NULL COMMENT '关联双人复核工单 ID',
    `affected_order_count`   INT           NOT NULL DEFAULT 0 COMMENT '受影响已确认订单数',
    `total_share_delta`      DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT '份额净变动合计',
    `total_payout_delta_fen` BIGINT        NOT NULL DEFAULT 0 COMMENT '现金差额合计（分，正需补款负需回扣）',
    `detail_json`            LONGTEXT      NULL COMMENT '逐笔重算明细 JSON',
    `maker_username`         VARCHAR(64)   NOT NULL DEFAULT '' COMMENT '提交人',
    `checker_username`       VARCHAR(64)   NOT NULL DEFAULT '' COMMENT '复核人',
    `create_time`            DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`            DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`                VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`                VARCHAR(64)   NOT NULL DEFAULT '',
    `deleted`                TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_nav_correction_no` (`correction_no`),
    KEY `idx_nav_correction_product_date` (`product_id`, `nav_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '正式净值更正与差额重算台账表';

CREATE TABLE `holding_daily_snapshot` (
    `id`                BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `snapshot_date`     DATE          NOT NULL COMMENT '快照归属交易日',
    `customer_id`       BIGINT        NOT NULL COMMENT '客户 ID',
    `customer_name`     VARCHAR(100)  NOT NULL COMMENT '客户名称',
    `product_id`        BIGINT        NOT NULL COMMENT '产品 ID',
    `product_code`      VARCHAR(32)   NOT NULL COMMENT '产品代码',
    `product_name`      VARCHAR(128)  NOT NULL COMMENT '产品名称',
    `org_code`          VARCHAR(32)   NOT NULL DEFAULT 'HQ' COMMENT '归属机构编码',
    `shares`            DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT '总持有份额',
    `frozen_shares`     DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT '冻结份额',
    `available_shares`  DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT '可用份额',
    `cost_amount`       BIGINT        NOT NULL DEFAULT 0 COMMENT '持仓成本(分)',
    `nav`               DECIMAL(26,8) NOT NULL DEFAULT 1.00000000 COMMENT '快照日适用单位净值',
    `market_value`      BIGINT        NOT NULL DEFAULT 0 COMMENT '快照市值(分)',
    `unrealized_profit` BIGINT        NOT NULL DEFAULT 0 COMMENT '浮动盈亏(分)',
    `profit_rate`       DECIMAL(10,2) NOT NULL DEFAULT 0.00 COMMENT '浮动盈亏比例(%)',
    `dividend_method`   TINYINT       NOT NULL DEFAULT 0 COMMENT '分红方式：0-现金分红 1-红利再投',
    `create_time`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`           VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`           VARCHAR(64)   NOT NULL DEFAULT '',
    `deleted`           TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_snap_date_cust_prod` (`snapshot_date`, `customer_id`, `product_id`),
    KEY `idx_snap_date_org` (`snapshot_date`, `org_code`),
    KEY `idx_snap_cust_date` (`customer_id`, `snapshot_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '每日日终持仓快照表';

CREATE TABLE `sys_realtime_event` (
    `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键（兼游标 ID）',
    `event_no`     VARCHAR(32)  NOT NULL COMMENT '事件流水号（EV+yyMMdd+8位流水）',
    `topic`        VARCHAR(24)  NOT NULL COMMENT '主题：TRADE/SETTLE/TA/APPROVAL/RISK/ALERT',
    `event_type`   VARCHAR(48)  NOT NULL COMMENT '事件子类型',
    `severity`     VARCHAR(16)  NOT NULL DEFAULT 'INFO' COMMENT '级别：INFO/WARN/CRITICAL',
    `biz_no`       VARCHAR(64)  NULL COMMENT '关联业务单号',
    `org_code`     VARCHAR(32)  NOT NULL DEFAULT 'HQ' COMMENT '归属机构编码',
    `title`        VARCHAR(200) NOT NULL COMMENT '事件标题',
    `detail`       VARCHAR(600) NULL COMMENT '事件摘要',
    `target_path`  VARCHAR(120) NULL COMMENT '前端跳转路径',
    `payload_json` TEXT         NULL COMMENT '附加结构化载荷',
    `create_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_rt_event_no` (`event_no`),
    KEY `idx_rt_topic_id` (`topic`, `id`),
    KEY `idx_rt_org_id` (`org_code`, `id`),
    KEY `idx_rt_time` (`create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '实时事件推送与游标补拉流水表';

CREATE TABLE `risk_rule_version` (
    `id`                     BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `rule_code`              VARCHAR(32)  NOT NULL COMMENT '规则组编码',
    `rule_name`              VARCHAR(128) NOT NULL COMMENT '规则名称',
    `version_no`             INT          NOT NULL COMMENT '版本号（同规则组递增）',
    `status`                 VARCHAR(16)  NOT NULL DEFAULT 'DRAFT' COMMENT '状态：DRAFT/ACTIVE/RETIRED',
    `single_order_limit_fen` BIGINT       NULL COMMENT '全局单笔申购金额上限（分，空不限制）',
    `daily_cust_limit_fen`   BIGINT       NULL COMMENT '全局单客户单日累计申购上限（分，空不限制）',
    `default_cooling_hours`  INT          NOT NULL DEFAULT 24 COMMENT '适当性越级默认冷静期（小时）',
    `forbid_cross_risk`      TINYINT      NOT NULL DEFAULT 0 COMMENT '全局禁止跨风险等级申购：0-按产品配置 1-全局禁止',
    `blacklist_block_mode`   VARCHAR(24)  NOT NULL DEFAULT 'PURCHASE_ONLY' COMMENT '黑名单拦截模式：PURCHASE_ONLY/ALL',
    `large_redeem_alert_fen` BIGINT       NOT NULL DEFAULT 50000000 COMMENT '大额赎回盘中告警阈值（分）',
    `effective_from`         DATETIME     NULL COMMENT '生效时间',
    `published_by`           VARCHAR(64)  NULL COMMENT '发布人',
    `published_time`         DATETIME     NULL COMMENT '发布时间',
    `remark`                 VARCHAR(300) NULL COMMENT '版本说明',
    `org_code`               VARCHAR(32)  NOT NULL DEFAULT 'HQ',
    `create_time`            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`                VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`                VARCHAR(64)  NOT NULL DEFAULT '',
    `deleted`                TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_risk_rule_ver` (`rule_code`, `version_no`),
    KEY `idx_risk_rule_status` (`rule_code`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '可运营风控规则版本表';

CREATE TABLE `risk_blacklist` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `blacklist_no`   VARCHAR(32)  NOT NULL COMMENT '黑名单编号（BL+yyMMdd+6位流水）',
    `target_type`    VARCHAR(24)  NOT NULL COMMENT '拦截维度：CUSTOMER_ID/CERT_NO/BANK_ACCOUNT/MOBILE',
    `target_value`   VARCHAR(128) NOT NULL COMMENT '命中目标值',
    `target_name`    VARCHAR(128) NULL COMMENT '主体名称说明',
    `risk_level`     VARCHAR(16)  NOT NULL DEFAULT 'HIGH' COMMENT '风险等级：HIGH/CRITICAL',
    `source`         VARCHAR(32)  NOT NULL DEFAULT 'MANUAL' COMMENT '来源：MANUAL/AML/SANCTION/FRAUD',
    `reason`         VARCHAR(400) NOT NULL COMMENT '列入原因',
    `status`         TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1-生效拦截 0-已解除',
    `expire_time`    DATETIME     NULL COMMENT '自动失效时间（空表示永久）',
    `org_code`       VARCHAR(32)  NOT NULL DEFAULT 'HQ',
    `released_by`    VARCHAR(64)  NULL COMMENT '解除人',
    `released_time`  DATETIME     NULL COMMENT '解除时间',
    `release_remark` VARCHAR(300) NULL COMMENT '解除备注',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`        VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`        VARCHAR(64)  NOT NULL DEFAULT '',
    `deleted`        TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_blacklist_no` (`blacklist_no`),
    KEY `idx_bl_lookup` (`target_type`, `target_value`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '交易风控与反洗钱黑名单表';

CREATE TABLE `trade_risk_evidence` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `evidence_no`     VARCHAR(32)  NOT NULL COMMENT '证据编号（ER+yyMMdd+8位流水）',
    `order_id`        BIGINT       NULL COMMENT '关联订单 ID（拦截未落单时为空）',
    `order_no`        VARCHAR(32)  NULL COMMENT '关联订单号',
    `biz_type`        TINYINT      NOT NULL COMMENT '业务类型：0-申购 1-赎回 2-转换 3-定投',
    `customer_id`     BIGINT       NOT NULL COMMENT '客户 ID',
    `customer_name`   VARCHAR(100) NULL COMMENT '客户名称',
    `product_id`      BIGINT       NOT NULL COMMENT '产品 ID',
    `product_code`    VARCHAR(32)  NULL COMMENT '产品代码',
    `rule_version_id` BIGINT       NULL COMMENT '生效风控规则版本 ID',
    `rule_version_no` INT          NULL COMMENT '生效风控规则版本号',
    `decision`        VARCHAR(16)  NOT NULL COMMENT '裁决：PASS/WARN/BLOCK',
    `blacklist_hit`   TINYINT      NOT NULL DEFAULT 0 COMMENT '是否命中黑名单：0-否 1-是',
    `hit_reason`      VARCHAR(400) NULL COMMENT '命中或拦截说明',
    `evidence_json`   LONGTEXT     NOT NULL COMMENT '完整风控证据快照 JSON',
    `evidence_sha256` VARCHAR(64)  NOT NULL COMMENT '证据 JSON SHA-256 摘要',
    `trace_id`        VARCHAR(64)  NULL COMMENT '链路 TraceId',
    `org_code`        VARCHAR(32)  NOT NULL DEFAULT 'HQ',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `creator`         VARCHAR(64)  NOT NULL DEFAULT '',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_risk_ev_no` (`evidence_no`),
    KEY `idx_risk_ev_order` (`order_id`),
    KEY `idx_risk_ev_cust` (`customer_id`, `create_time`),
    KEY `idx_risk_ev_decision` (`decision`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '交易风控决策不可篡改证据留存表';

CREATE TABLE `alert_rule` (
    `id`               BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `rule_code`        VARCHAR(40)  NOT NULL COMMENT '告警规则编码',
    `rule_name`        VARCHAR(128) NOT NULL COMMENT '告警规则名称',
    `category`         VARCHAR(32)  NOT NULL COMMENT '分类：GATEWAY_STUCK/GATEWAY_FAIL/RECONCILE_DIFF/NAV_MISSING/APPROVAL_BACKLOG/RISK_BLOCK',
    `severity`         VARCHAR(16)  NOT NULL DEFAULT 'WARN' COMMENT '级别：WARN/CRITICAL',
    `threshold_val`    BIGINT       NOT NULL DEFAULT 1 COMMENT '触发阈值',
    `cooldown_minutes` INT          NOT NULL DEFAULT 15 COMMENT '静默冷却分钟数',
    `webhook_url`      VARCHAR(300) NULL COMMENT 'Webhook 推送地址（可选）',
    `notify_station`   TINYINT      NOT NULL DEFAULT 1 COMMENT '是否站内通知并推送 SSE',
    `enabled`          TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1-启用 0-停用',
    `remark`           VARCHAR(300) NULL,
    `create_time`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`          VARCHAR(64)  NOT NULL DEFAULT 'system',
    `updater`          VARCHAR(64)  NOT NULL DEFAULT 'system',
    `deleted`          TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_alert_rule_code` (`rule_code`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '盘中异常与风控告警规则表';

CREATE TABLE `alert_record` (
    `id`               BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `alert_no`         VARCHAR(32)  NOT NULL COMMENT '告警编号（AL+yyMMdd+8位流水）',
    `rule_code`        VARCHAR(40)  NOT NULL COMMENT '规则编码',
    `category`         VARCHAR(32)  NOT NULL COMMENT '告警分类',
    `severity`         VARCHAR(16)  NOT NULL DEFAULT 'WARN' COMMENT 'WARN/CRITICAL',
    `biz_key`          VARCHAR(128) NOT NULL COMMENT '去重业务键',
    `org_code`         VARCHAR(32)  NOT NULL DEFAULT 'HQ',
    `title`            VARCHAR(200) NOT NULL COMMENT '告警标题',
    `content`          VARCHAR(600) NOT NULL COMMENT '告警详情',
    `payload_json`     TEXT         NULL COMMENT '上下文载荷',
    `status`           VARCHAR(16)  NOT NULL DEFAULT 'OPEN' COMMENT '状态：OPEN/ACKED/RESOLVED',
    `ack_by`           VARCHAR(64)  NULL,
    `ack_time`         DATETIME     NULL,
    `resolve_by`       VARCHAR(64)  NULL,
    `resolve_time`     DATETIME     NULL,
    `resolve_remark`   VARCHAR(300) NULL,
    `notify_status`    VARCHAR(24)  NOT NULL DEFAULT 'STATION_ONLY' COMMENT 'STATION_ONLY/WEBHOOK_OK/WEBHOOK_FAIL',
    `notify_error`     VARCHAR(300) NULL,
    `last_notify_time` DATETIME     NULL,
    `create_time`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `creator`          VARCHAR(64)  NOT NULL DEFAULT 'system',
    `updater`          VARCHAR(64)  NOT NULL DEFAULT 'system',
    `deleted`          TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_alert_no` (`alert_no`),
    KEY `idx_alert_dedup` (`rule_code`, `biz_key`, `status`),
    KEY `idx_alert_status_org` (`status`, `org_code`, `id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '告警通知与处置记录表';

CREATE TABLE `export_record` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `export_no`   VARCHAR(32)  NOT NULL COMMENT '导出批次号（EX+yyMMdd+8位流水）',
    `export_type` VARCHAR(32)  NOT NULL COMMENT '类型：RECONCILE_STATEMENT/TRADE_ORDER_LEDGER/TRADE_VOUCHER/HOLDING_STATEMENT/RISK_EVIDENCE',
    `file_name`   VARCHAR(180) NOT NULL COMMENT '文件名',
    `format`      VARCHAR(16)  NOT NULL DEFAULT 'CSV' COMMENT '格式：CSV/HTML',
    `params_json` TEXT         NULL COMMENT '导出查询参数快照 JSON',
    `row_count`   INT          NOT NULL DEFAULT 0 COMMENT '记录行数',
    `file_sha256` VARCHAR(64)  NOT NULL COMMENT '导出文件 SHA-256 校验摘要',
    `org_code`    VARCHAR(32)  NOT NULL DEFAULT 'HQ',
    `operator`    VARCHAR(64)  NOT NULL COMMENT '操作人',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_export_no` (`export_no`),
    KEY `idx_export_type_time` (`export_type`, `create_time`),
    KEY `idx_export_org` (`org_code`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '对账单与交易凭证导出审计台账表';
