-- ============================================================
-- V2: 种子数据（系统账号 + 导航菜单 + 演示主数据）
-- 演示数据均为虚构（对齐原型「汇盈通」演示集），产品代码使用 9xxxxx 段避免与真实基金冲突
-- ============================================================

-- 系统用户（admin / admin123；业务演示账号 sam_ops / sam@2026）
INSERT INTO sys_user (id, username, password, nickname, mobile, email, status, creator, updater) VALUES
(1, 'admin',   '$2a$10$qylBap1FUN90n.10jkwAdeyGBhxbtbwWt2zj0yVXUPdqIpZX05K0a', '系统管理员', '13800000001', 'admin@sam-invest.local', 0, 'system', 'system'),
(2, 'sam_ops', '$2a$10$Yn0QuXPELa2wx159dlloB.3VQRVijOTAdrOuEuDD5bG6sCyjVi79u', '运营演示员', '13800000002', 'ops@sam-invest.local',   0, 'system', 'system');

-- 角色
INSERT INTO sys_role (id, name, code, sort, status, remark, creator, updater) VALUES
(1, '超级管理员', 'super_admin', 1, 0, '全部权限',            'system', 'system'),
(2, '交易岗',     'trade_ops',   2, 0, '交易录入与状态推进',   'system', 'system'),
(3, '清算岗',     'settle_ops',  3, 0, '缴款返款确认',         'system', 'system'),
(4, 'TA 登记岗',  'ta_ops',      4, 0, '份额确认登记',         'system', 'system');

INSERT INTO sys_user_role (user_id, role_id) VALUES (1, 1), (2, 1);

-- 菜单（对齐原型 8 个导航 + 系统管理）
INSERT INTO sys_menu (id, name, permission, type, parent_id, path, component, icon, sort, status, creator, updater) VALUES
(1,  '工作台',   NULL, 'M', 0, '/dashboard',  'dashboard/index',  'Odometer',  1, 0, 'system', 'system'),
(2,  '客户管理', NULL, 'M', 0, '/customer',   'customer/index',   'User',      2, 0, 'system', 'system'),
(3,  '产品管理', NULL, 'M', 0, '/product',    'product/index',    'Goods',     3, 0, 'system', 'system'),
(4,  '交易管理', NULL, 'M', 0, '/trade',      'trade/index',      'Tickets',   4, 0, 'system', 'system'),
(5,  '持仓查询', NULL, 'M', 0, '/holding',    'holding/index',    'Wallet',    5, 0, 'system', 'system'),
(6,  '资金清算', NULL, 'M', 0, '/settlement', 'settlement/index', 'Money',     6, 0, 'system', 'system'),
(7,  '分红管理', NULL, 'M', 0, '/dividend',   'dividend/index',   'Coin',      7, 0, 'system', 'system'),
(8,  '份额登记', NULL, 'M', 0, '/ta',         'ta/index',         'Notebook',  8, 0, 'system', 'system'),
(9,  '系统管理', NULL, 'D', 0, '/system',     NULL,               'Setting',   9, 0, 'system', 'system'),
(10, '用户管理', NULL, 'M', 9, '/system/user', 'system/user/index', 'User',    1, 0, 'system', 'system'),
(11, '角色管理', NULL, 'M', 9, '/system/role', 'system/role/index', 'Avatar',  2, 0, 'system', 'system'),
(12, '菜单管理', NULL, 'M', 9, '/system/menu', 'system/menu/index', 'Menu',    3, 0, 'system', 'system'),
-- 按钮
(13, '用户查询',   'system:user:query',    'B', 10, NULL, NULL, NULL, 1, 0, 'system', 'system'),
(14, '用户新增编辑', 'system:user:save',   'B', 10, NULL, NULL, NULL, 2, 0, 'system', 'system'),
(15, '重置密码',   'system:user:reset-pwd', 'B', 10, NULL, NULL, NULL, 3, 0, 'system', 'system'),
(16, '菜单查询',   'system:menu:query',    'B', 12, NULL, NULL, NULL, 1, 0, 'system', 'system'),
(17, '菜单维护',   'system:menu:save',     'B', 12, NULL, NULL, NULL, 2, 0, 'system', 'system'),
(18, '角色查询',   'system:role:query',    'B', 11, NULL, NULL, NULL, 1, 0, 'system', 'system');

