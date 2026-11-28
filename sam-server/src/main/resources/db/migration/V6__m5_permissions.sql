-- ============================================================
-- V6: M5 分红查询权限
-- ============================================================

INSERT INTO sys_menu (name, permission, type, parent_id, path, component, icon, sort, status, creator, updater) VALUES
('分红查询', 'dividend:query', 'B', 7, NULL, NULL, NULL, 3, 0, 'system', 'system');
