-- SmartAdmin 底座支撑模块辅助表（首页看板、未读消息、帮助文档、更新日志、意见反馈与热加载）
-- 幂等脚本：重复执行安全；统一归属 smart_admin schema，无跨 schema 外键

SET search_path TO smart_admin;

-- 1. 系统更新日志表
CREATE TABLE IF NOT EXISTS smart_admin.t_change_log (
    change_log_id  BIGSERIAL PRIMARY KEY,
    update_version VARCHAR(128) NOT NULL,
    type           INTEGER      NOT NULL DEFAULT 2,
    publish_author VARCHAR(128) NOT NULL DEFAULT '',
    public_date    DATE,
    content        TEXT,
    link           VARCHAR(512),
    create_time    TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE smart_admin.t_change_log IS '系统更新日志表';
COMMENT ON COLUMN smart_admin.t_change_log.change_log_id IS '更新日志主键';
COMMENT ON COLUMN smart_admin.t_change_log.update_version IS '版本号';
COMMENT ON COLUMN smart_admin.t_change_log.type IS '更新类型（1特大版本 2功能更新 3缺陷修复）';
COMMENT ON COLUMN smart_admin.t_change_log.publish_author IS '发布人';
COMMENT ON COLUMN smart_admin.t_change_log.public_date IS '发布日期';
COMMENT ON COLUMN smart_admin.t_change_log.content IS '更新内容';
COMMENT ON COLUMN smart_admin.t_change_log.link IS '详情跳转链接';
COMMENT ON COLUMN smart_admin.t_change_log.create_time IS '创建时间';
COMMENT ON COLUMN smart_admin.t_change_log.update_time IS '更新时间';

-- 2. 意见反馈表
CREATE TABLE IF NOT EXISTS smart_admin.t_feedback (
    feedback_id         BIGSERIAL PRIMARY KEY,
    feedback_content    TEXT,
    feedback_attachment VARCHAR(1024),
    user_id             BIGINT,
    user_type           INTEGER,
    user_name           VARCHAR(128),
    create_time         TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time         TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE smart_admin.t_feedback IS '意见反馈表';
COMMENT ON COLUMN smart_admin.t_feedback.feedback_id IS '反馈主键';
COMMENT ON COLUMN smart_admin.t_feedback.feedback_content IS '反馈内容';
COMMENT ON COLUMN smart_admin.t_feedback.feedback_attachment IS '反馈附件列表';
COMMENT ON COLUMN smart_admin.t_feedback.user_id IS '提交人ID';
COMMENT ON COLUMN smart_admin.t_feedback.user_type IS '提交人用户类型';
COMMENT ON COLUMN smart_admin.t_feedback.user_name IS '提交人姓名';
COMMENT ON COLUMN smart_admin.t_feedback.create_time IS '创建时间';
COMMENT ON COLUMN smart_admin.t_feedback.update_time IS '更新时间';

-- 3. 站内消息表
CREATE TABLE IF NOT EXISTS smart_admin.t_message (
    message_id         BIGSERIAL PRIMARY KEY,
    message_type       INTEGER     NOT NULL DEFAULT 1,
    receiver_user_type INTEGER     NOT NULL DEFAULT 1,
    receiver_user_id   BIGINT      NOT NULL,
    data_id            VARCHAR(128),
    title              VARCHAR(255) NOT NULL DEFAULT '',
    content            TEXT,
    read_flag          SMALLINT    NOT NULL DEFAULT 0,
    read_time          TIMESTAMPTZ,
    create_time        TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time        TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_message_receiver_read
    ON smart_admin.t_message (receiver_user_type, receiver_user_id, read_flag);
COMMENT ON TABLE smart_admin.t_message IS '站内消息表';
COMMENT ON COLUMN smart_admin.t_message.message_id IS '消息主键';
COMMENT ON COLUMN smart_admin.t_message.message_type IS '消息类型';
COMMENT ON COLUMN smart_admin.t_message.receiver_user_type IS '接收者用户类型';
COMMENT ON COLUMN smart_admin.t_message.receiver_user_id IS '接收者ID';
COMMENT ON COLUMN smart_admin.t_message.data_id IS '关联业务ID';
COMMENT ON COLUMN smart_admin.t_message.title IS '消息标题';
COMMENT ON COLUMN smart_admin.t_message.content IS '消息内容';
COMMENT ON COLUMN smart_admin.t_message.read_flag IS '是否已读（0未读 1已读）';
COMMENT ON COLUMN smart_admin.t_message.read_time IS '已读时间';
COMMENT ON COLUMN smart_admin.t_message.create_time IS '创建时间';
COMMENT ON COLUMN smart_admin.t_message.update_time IS '更新时间';

-- 4. 帮助文档目录、正文、菜单关联与查看记录
CREATE TABLE IF NOT EXISTS smart_admin.t_help_doc_catalog (
    help_doc_catalog_id BIGSERIAL PRIMARY KEY,
    name                VARCHAR(255) NOT NULL,
    parent_id           BIGINT       NOT NULL DEFAULT 0,
    sort                INTEGER      NOT NULL DEFAULT 0,
    create_time         TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time         TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE smart_admin.t_help_doc_catalog IS '帮助文档目录表';
COMMENT ON COLUMN smart_admin.t_help_doc_catalog.help_doc_catalog_id IS '目录主键';
COMMENT ON COLUMN smart_admin.t_help_doc_catalog.name IS '目录名称';
COMMENT ON COLUMN smart_admin.t_help_doc_catalog.parent_id IS '父级目录ID';
COMMENT ON COLUMN smart_admin.t_help_doc_catalog.sort IS '排序号';
COMMENT ON COLUMN smart_admin.t_help_doc_catalog.create_time IS '创建时间';
COMMENT ON COLUMN smart_admin.t_help_doc_catalog.update_time IS '更新时间';

CREATE TABLE IF NOT EXISTS smart_admin.t_help_doc (
    help_doc_id         BIGSERIAL PRIMARY KEY,
    help_doc_catalog_id BIGINT       NOT NULL DEFAULT 0,
    title               VARCHAR(255) NOT NULL,
    content_text        TEXT,
    content_html        TEXT,
    attachment          VARCHAR(1024),
    sort                INTEGER      NOT NULL DEFAULT 0,
    page_view_count     INTEGER      NOT NULL DEFAULT 0,
    user_view_count     INTEGER      NOT NULL DEFAULT 0,
    author              VARCHAR(128),
    create_time         TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time         TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE smart_admin.t_help_doc IS '帮助文档表';
COMMENT ON COLUMN smart_admin.t_help_doc.help_doc_id IS '文档主键';
COMMENT ON COLUMN smart_admin.t_help_doc.help_doc_catalog_id IS '所属目录ID';
COMMENT ON COLUMN smart_admin.t_help_doc.title IS '文档标题';
COMMENT ON COLUMN smart_admin.t_help_doc.content_text IS '纯文本内容';
COMMENT ON COLUMN smart_admin.t_help_doc.content_html IS 'HTML富文本内容';
COMMENT ON COLUMN smart_admin.t_help_doc.attachment IS '附件ID列表';
COMMENT ON COLUMN smart_admin.t_help_doc.sort IS '排序号';
COMMENT ON COLUMN smart_admin.t_help_doc.page_view_count IS '页面浏览次数';
COMMENT ON COLUMN smart_admin.t_help_doc.user_view_count IS '独立用户浏览次数';
COMMENT ON COLUMN smart_admin.t_help_doc.author IS '作者';
COMMENT ON COLUMN smart_admin.t_help_doc.create_time IS '创建时间';
COMMENT ON COLUMN smart_admin.t_help_doc.update_time IS '更新时间';

CREATE TABLE IF NOT EXISTS smart_admin.t_help_doc_relation (
    relation_id   BIGINT       NOT NULL,
    relation_name VARCHAR(255) NOT NULL DEFAULT '',
    help_doc_id   BIGINT       NOT NULL,
    PRIMARY KEY (relation_id, help_doc_id)
);
COMMENT ON TABLE smart_admin.t_help_doc_relation IS '帮助文档与菜单关联表';
COMMENT ON COLUMN smart_admin.t_help_doc_relation.relation_id IS '关联菜单ID';
COMMENT ON COLUMN smart_admin.t_help_doc_relation.relation_name IS '关联菜单名称';
COMMENT ON COLUMN smart_admin.t_help_doc_relation.help_doc_id IS '帮助文档ID';

CREATE TABLE IF NOT EXISTS smart_admin.t_help_doc_view_record (
    help_doc_id      BIGINT      NOT NULL,
    user_id          BIGINT      NOT NULL,
    user_name        VARCHAR(128),
    page_view_count  INTEGER     NOT NULL DEFAULT 1,
    first_ip         VARCHAR(128),
    first_user_agent VARCHAR(512),
    last_ip          VARCHAR(128),
    last_user_agent  VARCHAR(512),
    create_time      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (help_doc_id, user_id)
);
COMMENT ON TABLE smart_admin.t_help_doc_view_record IS '帮助文档查看记录表';
COMMENT ON COLUMN smart_admin.t_help_doc_view_record.help_doc_id IS '帮助文档ID';
COMMENT ON COLUMN smart_admin.t_help_doc_view_record.user_id IS '查看人ID';
COMMENT ON COLUMN smart_admin.t_help_doc_view_record.user_name IS '查看人姓名';
COMMENT ON COLUMN smart_admin.t_help_doc_view_record.page_view_count IS '查看次数';
COMMENT ON COLUMN smart_admin.t_help_doc_view_record.first_ip IS '首次访问IP';
COMMENT ON COLUMN smart_admin.t_help_doc_view_record.first_user_agent IS '首次访问UA';
COMMENT ON COLUMN smart_admin.t_help_doc_view_record.last_ip IS '最近访问IP';
COMMENT ON COLUMN smart_admin.t_help_doc_view_record.last_user_agent IS '最近访问UA';
COMMENT ON COLUMN smart_admin.t_help_doc_view_record.create_time IS '创建时间';
COMMENT ON COLUMN smart_admin.t_help_doc_view_record.update_time IS '更新时间';

-- 5. SmartReload 热加载项与执行结果表
CREATE TABLE IF NOT EXISTS smart_admin.t_reload_item (
    tag            VARCHAR(128) PRIMARY KEY,
    args           VARCHAR(512),
    identification VARCHAR(128) NOT NULL DEFAULT '',
    create_time    TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE smart_admin.t_reload_item IS '热加载配置项表';
COMMENT ON COLUMN smart_admin.t_reload_item.tag IS '加载项唯一标签';
COMMENT ON COLUMN smart_admin.t_reload_item.args IS '热加载参数';
COMMENT ON COLUMN smart_admin.t_reload_item.identification IS '运行标识';
COMMENT ON COLUMN smart_admin.t_reload_item.create_time IS '创建时间';
COMMENT ON COLUMN smart_admin.t_reload_item.update_time IS '更新时间';

CREATE TABLE IF NOT EXISTS smart_admin.t_reload_result (
    tag            VARCHAR(128) NOT NULL,
    identification VARCHAR(128) NOT NULL,
    args           VARCHAR(512),
    result         SMALLINT     NOT NULL DEFAULT 1,
    exception      TEXT,
    create_time    TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE smart_admin.t_reload_result IS '热加载执行结果表';
COMMENT ON COLUMN smart_admin.t_reload_result.tag IS '加载项标签';
COMMENT ON COLUMN smart_admin.t_reload_result.identification IS '运行标识';
COMMENT ON COLUMN smart_admin.t_reload_result.args IS '热加载参数';
COMMENT ON COLUMN smart_admin.t_reload_result.result IS '是否成功（1成功 0失败）';
COMMENT ON COLUMN smart_admin.t_reload_result.exception IS '异常堆栈';
COMMENT ON COLUMN smart_admin.t_reload_result.create_time IS '创建时间';

-- 授予应用最小权限账号读写权限
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA smart_admin TO openwork_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA smart_admin TO openwork_app;
