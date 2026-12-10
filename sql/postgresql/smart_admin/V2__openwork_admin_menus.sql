-- 企业 AI 工作台（Haoz Work）运营后台菜单与权限点种子（幂等可重复执行）
-- menu_type: 1 目录，2 菜单，3 功能点；perms_type: 1 Sa-Token 权限点

INSERT INTO smart_admin.t_menu (
    menu_id, menu_name, menu_type, parent_id, sort, path, component,
    perms_type, api_perms, web_perms, icon, visible_flag, disabled_flag, deleted_flag, create_user_id
) VALUES
    -- 一级目录：企业 AI 工作台
    (9000, '企业 AI 工作台', 1, 0, 1, '/openwork', NULL, NULL, NULL, NULL, 'CloudServerOutlined', 1, 0, 0, 1),

    -- 二级菜单 1：组织与成员管理
    (9100, '组织与成员管理', 2, 9000, 1, '/openwork/org', '/business/openwork/org/org-list.vue',
     1, 'openwork:org:query', 'openwork:org:query', 'TeamOutlined', 1, 0, 0, 1),
    (9101, '新建组织', 3, 9100, 1, NULL, NULL, 1, 'openwork:org:add', 'openwork:org:add', NULL, 1, 0, 0, 1),
    (9102, '修改组织', 3, 9100, 2, NULL, NULL, 1, 'openwork:org:update', 'openwork:org:update', NULL, 1, 0, 0, 1),
    (9103, '邀请成员', 3, 9100, 3, NULL, NULL, 1, 'openwork:member:invite', 'openwork:member:invite', NULL, 1, 0, 0, 1),
    (9104, '成员角色与重置密码', 3, 9100, 4, NULL, NULL, 1, 'openwork:member:update', 'openwork:member:update', NULL, 1, 0, 0, 1),
    (9105, '撤销成员资格', 3, 9100, 5, NULL, NULL, 1, 'openwork:member:revoke', 'openwork:member:revoke', NULL, 1, 0, 0, 1),

    -- 二级菜单 2：桌面安全策略
    (9200, '桌面安全策略', 2, 9000, 2, '/openwork/policy', '/business/openwork/policy/policy-manage.vue',
     1, 'openwork:policy:query', 'openwork:policy:query', 'SafetyCertificateOutlined', 1, 0, 0, 1),
    (9201, '发布桌面策略', 3, 9200, 1, NULL, NULL, 1, 'openwork:policy:publish', 'openwork:policy:publish', NULL, 1, 0, 0, 1),
    (9202, '管理受管资源', 3, 9200, 2, NULL, NULL, 1, 'openwork:resource:query,openwork:resource:save', 'openwork:resource:save', NULL, 1, 0, 0, 1),
    (9203, '查看审计日志', 3, 9200, 3, NULL, NULL, 1, 'openwork:audit:query', 'openwork:audit:query', NULL, 1, 0, 0, 1),

    -- 二级菜单 3：上游模型与目录
    (9300, '上游模型与目录', 2, 9000, 3, '/openwork/gateway-providers', '/business/openwork/gateway/provider-list.vue',
     1, 'openwork:gateway:query', 'openwork:gateway:query', 'ApiOutlined', 1, 0, 0, 1),
    (9301, '管理上游提供商与模型', 3, 9300, 1, NULL, NULL, 1, 'openwork:gateway:manage', 'openwork:gateway:manage', NULL, 1, 0, 0, 1),

    -- 二级菜单 4：用量看板与提额审批
    (9400, '用量看板与提额审批', 2, 9000, 4, '/openwork/gateway-usage', '/business/openwork/gateway/usage-approval.vue',
     1, 'openwork:usage:query', 'openwork:usage:query', 'BarChartOutlined', 1, 0, 0, 1),
    (9401, '配置额度策略', 3, 9400, 1, NULL, NULL, 1, 'openwork:quota:manage', 'openwork:quota:manage', NULL, 1, 0, 0, 1),
    (9402, '审批提额申请', 3, 9400, 2, NULL, NULL, 1, 'openwork:usage:review', 'openwork:usage:review', NULL, 1, 0, 0, 1)
ON CONFLICT (menu_id) DO NOTHING;
