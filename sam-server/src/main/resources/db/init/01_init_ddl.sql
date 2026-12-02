-- ============================================================================
-- SAM（Smart Asset Manage / 汇盈通）金融机构基金运营系统 —— 上线初始化 DDL 脚本
--
-- 说明：
--   1. 由基础表结构及全部演化整理而成，已包含最终表结构、字段调整与全部索引（共 26 张表）。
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
    `status`      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-启用 1-停用',
    `creator`     VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '创建者',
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
    `result_code` INT         NULL COMMENT '结果码',
    `ip`          VARCHAR(50) NULL COMMENT '来源 IP',
    `duration_ms` INT         NULL COMMENT '耗时(ms)',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_create_time` (`create_time`)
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
-- 五、客户与资金账户（2 张表）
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
    `risk_level`  VARCHAR(5)   NOT NULL DEFAULT 'R2' COMMENT '风险等级：R1-R5',
    `status`      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-正常 1-冻结',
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
    `status`            TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-正常 1-冻结',
    `creator`           VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`           VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`           TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_account_no` (`account_no`),
    KEY `idx_customer_id` (`customer_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '客户资金账户';

-- ============================================================================
-- 六、基金产品与净值（2 张表）
-- ============================================================================

CREATE TABLE `product` (
    `id`                        BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `product_code`              VARCHAR(10)   NOT NULL COMMENT '产品代码（6 位）',
    `name`                      VARCHAR(100)  NOT NULL COMMENT '产品全称',
    `short_name`                VARCHAR(50)   NULL COMMENT '简称',
    `type`                      TINYINT       NOT NULL DEFAULT 0 COMMENT '类型：0-股票型 1-债券型 2-混合型 3-货币型 4-指数型 5-QDII',
    `risk_level`                VARCHAR(5)    NOT NULL DEFAULT 'R2' COMMENT '风险等级：R1-R5',
    `nav`                       DECIMAL(26,8) NOT NULL DEFAULT 1.00000000 COMMENT '最新单位净值',
    `nav_acc`                   DECIMAL(26,8) NOT NULL DEFAULT 1.00000000 COMMENT '累计净值',
    `nav_date`                  DATE          NULL COMMENT '净值日期',
    `scale`                     BIGINT        NOT NULL DEFAULT 0 COMMENT '产品规模（分）',
    `manager`                   VARCHAR(50)   NULL COMMENT '基金经理',
    `custodian`                 VARCHAR(50)   NULL COMMENT '托管人',
    `fee_purchase`              DECIMAL(6,4)  NOT NULL DEFAULT 0.0000 COMMENT '申购费率（如 0.0150 = 1.5%）',
    `fee_redeem`                DECIMAL(6,4)  NOT NULL DEFAULT 0.0000 COMMENT '赎回费率',
    `fee_management`            DECIMAL(6,4)  NOT NULL DEFAULT 0.0000 COMMENT '管理费率',
    `est_date`                  DATE          NULL COMMENT '成立日期',
    `status`                    TINYINT       NOT NULL DEFAULT 0 COMMENT '状态：0-正常 1-暂停申购 2-清算中',
    `remark`                    VARCHAR(200)  NULL COMMENT '备注',
    `raise_bank_name`           VARCHAR(50)   NULL COMMENT '募集账户开户行（缴款入金）',
    `raise_bank_account_no`     VARCHAR(40)   NULL COMMENT '募集账户账号',
    `raise_bank_account_name`   VARCHAR(100)  NULL COMMENT '募集账户户名',
    `raise_bank_no`             VARCHAR(12)   NULL COMMENT '募集账户联行号',
    `product_bank_name`         VARCHAR(50)   NULL COMMENT '产品专户开户行（返款出金）',
    `product_bank_account_no`   VARCHAR(40)   NULL COMMENT '产品专户账号',
    `product_bank_account_name` VARCHAR(100)  NULL COMMENT '产品专户户名',
    `product_bank_no`           VARCHAR(12)   NULL COMMENT '产品专户联行号',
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
    `creator`     VARCHAR(64)   NOT NULL DEFAULT '',
    `updater`     VARCHAR(64)   NOT NULL DEFAULT '',
    `create_time` DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`     TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_product_date` (`product_id`, `nav_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '产品净值历史';

-- ============================================================================
-- 七、交易订单与流转日志（2 张表）
-- ============================================================================

CREATE TABLE `trade_order` (
    `id`            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `order_no`      VARCHAR(30)   NOT NULL COMMENT '订单号（如 SG2026111500001）',
    `biz_type`      TINYINT       NOT NULL COMMENT '业务类型：0-申购 1-赎回',
    `customer_id`   BIGINT        NOT NULL COMMENT '客户 ID',
    `customer_name` VARCHAR(100)  NOT NULL COMMENT '客户名称（冗余展示）',
    `product_id`    BIGINT        NOT NULL COMMENT '产品 ID',
    `product_code`  VARCHAR(10)   NOT NULL COMMENT '产品代码（冗余）',
    `product_name`  VARCHAR(100)  NOT NULL COMMENT '产品名称（冗余展示）',
    `apply_date`    DATE          NOT NULL COMMENT '申请日（T 日）',
    `confirm_date`  DATE          NULL COMMENT '预计确认日（T+N）',
    `amount`        BIGINT        NOT NULL COMMENT '申购/赎回金额（分）',
    `shares`        DECIMAL(26,8) NULL COMMENT '份额（确认后回填；赎回为申请份额）',
    `nav`           DECIMAL(26,8) NULL COMMENT '适用净值（确认日回填）',
    `fee`           BIGINT        NULL COMMENT '费用（确认时计算，分）',
    `status`        VARCHAR(20)   NOT NULL COMMENT '状态：SUBMIT-待缴款 PAID-已缴款 CONFIRMED-已确认 REGISTERED-已登记 COMPLETED-已完成 CANCELLED-已撤单',
    `cancel_reason` VARCHAR(200)  NULL COMMENT '撤单原因',
    `remark`        VARCHAR(200)  NULL COMMENT '备注',
    `client_req_id` VARCHAR(64)   NULL COMMENT '客户端幂等键（防重复下单）',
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

-- ============================================================================
-- 八、资金清算与银行流水（2 张表）
-- ============================================================================

CREATE TABLE `settlement_bill` (
    `id`                   BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `bill_no`              VARCHAR(30)  NOT NULL COMMENT '单据号（JK-缴款 / FK-返款）',
    `biz_type`             TINYINT      NOT NULL COMMENT '类型：0-缴款单 1-返款单',
    `source_type`          TINYINT      NOT NULL DEFAULT 0 COMMENT '来源：0-交易订单 1-分红发放',
    `order_id`             BIGINT       NULL COMMENT '关联订单 ID',
    `order_no`             VARCHAR(30)  NULL COMMENT '关联订单号',
    `dividend_detail_id`   BIGINT       NULL COMMENT '关联分红明细 ID（source_type=1）',
    `customer_id`          BIGINT       NOT NULL COMMENT '客户 ID',
    `customer_name`        VARCHAR(100) NOT NULL COMMENT '客户名称',
    `amount`               BIGINT       NOT NULL COMMENT '金额（分）',
    `bank_name`            VARCHAR(50)  NULL COMMENT '开户行',
    `bank_account_no`      VARCHAR(40)  NULL COMMENT '银行账号',
    `channel_bank_name`    VARCHAR(50)  NULL COMMENT '产品侧开户行（缴款=募集户/返款=专户）',
    `channel_account_no`   VARCHAR(40)  NULL COMMENT '产品侧账户账号（流水匹配键）',
    `channel_account_name` VARCHAR(100) NULL COMMENT '产品侧账户户名',
    `status`               VARCHAR(20)  NOT NULL COMMENT '状态：PENDING-待确认 ARRIVED-已到账 TRANSFERRED-已划出 COMPLETED-已完成 CANCELLED-已作废',
    `channel_name`         VARCHAR(30)  NULL COMMENT '划款通道名称',
    `channel_txn_no`       VARCHAR(60)  NULL COMMENT '通道流水号',
    `confirm_time`         DATETIME     NULL COMMENT '确认时间（到账/划出）',
    `remark`               VARCHAR(200) NULL COMMENT '备注',
    `creator`              VARCHAR(64)  NOT NULL DEFAULT '',
    `updater`              VARCHAR(64)  NOT NULL DEFAULT '',
    `create_time`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`              TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_bill_no` (`bill_no`),
    UNIQUE KEY `uk_order_biz` (`order_id`, `biz_type`),
    UNIQUE KEY `uk_div_detail` (`dividend_detail_id`),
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
-- 十、TA 份额登记与持仓（3 张表）
-- ============================================================================

CREATE TABLE `ta_confirm` (
    `id`             BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `confirm_no`     VARCHAR(30)   NOT NULL COMMENT '确认编号（TA+日期+流水）',
    `order_id`       BIGINT        NULL COMMENT '关联订单 ID（再投确认关联分红明细单据）',
    `order_no`       VARCHAR(30)   NULL COMMENT '关联订单号',
    `biz_type`       TINYINT       NOT NULL COMMENT '业务类型：0-申购确认 1-赎回确认 2-红利再投确认',
    `customer_id`    BIGINT        NOT NULL COMMENT '客户 ID',
    `customer_name`  VARCHAR(100)  NOT NULL COMMENT '客户名称',
    `product_id`     BIGINT        NOT NULL COMMENT '产品 ID',
    `product_code`   VARCHAR(10)   NOT NULL COMMENT '产品代码',
    `product_name`   VARCHAR(100)  NOT NULL COMMENT '产品名称',
    `confirm_date`   DATE          NOT NULL COMMENT '确认日（T+N）',
    `nav`            DECIMAL(26,8) NOT NULL COMMENT '确认净值',
    `confirm_shares` DECIMAL(26,8) NOT NULL COMMENT '确认份额（赎回为减少份额）',
    `confirm_amount` BIGINT        NOT NULL COMMENT '确认金额（分）',
    `fee`            BIGINT        NULL COMMENT '费用（分）',
    `status`         TINYINT       NOT NULL DEFAULT 0 COMMENT '状态：0-有效 1-已撤销',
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
    `biz_type`      TINYINT       NOT NULL COMMENT '业务类型：0-申购 1-赎回 2-分红再投 3-初始登记',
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
    `shares`       DECIMAL(26,8) NOT NULL DEFAULT 0.00000000 COMMENT '持仓份额',
    `cost_amount`  BIGINT        NOT NULL DEFAULT 0 COMMENT '持仓成本（确认金额含费，分）',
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
