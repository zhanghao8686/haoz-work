-- OpenWork AI 模型网关与计量（gateway schema）6 张核心表 PostgreSQL 基线
-- 约定：严禁跨 schema 建立指向 den 的外键，零 CHECK 约束，对齐 sa-admin 风格，全表全字段附中文注释。

-- 1. 上游模型商与加密凭据表
CREATE TABLE IF NOT EXISTS gateway.gw_upstream_provider (
    id                 varchar(40)  NOT NULL,
    organization_id    varchar(40)  NOT NULL,
    name               varchar(128) NOT NULL,
    protocol_family    varchar(24)  NOT NULL,
    base_url           varchar(512) NOT NULL,
    api_key_enc        text         NOT NULL,
    key_version        integer      NOT NULL DEFAULT 1,
    extra_headers_json jsonb        NOT NULL DEFAULT '{}'::jsonb,
    timeout_ms         integer      NOT NULL DEFAULT 120000,
    enabled_flag       smallint     NOT NULL DEFAULT 1,
    create_time        timestamptz  NOT NULL DEFAULT now(),
    update_time        timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_gw_upstream_provider PRIMARY KEY (id)
);
COMMENT ON TABLE gateway.gw_upstream_provider IS '上游模型商配置与加密凭据表';
COMMENT ON COLUMN gateway.gw_upstream_provider.id IS '上游提供商主键 ID（ipr_ + ULID）';
COMMENT ON COLUMN gateway.gw_upstream_provider.organization_id IS '所属组织稳定业务 ID（不建跨域外键）';
COMMENT ON COLUMN gateway.gw_upstream_provider.name IS '提供商展示名称';
COMMENT ON COLUMN gateway.gw_upstream_provider.protocol_family IS '协议族：openai/anthropic/gemini/openai_compat';
COMMENT ON COLUMN gateway.gw_upstream_provider.base_url IS '上游 API 基础地址';
COMMENT ON COLUMN gateway.gw_upstream_provider.api_key_enc IS 'AES-256-GCM 加密后的上游 API Key';
COMMENT ON COLUMN gateway.gw_upstream_provider.key_version IS '加密主密钥版本号（用于轮换）';
COMMENT ON COLUMN gateway.gw_upstream_provider.extra_headers_json IS '附加请求头配置（不含明文密钥）';
COMMENT ON COLUMN gateway.gw_upstream_provider.timeout_ms IS '上游首字节/连接超时毫秒数';
COMMENT ON COLUMN gateway.gw_upstream_provider.enabled_flag IS '是否启用：0 否，1 是';
COMMENT ON COLUMN gateway.gw_upstream_provider.create_time IS '创建时间';
COMMENT ON COLUMN gateway.gw_upstream_provider.update_time IS '更新时间';
CREATE INDEX IF NOT EXISTS idx_gw_provider_org_enabled ON gateway.gw_upstream_provider (organization_id, enabled_flag);

