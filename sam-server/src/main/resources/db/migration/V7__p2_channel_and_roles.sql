-- ============================================================
-- V7: P2 生产化增强
--   1. settlement_bill 增加划款通道与通道流水号（BankChannel 抽象落库）
--   2. 岗位分离权限矩阵：交易岗 / 清算岗 / TA 登记岗 各自可见菜单与按钮权限
--   3. 岗位演示账号（密码均为 sam@2026）
-- ============================================================

-- 1. 划款通道字段
ALTER TABLE settlement_bill
    ADD COLUMN channel_name   VARCHAR(30) NULL COMMENT '划款通道名称' AFTER status,
    ADD COLUMN channel_txn_no VARCHAR(60) NULL COMMENT '通道流水号' AFTER channel_name;

-- 2. 权限矩阵
-- 交易岗（trade_ops）：工作台 + 客户/产品查询 + 交易全操作 + 持仓
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT 2, id FROM sys_menu
WHERE id IN (1, 2, 3, 4, 5)
   OR permission IN ('customer:query', 'product:query', 'trade:query', 'trade:save', 'trade:cancel', 'holding:query');

-- 清算岗（settle_ops）：工作台 + 客户/产品查询 + 交易查询 + 持仓 + 清算双页签
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT 3, id FROM sys_menu
WHERE id IN (1, 2, 3, 4, 5, 6)
   OR permission IN ('customer:query', 'product:query', 'trade:query', 'holding:query', 'settle:query', 'settle:confirm');

-- TA 登记岗（ta_ops）：工作台 + 客户/产品查询 + 交易查询 + 持仓 + 份额登记
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT 4, id FROM sys_menu
WHERE id IN (1, 2, 3, 4, 5, 8)
   OR permission IN ('customer:query', 'product:query', 'trade:query', 'holding:query', 'ta:query', 'ta:confirm');

-- 3. 岗位演示账号（sam@2026 的 BCrypt 哈希与 sam_ops 相同）
INSERT INTO sys_user (id, username, password, nickname, mobile, email, status, creator, updater) VALUES
(3, 'trade01',  '$2a$10$Yn0QuXPELa2wx159dlloB.3VQRVijOTAdrOuEuDD5bG6sCyjVi79u', '交易岗演示', '13900000003', 'trade@sam-invest.local',  0, 'system', 'system'),
(4, 'settle01', '$2a$10$Yn0QuXPELa2wx159dlloB.3VQRVijOTAdrOuEuDD5bG6sCyjVi79u', '清算岗演示', '13900000004', 'settle@sam-invest.local', 0, 'system', 'system'),
(5, 'ta01',     '$2a$10$Yn0QuXPELa2wx159dlloB.3VQRVijOTAdrOuEuDD5bG6sCyjVi79u', 'TA岗演示',   '13900000005', 'ta@sam-invest.local',     0, 'system', 'system');

INSERT INTO sys_user_role (user_id, role_id) VALUES (3, 2), (4, 3), (5, 4);
