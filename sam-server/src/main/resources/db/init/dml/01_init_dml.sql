-- ============================================================================
-- SAM（Smart Asset Manage / 汇盈通）金融机构基金运营系统 —— 上线初始化 DML 脚本
--
-- 说明：
--   1. 由基础基线数据及 Flyway 增量脚本 V1 ~ V5 初始化部分合并整理而成。
--   2. 所有金额字段均统一以「分」（BIGINT）存储，不再沿用元口径。
--   3. 需先执行 ../ddl/01_init_ddl.sql 建表后再执行本脚本。
--   4. 银行联行号基础数据（bank_branch）体量较大，由应用层 bank_sync 引导或人工导入维护，
--      不包含在本静态初始化脚本内。
--   5. 安全提示：默认账号密码仅用于开发/演示（admin/admin123，其余演示号 sam@2026），
--      生产环境上线后请立即修改管理员密码并清理/停用演示账号与虚构主数据。
-- ============================================================================

SET NAMES utf8mb4;

-- ============================================================================
-- 一、系统账号、角色与用户角色关系（来源：V2 + V7）
-- ============================================================================

INSERT INTO `sys_user` (`id`, `username`, `password`, `nickname`, `mobile`, `email`, `status`, `creator`, `updater`) VALUES
(1, 'admin',    '$2a$10$qylBap1FUN90n.10jkwAdeyGBhxbtbwWt2zj0yVXUPdqIpZX05K0a', '系统管理员', '13800000001', 'admin@sam-invest.local',  0, 'system', 'system'),
(2, 'sam_ops',  '$2a$10$Yn0QuXPELa2wx159dlloB.3VQRVijOTAdrOuEuDD5bG6sCyjVi79u', '运营演示员', '13800000002', 'ops@sam-invest.local',    0, 'system', 'system'),
(3, 'trade01',  '$2a$10$Yn0QuXPELa2wx159dlloB.3VQRVijOTAdrOuEuDD5bG6sCyjVi79u', '交易岗演示', '13900000003', 'trade@sam-invest.local',  0, 'system', 'system'),
(4, 'settle01', '$2a$10$Yn0QuXPELa2wx159dlloB.3VQRVijOTAdrOuEuDD5bG6sCyjVi79u', '清算岗演示', '13900000004', 'settle@sam-invest.local', 0, 'system', 'system'),
(5, 'ta01',     '$2a$10$Yn0QuXPELa2wx159dlloB.3VQRVijOTAdrOuEuDD5bG6sCyjVi79u', 'TA岗演示',   '13900000005', 'ta@sam-invest.local',     0, 'system', 'system');

INSERT INTO `sys_role` (`id`, `name`, `code`, `sort`, `status`, `remark`, `creator`, `updater`) VALUES
(1, '超级管理员', 'super_admin',    1, 0, '全部权限',                   'system', 'system'),
(2, '交易岗',     'trade_ops',      2, 0, '交易录入与状态推进',         'system', 'system'),
(3, '清算岗',     'settle_ops',     3, 0, '缴款返款确认与银行对账',     'system', 'system'),
(4, 'TA 登记岗',  'ta_ops',         4, 0, '份额确认登记、日终与OFD',    'system', 'system'),
(5, '合规风控岗', 'compliance_ops', 5, 0, '风控规则、黑名单、复核与AML','system', 'system'),
(6, '财务会计岗', 'finance_ops',    6, 0, '多法人账套、凭证核算与报表', 'system', 'system');

INSERT INTO `sys_user_role` (`user_id`, `role_id`) VALUES
(1, 1),
(2, 1),
(3, 2),
(4, 3),
(5, 4);

-- ============================================================================
-- 二、菜单与按钮权限（来源：V2 + V3 + V4 + V5 + V6 + V11 + V12 + V13）
-- ============================================================================

INSERT INTO `sys_menu` (`id`, `name`, `permission`, `type`, `parent_id`, `path`, `component`, `icon`, `sort`, `status`, `creator`, `updater`) VALUES
-- 一级业务域（1 个直达工作台 + 6 个一级目录）
(1,   '工作台',           NULL,                    'M', 0,   '/dashboard',           'dashboard/index',           'Odometer',        1, 0, 'system', 'system'),
(101, '客户与产品',       NULL,                    'D', 0,   '/domain/master',       NULL,                        'Briefcase',       2, 0, 'system', 'system'),
(102, '交易运营',         NULL,                    'D', 0,   '/domain/trade',        NULL,                        'TrendCharts',     3, 0, 'system', 'system'),
(103, '清算与登记',       NULL,                    'D', 0,   '/domain/settlement',   NULL,                        'Money',           4, 0, 'system', 'system'),
(104, '财务与报表',       NULL,                    'D', 0,   '/domain/finance',      NULL,                        'DataAnalysis',    5, 0, 'system', 'system'),
(105, '风控合规与监控',   NULL,                    'D', 0,   '/domain/compliance',   NULL,                        'Lock',            6, 0, 'system', 'system'),
(9,   '系统管理',         NULL,                    'D', 0,   '/system',              NULL,                        'Setting',         7, 0, 'system', 'system'),

-- 二级子目录
(111, '客户中心',         NULL,                    'D', 101, '/master/customer',     NULL,                        'User',            1, 0, 'system', 'system'),
(112, '产品中心',         NULL,                    'D', 101, '/master/product',      NULL,                        'Goods',           2, 0, 'system', 'system'),
(113, '委托交易',         NULL,                    'D', 102, '/trade-ops/orders',    NULL,                        'Tickets',         1, 0, 'system', 'system'),
(114, '持仓与收益',       NULL,                    'D', 102, '/trade-ops/holding',   NULL,                        'Wallet',          2, 0, 'system', 'system'),
(115, '资金清算',         NULL,                    'D', 103, '/settle-ops/funds',    NULL,                        'CreditCard',      1, 0, 'system', 'system'),
(116, 'TA 份额登记',      NULL,                    'D', 103, '/settle-ops/ta',       NULL,                        'Notebook',        2, 0, 'system', 'system'),
(117, '账务核算',         NULL,                    'D', 104, '/finance/books',       NULL,                        'Files',           1, 0, 'system', 'system'),
(118, '报表导出',         NULL,                    'D', 104, '/finance/export',      NULL,                        'Download',        2, 0, 'system', 'system'),
(120, '实时监控',         NULL,                    'D', 105, '/compliance/monitor',  NULL,                        'Monitor',         1, 0, 'system', 'system'),
(121, '风控复核',         NULL,                    'D', 105, '/compliance/risk',     NULL,                        'Stamp',           2, 0, 'system', 'system'),
(122, '监管报送',         NULL,                    'D', 105, '/compliance/report',   NULL,                        'Document',        3, 0, 'system', 'system'),
(123, '组织权限',         NULL,                    'D', 9,   '/system/org',          NULL,                        'Avatar',          1, 0, 'system', 'system'),
(124, '基础参数',         NULL,                    'D', 9,   '/system/config',       NULL,                        'Collection',      2, 0, 'system', 'system'),
(125, '审计日志',         NULL,                    'D', 9,   '/system/audit',        NULL,                        'DocumentChecked', 3, 0, 'system', 'system'),