-- 2. 组织模型目录与 gwm_* 别名表
CREATE TABLE IF NOT EXISTS gateway.gw_model_catalog (
    id                      varchar(40)    NOT NULL,
    organization_id         varchar(40)    NOT NULL,
    provider_id             varchar(40)    NOT NULL,
    gateway_model_id        varchar(128)   NOT NULL,
    upstream_model_name     varchar(128)   NOT NULL,
    display_name            varchar(128)   NOT NULL,
    input_price_per_million numeric(12, 6) NOT NULL DEFAULT 0,
    output_price_per_million numeric(12, 6) NOT NULL DEFAULT 0,
    default_flag            smallint       NOT NULL DEFAULT 0,
    enabled_flag            smallint       NOT NULL DEFAULT 1,
    update_time             timestamptz    NOT NULL DEFAULT now(),
    CONSTRAINT pk_gw_model_catalog PRIMARY KEY (id),
    CONSTRAINT uk_gw_model_org_alias UNIQUE (organization_id, gateway_model_id),
    CONSTRAINT fk_gw_model_provider FOREIGN KEY (provider_id) REFERENCES gateway.gw_upstream_provider (id) ON DELETE CASCADE
);
COMMENT ON TABLE gateway.gw_model_catalog IS '组织可用模型目录与 gwm_* 别名映射表';
COMMENT ON COLUMN gateway.gw_model_catalog.id IS '目录项主键 ID';
COMMENT ON COLUMN gateway.gw_model_catalog.organization_id IS '所属组织稳定业务 ID（不建跨域外键）';
COMMENT ON COLUMN gateway.gw_model_catalog.provider_id IS '关联上游提供商 ID';
COMMENT ON COLUMN gateway.gw_model_catalog.gateway_model_id IS '对外暴露的网关模型别名 ID（gwm_*）';
COMMENT ON COLUMN gateway.gw_model_catalog.upstream_model_name IS '上游真实模型名称';
COMMENT ON COLUMN gateway.gw_model_catalog.display_name IS '前端展示名称';
COMMENT ON COLUMN gateway.gw_model_catalog.input_price_per_million IS '每百万输入 Token 单价';
COMMENT ON COLUMN gateway.gw_model_catalog.output_price_per_million IS '每百万输出 Token 单价';
COMMENT ON COLUMN gateway.gw_model_catalog.default_flag IS '是否为组织默认模型：0 否，1 是';
COMMENT ON COLUMN gateway.gw_model_catalog.enabled_flag IS '是否开放使用：0 否，1 是';
COMMENT ON COLUMN gateway.gw_model_catalog.update_time IS '更新时间';
CREATE INDEX IF NOT EXISTS idx_gw_model_provider ON gateway.gw_model_catalog (provider_id, enabled_flag);

-- 3. 成员受控网关密钥表（ow_gw_*）
CREATE TABLE IF NOT EXISTS gateway.gw_api_key (
    id              varchar(40) NOT NULL,
    organization_id varchar(40) NOT NULL,
    user_id         varchar(40) NOT NULL,
    provider_id     varchar(40),
    key_prefix      varchar(20) NOT NULL,
    key_hash        char(64)    NOT NULL,
    status          varchar(16) NOT NULL DEFAULT 'active',
    expires_at      timestamptz,
    last_used_at    timestamptz,
    create_time     timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_gw_api_key PRIMARY KEY (id),
    CONSTRAINT uk_gw_api_key_hash UNIQUE (key_hash)
);
COMMENT ON TABLE gateway.gw_api_key IS '成员受控网关密钥表（ow_gw_* 哈希）';
COMMENT ON COLUMN gateway.gw_api_key.id IS '网关密钥主键 ID（gwk_ + ULID）';
COMMENT ON COLUMN gateway.gw_api_key.organization_id IS '所属组织稳定业务 ID（不建跨域外键）';
COMMENT ON COLUMN gateway.gw_api_key.user_id IS '归属成员稳定业务 ID（不建跨域外键）';
COMMENT ON COLUMN gateway.gw_api_key.provider_id IS '限定上游提供商 ID（空表示组织通用）';
COMMENT ON COLUMN gateway.gw_api_key.key_prefix IS '密钥展示前缀（前 12 位）';
COMMENT ON COLUMN gateway.gw_api_key.key_hash IS '密钥完整值 SHA-256 哈希（鉴权用）';
COMMENT ON COLUMN gateway.gw_api_key.status IS '密钥状态：active/revoked';
COMMENT ON COLUMN gateway.gw_api_key.expires_at IS '可选过期时间';
COMMENT ON COLUMN gateway.gw_api_key.last_used_at IS '最近调用时间';
COMMENT ON COLUMN gateway.gw_api_key.create_time IS '创建时间';
CREATE INDEX IF NOT EXISTS idx_gw_key_org_user ON gateway.gw_api_key (organization_id, user_id, status);

