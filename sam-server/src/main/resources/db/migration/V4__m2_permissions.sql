-- ============================================================
-- V4: M2 交易管理按钮权限
-- ============================================================

INSERT INTO sys_menu (name, permission, type, parent_id, path, component, icon, sort, status, creator, updater) VALUES
('交易查询',   'trade:query',  'B', 4, NULL, NULL, NULL, 1, 0, 'system', 'system'),
('交易录入',   'trade:save',   'B', 4, NULL, NULL, NULL, 2, 0, 'system', 'system'),
('交易撤单',   'trade:cancel', 'B', 4, NULL, NULL, NULL, 3, 0, 'system', 'system'),
('清算确认',   'settle:confirm', 'B', 6, NULL, NULL, NULL, 1, 0, 'system', 'system'),
('TA 确认登记', 'ta:confirm',     'B', 8, NULL, NULL, NULL, 1, 0, 'system', 'system'),
('分红维护',   'dividend:save',  'B', 7, NULL, NULL, NULL, 1, 0, 'system', 'system'),
('分红发放',   'dividend:pay',   'B', 7, NULL, NULL, NULL, 2, 0, 'system', 'system');