-- 超级管理员绑定全部菜单
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT 1, id FROM sys_menu;

-- ----------------------------
-- 演示主数据（虚构）
-- ----------------------------
INSERT INTO customer (id, customer_no, name, type, cert_type, cert_no, mobile, email, risk_level, status, creator, updater) VALUES
(1, 'C20260001', '张伟明',   0, 0, '110101199001011234', '13900000001', 'zhangwm@example.com', 'R4', 0, 'system', 'system'),
(2, 'C20260002', '李慧珍',   0, 0, '310101199205054321', '13900000002', 'lihz@example.com',    'R2', 0, 'system', 'system'),
(3, 'C20260003', '华信资产管理有限公司', 1, 1, '91310000MA1FL08X2B', '021-58880000', 'contact@huaxin-am.example.com', 'R5', 0, 'system', 'system');

INSERT INTO customer_fund_account (id, account_no, customer_id, bank_name, bank_account_no, bank_account_name, balance, status, creator, updater) VALUES
(1, 'FA20260001', 1, '工商银行上海分行', '6222021001000000001', '张伟明',   500000.00, 0, 'system', 'system'),
(2, 'FA20260002', 2, '建设银行上海分行', '6227001212000000002', '李慧珍',   300000.00, 0, 'system', 'system'),
(3, 'FA20260003', 3, '招商银行上海分行', '6214850200000000003', '华信资产管理有限公司', 20000000.00, 0, 'system', 'system');

INSERT INTO product (id, product_code, name, short_name, type, risk_level, nav, nav_acc, nav_date, scale, manager, custodian, fee_purchase, fee_redeem, fee_management, est_date, status, creator, updater) VALUES
(1, '910001', '汇盈成长精选混合型证券投资基金', '汇盈成长精选', 2, 'R4', 1.52360000, 1.81520000, '2026-11-14', 3865000000.00, '陈志远', '工商银行', 0.0150, 0.0050, 0.0120, '2020-03-18', 0, 'system', 'system'),
(2, '910002', '汇盈稳健回报债券型证券投资基金', '汇盈稳健回报', 1, 'R2', 1.10820000, 1.25640000, '2026-11-14', 2210000000.00, '王雅婷', '建设银行', 0.0080, 0.0000, 0.0070, '2019-06-10', 0, 'system', 'system'),
(3, '910003', '汇盈沪深300指数增强型证券投资基金', '汇盈300增强', 4, 'R3', 1.34150000, 1.34150000, '2026-11-14', 1540000000.00, '刘思聪', '交通银行', 0.0120, 0.0050, 0.0100, '2021-09-22', 0, 'system', 'system');

INSERT INTO product_nav (product_id, nav_date, nav, nav_acc, creator, updater) VALUES
(1, '2026-11-12', 1.49810000, 1.78970000, 'system', 'system'),
(1, '2026-11-13', 1.51050000, 1.80210000, 'system', 'system'),
(1, '2026-11-14', 1.52360000, 1.81520000, 'system', 'system'),
(2, '2026-11-12', 1.10500000, 1.25320000, 'system', 'system'),
(2, '2026-11-13', 1.10660000, 1.25480000, 'system', 'system'),
(2, '2026-11-14', 1.10820000, 1.25640000, 'system', 'system'),
(3, '2026-11-12', 1.32980000, 1.32980000, 'system', 'system'),
(3, '2026-11-13', 1.33620000, 1.33620000, 'system', 'system'),
(3, '2026-11-14', 1.34150000, 1.34150000, 'system', 'system');
