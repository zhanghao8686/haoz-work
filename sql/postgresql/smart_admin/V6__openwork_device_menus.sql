-- 企业设备管理后台菜单与权限种子（幂等可重复执行）
-- 归属一级目录 9000（企业 AI 工作台）

INSERT INTO smart_admin.t_menu (
    menu_id, menu_name, menu_type, parent_id, sort, path, component,
    perms_type, api_perms, web_perms, icon, visible_flag, disabled_flag, deleted_flag, create_user_id
) VALUES
    (9920, '设备管理', 2, 9000, 11, '/openwork/devices', '/business/openwork/den/device-list.vue',
     1, 'openwork:device:query', 'openwork:device:query', 'DesktopOutlined', 1, 0, 0, 1),
    (9921, '管控设备与策略', 3, 9920, 1, NULL, NULL,
     1, 'openwork:device:manage', 'openwork:device:manage', NULL, 1, 0, 0, 1)
ON CONFLICT (menu_id) DO NOTHING;

-- 授予超级管理员角色（role_id = 1）
INSERT INTO smart_admin.t_role_menu (role_id, menu_id)
SELECT 1, m.menu_id
FROM smart_admin.t_menu m
WHERE m.menu_id IN (9920, 9921)
  AND NOT EXISTS (
      SELECT 1 FROM smart_admin.t_role_menu rm
      WHERE rm.role_id = 1 AND rm.menu_id = m.menu_id
  );

SELECT setval(
    pg_get_serial_sequence('smart_admin.t_menu', 'menu_id'),
    GREATEST((SELECT COALESCE(MAX(menu_id), 1) FROM smart_admin.t_menu), 10000)
);