-- 三级业务页面菜单（保留原有 ID 兼容存量授权）
(2,   '客户档案与资金账户', NULL,                  'M', 111, '/customer',            'customer/index',            'User',            1, 0, 'system', 'system'),
(3,   '基金产品与净值',   NULL,                    'M', 112, '/product',             'product/index',             'Goods',           1, 0, 'system', 'system'),
(119, '净值走势查询',     'product:query',         'M', 112, '/dashboard/nav-trend', 'dashboard/nav-trend',       'TrendCharts',     2, 0, 'system', 'system'),
(4,   '申赎与基金转换',   NULL,                    'M', 113, '/trade',               'trade/index',               'Tickets',         1, 0, 'system', 'system'),
(45,  '定投计划管理',     NULL,                    'M', 113, '/aip',                 'aip/index',                 'Timer',           2, 0, 'system', 'system'),
(5,   '客户持仓与快照',   NULL,                    'M', 114, '/holding',             'holding/index',             'Wallet',          1, 0, 'system', 'system'),
(7,   '分红管理',         NULL,                    'M', 114, '/dividend',            'dividend/index',            'Coin',            2, 0, 'system', 'system'),
(6,   '缴款与返款单',     'settle:query',          'M', 115, '/settlement?tab=purchase',    'settlement/index',          'Money',           1, 0, 'system', 'system'),
(141, '银行流水',         'settle:query',          'M', 115, '/settlement?tab=flow',        'settlement/index',          'List',            2, 0, 'system', 'system'),
(142, '三方对账单',       'settle:query',          'M', 115, '/settlement?tab=reconcile',   'settlement/index',          'Document',        3, 0, 'system', 'system'),
(143, '资金网关',         'settle:query',          'M', 115, '/settlement?tab=gateway',     'settlement/index',          'Connection',      4, 0, 'system', 'system'),
(144, '退票冲正凭证',     'settle:query',          'M', 115, '/settlement?tab=bounce',      'settlement/index',          'RefreshLeft',     5, 0, 'system', 'system'),
(8,   '确认记录',         'ta:query',              'M', 116, '/ta?tab=confirm',             'ta/index',                  'Notebook',        1, 0, 'system', 'system'),
(151, '份额台账',         'ta:query',              'M', 116, '/ta?tab=ledger',              'ta/index',                  'Tickets',         2, 0, 'system', 'system'),
(152, '巨额赎回记录',     'ta:query',              'M', 116, '/ta?tab=huge',                'ta/index',                  'Warning',         3, 0, 'system', 'system'),
(153, '货基收益结转',     'ta:query',              'M', 116, '/ta?tab=accrual',             'ta/index',                  'Coin',            4, 0, 'system', 'system'),
(154, '费用计提',         'ta:query',              'M', 116, '/ta?tab=feeAccrual',          'ta/index',                  'Files',           5, 0, 'system', 'system'),
(155, '日终批处理',       'ta:query',              'M', 116, '/ta?tab=eod',                 'ta/index',                  'Timer',           6, 0, 'system', 'system'),
(156, 'OFD 报盘中心',     'ta:query',              'M', 116, '/ta?tab=ofd',                 'ta/index',                  'Upload',          7, 0, 'system', 'system'),
(60,  '多法人账套与凭证', 'system:book:query',     'M', 117, '/system/books',               'system/books/index',        'Collection',      1, 0, 'system', 'system'),
(56,  '对账单与凭证导出', 'export:center:query',   'M', 118, '/export',                     'export/index',              'Download',        1, 0, 'system', 'system'),
(53,  '盘中异常明细',     'monitor:intraday:view', 'M', 120, '/monitor?tab=anomalies',      'monitor/index',             'Monitor',         1, 0, 'system', 'system'),
(161, '资金账户异常',     'monitor:intraday:view', 'M', 120, '/monitor?tab=fundAnomalies',  'monitor/index',             'Warning',         2, 0, 'system', 'system'),
(162, '告警通知台',       'monitor:intraday:view', 'M', 120, '/monitor?tab=alerts',         'monitor/index',             'Bell',            3, 0, 'system', 'system'),
(163, '告警规则与Webhook','monitor:intraday:view', 'M', 120, '/monitor?tab=rules',          'monitor/index',             'Setting',         4, 0, 'system', 'system'),
(164, 'SSE 实时事件流',   'monitor:intraday:view', 'M', 120, '/monitor?tab=stream',         'monitor/index',             'Connection',      5, 0, 'system', 'system'),
(48,  '双人复核中心',     'system:approval:list',  'M', 121, '/system/approval',     'system/approval/index',     'Stamp',           1, 0, 'system', 'system'),
(58,  '风控规则与黑名单', 'trade:risk:query',      'M', 121, '/system/risk-control', 'system/risk-control/index', 'Warning',         2, 0, 'system', 'system'),
(62,  '反洗钱合规报送',   'compliance:aml:query',  'M', 122, '/aml',                 'aml/index',                 'Document',        1, 0, 'system', 'system'),
(10,  '用户管理',         NULL,                    'M', 123, '/system/user',         'system/user/index',         'User',            1, 0, 'system', 'system'),
(11,  '角色管理',         NULL,                    'M', 123, '/system/role',         'system/role/index',         'Avatar',          2, 0, 'system', 'system'),
(12,  '菜单管理',         NULL,                    'M', 123, '/system/menu',         'system/menu/index',         'Menu',            3, 0, 'system', 'system'),
(36,  '数据字典',         NULL,                    'M', 124, '/system/dict',         'system/dict/index',         'Collection',      1, 0, 'system', 'system'),
(40,  '交易日历',         NULL,                    'M', 124, '/system/calendar',     'system/calendar/index',     'Calendar',        2, 0, 'system', 'system'),
(43,  '操作日志',         NULL,                    'M', 125, '/system/oper-log',     'system/oper-log/index',     'Document',        1, 0, 'system', 'system'),

-- 系统管理按钮权限（V2 + V11 + V12）
(13, '用户查询',     'system:user:query',     'B', 10, NULL, NULL, NULL, 1, 0, 'system', 'system'),
(14, '用户新增编辑', 'system:user:save',      'B', 10, NULL, NULL, NULL, 2, 0, 'system', 'system'),
(15, '重置密码',     'system:user:reset-pwd', 'B', 10, NULL, NULL, NULL, 3, 0, 'system', 'system'),
(16, '菜单查询',     'system:menu:query',     'B', 12, NULL, NULL, NULL, 1, 0, 'system', 'system'),
(17, '菜单维护',     'system:menu:save',      'B', 12, NULL, NULL, NULL, 2, 0, 'system', 'system'),
(18, '角色查询',     'system:role:query',     'B', 11, NULL, NULL, NULL, 1, 0, 'system', 'system'),
(35, '角色维护',     'system:role:save',      'B', 11, NULL, NULL, NULL, 2, 0, 'system', 'system'),
(37, '字典查询',     'system:dict:query',     'B', 36, NULL, NULL, NULL, 1, 0, 'system', 'system'),
(38, '字典维护',     'system:dict:save',      'B', 36, NULL, NULL, NULL, 2, 0, 'system', 'system'),
(41, '日历查询',     'system:calendar:query', 'B', 40, NULL, NULL, NULL, 1, 0, 'system', 'system'),
(42, '日历维护与同步', 'system:calendar:save', 'B', 40, NULL, NULL, NULL, 2, 0, 'system', 'system'),
(44, '日志查询',     'system:oper-log:query', 'B', 43, NULL, NULL, NULL, 1, 0, 'system', 'system'),