-- 4. 组织与成员额度策略表
CREATE TABLE IF NOT EXISTS gateway.gw_usage_limit_policy (
    id                  varchar(40)    NOT NULL,
    organization_id     varchar(40)    NOT NULL,
    scope_type          varchar(16)    NOT NULL,
    user_id             varchar(40),
    daily_token_limit   bigint,
    monthly_token_limit bigint,
    daily_cost_limit    numeric(12, 4),
    monthly_cost_limit  numeric(12, 4),
    rpm_limit           integer        DEFAULT 60,
    update_time         timestamptz    NOT NULL DEFAULT now(),
    CONSTRAINT pk_gw_usage_limit_policy PRIMARY KEY (id)
);
COMMENT ON TABLE gateway.gw_usage_limit_policy IS '组织与成员周期额度策略表';
COMMENT ON COLUMN gateway.gw_usage_limit_policy.id IS '额度策略主键 ID（lim_ + ULID）';
COMMENT ON COLUMN gateway.gw_usage_limit_policy.organization_id IS '所属组织稳定业务 ID（不建跨域外键）';
COMMENT ON COLUMN gateway.gw_usage_limit_policy.scope_type IS '生效范围：org_default/member';
COMMENT ON COLUMN gateway.gw_usage_limit_policy.user_id IS '目标成员稳定业务 ID（scope_type=member 时必填）';
COMMENT ON COLUMN gateway.gw_usage_limit_policy.daily_token_limit IS '每日 Token 上限（空为不限）';
COMMENT ON COLUMN gateway.gw_usage_limit_policy.monthly_token_limit IS '每月 Token 上限（空为不限）';
COMMENT ON COLUMN gateway.gw_usage_limit_policy.daily_cost_limit IS '每日费用上限（空为不限）';
COMMENT ON COLUMN gateway.gw_usage_limit_policy.monthly_cost_limit IS '每月费用上限（空为不限）';
COMMENT ON COLUMN gateway.gw_usage_limit_policy.rpm_limit IS '每分钟最大请求数（RPM）';
COMMENT ON COLUMN gateway.gw_usage_limit_policy.update_time IS '更新时间';
CREATE UNIQUE INDEX IF NOT EXISTS uk_gw_limit_org_default ON gateway.gw_usage_limit_policy (organization_id) WHERE scope_type = 'org_default';
CREATE UNIQUE INDEX IF NOT EXISTS uk_gw_limit_org_member ON gateway.gw_usage_limit_policy (organization_id, user_id) WHERE scope_type = 'member';

