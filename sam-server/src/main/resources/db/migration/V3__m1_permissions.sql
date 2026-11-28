-- ============================================================
-- V3: M1 主数据模块按钮权限（客户 / 产品）
-- super_admin 走 * 通配，此处为后续角色细化授权预留
-- ============================================================

INSERT INTO sys_menu (name, permission, type, parent_id, path, component, icon, sort, status, creator, updater) VALUES
('客户查询',     'customer:query', 'B', 2, NULL, NULL, NULL, 1, 0, 'system', 'system'),
('客户新增编辑', 'customer:save',  'B', 2, NULL, NULL, NULL, 2, 0, 'system', 'system'),
('产品查询',     'product:query',  'B', 3, NULL, NULL, NULL, 1, 0, 'system', 'system'),
('产品维护',     'product:save',   'B', 3, NULL, NULL, NULL, 2, 0, 'system', 'system'),
('净值录入',     'product:nav',    'B', 3, NULL, NULL, NULL, 3, 0, 'system', 'system');