-- 业务模块按钮权限（V3 + V4 + V5 + V6 + V13）
(19, '客户查询',         'customer:query',        'B', 2,  NULL, NULL, NULL, 1, 0, 'system', 'system'),
(20, '客户新增编辑',     'customer:save',         'B', 2,  NULL, NULL, NULL, 2, 0, 'system', 'system'),
(21, '产品查询',         'product:query',         'B', 3,  NULL, NULL, NULL, 1, 0, 'system', 'system'),
(22, '产品维护',         'product:save',          'B', 3,  NULL, NULL, NULL, 2, 0, 'system', 'system'),
(23, '净值录入',         'product:nav',           'B', 3,  NULL, NULL, NULL, 3, 0, 'system', 'system'),
(52,  '正式净值更正',     'product:nav:correct',   'B', 3,  NULL, NULL, NULL, 4, 0, 'system', 'system'),
(130, '募集成败与清盘',   'product:lifecycle',     'B', 3,  NULL, NULL, NULL, 5, 0, 'system', 'system'),
(24, '交易查询',         'trade:query',           'B', 4,  NULL, NULL, NULL, 1, 0, 'system', 'system'),
(25, '交易录入',         'trade:save',            'B', 4,  NULL, NULL, NULL, 2, 0, 'system', 'system'),
(26, '交易撤单',         'trade:cancel',          'B', 4,  NULL, NULL, NULL, 3, 0, 'system', 'system'),
(46, '定投查询',         'trade:aip:query',       'B', 45, NULL, NULL, NULL, 1, 0, 'system', 'system'),
(47, '定投维护与执行',   'trade:aip:save',        'B', 45, NULL, NULL, NULL, 2, 0, 'system', 'system'),
(33, '持仓查询',         'holding:query',         'B', 5,  NULL, NULL, NULL, 1, 0, 'system', 'system'),
(27, '清算确认',         'settle:confirm',        'B', 6,  NULL, NULL, NULL, 1, 0, 'system', 'system'),
(31, '清算查询',         'settle:query',          'B', 6,  NULL, NULL, NULL, 2, 0, 'system', 'system'),
(39,  '流水登记与匹配',   'settle:flow',           'B', 6,  NULL, NULL, NULL, 3, 0, 'system', 'system'),
(131, '网关通道配置探活', 'settle:gateway:config', 'B', 6,  NULL, NULL, NULL, 4, 0, 'system', 'system'),
(132, '跨日退票冲正追回', 'settle:bounce:reverse', 'B', 6,  NULL, NULL, NULL, 5, 0, 'system', 'system'),
(29, '分红维护',         'dividend:save',         'B', 7,  NULL, NULL, NULL, 1, 0, 'system', 'system'),
(30, '分红发放',         'dividend:pay',          'B', 7,  NULL, NULL, NULL, 2, 0, 'system', 'system'),
(34, '分红查询',         'dividend:query',        'B', 7,  NULL, NULL, NULL, 3, 0, 'system', 'system'),
(28, 'TA 确认登记',      'ta:confirm',            'B', 8,  NULL, NULL, NULL, 1, 0, 'system', 'system'),
(32,  'TA 查询',          'ta:query',              'B', 8,  NULL, NULL, NULL, 2, 0, 'system', 'system'),
(133, '人工调账与红冲',   'ta:adjust',             'B', 8,  NULL, NULL, NULL, 3, 0, 'system', 'system'),
(134, '日终批处理执行',   'ta:eod',                'B', 8,  NULL, NULL, NULL, 4, 0, 'system', 'system'),
(135, 'OFD 报盘与 SFTP',  'ta:ofd',                'B', 8,  NULL, NULL, NULL, 5, 0, 'system', 'system'),
(49, '提交/查看复核',    'system:approval:submit','B', 48, NULL, NULL, NULL, 1, 0, 'system', 'system'),
(50, '执行双人复核',     'system:approval:check', 'B', 48, NULL, NULL, NULL, 2, 0, 'system', 'system'),
(51, '管理复核策略',     'system:approval:policy','B', 48, NULL, NULL, NULL, 3, 0, 'system', 'system'),
(54, '告警处置与规则',   'monitor:alert:manage',  'B', 53, NULL, NULL, NULL, 1, 0, 'system', 'system'),
(55, '导出记录查询',     'export:center:query',   'B', 56, NULL, NULL, NULL, 1, 0, 'system', 'system'),
(57, '生成导出文件',     'export:center:run',     'B', 56, NULL, NULL, NULL, 2, 0, 'system', 'system'),
(59, '维护风控规则与黑名单', 'trade:risk:manage', 'B', 58, NULL, NULL, NULL, 1, 0, 'system', 'system'),
(61, '维护账套与财务总账', 'system:book:manage',  'B', 60, NULL, NULL, NULL, 1, 0, 'system', 'system'),
(63, '反洗钱筛查与导出', 'compliance:aml:manage', 'B', 62, NULL, NULL, NULL, 1, 0, 'system', 'system'),

-- 场内证券主数据与市场规则（客户与产品域下）
(126, '场内证券规则',       NULL,                         'D', 101, '/master/exchange',          NULL,              'TrendCharts', 3, 0, 'system', 'system'),
(170, '证券主数据与规则',   'exchange:security:query',    'M', 126, '/exchange?tab=security',    'exchange/index',  'Goods',       1, 0, 'system', 'system'),
(171, '证券主数据维护',     'exchange:security:save',     'B', 170, NULL,                        NULL,              NULL,          1, 0, 'system', 'system'),
(172, '股东账户与交易单元', 'exchange:shareholder:query', 'M', 126, '/exchange?tab=shareholder', 'exchange/index',  'User',        2, 0, 'system', 'system'),
(173, '股东账户维护',       'exchange:shareholder:save',  'B', 172, NULL,                        NULL,              NULL,          1, 0, 'system', 'system'),
(174, '交易所盘中时段',     'exchange:session:query',     'M', 126, '/exchange?tab=session',     'exchange/index',  'Timer',       3, 0, 'system', 'system'),
(175, '盘中时段维护',       'exchange:session:save',      'B', 174, NULL,                        NULL,              NULL,          1, 0, 'system', 'system'),
(176, '实时行情与盘口',     'exchange:quote:query',       'M', 126, '/exchange?tab=quote',       'exchange/index',  'TrendCharts', 4, 0, 'system', 'system'),
(177, '行情快照刷新',       'exchange:quote:sync',        'B', 176, NULL,                        NULL,              NULL,          1, 0, 'system', 'system'),
(178, '盘前风控与委托',     'exchange:order:query',       'M', 126, '/exchange?tab=order',       'exchange/index',  'Tickets',     5, 0, 'system', 'system'),
(179, '场内委托下单撤单',   'exchange:order:trade',       'B', 178, NULL,                        NULL,              NULL,          1, 0, 'system', 'system'),
(180, '报盘与成交回报',     'exchange:execution:query',   'M', 126, '/exchange?tab=execution',   'exchange/index',  'Connection',  6, 0, 'system', 'system'),
(181, '报盘通道与回报处理', 'exchange:execution:manage',  'B', 180, NULL,                        NULL,              NULL,          1, 0, 'system', 'system'),
(182, '成本与交收清算',     'exchange:clearing:query',    'M', 126, '/exchange?tab=clearing',    'exchange/index',  'ScaleToOriginal', 7, 0, 'system', 'system'),
(183, '税费试算与日终对账', 'exchange:clearing:manage',   'B', 182, NULL,                        NULL,              NULL,          1, 0, 'system', 'system'),
(184, '公司行动与特色业务', 'exchange:corporate:query',   'M', 126, '/exchange?tab=corporate',   'exchange/index',  'Present',     8, 0, 'system', 'system'),
(185, '公司行动与特色申报', 'exchange:corporate:manage',  'B', 184, NULL,                        NULL,              NULL,          1, 0, 'system', 'system');

-- ============================================================================
-- 三、角色菜单授权矩阵（含全部祖先目录 D，确保三级导航树完整渲染）
-- ============================================================================

-- 超级管理员（super_admin）：绑定全部菜单与按钮
INSERT INTO `sys_role_menu` (`role_id`, `menu_id`)
SELECT 1, `id` FROM `sys_menu` WHERE `deleted` = 0;

-- 交易岗（trade_ops）：工作台 + 客户/产品查询 + 交易/定投全操作 + 持仓查询 + 监控/导出/风控/AML查看
INSERT INTO `sys_role_menu` (`role_id`, `menu_id`)
SELECT 2, `id` FROM `sys_menu`
WHERE `deleted` = 0
  AND (`id` IN (1, 101, 102, 104, 105, 111, 112, 113, 114, 118, 120, 121, 122, 126, 2, 3, 119, 4, 45, 5, 53, 161, 162, 163, 164, 56, 48, 58, 62, 170, 172, 174, 176, 178, 180, 182, 184)
       OR `permission` IN ('customer:query', 'product:query', 'trade:query', 'trade:save', 'trade:cancel', 'trade:aip:query', 'trade:aip:save', 'holding:query', 'system:approval:list', 'system:approval:submit', 'monitor:intraday:view', 'export:center:query', 'export:center:run', 'trade:risk:query', 'compliance:aml:query', 'exchange:security:query', 'exchange:shareholder:query', 'exchange:shareholder:save', 'exchange:session:query', 'exchange:quote:query', 'exchange:quote:sync', 'exchange:order:query', 'exchange:order:trade', 'exchange:execution:query', 'exchange:execution:manage', 'exchange:clearing:query', 'exchange:corporate:query', 'exchange:corporate:manage'));

-- 清算岗（settle_ops）：工作台 + 客户/产品/交易/持仓查询 + 清算全操作(含网关配置与退票冲正) + 账套查看 + 监控告警处置/导出/AML查看
INSERT INTO `sys_role_menu` (`role_id`, `menu_id`)
SELECT 3, `id` FROM `sys_menu`
WHERE `deleted` = 0
  AND (`id` IN (1, 101, 102, 103, 104, 105, 111, 112, 113, 114, 115, 117, 118, 120, 121, 122, 126, 2, 3, 119, 4, 5, 6, 141, 142, 143, 144, 53, 161, 162, 163, 164, 56, 48, 60, 62, 170, 182)
       OR `permission` IN ('customer:query', 'product:query', 'trade:query', 'holding:query', 'settle:query', 'settle:confirm', 'settle:flow', 'settle:gateway:config', 'settle:bounce:reverse', 'system:approval:list', 'system:approval:submit', 'system:approval:check', 'monitor:intraday:view', 'monitor:alert:manage', 'export:center:query', 'export:center:run', 'system:book:query', 'compliance:aml:query', 'exchange:clearing:query', 'exchange:clearing:manage'));

