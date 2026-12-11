-- 块 ①（Den）全量对标增量建表脚本（7 张新表，幂等可重复执行）
-- 规范：归属 den schema、零跨 schema 外键、零 CHECK 约束、全字段中文注释、授权 openwork_app

SET search_path TO den;

-- 1. 企业受管 MCP 连接表
CREATE TABLE IF NOT EXISTS den.den_mcp_connection (
    id                      VARCHAR(40)  PRIMARY KEY,
    organization_id         VARCHAR(40)  NOT NULL,
    name                    VARCHAR(128) NOT NULL,
    slug                    VARCHAR(128) NOT NULL,
    transport_type          VARCHAR(32)  NOT NULL DEFAULT 'streamable_http',
    endpoint_url            VARCHAR(512) NOT NULL,
    auth_mode               VARCHAR(32)  NOT NULL DEFAULT 'none',
    oauth_config_json       JSONB,
    oauth_client_secret_enc TEXT,
    key_version             VARCHAR(16)  NOT NULL DEFAULT 'v1',
    capabilities_json       JSONB,
    enabled                 BOOLEAN      NOT NULL DEFAULT TRUE,
    create_time             TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time             TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_den_mcp_conn_org_slug
    ON den.den_mcp_connection (organization_id, slug);
CREATE INDEX IF NOT EXISTS idx_den_mcp_conn_org_enabled
    ON den.den_mcp_connection (organization_id, enabled);
COMMENT ON TABLE den.den_mcp_connection IS '企业受管MCP连接表';
COMMENT ON COLUMN den.den_mcp_connection.id IS 'MCP连接主键ID（mcp_前缀）';
COMMENT ON COLUMN den.den_mcp_connection.organization_id IS '所属组织ID';
COMMENT ON COLUMN den.den_mcp_connection.name IS 'MCP连接展示名称';
COMMENT ON COLUMN den.den_mcp_connection.slug IS '组织内唯一标识';
COMMENT ON COLUMN den.den_mcp_connection.transport_type IS '传输类型（streamable_http/sse）';
COMMENT ON COLUMN den.den_mcp_connection.endpoint_url IS 'MCP服务端点URL';
COMMENT ON COLUMN den.den_mcp_connection.auth_mode IS '鉴权模式（none/shared_api_key/member_api_key/member_oauth）';
COMMENT ON COLUMN den.den_mcp_connection.oauth_config_json IS 'OAuth2客户端与端点元数据JSON';
COMMENT ON COLUMN den.den_mcp_connection.oauth_client_secret_enc IS 'OAuth客户端密钥密文';
COMMENT ON COLUMN den.den_mcp_connection.key_version IS '主密钥版本号';
COMMENT ON COLUMN den.den_mcp_connection.capabilities_json IS '最近探测到的工具与资源能力快照';
COMMENT ON COLUMN den.den_mcp_connection.enabled IS '是否启用';
COMMENT ON COLUMN den.den_mcp_connection.create_time IS '创建时间';
COMMENT ON COLUMN den.den_mcp_connection.update_time IS '更新时间';

-- 2. MCP 加密凭据表（组织共享 + 成员个人）
CREATE TABLE IF NOT EXISTS den.den_mcp_credential (
    id              VARCHAR(40) PRIMARY KEY,
    organization_id VARCHAR(40) NOT NULL,
    connection_id   VARCHAR(40) NOT NULL,
    scope_type      VARCHAR(16) NOT NULL,
    user_id         VARCHAR(40) NOT NULL DEFAULT '',
    credential_enc  TEXT        NOT NULL,
    key_version     VARCHAR(16) NOT NULL DEFAULT 'v1',
    expires_at      TIMESTAMPTZ,
    status          VARCHAR(16) NOT NULL DEFAULT 'active',
    create_time     TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_den_mcp_cred_conn_scope_user
    ON den.den_mcp_credential (connection_id, scope_type, user_id);
CREATE INDEX IF NOT EXISTS idx_den_mcp_cred_org_user
    ON den.den_mcp_credential (organization_id, user_id);
COMMENT ON TABLE den.den_mcp_credential IS 'MCP加密凭据表（组织共享与成员个人）';
COMMENT ON COLUMN den.den_mcp_credential.id IS '凭据主键ID（mcr_前缀）';
COMMENT ON COLUMN den.den_mcp_credential.organization_id IS '所属组织ID';
COMMENT ON COLUMN den.den_mcp_credential.connection_id IS '关联MCP连接ID';
COMMENT ON COLUMN den.den_mcp_credential.scope_type IS '凭据范围（shared组织共享/member成员个人）';
COMMENT ON COLUMN den.den_mcp_credential.user_id IS '成员用户ID（shared时为空串）';
COMMENT ON COLUMN den.den_mcp_credential.credential_enc IS '加密凭据载荷（API Key或OAuth令牌JSON）';
COMMENT ON COLUMN den.den_mcp_credential.key_version IS '主密钥版本号';
COMMENT ON COLUMN den.den_mcp_credential.expires_at IS '令牌过期时间';
COMMENT ON COLUMN den.den_mcp_credential.status IS '状态（active有效/revoked已吊销）';
COMMENT ON COLUMN den.den_mcp_credential.create_time IS '创建时间';
COMMENT ON COLUMN den.den_mcp_credential.update_time IS '更新时间';

-- 3. 企业受管插件表
CREATE TABLE IF NOT EXISTS den.den_plugin (
    id                      VARCHAR(40)  PRIMARY KEY,
    organization_id         VARCHAR(40)  NOT NULL,
    marketplace_id          VARCHAR(40),
    slug                    VARCHAR(128) NOT NULL,
    name                    VARCHAR(128) NOT NULL,
    description             VARCHAR(512) NOT NULL DEFAULT '',
    version                 VARCHAR(32)  NOT NULL DEFAULT '1.0.0',
    manifest_json           JSONB        NOT NULL DEFAULT '{}'::jsonb,
    config_objects_json     JSONB        NOT NULL DEFAULT '[]'::jsonb,
    mcp_connection_ids_json JSONB        NOT NULL DEFAULT '[]'::jsonb,
    access_mode             VARCHAR(16)  NOT NULL DEFAULT 'org_all',
    status                  VARCHAR(16)  NOT NULL DEFAULT 'active',
    create_time             TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time             TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_den_plugin_org_slug
    ON den.den_plugin (organization_id, slug);
CREATE INDEX IF NOT EXISTS idx_den_plugin_org_status
    ON den.den_plugin (organization_id, status);
COMMENT ON TABLE den.den_plugin IS '企业受管插件表';
COMMENT ON COLUMN den.den_plugin.id IS '插件主键ID（plg_前缀）';
COMMENT ON COLUMN den.den_plugin.organization_id IS '所属组织ID';
COMMENT ON COLUMN den.den_plugin.marketplace_id IS '所属内部市场ID';
COMMENT ON COLUMN den.den_plugin.slug IS '组织内唯一插件标识';
COMMENT ON COLUMN den.den_plugin.name IS '插件展示名称';
COMMENT ON COLUMN den.den_plugin.description IS '插件功能描述';
COMMENT ON COLUMN den.den_plugin.version IS '插件版本号';
COMMENT ON COLUMN den.den_plugin.manifest_json IS '插件清单与Skills/Commands定义JSON';
COMMENT ON COLUMN den.den_plugin.config_objects_json IS '插件受管配置对象列表JSON';
COMMENT ON COLUMN den.den_plugin.mcp_connection_ids_json IS '绑定的受管MCP连接ID列表JSON';
COMMENT ON COLUMN den.den_plugin.access_mode IS '访问策略（org_all全员可见/restricted按授权可见）';
COMMENT ON COLUMN den.den_plugin.status IS '插件状态（active启用/archived已归档）';
COMMENT ON COLUMN den.den_plugin.create_time IS '创建时间';
COMMENT ON COLUMN den.den_plugin.update_time IS '更新时间';

-- 4. 插件细粒度授权表
CREATE TABLE IF NOT EXISTS den.den_plugin_access (
    id              VARCHAR(40) PRIMARY KEY,
    organization_id VARCHAR(40) NOT NULL,
    plugin_id       VARCHAR(40) NOT NULL,
    subject_type    VARCHAR(16) NOT NULL,
    subject_id      VARCHAR(64) NOT NULL,
    granted_by      VARCHAR(40) NOT NULL,
    create_time     TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_den_plugin_access_unique
    ON den.den_plugin_access (plugin_id, subject_type, subject_id);
CREATE INDEX IF NOT EXISTS idx_den_plugin_access_org_subject
    ON den.den_plugin_access (organization_id, subject_type, subject_id);
COMMENT ON TABLE den.den_plugin_access IS '企业插件细粒度授权表';
COMMENT ON COLUMN den.den_plugin_access.id IS '授权记录主键ID（pga_前缀）';
COMMENT ON COLUMN den.den_plugin_access.organization_id IS '所属组织ID';
COMMENT ON COLUMN den.den_plugin_access.plugin_id IS '插件ID';
COMMENT ON COLUMN den.den_plugin_access.subject_type IS '授权主体类型（user成员/role角色）';
COMMENT ON COLUMN den.den_plugin_access.subject_id IS '主体标识（userId或角色名）';
COMMENT ON COLUMN den.den_plugin_access.granted_by IS '授权操作人ID';
COMMENT ON COLUMN den.den_plugin_access.create_time IS '授权时间';

-- 5. 企业内部插件市场表
CREATE TABLE IF NOT EXISTS den.den_marketplace (
    id              VARCHAR(40)  PRIMARY KEY,
    organization_id VARCHAR(40)  NOT NULL,
    slug            VARCHAR(128) NOT NULL,
    name            VARCHAR(128) NOT NULL,
    description     VARCHAR(512) NOT NULL DEFAULT '',
    status          VARCHAR(16)  NOT NULL DEFAULT 'active',
    create_time     TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_den_marketplace_org_slug
    ON den.den_marketplace (organization_id, slug);
COMMENT ON TABLE den.den_marketplace IS '企业内部插件市场表';
COMMENT ON COLUMN den.den_marketplace.id IS '市场主键ID（mkt_前缀）';
COMMENT ON COLUMN den.den_marketplace.organization_id IS '所属组织ID';
COMMENT ON COLUMN den.den_marketplace.slug IS '市场唯一标识';
COMMENT ON COLUMN den.den_marketplace.name IS '市场展示名称';
COMMENT ON COLUMN den.den_marketplace.description IS '市场说明';
COMMENT ON COLUMN den.den_marketplace.status IS '市场状态（active启用/disabled停用）';
COMMENT ON COLUMN den.den_marketplace.create_time IS '创建时间';
COMMENT ON COLUMN den.den_marketplace.update_time IS '更新时间';

-- 6. 员工个人资料库云端同步表
CREATE TABLE IF NOT EXISTS den.den_user_library_item (
    id              VARCHAR(40)  PRIMARY KEY,
    organization_id VARCHAR(40)  NOT NULL,
    user_id         VARCHAR(40)  NOT NULL,
    item_type       VARCHAR(32)  NOT NULL,
    name            VARCHAR(128) NOT NULL,
    content_json    JSONB        NOT NULL DEFAULT '{}'::jsonb,
    create_time     TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_den_user_library_org_user
    ON den.den_user_library_item (organization_id, user_id, update_time DESC);
COMMENT ON TABLE den.den_user_library_item IS '员工个人资料库云端同步表';
COMMENT ON COLUMN den.den_user_library_item.id IS '资料库条目主键ID（lib_前缀）';
COMMENT ON COLUMN den.den_user_library_item.organization_id IS '所属组织ID';
COMMENT ON COLUMN den.den_user_library_item.user_id IS '所属员工用户ID';
COMMENT ON COLUMN den.den_user_library_item.item_type IS '条目类型（prompt/skill/snippet/config）';
COMMENT ON COLUMN den.den_user_library_item.name IS '条目名称';
COMMENT ON COLUMN den.den_user_library_item.content_json IS '条目内容JSON';
COMMENT ON COLUMN den.den_user_library_item.create_time IS '创建时间';
COMMENT ON COLUMN den.den_user_library_item.update_time IS '更新时间';

-- 7. 高危工具调用集中审批表
CREATE TABLE IF NOT EXISTS den.den_tool_approval (
    id                VARCHAR(40)  PRIMARY KEY,
    organization_id   VARCHAR(40)  NOT NULL,
    requester_user_id VARCHAR(40)  NOT NULL,
    session_id        VARCHAR(128),
    tool_name         VARCHAR(128) NOT NULL,
    arguments_json    JSONB        NOT NULL DEFAULT '{}'::jsonb,
    reason            VARCHAR(512) NOT NULL DEFAULT '',
    status            VARCHAR(16)  NOT NULL DEFAULT 'pending',
    reviewer_user_id  VARCHAR(40),
    review_note       VARCHAR(512),
    expires_at        TIMESTAMPTZ,
    reviewed_at       TIMESTAMPTZ,
    create_time       TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time       TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_den_tool_approval_org_status
    ON den.den_tool_approval (organization_id, status, create_time DESC);
COMMENT ON TABLE den.den_tool_approval IS '高危工具调用集中审批表';
COMMENT ON COLUMN den.den_tool_approval.id IS '审批单主键ID（tap_前缀）';
COMMENT ON COLUMN den.den_tool_approval.organization_id IS '所属组织ID';
COMMENT ON COLUMN den.den_tool_approval.requester_user_id IS '发起请求的员工ID';
COMMENT ON COLUMN den.den_tool_approval.session_id IS '关联会话ID';
COMMENT ON COLUMN den.den_tool_approval.tool_name IS '申请调用的工具名称';
COMMENT ON COLUMN den.den_tool_approval.arguments_json IS '工具调用参数摘要JSON';
COMMENT ON COLUMN den.den_tool_approval.reason IS '申请原因或风险说明';
COMMENT ON COLUMN den.den_tool_approval.status IS '审批状态（pending待审/approved通过/rejected驳回/expired过期）';
COMMENT ON COLUMN den.den_tool_approval.reviewer_user_id IS '审批人ID';
COMMENT ON COLUMN den.den_tool_approval.review_note IS '审批备注';
COMMENT ON COLUMN den.den_tool_approval.expires_at IS '审批超时时间';
COMMENT ON COLUMN den.den_tool_approval.reviewed_at IS '审批完成时间';
COMMENT ON COLUMN den.den_tool_approval.create_time IS '创建时间';
COMMENT ON COLUMN den.den_tool_approval.update_time IS '更新时间';

GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA den TO openwork_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA den TO openwork_app;
