CREATE TABLE IF NOT EXISTS den.den_resource_receipt (
    id                 varchar(40)    NOT NULL,
    organization_id    varchar(40)    NOT NULL,
    member_id          varchar(40)    NOT NULL,
    client_session_id  varchar(40)    NOT NULL,
    inventory_revision varchar(96)    NOT NULL,
    state              varchar(20)    NOT NULL,
    reason_code        varchar(64),
    client_version     varchar(48)    NOT NULL,
    confirmed_at       timestamptz(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    create_user_id     varchar(64)    NOT NULL,
    create_time        timestamptz(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_user_id     varchar(64)    NOT NULL,
    update_time        timestamptz(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_den_resource_receipt PRIMARY KEY (id),
    CONSTRAINT uk_den_receipt_member_session UNIQUE (organization_id, member_id, client_session_id)
);

COMMENT ON TABLE den.den_resource_receipt IS '组织成员各登录终端最新一次受管资源快照确认明细';
COMMENT ON COLUMN den.den_resource_receipt.id IS '回执主键，rrc_ 前缀的 ULID';
COMMENT ON COLUMN den.den_resource_receipt.organization_id IS '所属组织 ID';
COMMENT ON COLUMN den.den_resource_receipt.member_id IS '组织成员记录 ID，不是用户 ID';
COMMENT ON COLUMN den.den_resource_receipt.client_session_id IS '登录终端会话 ID，不含令牌';
COMMENT ON COLUMN den.den_resource_receipt.inventory_revision IS '终端本次确认的清单修订标识';
COMMENT ON COLUMN den.den_resource_receipt.state IS '终端应用结果：已应用、失败或版本不兼容';
COMMENT ON COLUMN den.den_resource_receipt.reason_code IS '未生效原因码，不含原始异常';
COMMENT ON COLUMN den.den_resource_receipt.client_version IS '报告回执的客户端版本';
COMMENT ON COLUMN den.den_resource_receipt.confirmed_at IS '当前结果确认时间';
COMMENT ON COLUMN den.den_resource_receipt.create_user_id IS '创建人 ID';
COMMENT ON COLUMN den.den_resource_receipt.create_time IS '创建时间';
COMMENT ON COLUMN den.den_resource_receipt.update_user_id IS '更新人 ID';
COMMENT ON COLUMN den.den_resource_receipt.update_time IS '最近修改时间';

CREATE TABLE IF NOT EXISTS den.den_managed_turn (
    id                 varchar(40)    NOT NULL,
    organization_id    varchar(40)    NOT NULL,
    member_id          varchar(40)    NOT NULL,
    user_id            varchar(40)    NOT NULL,
    workspace_id       varchar(128)   NOT NULL,
    conversation_id    varchar(128)   NOT NULL,
    client_message_id  varchar(64)    NOT NULL,
    parent_turn_id     varchar(40),
    request_digest     varchar(96)    NOT NULL,
    bindings_json      jsonb          NOT NULL DEFAULT '{}'::jsonb,
    content_enc        text,
    state              varchar(20)    NOT NULL DEFAULT 'accepted',
    outcome            varchar(32),
    reason_code        varchar(64),
    expires_at         timestamptz(6) NOT NULL,
    finished_at        timestamptz(6),
    create_user_id     varchar(64)    NOT NULL,
    create_time        timestamptz(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_user_id     varchar(64)    NOT NULL,
    update_time        timestamptz(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_den_managed_turn PRIMARY KEY (id),
    CONSTRAINT uk_den_turn_message UNIQUE (organization_id, member_id, workspace_id, conversation_id, client_message_id)
);
CREATE INDEX IF NOT EXISTS idx_den_turn_history ON den.den_managed_turn
    (organization_id, member_id, workspace_id, conversation_id, create_time DESC, id DESC);
CREATE INDEX IF NOT EXISTS idx_den_turn_expiry ON den.den_managed_turn
    (expires_at, id) WHERE content_enc IS NOT NULL;

COMMENT ON TABLE den.den_managed_turn IS '企业受管消息轮次、幂等与受控回看明细';
COMMENT ON COLUMN den.den_managed_turn.id IS '受管轮次 ID，trn_ 前缀的 ULID，亦为业务关联号';
COMMENT ON COLUMN den.den_managed_turn.organization_id IS '所属组织 ID';
COMMENT ON COLUMN den.den_managed_turn.member_id IS '发起人成员记录 ID';
COMMENT ON COLUMN den.den_managed_turn.user_id IS '发起人用户 ID';
COMMENT ON COLUMN den.den_managed_turn.workspace_id IS '客户端工作区标识，仅分区不授予权限';
COMMENT ON COLUMN den.den_managed_turn.conversation_id IS '工作区内对话标识';
COMMENT ON COLUMN den.den_managed_turn.client_message_id IS '同一次提交防重号';
COMMENT ON COLUMN den.den_managed_turn.parent_turn_id IS '追问或重试来源轮次';
COMMENT ON COLUMN den.den_managed_turn.request_digest IS '检测同号不同请求的带密钥摘要，不记录明文输入';
COMMENT ON COLUMN den.den_managed_turn.bindings_json IS '资源 ID、修订、文档指纹、引用锚点、模型别名、成员加入时间及撤回时间，不含正文';
COMMENT ON COLUMN den.den_managed_turn.content_enc IS '有效期内的输入、已验证答复和引用展示内容密文';
COMMENT ON COLUMN den.den_managed_turn.state IS '受理、运行、完成、失败、取消、结果未知或已清除';
COMMENT ON COLUMN den.den_managed_turn.outcome IS '回答、无依据、冲突或仅检索结果';
COMMENT ON COLUMN den.den_managed_turn.reason_code IS '错误类型，不含业务正文';
COMMENT ON COLUMN den.den_managed_turn.expires_at IS '受管内容过期时间';
COMMENT ON COLUMN den.den_managed_turn.finished_at IS '首次进入终态时间';
COMMENT ON COLUMN den.den_managed_turn.create_user_id IS '创建人 ID';
COMMENT ON COLUMN den.den_managed_turn.create_time IS '创建时间';
COMMENT ON COLUMN den.den_managed_turn.update_user_id IS '更新人 ID';
COMMENT ON COLUMN den.den_managed_turn.update_time IS '最近状态变更时间';

GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE den.den_resource_receipt, den.den_managed_turn TO openwork_app;