-- TA 登记岗（ta_ops）：工作台 + 客户/产品(含净值录入/更正/生命周期)/交易/持仓/分红查看 + TA全操作(含调账/日终/OFD) + 监控/导出/双人复核
INSERT INTO `sys_role_menu` (`role_id`, `menu_id`)
SELECT 4, `id` FROM `sys_menu`
WHERE `deleted` = 0
  AND (`id` IN (1, 101, 102, 103, 104, 105, 111, 112, 113, 114, 116, 118, 120, 121, 126, 2, 3, 119, 4, 5, 7, 8, 151, 152, 153, 154, 155, 156, 53, 161, 162, 163, 164, 56, 48, 170, 184)
       OR `permission` IN ('customer:query', 'product:query', 'product:nav', 'product:nav:correct', 'product:lifecycle', 'trade:query', 'holding:query', 'dividend:query', 'ta:query', 'ta:confirm', 'ta:adjust', 'ta:eod', 'ta:ofd', 'system:approval:list', 'system:approval:submit', 'system:approval:check', 'monitor:intraday:view', 'export:center:query', 'export:center:run', 'exchange:corporate:query', 'exchange:corporate:manage'));

-- 合规风控岗（compliance_ops）：工作台 + 业务只读 + 监控告警处置 + 双人复核策略/审批 + 风控黑名单 + AML 全操作 + 操作日志查询
INSERT INTO `sys_role_menu` (`role_id`, `menu_id`)
SELECT 5, `id` FROM `sys_menu`
WHERE `deleted` = 0
  AND (`id` IN (1, 9, 101, 102, 104, 105, 111, 112, 113, 114, 118, 120, 121, 122, 125, 126, 2, 3, 119, 4, 5, 53, 161, 162, 163, 164, 56, 48, 58, 62, 43, 170, 172, 174, 176, 178, 180)
       OR `permission` IN ('customer:query', 'product:query', 'trade:query', 'holding:query', 'export:center:query', 'export:center:run', 'monitor:intraday:view', 'monitor:alert:manage', 'system:approval:list', 'system:approval:submit', 'system:approval:check', 'system:approval:policy', 'trade:risk:query', 'trade:risk:manage', 'compliance:aml:query', 'compliance:aml:manage', 'system:oper-log:query', 'exchange:security:query', 'exchange:shareholder:query', 'exchange:session:query', 'exchange:quote:query', 'exchange:order:query', 'exchange:execution:query'));

-- 财务会计岗（finance_ops）：工作台 + 客户/产品/交易/持仓/分红/清算/TA 只读 + 多法人账套与凭证全操作 + 报表导出 + 双人复核 + AML 查看
INSERT INTO `sys_role_menu` (`role_id`, `menu_id`)
SELECT 6, `id` FROM `sys_menu`
WHERE `deleted` = 0
  AND (`id` IN (1, 101, 102, 103, 104, 105, 111, 112, 113, 114, 115, 116, 117, 118, 121, 122, 126, 2, 3, 119, 4, 5, 7, 6, 141, 142, 143, 144, 8, 151, 152, 153, 154, 155, 156, 60, 56, 48, 62, 170, 172, 174, 176, 178, 180, 182, 184)
       OR `permission` IN ('customer:query', 'product:query', 'trade:query', 'holding:query', 'dividend:query', 'settle:query', 'ta:query', 'system:book:query', 'system:book:manage', 'export:center:query', 'export:center:run', 'system:approval:list', 'system:approval:submit', 'system:approval:check', 'compliance:aml:query', 'exchange:security:query', 'exchange:shareholder:query', 'exchange:session:query', 'exchange:quote:query', 'exchange:order:query', 'exchange:execution:query', 'exchange:clearing:query', 'exchange:clearing:manage', 'exchange:corporate:query'));

-- ============================================================================
-- 四、数据字典（13 个字典类型 + 58 个字典项）
-- ============================================================================

INSERT INTO `sys_dict_type` (`name`, `code`, `remark`, `status`, `creator`, `updater`) VALUES
('客户类型',     'customer_type',   '客户个人/机构；customer.type',                   0, 'system', 'system'),
('证件类型',     'cert_type',       '客户证件；customer.cert_type',                   0, 'system', 'system'),
('风险等级',     'risk_level',      '客户/产品风险等级 R1-R5',                        0, 'system', 'system'),
('产品类型',     'product_type',    '产品投资类型；product.type',                     0, 'system', 'system'),
('产品状态',     'product_status',  '产品运营状态；product.status',                   0, 'system', 'system'),
('交易类型',     'trade_biz_type',  '申购/赎回；trade_order.biz_type、台账 biz_type(0/1)', 0, 'system', 'system'),
('订单状态',     'order_status',    '订单状态机；trade_order.status',                 0, 'system', 'system'),
('清算单类型',   'settle_biz_type', '缴款单/返款单；settlement_bill.biz_type',        0, 'system', 'system'),
('清算状态',     'settle_status',   '清算单据状态机；settlement_bill.status',         0, 'system', 'system'),
('分红方式',     'dividend_method', '现金分红/红利再投；dividend_plan.method',        0, 'system', 'system'),
('分红方案状态', 'dividend_status', '分红方案状态链；dividend_plan.status',           0, 'system', 'system'),
('台账业务类型', 'ledger_biz_type', '份额台账分录；share_ledger_entry.biz_type',      0, 'system', 'system'),
('通用启停状态', 'common_status',   '用户/角色/字典等启停语义（0-启用 1-停用）',       0, 'system', 'system');

INSERT INTO `sys_dict_data` (`dict_type_id`, `label`, `value`, `sort`, `remark`, `status`, `creator`, `updater`)
SELECT t.`id`, d.`label`, d.`value`, d.`sort`, d.`remark`, 0, 'system', 'system'
FROM `sys_dict_type` t
JOIN (
    SELECT 'customer_type' AS `code`, '个人' AS `label`, '0' AS `value`, 1 AS `sort`, NULL AS `remark`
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
    UNION ALL SELECT 'product_status', '募集中', '3', 4, '募集期认购阶段'
    UNION ALL SELECT 'product_status', '封闭期', '4', 5, '成立后封闭期内限申赎'
    UNION ALL SELECT 'product_status', '募集失败', '5', 6, '未达成立门槛或中止募集，已触发退款'
    UNION ALL SELECT 'product_status', '已清盘', '6', 7, '全部份额已清算返款并归零终止'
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
    UNION ALL SELECT 'settle_status', '受理中', 'PROCESSING', 2, '多银行网关异步受理中（待Webhook或流水核销）'
    UNION ALL SELECT 'settle_status', '已到账', 'ARRIVED', 3, NULL
    UNION ALL SELECT 'settle_status', '已划出', 'TRANSFERRED', 4, NULL
    UNION ALL SELECT 'settle_status', '已完成', 'COMPLETED', 5, NULL
    UNION ALL SELECT 'settle_status', '退票待追回', 'BOUNCE_HOLD', 6, '跨日退票客户余额不足待追回挂账'
    UNION ALL SELECT 'settle_status', '已作废', 'CANCELLED', 7, NULL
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
    UNION ALL SELECT 'ledger_biz_type', '基金转出', '4', 5, '基金转换转出扣减份额'
    UNION ALL SELECT 'ledger_biz_type', '基金转入', '5', 6, '基金转换转入增加份额'
    UNION ALL SELECT 'ledger_biz_type', '货币收益结转', '6', 7, '货币基金万份收益每日结转'
    UNION ALL SELECT 'ledger_biz_type', 'T+0快赎', '7', 8, '货币基金T+0快速赎回'
    UNION ALL SELECT 'ledger_biz_type', '冲正调账', '8', 9, 'TA红冲及人工调账分录'
    UNION ALL SELECT 'ledger_biz_type', '基金清盘', '9', 10, '产品清盘份额清零与资产结算'
    UNION ALL SELECT 'common_status', '启用', '0', 1, NULL
    UNION ALL SELECT 'common_status', '停用', '1', 2, NULL
) d ON d.`code` = t.`code`;

