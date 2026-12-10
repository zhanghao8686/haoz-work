-- OpenWork 企业控制面（den schema）10 张核心表 PostgreSQL 基线
-- 约定：对齐 sa-admin 风格（create_time/update_time/*_flag），零 CHECK 约束，全表与全字段附中文注释。

-- 1. 多租户组织表
CREATE TABLE IF NOT EXISTS den.den_organization (
    id                  varchar(40)  NOT NULL,
    slug                varchar(64)  NOT NULL,
    name                varchar(128) NOT NULL,
    status              varchar(16)  NOT NULL DEFAULT 'active',
    seat_limit          integer      NOT NULL DEFAULT 50,
    feature_flags_json  jsonb        NOT NULL DEFAULT '{}'::jsonb,
    create_user_id      bigint,
    create_time         timestamptz  NOT NULL DEFAULT now(),
    update_time         timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_den_organization PRIMARY KEY (id),
    CONSTRAINT uk_den_organization_slug UNIQUE (slug)
);
COMMENT ON TABLE den.den_organization IS '多租户组织表';
COMMENT ON COLUMN den.den_organization.id IS '组织主键 ID（org_ + ULID）';
COMMENT ON COLUMN den.den_organization.slug IS '组织唯一标识（用于 SSO 与路由）';
COMMENT ON COLUMN den.den_organization.name IS '组织名称';
COMMENT ON COLUMN den.den_organization.status IS '组织状态：active/suspended/archived';
COMMENT ON COLUMN den.den_organization.seat_limit IS '允许最大成员席位数';
COMMENT ON COLUMN den.den_organization.feature_flags_json IS '组织功能开关配置（JSONB）';
COMMENT ON COLUMN den.den_organization.create_user_id IS '创建人 ID';
COMMENT ON COLUMN den.den_organization.create_time IS '创建时间';
COMMENT ON COLUMN den.den_organization.update_time IS '更新时间';
CREATE INDEX IF NOT EXISTS idx_den_org_status ON den.den_organization (status);

-- 2. 工作台终端用户表
CREATE TABLE IF NOT EXISTS den.den_user (
    id              varchar(40)  NOT NULL,
    email           varchar(255) NOT NULL,
    display_name    varchar(128) NOT NULL DEFAULT '',
    password_hash   varchar(255),
    status          varchar(16)  NOT NULL DEFAULT 'active',
    active_org_id   varchar(40),
    last_login_at   timestamptz,
    create_time     timestamptz  NOT NULL DEFAULT now(),
    update_time     timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_den_user PRIMARY KEY (id),
    CONSTRAINT uk_den_user_email UNIQUE (email),
    CONSTRAINT fk_den_user_active_org FOREIGN KEY (active_org_id) REFERENCES den.den_organization (id) ON DELETE SET NULL
);
COMMENT ON TABLE den.den_user IS '工作台终端用户表';
COMMENT ON COLUMN den.den_user.id IS '用户主键 ID（usr_ + ULID）';
COMMENT ON COLUMN den.den_user.email IS '用户登录邮箱（小写规范化）';
COMMENT ON COLUMN den.den_user.display_name IS '用户显示名称';
COMMENT ON COLUMN den.den_user.password_hash IS '密码哈希值（Argon2id/BCrypt，纯 SSO 用户可空）';
COMMENT ON COLUMN den.den_user.status IS '账号状态：active/disabled';
COMMENT ON COLUMN den.den_user.active_org_id IS '当前默认活跃组织 ID';
COMMENT ON COLUMN den.den_user.last_login_at IS '最近登录时间';
COMMENT ON COLUMN den.den_user.create_time IS '创建时间';
COMMENT ON COLUMN den.den_user.update_time IS '更新时间';

-- 3. 组织成员与角色关系表
CREATE TABLE IF NOT EXISTS den.den_organization_member (
    id              varchar(40) NOT NULL,
    organization_id varchar(40) NOT NULL,
    user_id         varchar(40) NOT NULL,
    role            varchar(24) NOT NULL DEFAULT 'member',
    status          varchar(16) NOT NULL DEFAULT 'active',
    joined_at       timestamptz NOT NULL DEFAULT now(),
    revoked_at      timestamptz,
    update_time     timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_den_organization_member PRIMARY KEY (id),
    CONSTRAINT uk_den_org_member_org_user UNIQUE (organization_id, user_id),
    CONSTRAINT fk_den_member_org FOREIGN KEY (organization_id) REFERENCES den.den_organization (id) ON DELETE CASCADE,
    CONSTRAINT fk_den_member_user FOREIGN KEY (user_id) REFERENCES den.den_user (id) ON DELETE CASCADE
);
COMMENT ON TABLE den.den_organization_member IS '组织成员与角色关系表';
COMMENT ON COLUMN den.den_organization_member.id IS '成员关系主键 ID（mem_ + ULID）';
COMMENT ON COLUMN den.den_organization_member.organization_id IS '组织 ID';
COMMENT ON COLUMN den.den_organization_member.user_id IS '用户 ID';
COMMENT ON COLUMN den.den_organization_member.role IS '组织内角色：owner/admin/member';
COMMENT ON COLUMN den.den_organization_member.status IS '成员状态：active/revoked';
COMMENT ON COLUMN den.den_organization_member.joined_at IS '加入组织时间';
COMMENT ON COLUMN den.den_organization_member.revoked_at IS '撤销成员资格时间';
COMMENT ON COLUMN den.den_organization_member.update_time IS '更新时间';
CREATE INDEX IF NOT EXISTS idx_den_member_user_status ON den.den_organization_member (user_id, status);

-- 4. 组织成员邀请表
CREATE TABLE IF NOT EXISTS den.den_organization_invite (
    id              varchar(40)  NOT NULL,
    organization_id varchar(40)  NOT NULL,
    email           varchar(255) NOT NULL,
    role            varchar(24)  NOT NULL DEFAULT 'member',
    token_hash      char(64)     NOT NULL,
    status          varchar(16)  NOT NULL DEFAULT 'pending',
    expires_at      timestamptz  NOT NULL,
    invited_by      varchar(40),
    create_time     timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_den_organization_invite PRIMARY KEY (id),
    CONSTRAINT uk_den_invite_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_den_invite_org FOREIGN KEY (organization_id) REFERENCES den.den_organization (id) ON DELETE CASCADE
);
COMMENT ON TABLE den.den_organization_invite IS '组织成员邀请表';
COMMENT ON COLUMN den.den_organization_invite.id IS '邀请主键 ID（inv_ + ULID）';
COMMENT ON COLUMN den.den_organization_invite.organization_id IS '组织 ID';
COMMENT ON COLUMN den.den_organization_invite.email IS '被邀请人邮箱（小写）';
COMMENT ON COLUMN den.den_organization_invite.role IS '预设角色：admin/member';
COMMENT ON COLUMN den.den_organization_invite.token_hash IS '邀请令牌 SHA-256 哈希';
COMMENT ON COLUMN den.den_organization_invite.status IS '邀请状态：pending/accepted/revoked/expired';
COMMENT ON COLUMN den.den_organization_invite.expires_at IS '邀请过期时间';
COMMENT ON COLUMN den.den_organization_invite.invited_by IS '邀请发起人 ID';
COMMENT ON COLUMN den.den_organization_invite.create_time IS '创建时间';
CREATE INDEX IF NOT EXISTS idx_den_invite_org_email ON den.den_organization_invite (organization_id, email, status);

-- 5. 组织企业 SSO 配置表
CREATE TABLE IF NOT EXISTS den.den_sso_provider (
    id                varchar(40)  NOT NULL,
    organization_id   varchar(40)  NOT NULL,
    protocol          varchar(16)  NOT NULL DEFAULT 'oidc',
    email_domain      varchar(255) NOT NULL,
    issuer_url        varchar(512) NOT NULL,
    client_id         varchar(255) NOT NULL,
    client_secret_enc text,
    extra_config_json jsonb        NOT NULL DEFAULT '{}'::jsonb,
    enforced_flag     smallint     NOT NULL DEFAULT 0,
    enabled_flag      smallint     NOT NULL DEFAULT 1,
    create_time       timestamptz  NOT NULL DEFAULT now(),
    update_time       timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_den_sso_provider PRIMARY KEY (id),
    CONSTRAINT uk_den_sso_email_domain UNIQUE (email_domain),
    CONSTRAINT fk_den_sso_org FOREIGN KEY (organization_id) REFERENCES den.den_organization (id) ON DELETE CASCADE
);
COMMENT ON TABLE den.den_sso_provider IS '组织企业 SSO 配置表';
COMMENT ON COLUMN den.den_sso_provider.id IS 'SSO 配置主键 ID（sso_ + ULID）';
COMMENT ON COLUMN den.den_sso_provider.organization_id IS '组织 ID';
COMMENT ON COLUMN den.den_sso_provider.protocol IS '协议类型：oidc/saml';
COMMENT ON COLUMN den.den_sso_provider.email_domain IS '绑定的企业邮箱域名（小写）';
COMMENT ON COLUMN den.den_sso_provider.issuer_url IS 'OIDC Issuer 或 SAML EntityID';
COMMENT ON COLUMN den.den_sso_provider.client_id IS 'OIDC Client ID';
COMMENT ON COLUMN den.den_sso_provider.client_secret_enc IS 'AES-256-GCM 加密后的 Client Secret';
COMMENT ON COLUMN den.den_sso_provider.extra_config_json IS '扩展配置（scopes/claim 映射/SAML 证书）';
COMMENT ON COLUMN den.den_sso_provider.enforced_flag IS '是否强制仅允许 SSO 登录：0 否，1 是';
COMMENT ON COLUMN den.den_sso_provider.enabled_flag IS '是否启用：0 否，1 是';
COMMENT ON COLUMN den.den_sso_provider.create_time IS '创建时间';
COMMENT ON COLUMN den.den_sso_provider.update_time IS '更新时间';
CREATE INDEX IF NOT EXISTS idx_den_sso_org ON den.den_sso_provider (organization_id);

-- 6. 桌面登录一次性授权码表
CREATE TABLE IF NOT EXISTS den.den_desktop_handoff_code (
    code_hash       char(64)    NOT NULL,
    user_id         varchar(40) NOT NULL,
    organization_id varchar(40),
    client_type     varchar(32) NOT NULL DEFAULT 'desktop',
    expires_at      timestamptz NOT NULL,
    consumed_at     timestamptz,
    create_time     timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_den_desktop_handoff_code PRIMARY KEY (code_hash),
    CONSTRAINT fk_den_handoff_user FOREIGN KEY (user_id) REFERENCES den.den_user (id) ON DELETE CASCADE
);
COMMENT ON TABLE den.den_desktop_handoff_code IS '桌面登录一次性授权码表';
COMMENT ON COLUMN den.den_desktop_handoff_code.code_hash IS '一次性授权码 SHA-256 哈希（主键）';
COMMENT ON COLUMN den.den_desktop_handoff_code.user_id IS '用户 ID';
COMMENT ON COLUMN den.den_desktop_handoff_code.organization_id IS '当前活跃组织 ID';
COMMENT ON COLUMN den.den_desktop_handoff_code.client_type IS '客户端类型：desktop/web/cli';
COMMENT ON COLUMN den.den_desktop_handoff_code.expires_at IS '授权码过期时间';
COMMENT ON COLUMN den.den_desktop_handoff_code.consumed_at IS '已消费时间（防重放）';
COMMENT ON COLUMN den.den_desktop_handoff_code.create_time IS '创建时间';
CREATE INDEX IF NOT EXISTS idx_den_handoff_expires ON den.den_desktop_handoff_code (expires_at);

-- 7. 客户端会话令牌表
CREATE TABLE IF NOT EXISTS den.den_client_session (
    id              varchar(40) NOT NULL,
    user_id         varchar(40) NOT NULL,
    organization_id varchar(40),
    token_hash      char(64)    NOT NULL,
    client_type     varchar(32) NOT NULL DEFAULT 'desktop',
    expires_at      timestamptz NOT NULL,
    revoked_at      timestamptz,
    last_seen_at    timestamptz NOT NULL DEFAULT now(),
    create_time     timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_den_client_session PRIMARY KEY (id),
    CONSTRAINT uk_den_session_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_den_session_user FOREIGN KEY (user_id) REFERENCES den.den_user (id) ON DELETE CASCADE
);
COMMENT ON TABLE den.den_client_session IS '客户端会话令牌表';
COMMENT ON COLUMN den.den_client_session.id IS '会话主键 ID（ses_ + ULID）';
COMMENT ON COLUMN den.den_client_session.user_id IS '用户 ID';
COMMENT ON COLUMN den.den_client_session.organization_id IS '活跃组织 ID';
COMMENT ON COLUMN den.den_client_session.token_hash IS 'Bearer Token SHA-256 哈希';
COMMENT ON COLUMN den.den_client_session.client_type IS '客户端类型：desktop/web/cli';
COMMENT ON COLUMN den.den_client_session.expires_at IS '令牌过期时间';
COMMENT ON COLUMN den.den_client_session.revoked_at IS '令牌吊销时间';
COMMENT ON COLUMN den.den_client_session.last_seen_at IS '最近活跃时间';
COMMENT ON COLUMN den.den_client_session.create_time IS '创建时间';
CREATE INDEX IF NOT EXISTS idx_den_session_user_org ON den.den_client_session (user_id, organization_id);

-- 8. 组织桌面安全策略版本表
CREATE TABLE IF NOT EXISTS den.den_desktop_policy (
    id                             varchar(40) NOT NULL,
    organization_id                varchar(40) NOT NULL,
    version                        integer     NOT NULL DEFAULT 1,
    active_flag                    smallint    NOT NULL DEFAULT 1,
    sandbox_only_flag              smallint    NOT NULL DEFAULT 0,
    allow_local_provider_keys_flag smallint    NOT NULL DEFAULT 0,
    policy_json                    jsonb       NOT NULL DEFAULT '{}'::jsonb,
    publish_user_id                varchar(40),
    published_at                   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_den_desktop_policy PRIMARY KEY (id),
    CONSTRAINT uk_den_policy_org_version UNIQUE (organization_id, version),
    CONSTRAINT fk_den_policy_org FOREIGN KEY (organization_id) REFERENCES den.den_organization (id) ON DELETE CASCADE
);
COMMENT ON TABLE den.den_desktop_policy IS '组织桌面安全策略版本表';
COMMENT ON COLUMN den.den_desktop_policy.id IS '策略主键 ID（pol_ + ULID）';
COMMENT ON COLUMN den.den_desktop_policy.organization_id IS '组织 ID';
COMMENT ON COLUMN den.den_desktop_policy.version IS '同组织递增策略版本号';
COMMENT ON COLUMN den.den_desktop_policy.active_flag IS '是否当前生效版本：0 否，1 是';
COMMENT ON COLUMN den.den_desktop_policy.sandbox_only_flag IS '是否强制仅允许沙箱模式：0 否，1 是';
COMMENT ON COLUMN den.den_desktop_policy.allow_local_provider_keys_flag IS '是否允许员工自填个人模型 Key：0 否，1 是';
COMMENT ON COLUMN den.den_desktop_policy.policy_json IS '完整桌面策略 JSON（上传/外发权限、受管 OpenCode 配置等）';
COMMENT ON COLUMN den.den_desktop_policy.publish_user_id IS '发布人 ID';
COMMENT ON COLUMN den.den_desktop_policy.published_at IS '发布时间';
CREATE UNIQUE INDEX IF NOT EXISTS uk_den_policy_org_active ON den.den_desktop_policy (organization_id) WHERE active_flag = 1;

-- 9. 组织受管资源表（Skills/Plugins/MCP/Prompts）
CREATE TABLE IF NOT EXISTS den.den_managed_resource (
    id              varchar(40)  NOT NULL,
    organization_id varchar(40)  NOT NULL,
    resource_type   varchar(24)  NOT NULL,
    resource_key    varchar(128) NOT NULL,
    name            varchar(128) NOT NULL,
    version         varchar(32)  NOT NULL DEFAULT '1.0.0',
    payload_json    jsonb        NOT NULL DEFAULT '{}'::jsonb,
    secret_enc      text,
    enabled_flag    smallint     NOT NULL DEFAULT 1,
    create_time     timestamptz  NOT NULL DEFAULT now(),
    update_time     timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_den_managed_resource PRIMARY KEY (id),
    CONSTRAINT uk_den_res_org_type_key UNIQUE (organization_id, resource_type, resource_key),
    CONSTRAINT fk_den_res_org FOREIGN KEY (organization_id) REFERENCES den.den_organization (id) ON DELETE CASCADE
);
COMMENT ON TABLE den.den_managed_resource IS '组织受管资源表（Skills/Plugins/MCP/Prompts）';
COMMENT ON COLUMN den.den_managed_resource.id IS '资源主键 ID（res_ + ULID）';
COMMENT ON COLUMN den.den_managed_resource.organization_id IS '组织 ID';
COMMENT ON COLUMN den.den_managed_resource.resource_type IS '资源类型：skill/plugin/mcp/prompt';
COMMENT ON COLUMN den.den_managed_resource.resource_key IS '组织内唯一资源标识';
COMMENT ON COLUMN den.den_managed_resource.name IS '资源展示名称';
COMMENT ON COLUMN den.den_managed_resource.version IS '资源版本号';
COMMENT ON COLUMN den.den_managed_resource.payload_json IS '资源配置与内容载荷（不含明文密钥）';
COMMENT ON COLUMN den.den_managed_resource.secret_enc IS 'AES-256-GCM 加密的关联凭据';
COMMENT ON COLUMN den.den_managed_resource.enabled_flag IS '是否启用下发：0 否，1 是';
COMMENT ON COLUMN den.den_managed_resource.create_time IS '创建时间';
COMMENT ON COLUMN den.den_managed_resource.update_time IS '更新时间';
CREATE INDEX IF NOT EXISTS idx_den_res_org_type_enabled ON den.den_managed_resource (organization_id, resource_type, enabled_flag);

-- 10. 企业控制面审计日志表
CREATE TABLE IF NOT EXISTS den.den_audit_log (
    id              bigint      GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    organization_id varchar(40),
    actor_id        varchar(64) NOT NULL,
    action          varchar(64) NOT NULL,
    target_type     varchar(32) NOT NULL,
    target_id       varchar(64),
    summary_json    jsonb       NOT NULL DEFAULT '{}'::jsonb,
    client_ip       varchar(64),
    create_time     timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_den_audit_log PRIMARY KEY (id)
);
COMMENT ON TABLE den.den_audit_log IS '企业控制面审计日志表';
COMMENT ON COLUMN den.den_audit_log.id IS '审计日志自增主键';
COMMENT ON COLUMN den.den_audit_log.organization_id IS '所属组织 ID';
COMMENT ON COLUMN den.den_audit_log.actor_id IS '操作人 ID';
COMMENT ON COLUMN den.den_audit_log.action IS '操作动作代码（如 policy.publish/member.revoke）';
COMMENT ON COLUMN den.den_audit_log.target_type IS '目标对象类型';
COMMENT ON COLUMN den.den_audit_log.target_id IS '目标对象 ID';
COMMENT ON COLUMN den.den_audit_log.summary_json IS '脱敏后的前后变更摘要';
COMMENT ON COLUMN den.den_audit_log.client_ip IS '客户端 IP';
COMMENT ON COLUMN den.den_audit_log.create_time IS '操作时间';
CREATE INDEX IF NOT EXISTS idx_den_audit_org_time ON den.den_audit_log (organization_id, create_time DESC);
