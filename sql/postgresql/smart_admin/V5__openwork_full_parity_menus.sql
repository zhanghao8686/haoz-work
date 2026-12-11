-- 块 ① 与块 ② 全量对标运营后台新增菜单种子（幂等可重复执行）
-- 归属一级目录 9000（企业 AI 工作台）

INSERT INTO smart_admin.t_menu (
    menu_id, menu_name, menu_type, parent_id, sort, path, component,
    perms_type, api_perms, web_perms, icon, visible_flag, disabled_flag, deleted_flag, create_user_id
) VALUES
    -- 二级菜单 5：受管资源中心（Skills / Plugins / MCP / Prompts）
    (9500, '受管资源中心', 2, 9000, 5, '/openwork/resources', '/business/openwork/resource/resource-list.vue',
     1, 'openwork:resource:query', 'openwork:resource:query', 'AppstoreOutlined', 1, 0, 0, 1),
    (9501, '保存受管资源', 3, 9500, 1, NULL, NULL,
     1, 'openwork:resource:save', 'openwork:resource:save', NULL, 1, 0, 0, 1),

    -- 二级菜单 6：控制面审计日志
    (9600, '控制面审计日志', 2, 9000, 6, '/openwork/audit-logs', '/business/openwork/audit/audit-log-list.vue',
     1, 'openwork:audit:query', 'openwork:audit:query', 'AuditOutlined', 1, 0, 0, 1),

    -- 二级菜单 7：企业 MCP 连接管理
    (9700, '企业 MCP 连接', 2, 9000, 7, '/openwork/mcp', '/business/openwork/mcp/mcp-list.vue',
     1, 'openwork:mcp:query', 'openwork:mcp:query', 'ClusterOutlined', 1, 0, 0, 1),
    (9701, '管理 MCP 连接与凭据', 3, 9700, 1, NULL, NULL,
     1, 'openwork:mcp:manage', 'openwork:mcp:manage', NULL, 1, 0, 0, 1),

    -- 二级菜单 8：企业插件与市场
    (9800, '企业插件与市场', 2, 9000, 8, '/openwork/plugins', '/business/openwork/plugin/plugin-market.vue',
     1, 'openwork:plugin:query', 'openwork:plugin:query', 'ShopOutlined', 1, 0, 0, 1),
    (9801, '管理插件与授权', 3, 9800, 1, NULL, NULL,
     1, 'openwork:plugin:manage', 'openwork:plugin:manage', NULL, 1, 0, 0, 1),

    -- 二级菜单 9：SSO 单点登录配置
    (9850, 'SSO 单点登录', 2, 9000, 9, '/openwork/sso', '/business/openwork/sso/sso-config.vue',
     1, 'openwork:sso:query', 'openwork:sso:query', 'KeyOutlined', 1, 0, 0, 1),
    (9851, '管理 SSO 配置', 3, 9850, 1, NULL, NULL,
     1, 'openwork:sso:manage', 'openwork:sso:manage', NULL, 1, 0, 0, 1),

    -- 二级菜单 10：工具审批队列
    (9900, '工具审批队列', 2, 9000, 10, '/openwork/tool-approvals', '/business/openwork/approval/tool-approval-list.vue',
     1, 'openwork:approval:query', 'openwork:approval:query', 'CheckSquareOutlined', 1, 0, 0, 1),
    (9901, '审批高危工具', 3, 9900, 1, NULL, NULL,
     1, 'openwork:approval:review', 'openwork:approval:review', NULL, 1, 0, 0, 1)
ON CONFLICT (menu_id) DO NOTHING;

SELECT setval(
    pg_get_serial_sequence('smart_admin.t_menu', 'menu_id'),
    GREATEST((SELECT COALESCE(MAX(menu_id), 1) FROM smart_admin.t_menu), 10000)
);