-- ============================================================================
-- 五、演示主数据（虚构数据，产品代码使用 9xxxxx 段；来源：V2 + V10 折算为分）
--     注：纯生产部署可按需保留或移除本节
-- ============================================================================

INSERT INTO `customer` (`id`, `customer_no`, `name`, `type`, `cert_type`, `cert_no`, `mobile`, `email`, `risk_level`, `risk_expire_date`, `risk_assess_time`, `status`, `creator`, `updater`) VALUES
(1, 'C20260001', '张伟明',               0, 0, '110101199001011234', '13900000001', 'zhangwm@example.com',           'R4', '2028-12-31', NOW(), 0, 'system', 'system'),
(2, 'C20260002', '李慧珍',               0, 0, '310101199205054321', '13900000002', 'lihz@example.com',              'R2', '2028-12-31', NOW(), 0, 'system', 'system'),
(3, 'C20260003', '华信资产管理有限公司', 1, 1, '91310000MA1FL08X2B', '021-58880000', 'contact@huaxin-am.example.com', 'R5', '2028-12-31', NOW(), 0, 'system', 'system');

INSERT INTO `customer_fund_account` (`id`, `account_no`, `customer_id`, `bank_name`, `bank_account_no`, `bank_account_name`, `balance`, `status`, `creator`, `updater`) VALUES
(1, 'FA20260001', 1, '工商银行上海分行', '6222021001000000001', '张伟明',               50000000,   0, 'system', 'system'),
(2, 'FA20260002', 2, '建设银行上海分行', '6227001212000000002', '李慧珍',               30000000,   0, 'system', 'system'),
(3, 'FA20260003', 3, '招商银行上海分行', '6214850200000000003', '华信资产管理有限公司', 2000000000, 0, 'system', 'system');

INSERT INTO `product` (`id`, `product_code`, `name`, `short_name`, `type`, `risk_level`, `nav`, `nav_acc`, `nav_date`, `scale`, `manager`, `custodian`, `fee_purchase`, `fee_redeem`, `fee_management`, `est_date`, `status`, `creator`, `updater`) VALUES
(1, '910001', '汇盈成长精选混合型证券投资基金',     '汇盈成长精选', 2, 'R4', 1.52360000, 1.81520000, '2026-11-14', 386500000000, '陈志远', '工商银行', 0.0150, 0.0050, 0.0120, '2020-03-18', 0, 'system', 'system'),
(2, '910002', '汇盈稳健回报债券型证券投资基金',     '汇盈稳健回报', 1, 'R2', 1.10820000, 1.25640000, '2026-11-14', 221000000000, '王雅婷', '建设银行', 0.0080, 0.0000, 0.0070, '2019-06-10', 0, 'system', 'system'),
(3, '910003', '汇盈沪深300指数增强型证券投资基金', '汇盈300增强',  4, 'R3', 1.34150000, 1.34150000, '2026-11-14', 154000000000, '刘思聪', '交通银行', 0.0120, 0.0050, 0.0100, '2021-09-22', 0, 'system', 'system'),
(4, '910004', '汇盈现金宝货币市场基金',           '汇盈现金宝',  3, 'R1', 1.00000000, 1.00000000, CURDATE(),   500000000,   '孙嘉宁', '工商银行', 0.0000, 0.0000, 0.0030, CURDATE(),   0, 'system', 'system');

-- 货币基金 910004：T+0 快速赎回（单客户日限额 1 万元，垫资池 100 万元）与万份收益
UPDATE `product`
SET `quick_redeem_enabled` = 1,
    `quick_redeem_daily_limit` = 1000000,
    `quick_redeem_advance_max` = 100000000,
    `quick_redeem_advance_balance` = 100000000,
    `profit_10k` = 0.85000000,
    `annualized_7d` = 3.1000
WHERE `product_code` = '910004' AND `deleted` = 0;

INSERT INTO `product_nav` (`product_id`, `nav_date`, `nav`, `nav_acc`, `creator`, `updater`) VALUES
(1, '2026-11-12', 1.49810000, 1.78970000, 'system', 'system'),
(1, '2026-11-13', 1.51050000, 1.80210000, 'system', 'system'),
(1, '2026-11-14', 1.52360000, 1.81520000, 'system', 'system'),
(2, '2026-11-12', 1.10500000, 1.25320000, 'system', 'system'),
(2, '2026-11-13', 1.10660000, 1.25480000, 'system', 'system'),
(2, '2026-11-14', 1.10820000, 1.25640000, 'system', 'system'),
(3, '2026-11-12', 1.32980000, 1.32980000, 'system', 'system'),
(3, '2026-11-13', 1.33620000, 1.33620000, 'system', 'system'),
(3, '2026-11-14', 1.34150000, 1.34150000, 'system', 'system');

INSERT INTO `product_nav` (`product_id`, `nav_date`, `nav`, `nav_acc`, `profit_10k`, `annualized_7d`, `creator`, `updater`)
SELECT p.`id`, CURDATE(), 1.00000000, 1.00000000, 0.85000000, 3.1000, 'system', 'system'
FROM `product` p
WHERE p.`product_code` = '910004' AND p.`deleted` = 0
  AND NOT EXISTS (SELECT 1 FROM `product_nav` n WHERE n.`product_id` = p.`id` AND n.`nav_date` = CURDATE());

INSERT INTO `product_fee_tier` (`product_id`, `biz_type`, `threshold_min`, `threshold_max`, `fee_rate`, `is_punitive`, `remark`, `creator`, `updater`) VALUES
(1, 0, 0,         100000000, 0.0150, 0, '申购金额 < 100万元 标准费率', 'system', 'system'),
(1, 0, 100000000, 500000000, 0.0100, 0, '100万 <= 申购金额 < 500万元 优惠费率', 'system', 'system'),
(1, 0, 500000000, NULL,      0.0050, 0, '申购金额 >= 500万元 机构/大额阶梯费率', 'system', 'system'),
(1, 1, 0,         7,         0.0150, 1, '持有 < 7天 短期惩罚性赎回费率（1.50%）', 'system', 'system'),
(1, 1, 7,         365,       0.0050, 0, '持有 7天~364天 标准赎回费率', 'system', 'system'),
(1, 1, 365,       NULL,      0.0000, 0, '持有 >= 365天 免赎回费', 'system', 'system'),
(2, 0, 0,         100000000, 0.0080, 0, '申购金额 < 100万元 标准费率', 'system', 'system'),
(2, 0, 100000000, 500000000, 0.0050, 0, '100万 <= 申购金额 < 500万元 优惠费率', 'system', 'system'),
(2, 0, 500000000, NULL,      0.0020, 0, '申购金额 >= 500万元 机构/大额阶梯费率', 'system', 'system'),
(2, 1, 0,         7,         0.0150, 1, '持有 < 7天 短期惩罚性赎回费率（1.50%）', 'system', 'system'),
(2, 1, 7,         NULL,      0.0000, 0, '债券型持有 >= 7天 免赎回费', 'system', 'system'),
(3, 0, 0,         100000000, 0.0120, 0, '申购金额 < 100万元 标准费率', 'system', 'system'),
(3, 0, 100000000, 500000000, 0.0080, 0, '100万 <= 申购金额 < 500万元 优惠费率', 'system', 'system'),
(3, 0, 500000000, NULL,      0.0040, 0, '申购金额 >= 500万元 机构/大额阶梯费率', 'system', 'system'),
(3, 1, 0,         7,         0.0150, 1, '持有 < 7天 短期惩罚性赎回费率（1.50%）', 'system', 'system'),
(3, 1, 7,         30,        0.0075, 0, '持有 7~29天 短期赎回费率', 'system', 'system'),
(3, 1, 30,        365,       0.0050, 0, '持有 30~364天 标准赎回费率', 'system', 'system'),
(3, 1, 365,       NULL,      0.0000, 0, '持有 >= 365天 免赎回费', 'system', 'system');

