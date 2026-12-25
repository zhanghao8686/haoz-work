-- 为超级管理员角色（role_id = 1）补齐全部企业 AI 工作台菜单权限（幂等可重复执行）
-- 覆盖一级目录 9000 及下属所有 OpenWork 后台菜单与按钮权限（9100~9934）

INSERT INTO smart_admin.t_role_menu (role_id, menu_id)
SELECT 1, m.menu_id
FROM smart_admin.t_menu m
WHERE m.menu_id >= 9000
  AND m.deleted_flag = 0
  AND NOT EXISTS (
      SELECT 1 FROM smart_admin.t_role_menu rm
      WHERE rm.role_id = 1 AND rm.menu_id = m.menu_id
  );
