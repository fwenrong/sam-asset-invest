-- ============================================================
-- V5: M3/M4 查询类权限补充（M4 已在 V4 加入 ta:confirm / settle:confirm）
-- ============================================================

INSERT INTO sys_menu (name, permission, type, parent_id, path, component, icon, sort, status, creator, updater) VALUES
('清算查询',     'settle:query',   'B', 6, NULL, NULL, NULL, 2, 0, 'system', 'system'),
('TA 查询',      'ta:query',       'B', 8, NULL, NULL, NULL, 2, 0, 'system', 'system'),
('持仓查询',     'holding:query',  'B', 5, NULL, NULL, NULL, 1, 0, 'system', 'system');