-- ============================================================================
-- 六、单号号段初始化与存量对齐（来源：V9）
-- ============================================================================

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('SG', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`order_no`, 5) AS UNSIGNED)), 0)
FROM `trade_order`
WHERE `order_no` LIKE CONCAT('SG', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`order_no`, 5) REGEXP '^[0-9]{5}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('SH', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`order_no`, 5) AS UNSIGNED)), 0)
FROM `trade_order`
WHERE `order_no` LIKE CONCAT('SH', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`order_no`, 5) REGEXP '^[0-9]{5}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('JK', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`bill_no`, 4) AS UNSIGNED)), 0)
FROM `settlement_bill`
WHERE `bill_no` LIKE CONCAT('JK', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`bill_no`, 4) REGEXP '^[0-9]{4}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('FK', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`bill_no`, 4) AS UNSIGNED)), 0)
FROM `settlement_bill`
WHERE `bill_no` LIKE CONCAT('FK', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`bill_no`, 4) REGEXP '^[0-9]{4}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('TA', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`confirm_no`, 4) AS UNSIGNED)), 0)
FROM `ta_confirm`
WHERE `confirm_no` LIKE CONCAT('TA', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`confirm_no`, 4) REGEXP '^[0-9]{4}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('FH', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`plan_no`, 3) AS UNSIGNED)), 0)
FROM `dividend_plan`
WHERE `plan_no` LIKE CONCAT('FH', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`plan_no`, 3) REGEXP '^[0-9]{3}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('C', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`customer_no`, 4) AS UNSIGNED)), 0)
FROM `customer`
WHERE `customer_no` LIKE CONCAT('C', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`customer_no`, 4) REGEXP '^[0-9]{4}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('FA', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`account_no`, 4) AS UNSIGNED)), 0)
FROM `customer_fund_account`
WHERE `account_no` LIKE CONCAT('FA', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`account_no`, 4) REGEXP '^[0-9]{4}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('GW', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`gateway_txn_no`, 8) AS UNSIGNED)), 0)
FROM `bank_gateway_txn`
WHERE `gateway_txn_no` LIKE CONCAT('GW', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`gateway_txn_no`, 8) REGEXP '^[0-9]{8}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('YZ', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`verify_no`, 8) AS UNSIGNED)), 0)
FROM `bank_card_verify_log`
WHERE `verify_no` LIKE CONCAT('YZ', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`verify_no`, 8) REGEXP '^[0-9]{8}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('ZH', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`switch_no`, 6) AS UNSIGNED)), 0)
FROM `fund_switch_order`
WHERE `switch_no` LIKE CONCAT('ZH', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`switch_no`, 6) REGEXP '^[0-9]{6}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('DT', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`plan_no`, 5) AS UNSIGNED)), 0)
FROM `aip_plan`
WHERE `plan_no` LIKE CONCAT('DT', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`plan_no`, 5) REGEXP '^[0-9]{5}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('TPR', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`reversal_no`, 8) AS UNSIGNED)), 0)
FROM `settlement_bounce_reversal`
WHERE `reversal_no` LIKE CONCAT('TPR', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`reversal_no`, 8) REGEXP '^[0-9]{8}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('PZ', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`voucher_no`, 8) AS UNSIGNED)), 0)
FROM `fin_voucher_entry`
WHERE `voucher_no` LIKE CONCAT('PZ', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`voucher_no`, 8) REGEXP '^[0-9]{8}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('AML', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`report_no`, 8) AS UNSIGNED)), 0)
FROM `aml_report_record`
WHERE `report_no` LIKE CONCAT('AML', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`report_no`, 8) REGEXP '^[0-9]{8}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('AL', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`alert_no`, 8) AS UNSIGNED)), 0)
FROM `alert_record`
WHERE `alert_no` LIKE CONCAT('AL', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`alert_no`, 8) REGEXP '^[0-9]{8}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

INSERT INTO `biz_serial` (`serial_key`, `current_value`)
SELECT CONCAT('EX', DATE_FORMAT(CURDATE(), '%y%m%d')),
       COALESCE(MAX(CAST(RIGHT(`export_no`, 8) AS UNSIGNED)), 0)
FROM `export_record`
WHERE `export_no` LIKE CONCAT('EX', DATE_FORMAT(CURDATE(), '%y%m%d'), '%')
  AND RIGHT(`export_no`, 8) REGEXP '^[0-9]{8}$'
ON DUPLICATE KEY UPDATE `current_value` = GREATEST(`current_value`, VALUES(`current_value`));

-- ============================================================================
-- 七、多银行资金网关默认通道配置（来源：V7）
-- ============================================================================

INSERT INTO `bank_gateway_channel`
    (`channel_code`, `channel_name`, `provider_type`, `bank_code`, `support_biz`, `async_mode`, `endpoint_url`, `merchant_id`, `sign_type`, `priority`, `enabled`, `remark`, `creator`, `updater`)
VALUES
    ('mock', '模拟即时划款通道（同步沙箱）', 'MOCK', NULL, 'ALL', 0, '', '', 'NONE', 10, 1, '默认同步即时通道；验证阶段保障原有交易清算零等待闭环', 'system', 'system'),
    ('offline-flow', '银行流水/对账单核销通道（异步）', 'OFFLINE_FLOW', NULL, 'PAYOUT,WITHHOLD,RECHARGE,WITHDRAW', 1, '', '', 'NONE', 20, 1, '受理后进入 PROCESSING，等待导入银行流水/三方CSV对账单自动核销或退票', 'system', 'system'),
    ('mock-async', '异步仿真银行网关（二阶段Webhook/退票测试）', 'MOCK', NULL, 'ALL', 1, '', '', 'HMAC_SHA256', 30, 1, '提交即返回受理中 PROCESSING，可通过主动查证或签名Webhook模拟到账/退票', 'system', 'system'),
    ('cmb-direct', '招商银行银企直联协议网关', 'HTTP_REST', 'CMB', 'ALL', 1, '', '', 'HMAC_SHA256', 40, 1, '支持签名的招行云直联/CBS HTTP网关，生产通过 SAM_GATEWAY_CMB_* 注入真实商户与密钥', 'system', 'system'),
    ('icbc-direct', '工商银行银企直联（H2H协议网关）', 'HTTP_REST', 'ICBC', 'ALL', 1, '', '', 'HMAC_SHA256', 50, 1, '工行银企互联HTTP适配器（支持切换 ICBC_H2H XML协议），生产通过 SAM_GATEWAY_ICBC_* 注入真实商户与证书配置', 'system', 'system'),
    ('alipay-gateway', '支付宝企业资金网关（沙箱/生产）', 'HTTP_REST', 'ALIPAY', 'RECHARGE,WITHDRAW,PAYOUT', 1, '', '', 'HMAC_SHA256', 60, 1, '支持企业转账与异步通知验签（支持切换 ALIPAY_ENT RSA2 OpenAPI协议），生产通过 SAM_GATEWAY_ALIPAY_* 注入真实 AppId 与密钥', 'system', 'system'),
    ('unionpay-verify4', '银联/三方实名四要素认证通道', 'UNIONPAY_VERIFY4', 'UNIONPAY', 'VERIFY4', 0, '', '', 'RSA_SHA256', 70, 1, '独立银行卡四要素实名鉴权通道（支持敏感字段 AES-GCM 加密与 RSA2 签名），通过 SAM_GATEWAY_UNIONPAY_* 注入凭据', 'system', 'system')
ON DUPLICATE KEY UPDATE `channel_name` = VALUES(`channel_name`), `provider_type` = VALUES(`provider_type`);

-- ============================================================================
-- 八、双人复核（Maker-Checker）默认策略（来源：V3）
-- ============================================================================

INSERT IGNORE INTO `approval_policy` (`action_type`, `action_name`, `dual_control`, `strict_direct_block`, `amount_threshold`, `remark`) VALUES
    ('PAYOUT_RELEASE',        '高风险/大额赎回出款放行', 1, 0, 50000000, '单笔赎回出款超过50万元(50000000分)或严格模式下必须双人复核'),
    ('MANUAL_ARRIVAL_RESOLVE','银行未达账/错账人工处理', 1, 0, 0,        '银行对账单差异人工认领、挂账或手工核销'),
    ('NAV_CORRECTION',        '正式净值更正与差额重算', 1, 1, 0,        '已生效正式净值任何调整均必须经双人复核后联动重算订单与持仓'),
    ('TA_REVERSAL_ADJUST',    'TA 错账冲正与手工调账',  1, 0, 0,        '已登记确认份额或错账的人工冲正'),
    ('BANK_ACCOUNT_CHANGE',   '客户/产品银行账户变更',   1, 0, 0,        '变更客户或产品托管/募资银行账号、联行号'),
    ('DIVIDEND_LARGE_PAY',    '大额现金分红派息发放',   1, 0, 50000000, '分红方案现金派息总额超过50万元或严格模式下必须双人复核'),
    ('PRODUCT_LIQUIDATE',     '产品清盘结算与返还',     1, 1, 0,        '产品发起清盘结算全额份额并生成返款单，强制走双人复核');