-- 5. AI 网关调用与 Token 计量明细表
CREATE TABLE IF NOT EXISTS gateway.gw_usage_log (
    id                  bigint         GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    request_id          varchar(64)    NOT NULL,
    organization_id     varchar(40)    NOT NULL,
    user_id             varchar(40)    NOT NULL,
    api_key_id          varchar(40)    NOT NULL,
    provider_id         varchar(40)    NOT NULL,
    gateway_model_id    varchar(128)   NOT NULL,
    upstream_model_name varchar(128)   NOT NULL,
    http_status         smallint       NOT NULL,
    prompt_tokens       integer        NOT NULL DEFAULT 0,
    completion_tokens   integer        NOT NULL DEFAULT 0,
    cache_read_tokens   integer        NOT NULL DEFAULT 0,
    estimated_cost      numeric(12, 6) NOT NULL DEFAULT 0,
    latency_ms          integer        NOT NULL DEFAULT 0,
    ttft_ms             integer,
    create_time         timestamptz    NOT NULL DEFAULT now(),
    CONSTRAINT pk_gw_usage_log PRIMARY KEY (id),
    CONSTRAINT uk_gw_usage_request_id UNIQUE (request_id)
);
COMMENT ON TABLE gateway.gw_usage_log IS 'AI 网关调用与 Token 计量明细表';
COMMENT ON COLUMN gateway.gw_usage_log.id IS '计量记录自增主键';
COMMENT ON COLUMN gateway.gw_usage_log.request_id IS '幂等请求追踪 ID（防异步重试重复记账）';
COMMENT ON COLUMN gateway.gw_usage_log.organization_id IS '组织 ID';
COMMENT ON COLUMN gateway.gw_usage_log.user_id IS '成员 ID';
COMMENT ON COLUMN gateway.gw_usage_log.api_key_id IS '使用的网关 Key ID';
COMMENT ON COLUMN gateway.gw_usage_log.provider_id IS '上游提供商 ID';
COMMENT ON COLUMN gateway.gw_usage_log.gateway_model_id IS '请求的网关模型别名 ID';
COMMENT ON COLUMN gateway.gw_usage_log.upstream_model_name IS '实际调用上游模型名';
COMMENT ON COLUMN gateway.gw_usage_log.http_status IS 'HTTP 响应状态码';
COMMENT ON COLUMN gateway.gw_usage_log.prompt_tokens IS '输入 Token 数';
COMMENT ON COLUMN gateway.gw_usage_log.completion_tokens IS '输出 Token 数';
COMMENT ON COLUMN gateway.gw_usage_log.cache_read_tokens IS '缓存命中读取 Token 数';
COMMENT ON COLUMN gateway.gw_usage_log.estimated_cost IS '按目录单价计算的估算费用';
COMMENT ON COLUMN gateway.gw_usage_log.latency_ms IS '请求总耗时（毫秒）';
COMMENT ON COLUMN gateway.gw_usage_log.ttft_ms IS '首帧返回耗时（毫秒）';
COMMENT ON COLUMN gateway.gw_usage_log.create_time IS '调用发生时间';
CREATE INDEX IF NOT EXISTS idx_gw_usage_org_user_time ON gateway.gw_usage_log (organization_id, user_id, create_time DESC);
CREATE INDEX IF NOT EXISTS idx_gw_usage_org_time ON gateway.gw_usage_log (organization_id, create_time DESC);

-- 6. 成员额度重置/提额审批表
CREATE TABLE IF NOT EXISTS gateway.gw_usage_reset_request (
    id              varchar(40)  NOT NULL,
    organization_id varchar(40)  NOT NULL,
    user_id         varchar(40)  NOT NULL,
    reason          varchar(500) NOT NULL DEFAULT '',
    status          varchar(16)  NOT NULL DEFAULT 'pending',
    reviewer_id     varchar(64),
    review_note     varchar(500),
    reviewed_at     timestamptz,
    create_time     timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_gw_usage_reset_request PRIMARY KEY (id)
);
COMMENT ON TABLE gateway.gw_usage_reset_request IS '成员额度重置与提额审批申请表';
COMMENT ON COLUMN gateway.gw_usage_reset_request.id IS '申请主键 ID（urr_ + ULID）';
COMMENT ON COLUMN gateway.gw_usage_reset_request.organization_id IS '组织稳定业务 ID（不建跨域外键）';
COMMENT ON COLUMN gateway.gw_usage_reset_request.user_id IS '申请成员稳定业务 ID（不建跨域外键）';
COMMENT ON COLUMN gateway.gw_usage_reset_request.reason IS '申请原因说明';
COMMENT ON COLUMN gateway.gw_usage_reset_request.status IS '审批状态：pending/approved/rejected';
COMMENT ON COLUMN gateway.gw_usage_reset_request.reviewer_id IS '审批人 ID';
COMMENT ON COLUMN gateway.gw_usage_reset_request.review_note IS '审批备注';
COMMENT ON COLUMN gateway.gw_usage_reset_request.reviewed_at IS '审批完成时间';
COMMENT ON COLUMN gateway.gw_usage_reset_request.create_time IS '提交时间';
CREATE INDEX IF NOT EXISTS idx_gw_reset_org_status_time ON gateway.gw_usage_reset_request (organization_id, status, create_time DESC);
