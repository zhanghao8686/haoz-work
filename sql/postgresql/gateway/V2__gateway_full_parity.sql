-- 块 ②（Gateway）全量对标增量建表脚本（3 张新表 + 2 个向后兼容扩展列，幂等可重复执行）
-- 规范：归属 gateway schema、零跨 schema 外键、零 CHECK 约束、全字段中文注释、授权 openwork_app

SET search_path TO gateway;

-- 0. 向后兼容扩展上游提供商表（支持成员 OAuth 授权模式）
ALTER TABLE gateway.gw_upstream_provider
    ADD COLUMN IF NOT EXISTS auth_mode VARCHAR(32) NOT NULL DEFAULT 'org_api_key';
ALTER TABLE gateway.gw_upstream_provider
    ADD COLUMN IF NOT EXISTS oauth_config_json JSONB;
COMMENT ON COLUMN gateway.gw_upstream_provider.auth_mode IS '鉴权模式（org_api_key组织托管密钥/member_oauth成员个人OAuth）';
COMMENT ON COLUMN gateway.gw_upstream_provider.oauth_config_json IS '成员OAuth上游授权元数据JSON';

-- 1. 模型细粒度可见与调用权限表
CREATE TABLE IF NOT EXISTS gateway.gw_model_access (
    id              VARCHAR(40) PRIMARY KEY,
    organization_id VARCHAR(40) NOT NULL,
    model_id        VARCHAR(40) NOT NULL,
    subject_type    VARCHAR(16) NOT NULL,
    subject_id      VARCHAR(64) NOT NULL DEFAULT '',
    allow_flag      BOOLEAN     NOT NULL DEFAULT TRUE,
    create_time     TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_gw_model_access_unique
    ON gateway.gw_model_access (model_id, subject_type, subject_id);
CREATE INDEX IF NOT EXISTS idx_gw_model_access_org
    ON gateway.gw_model_access (organization_id, subject_type, subject_id);
COMMENT ON TABLE gateway.gw_model_access IS '模型细粒度可见与调用权限表';
COMMENT ON COLUMN gateway.gw_model_access.id IS '权限主键ID（gma_前缀）';
COMMENT ON COLUMN gateway.gw_model_access.organization_id IS '所属组织ID';
COMMENT ON COLUMN gateway.gw_model_access.model_id IS '关联模型目录ID（gw_model_catalog.id）';
COMMENT ON COLUMN gateway.gw_model_access.subject_type IS '主体类型（org_all全组织/role角色/user成员）';
COMMENT ON COLUMN gateway.gw_model_access.subject_id IS '主体标识（org_all为空串，role为角色名，user为用户ID）';
COMMENT ON COLUMN gateway.gw_model_access.allow_flag IS '是否允许可见与调用';
COMMENT ON COLUMN gateway.gw_model_access.create_time IS '创建时间';
COMMENT ON COLUMN gateway.gw_model_access.update_time IS '更新时间';

-- 2. 多上游主备 Fallback 路由表
CREATE TABLE IF NOT EXISTS gateway.gw_model_route (
    id                  VARCHAR(40)  PRIMARY KEY,
    organization_id     VARCHAR(40)  NOT NULL,
    gateway_model_alias VARCHAR(128) NOT NULL,
    provider_id         VARCHAR(40)  NOT NULL,
    upstream_model_id   VARCHAR(128) NOT NULL,
    priority            INTEGER      NOT NULL DEFAULT 10,
    timeout_ms          INTEGER      NOT NULL DEFAULT 30000,
    enabled             BOOLEAN      NOT NULL DEFAULT TRUE,
    create_time         TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time         TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_gw_model_route_lookup
    ON gateway.gw_model_route (organization_id, gateway_model_alias, enabled, priority);
COMMENT ON TABLE gateway.gw_model_route IS 'AI网关多上游主备Fallback路由表';
COMMENT ON COLUMN gateway.gw_model_route.id IS '路由主键ID（gmr_前缀）';
COMMENT ON COLUMN gateway.gw_model_route.organization_id IS '所属组织ID';
COMMENT ON COLUMN gateway.gw_model_route.gateway_model_alias IS '对外模型别名（gwm_*）';
COMMENT ON COLUMN gateway.gw_model_route.provider_id IS '目标上游提供商ID';
COMMENT ON COLUMN gateway.gw_model_route.upstream_model_id IS '该上游对应的真实模型名';
COMMENT ON COLUMN gateway.gw_model_route.priority IS '优先级（数值越小越优先，主上游10/备用20）';
COMMENT ON COLUMN gateway.gw_model_route.timeout_ms IS '首帧连接超时毫秒数';
COMMENT ON COLUMN gateway.gw_model_route.enabled IS '是否启用';
COMMENT ON COLUMN gateway.gw_model_route.create_time IS '创建时间';
COMMENT ON COLUMN gateway.gw_model_route.update_time IS '更新时间';

-- 3. 成员个人 OAuth 上游凭据表
CREATE TABLE IF NOT EXISTS gateway.gw_member_provider_credential (
    id                VARCHAR(40) PRIMARY KEY,
    organization_id   VARCHAR(40) NOT NULL,
    provider_id       VARCHAR(40) NOT NULL,
    user_id           VARCHAR(40) NOT NULL,
    credential_set_id VARCHAR(40) NOT NULL,
    token_enc         TEXT        NOT NULL,
    key_version       VARCHAR(16) NOT NULL DEFAULT 'v1',
    expires_at        TIMESTAMPTZ,
    status            VARCHAR(16) NOT NULL DEFAULT 'active',
    create_time       TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time       TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_gw_member_cred_unique
    ON gateway.gw_member_provider_credential (organization_id, provider_id, user_id);
COMMENT ON TABLE gateway.gw_member_provider_credential IS '成员个人OAuth上游凭据表';
COMMENT ON COLUMN gateway.gw_member_provider_credential.id IS '凭据主键ID（gmc_前缀）';
COMMENT ON COLUMN gateway.gw_member_provider_credential.organization_id IS '所属组织ID';
COMMENT ON COLUMN gateway.gw_member_provider_credential.provider_id IS '上游提供商ID';
COMMENT ON COLUMN gateway.gw_member_provider_credential.user_id IS '员工用户ID';
COMMENT ON COLUMN gateway.gw_member_provider_credential.credential_set_id IS '客户端对齐的凭据集ID（gcs_前缀）';
COMMENT ON COLUMN gateway.gw_member_provider_credential.token_enc IS '加密的个人OAuth令牌JSON';
COMMENT ON COLUMN gateway.gw_member_provider_credential.key_version IS '主密钥版本号';
COMMENT ON COLUMN gateway.gw_member_provider_credential.expires_at IS '令牌过期时间';
COMMENT ON COLUMN gateway.gw_member_provider_credential.status IS '状态（active有效/revoked已吊销）';
COMMENT ON COLUMN gateway.gw_member_provider_credential.create_time IS '创建时间';
COMMENT ON COLUMN gateway.gw_member_provider_credential.update_time IS '更新时间';

GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA gateway TO openwork_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA gateway TO openwork_app;