-- ============================================================================
-- 九、P1 默认生效风控规则版本与盘中告警规则
-- ============================================================================

INSERT INTO `risk_rule_version`
    (`rule_code`, `rule_name`, `version_no`, `status`, `single_order_limit_fen`, `daily_cust_limit_fen`,
     `default_cooling_hours`, `forbid_cross_risk`, `blacklist_block_mode`, `large_redeem_alert_fen`,
     `effective_from`, `published_by`, `published_time`, `remark`, `org_code`, `creator`, `updater`)
VALUES
    ('GLOBAL_TRADE_RISK', '全平台交易准入与适当性风控基线', 1, 'ACTIVE', NULL, NULL,
     24, 0, 'PURCHASE_ONLY', 50000000, NOW(), 'system', NOW(),
     '默认合规基线：支持按产品/全局设置限额、24h越级冷静期及黑名单拦截', 'HQ', 'system', 'system');

INSERT INTO `alert_rule` (`rule_code`, `rule_name`, `category`, `severity`, `threshold_val`, `cooldown_minutes`, `notify_station`, `enabled`, `remark`) VALUES
    ('GW_PROCESSING_STUCK', '银行通道长时间滞留未回执',   'GATEWAY_STUCK',    'CRITICAL', 5,  15, 1, 1, 'PREPARED/PROCESSING 状态超过阈值分钟未确认终态'),
    ('GW_BOUNCE_OR_FAIL',   '银行扣款/出款退票或失败',      'GATEWAY_FAIL',     'CRITICAL', 1,  10, 1, 1, '当日发生银行退票或通道失败指令'),
    ('BANK_RECON_DIFF',     '银行对账单未平账差异',         'RECONCILE_DIFF',   'WARN',     1,  30, 1, 1, '存在未核销的 BANK_ONLY/SYS_ONLY/AMOUNT_MISMATCH 差异'),
    ('NAV_TODAY_MISSING',   '交易日正常产品缺失今日净值',   'NAV_MISSING',      'WARN',     1,  60, 1, 1, '交易日状态正常产品未录入当日净值'),
    ('APPROVAL_BACKLOG',    '双人复核工单积压待办',         'APPROVAL_BACKLOG', 'WARN',     3,  30, 1, 1, '待复核高风险工单达到或超过阈值'),
    ('RISK_BLACKLIST_HIT',  '交易风控/黑名单拦截事件',      'RISK_BLOCK',       'CRITICAL', 1,   5, 1, 1, '命中风控黑名单或全局硬限额拦截'),
    ('FUND_FAST_IN_OUT',    '客户资金账户快进快出异动',     'FUND_ANOMALY',     'CRITICAL', 10000000, 30, 1, 1, '短时间内大额充值后快速高比例提现而无真实投资留存'),
    ('FUND_SPLIT_TXN',      '资金账户拆分化整为零可疑交易', 'FUND_ANOMALY',     'CRITICAL', 3,  60, 1, 1, '单日多笔接近大额标准拆分交易'),
    ('FUND_DORMANT_WAKE',   '睡眠资金账户突发大额异动',     'FUND_ANOMALY',     'WARN',     5000000, 60, 1, 1, '长期静默客户突然大额资金划转'),
    ('FUND_VERIFY_ABUSE',   '四要素鉴权连续失败/频繁换卡',  'FUND_ANOMALY',     'WARN',     3,  30, 1, 1, '同资金账户短时间银行卡四要素认证连续失败');

-- ============================================================================
-- 十、P2-3 默认独立财务账套（主法人总账套 BOOK-HQ）
-- ============================================================================

INSERT INTO `fin_ledger_book`
    (`book_code`, `book_name`, `org_code`, `legal_entity_name`, `unified_credit_code`, `pboc_org_code`,
     `base_currency`, `fiscal_year`, `accounting_standard`, `aml_large_person_fen`, `aml_large_inst_fen`,
     `aml_split_window_hours`, `aml_dormant_days`, `status`, `remark`, `creator`, `updater`)
VALUES
    ('BOOK-HQ', '汇盈通总公司独立主账套', 'HQ', '汇盈通基金管理有限公司', '91310000SAMHQ0001A', 'F1000000000001',
     'CNY', 2026, 'CAS_FUND', 50000000, 200000000, 24, 90, 0, '系统默认主法人实体与独立核算财务账套', 'system', 'system')
ON DUPLICATE KEY UPDATE `book_name` = VALUES(`book_name`), `legal_entity_name` = VALUES(`legal_entity_name`);

-- ============================================================================
-- 十一、场内证券主数据、股东账户与交易所盘中时段（演示种子数据）
-- ============================================================================

INSERT INTO `exchange_security`
    (`exchange`, `security_code`, `security_name`, `security_type`, `board`, `currency`, `settlement_cycle`,
     `price_limit_pct`, `price_cage_pct`, `tick_size`, `buy_lot_size`, `sell_lot_size`, `max_single_qty`,
     `prev_close`, `status`, `list_date`, `org_code`, `book_code`, `remark`, `creator`, `updater`)
VALUES
    ('SSE',  '980001', '汇盈沪指蓝筹A',     'STOCK', 'MAIN',    'CNY', 1, 0.1000, 0.0200, 0.0100, 100, 1, 1000000, 28.5000, 0, '2020-01-15', 'HQ', 'BOOK-HQ', '沪市主板演示股票（T+1，10%涨跌幅）',     'system', 'system'),
    ('SSE',  '988001', '汇盈科创芯片',      'STOCK', 'STAR',    'CNY', 1, 0.2000, 0.0200, 0.0100, 200, 1, 500000,  64.2000, 0, '2022-06-20', 'HQ', 'BOOK-HQ', '科创板演示股票（200股起买，20%涨跌幅）',  'system', 'system'),
    ('SSE',  '951300', '汇盈沪深300ETF',    'ETF',   'FUND',    'CNY', 1, 0.1000, 0.0200, 0.0010, 100, 1, 2000000, 3.8420,  0, '2021-03-10', 'HQ', 'BOOK-HQ', '沪市场内ETF（Tick=0.001）',                'system', 'system'),
    ('SZSE', '959915', '汇盈创业板ETF',     'ETF',   'FUND',    'CNY', 1, 0.2000, 0.0200, 0.0010, 100, 1, 2000000, 2.1560,  0, '2021-08-05', 'HQ', 'BOOK-HQ', '深市创业板ETF（20%涨跌幅，Tick=0.001）',   'system', 'system'),
    ('SZSE', '900001', '汇盈深证成长',      'STOCK', 'CHINEXT', 'CNY', 1, 0.2000, 0.0200, 0.0100, 100, 1, 1000000, 19.8000, 0, '2020-11-11', 'HQ', 'BOOK-HQ', '深市创业板演示股票（20%涨跌幅）',          'system', 'system'),
    ('SSE',  '913050', '汇盈可转债26',      'CBOND', 'BOND',    'CNY', 0, 0.2000, 0.0200, 0.0010, 10,  1, 100000,  112.3500,0, '2023-04-18', 'HQ', 'BOOK-HQ', '可转债（T+0回转，10张起买）',              'system', 'system'),
    ('BSE',  '920001', '汇盈北证专精',      'STOCK', 'BSE',     'CNY', 1, 0.3000, 0.0500, 0.0100, 100, 1, 1000000, 15.4000, 0, '2024-02-01', 'HQ', 'BOOK-HQ', '北交所演示股票（30%涨跌幅）',              'system', 'system');

INSERT INTO `exchange_shareholder_account`
    (`customer_id`, `exchange`, `shareholder_no`, `pbu_code`, `designated_status`, `status`, `org_code`, `book_code`, `remark`, `creator`, `updater`)
