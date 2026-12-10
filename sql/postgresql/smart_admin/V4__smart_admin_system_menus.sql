-- SmartAdmin 核心系统管理与运维菜单种子（幂等可重复执行，不含已清理的演示/OA/商品模块）
-- menu_type: 1 目录，2 菜单，3 功能点；perms_type: 1 Sa-Token 权限点

INSERT INTO smart_admin.t_menu (
    menu_id, menu_name, menu_type, parent_id, sort, path, component,
    perms_type, api_perms, web_perms, icon, visible_flag, disabled_flag, deleted_flag, create_user_id
) VALUES
    -- 一级目录：系统管理（排在“企业 AI 工作台”之后）
    (1000, '系统管理', 1, 0, 2, '/system', NULL, NULL, NULL, NULL, 'SettingOutlined', 1, 0, 0, 1),
    (1100, '员工管理', 2, 1000, 1, '/system/employee', '/system/employee/index.vue',
     1, 'system:employee:query', 'system:employee:query', 'UserOutlined', 1, 0, 0, 1),
    (1110, '部门管理', 2, 1000, 2, '/system/department', '/system/department/department-list.vue',
     1, 'system:department:query', 'system:department:query', 'ApartmentOutlined', 1, 0, 0, 1),
    (1120, '职务管理', 2, 1000, 3, '/system/position', '/system/position/position-list.vue',
     1, 'system:position:query', 'system:position:query', 'IdcardOutlined', 1, 0, 0, 1),
    (1200, '角色管理', 2, 1000, 4, '/system/role', '/system/role/index.vue',
     1, 'system:role:query', 'system:role:query', 'SafetyOutlined', 1, 0, 0, 1),
    (1300, '菜单管理', 2, 1000, 5, '/system/menu', '/system/menu/menu-list.vue',
     1, 'system:menu:query', 'system:menu:query', 'MenuOutlined', 1, 0, 0, 1),

    -- 一级目录：系统运维
    (2000, '系统运维', 1, 0, 3, '/support', NULL, NULL, NULL, NULL, 'ToolOutlined', 1, 0, 0, 1),
    (2100, '参数配置', 2, 2000, 1, '/support/config', '/support/config/config-list.vue',
     1, 'support:config:query', 'support:config:query', 'ControlOutlined', 1, 0, 0, 1),
    (2200, '数据字典', 2, 2000, 2, '/support/dict', '/support/dict/index.vue',
     1, 'support:dict:query', 'support:dict:query', 'BookOutlined', 1, 0, 0, 1),
    (2300, '登录日志', 2, 2000, 3, '/support/login-log', '/support/login-log/login-log-list.vue',
     1, 'support:loginLog:query', 'support:loginLog:query', 'FileSearchOutlined', 1, 0, 0, 1),
    (2400, '操作日志', 2, 2000, 4, '/support/operate-log', '/support/operate-log/operate-log-list.vue',
     1, 'support:operateLog:query', 'support:operateLog:query', 'AuditOutlined', 1, 0, 0, 1),
    (2500, '登录锁定', 2, 2000, 5, '/support/login-fail', '/support/login-fail/login-fail-list.vue',
     1, 'support:loginFail:query', 'support:loginFail:query', 'LockOutlined', 1, 0, 0, 1),
    (2600, '等保安全', 2, 2000, 6, '/support/level3-protect', '/support/level3protect/level3-protect-config-index.vue',
     1, 'support:protect:query', 'support:protect:query', 'SecurityScanOutlined', 1, 0, 0, 1),
    (2700, '定时任务', 2, 2000, 7, '/support/job', '/support/job/job-list.vue',
     1, 'support:job:query', 'support:job:query', 'ScheduleOutlined', 1, 0, 0, 1),
    (2800, '文件管理', 2, 2000, 8, '/support/file', '/support/file/file-list.vue',
     1, 'support:file:query', 'support:file:query', 'FolderOpenOutlined', 1, 0, 0, 1),
    (2900, '站内消息', 2, 2000, 9, '/support/message', '/support/message/message-list.vue',
     1, 'support:message:query', 'support:message:query', 'MailOutlined', 1, 0, 0, 1),
    (2910, '更新日志', 2, 2000, 10, '/support/change-log', '/support/change-log/change-log-list.vue',
     1, 'support:changeLog:query', 'support:changeLog:query', 'HistoryOutlined', 1, 0, 0, 1)
ON CONFLICT (menu_id) DO NOTHING;

-- 同步自增序列，避免后台新增菜单时主键冲突
SELECT setval(
    pg_get_serial_sequence('smart_admin.t_menu', 'menu_id'),
    GREATEST((SELECT COALESCE(MAX(menu_id), 1) FROM smart_admin.t_menu), 10000)
);
