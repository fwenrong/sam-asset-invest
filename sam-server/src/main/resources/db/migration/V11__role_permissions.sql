-- ============================================================
-- V11: 角色管理页按钮权限（角色维护）
-- 随「角色管理」页面开放（CRUD / 启停 / 删除 / 菜单授权共用）。
-- super_admin 走 * 通配，此处为后续岗位角色细化授权预留。
-- ============================================================

INSERT INTO sys_menu (name, permission, type, parent_id, path, component, icon, sort, status, creator, updater) VALUES
('角色维护', 'system:role:save', 'B', 11, NULL, NULL, NULL, 2, 0, 'system', 'system');