VALUES
    (1, 'SSE',  'A800100001', '38001', 1, 0, 'HQ', 'BOOK-HQ', '张伟明沪A股东账户（已指定交易）',     'system', 'system'),
    (1, 'SZSE', '0180100001', '39001', 1, 0, 'HQ', 'BOOK-HQ', '张伟明深A股东账户',                   'system', 'system'),
    (3, 'SSE',  'B880300001', '38002', 1, 0, 'HQ', 'BOOK-HQ', '华信资管沪市机构股东账户',           'system', 'system'),
    (3, 'SZSE', '0880300001', '39002', 1, 0, 'HQ', 'BOOK-HQ', '华信资管深市机构股东账户',           'system', 'system');

INSERT INTO `exchange_market_session`
    (`exchange`, `session_code`, `session_name`, `start_time`, `end_time`, `allow_order`, `allow_cancel`, `sort_order`, `enabled`, `remark`, `creator`, `updater`)
VALUES
    ('SSE',  'OPEN_CALL_AUCTION',    '开盘集合竞价(可撤)', '09:15:00', '09:20:00', 1, 1, 1, 1, '允许限价申报与撤单',                         'system', 'system'),
    ('SSE',  'OPEN_CALL_LOCK',       '开盘集合竞价(禁撤)', '09:20:00', '09:25:00', 1, 0, 2, 1, '允许申报，禁止撤单',                         'system', 'system'),
    ('SSE',  'MORNING_CONTINUOUS',   '上午连续竞价',       '09:30:00', '11:30:00', 1, 1, 3, 1, '正常连续撮合时段',                           'system', 'system'),
    ('SSE',  'LUNCH_BREAK',          '午间休市',           '11:30:00', '13:00:00', 0, 0, 4, 1, '午间休市暂停报盘与撤单',                     'system', 'system'),
    ('SSE',  'AFTERNOON_CONTINUOUS', '下午连续竞价',       '13:00:00', '14:57:00', 1, 1, 5, 1, '正常连续撮合时段',                           'system', 'system'),
    ('SSE',  'CLOSE_CALL_AUCTION',   '收盘集合竞价(禁撤)', '14:57:00', '15:00:00', 1, 0, 6, 1, '收盘集合竞价仅允许报单，禁止撤单',           'system', 'system'),
    ('SZSE', 'OPEN_CALL_AUCTION',    '开盘集合竞价(可撤)', '09:15:00', '09:20:00', 1, 1, 1, 1, '允许限价申报与撤单',                         'system', 'system'),
    ('SZSE', 'OPEN_CALL_LOCK',       '开盘集合竞价(禁撤)', '09:20:00', '09:25:00', 1, 0, 2, 1, '允许申报，禁止撤单',                         'system', 'system'),
    ('SZSE', 'MORNING_CONTINUOUS',   '上午连续竞价',       '09:30:00', '11:30:00', 1, 1, 3, 1, '正常连续撮合时段',                           'system', 'system'),
    ('SZSE', 'LUNCH_BREAK',          '午间休市',           '11:30:00', '13:00:00', 0, 0, 4, 1, '午间休市暂停报盘与撤单',                     'system', 'system'),
    ('SZSE', 'AFTERNOON_CONTINUOUS', '下午连续竞价',       '13:00:00', '14:57:00', 1, 1, 5, 1, '正常连续撮合时段',                           'system', 'system'),
    ('SZSE', 'CLOSE_CALL_AUCTION',   '收盘集合竞价(禁撤)', '14:57:00', '15:00:00', 1, 0, 6, 1, '收盘集合竞价仅允许报单，禁止撤单',           'system', 'system'),
    ('BSE',  'OPEN_CALL_AUCTION',    '开盘集合竞价(可撤)', '09:15:00', '09:20:00', 1, 1, 1, 1, '北交所开盘集合竞价可撤单窗口',               'system', 'system'),
    ('BSE',  'OPEN_CALL_LOCK',       '开盘集合竞价(禁撤)', '09:20:00', '09:25:00', 1, 0, 2, 1, '北交所开盘集合竞价禁撤窗口',                 'system', 'system'),
    ('BSE',  'MORNING_CONTINUOUS',   '上午连续竞价',       '09:30:00', '11:30:00', 1, 1, 3, 1, '正常连续撮合时段',                           'system', 'system'),
    ('BSE',  'LUNCH_BREAK',          '午间休市',           '11:30:00', '13:00:00', 0, 0, 4, 1, '午间休市',                                   'system', 'system'),
    ('BSE',  'AFTERNOON_CONTINUOUS', '下午连续竞价',       '13:00:00', '14:57:00', 1, 1, 5, 1, '正常连续撮合时段',                           'system', 'system'),
    ('BSE',  'CLOSE_CALL_AUCTION',   '收盘集合竞价(禁撤)', '14:57:00', '15:00:00', 1, 0, 6, 1, '收盘集合竞价禁撤窗口',                       'system', 'system');

INSERT INTO `exchange_quote_snapshot`
    (`exchange`, `security_code`, `source_code`, `last_price`, `prev_close`, `open_price`, `high_price`, `low_price`, `upper_limit`, `lower_limit`,
     `bid1_price`, `bid1_vol`, `bid2_price`, `bid2_vol`, `ask1_price`, `ask1_vol`, `ask2_price`, `ask2_vol`, `volume`, `turnover_fen`, `quote_time`, `creator`, `updater`)
VALUES
    ('SSE',  '980001', 'MOCK', 28.6500, 28.5000, 28.5200, 28.8000, 28.4000, 31.3500, 25.6500, 28.6400, 1200, 28.6300, 2500, 28.6500, 800,  28.6600, 1500, 185000, 529650000, NOW(), 'system', 'system'),
    ('SSE',  '988001', 'MOCK', 64.8000, 64.2000, 64.3000, 65.1000, 64.0000, 77.0400, 51.3600, 64.7900, 600,  64.7800, 1000, 64.8000, 400,  64.8200, 800,  92000,  596160000, NOW(), 'system', 'system'),
    ('SSE',  '951300', 'MOCK', 3.8560,  3.8420,  3.8450,  3.8620,  3.8380,  4.2260,  3.4580,  3.8550,  15000,3.8540,  22000,3.8560,  11000,3.8570,  18000,820000, 316192000, NOW(), 'system', 'system'),
    ('SZSE', '959915', 'MOCK', 2.1680,  2.1560,  2.1580,  2.1750,  2.1500,  2.5870,  1.7250,  2.1670,  12000,2.1660,  18000,2.1680,  9000, 2.1690,  14000,650000, 140920000, NOW(), 'system', 'system'),
    ('SZSE', '900001', 'MOCK', 19.9500, 19.8000, 19.8200, 20.1000, 19.7000, 23.7600, 15.8400, 19.9400, 1800, 19.9300, 3000, 19.9500, 1200, 19.9600, 2100, 240000, 478800000, NOW(), 'system', 'system'),
    ('SSE',  '913050', 'MOCK', 112.6000,112.3500,112.4000,112.9000,112.1000,134.8200,89.8800, 112.5900,300,  112.5800,500,  112.6000,200,  112.6200,400,  45000,  506700000, NOW(), 'system', 'system'),
    ('BSE',  '920001', 'MOCK', 15.5500, 15.4000, 15.4200, 15.7000, 15.3000, 20.0200, 10.7800, 15.5400, 900,  15.5300, 1400, 15.5500, 700,  15.5600, 1100, 68000,  105740000, NOW(), 'system', 'system');

INSERT INTO `exchange_position`
    (`customer_id`, `shareholder_id`, `exchange`, `security_code`, `total_qty`, `available_qty`, `today_bought_qty`, `frozen_sell_qty`, `avg_cost`, `org_code`, `book_code`, `creator`, `updater`)
VALUES
    (1, 1, 'SSE',  '980001', 1000, 1000, 0, 0, 27.8000, 'HQ', 'BOOK-HQ', 'system', 'system'),
    (1, 1, 'SSE',  '951300', 2000, 2000, 0, 0, 3.7900,  'HQ', 'BOOK-HQ', 'system', 'system'),
    (3, 3, 'SSE',  '988001', 2000, 2000, 0, 0, 62.5000, 'HQ', 'BOOK-HQ', 'system', 'system'),
    (3, 3, 'SSE',  '913050', 500,  500,  0, 0, 111.2000,'HQ', 'BOOK-HQ', 'system', 'system');
