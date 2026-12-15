-- 企业知识库、图谱指标中心、智能问数后台菜单与 SmartAdmin 发号器种子（幂等可重复执行）
-- 归属一级目录 9000（企业 AI 工作台）

INSERT INTO smart_admin.t_menu (
    menu_id, menu_name, menu_type, parent_id, sort, path, component,
    perms_type, api_perms, web_perms, icon, visible_flag, disabled_flag, deleted_flag, create_user_id
) VALUES
    (9930, '企业知识库', 2, 9000, 12, '/openwork/knowledge-bases', '/business/openwork/den/kb-list.vue',
     1, 'openwork:kb:query', 'openwork:kb:query', 'BookOutlined', 1, 0, 0, 1),
    (9931, '管理知识库与文档', 3, 9930, 1, NULL, NULL,
     1, 'openwork:kb:manage', 'openwork:kb:manage', NULL, 1, 0, 0, 1),
    (9932, '图谱与指标中心', 2, 9000, 13, '/openwork/kb-graph-metrics', '/business/openwork/den/kb-graph-metrics.vue',
     1, 'openwork:kb:query', 'openwork:kb:query', 'DeploymentUnitOutlined', 1, 0, 0, 1),
    (9933, '智能问数', 2, 9000, 14, '/openwork/chat-bi', '/business/openwork/den/chat-bi.vue',
     1, 'openwork:bi:query', 'openwork:bi:query', 'BarChartOutlined', 1, 0, 0, 1),
    (9934, '管理数据源与问数', 3, 9933, 1, NULL, NULL,
     1, 'openwork:bi:manage', 'openwork:bi:manage', NULL, 1, 0, 0, 1)
ON CONFLICT (menu_id) DO NOTHING;

-- 授予超级管理员角色（role_id = 1）
INSERT INTO smart_admin.t_role_menu (role_id, menu_id)
SELECT 1, m.menu_id
FROM smart_admin.t_menu m
WHERE m.menu_id IN (9930, 9931, 9932, 9933, 9934)
  AND NOT EXISTS (
      SELECT 1 FROM smart_admin.t_role_menu rm
      WHERE rm.role_id = 1 AND rm.menu_id = m.menu_id
  );

SELECT setval(
    pg_get_serial_sequence('smart_admin.t_menu', 'menu_id'),
    GREATEST((SELECT COALESCE(MAX(menu_id), 1) FROM smart_admin.t_menu), 10000)
);

-- 注册 SmartAdmin 发号器业务规则（KB / DOC / MTR / DS）
INSERT INTO smart_admin.t_serial_number (
    serial_number_id, business_name, format, rule_type, init_number, step_random_range, remark
) VALUES
    (10, '企业知识库编号', 'KB[yyyy][mm][dd][nnnn]',  'DAY', 1, 1, 'knowledge.kb_base.kb_no'),
    (11, '知识库文档编号', 'DOC[yyyy][mm][dd][nnnn]', 'DAY', 1, 1, 'knowledge.kb_document.doc_no'),
    (12, '企业指标编号',   'MTR[yyyy][mm][dd][nnnn]', 'DAY', 1, 1, 'knowledge.kb_metric.metric_no'),
    (13, '业务数据源编号', 'DS[yyyy][mm][dd][nnnn]',  'DAY', 1, 1, 'knowledge.bi_datasource.ds_no')
ON CONFLICT (serial_number_id) DO NOTHING;
