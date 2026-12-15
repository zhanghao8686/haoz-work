-- 企业设备管理与 WebSocket 远程中继底座（den schema 增量迁移，幂等可重复执行）
-- 严格禁止跨 schema 外键；organization_id / user_id / device_id 均为 den 内逻辑关联

CREATE TABLE IF NOT EXISTS den.den_remote_device (
    id                    VARCHAR(40)  PRIMARY KEY,
    organization_id       VARCHAR(40)  NOT NULL,
    user_id               VARCHAR(40)  NOT NULL,
    install_id            VARCHAR(128) NULL,
    os_version            VARCHAR(80)  NULL,
    arch                  VARCHAR(32)  NULL,
    kind                  VARCHAR(16)  NOT NULL DEFAULT 'desktop',
    provider              VARCHAR(32)  NOT NULL DEFAULT 'openwork_desktop',
    source                VARCHAR(24)  NOT NULL DEFAULT 'desktop_app',
    platform              VARCHAR(16)  NULL,
    label                 VARCHAR(80)  NOT NULL,
    state                 VARCHAR(24)  NOT NULL DEFAULT 'ready',
    status_detail         VARCHAR(300) NULL,
    app_version           VARCHAR(40)  NULL,
    remote_access_mode    VARCHAR(16)  NOT NULL DEFAULT 'off',
    remote_access_chosen  BOOLEAN      NOT NULL DEFAULT FALSE,
    last_seen_at          TIMESTAMPTZ  NULL,
    disconnected_at       TIMESTAMPTZ  NULL,
    create_time           TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time           TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_den_remote_device_kind CHECK (kind IN ('desktop', 'vm')),
    CONSTRAINT chk_den_remote_device_access_mode CHECK (remote_access_mode IN ('off', 'created', 'all'))
);

COMMENT ON TABLE  den.den_remote_device                      IS '企业终端设备注册表（桌面端心跳、状态与远程访问权限）';
COMMENT ON COLUMN den.den_remote_device.id                   IS '设备主键 ID（ULID，前缀 dev_）';
COMMENT ON COLUMN den.den_remote_device.organization_id      IS '所属组织 ID（逻辑关联 den.den_organization.id）';
COMMENT ON COLUMN den.den_remote_device.user_id              IS '设备归属成员 ID（逻辑关联 den.den_user.id）';
COMMENT ON COLUMN den.den_remote_device.install_id           IS '客户端本地安装唯一标识（对齐 RemoteDeviceDesktopReport.installId）';
COMMENT ON COLUMN den.den_remote_device.os_version           IS '操作系统版本号（如 macOS 15.2 / Windows 11）';
COMMENT ON COLUMN den.den_remote_device.arch                 IS 'CPU 架构（如 arm64 / x64）';
COMMENT ON COLUMN den.den_remote_device.kind                 IS '设备类型（desktop 桌面端 / vm 远程主机）';
COMMENT ON COLUMN den.den_remote_device.provider             IS '设备提供方（openwork_desktop / mac_host / other 等）';
COMMENT ON COLUMN den.den_remote_device.source               IS '登记来源（desktop_app 自动上报 / manual 手动登记）';
COMMENT ON COLUMN den.den_remote_device.platform             IS '操作系统平台（darwin / win32 / linux）';
COMMENT ON COLUMN den.den_remote_device.label                IS '设备展示名称（如公司 MacBook Pro）';
COMMENT ON COLUMN den.den_remote_device.state                IS '最近上报状态（ready / paused / setup_required / unavailable / unknown）';
COMMENT ON COLUMN den.den_remote_device.status_detail        IS '状态补充说明或管理员断开原因';
COMMENT ON COLUMN den.den_remote_device.app_version          IS 'OpenWork 客户端版本号';
COMMENT ON COLUMN den.den_remote_device.remote_access_mode   IS '员工本机选择的远程访问档位（off / created / all）';
COMMENT ON COLUMN den.den_remote_device.remote_access_chosen IS '员工是否显式选择过远程访问档位';
COMMENT ON COLUMN den.den_remote_device.last_seen_at         IS '最近一次心跳或长连接活跃时间';
COMMENT ON COLUMN den.den_remote_device.disconnected_at      IS '主动断开或管理员强制下线时间（NULL 表示未断开）';
COMMENT ON COLUMN den.den_remote_device.create_time          IS '首次注册时间';
COMMENT ON COLUMN den.den_remote_device.update_time          IS '最近更新时间';

CREATE UNIQUE INDEX IF NOT EXISTS uk_den_remote_device_org_user_install
    ON den.den_remote_device (organization_id, user_id, install_id)
    WHERE install_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_den_remote_device_org_seen
    ON den.den_remote_device (organization_id, last_seen_at DESC);

CREATE INDEX IF NOT EXISTS idx_den_remote_device_org_user
    ON den.den_remote_device (organization_id, user_id);

CREATE TABLE IF NOT EXISTS den.den_remote_device_event (
    id              VARCHAR(40)  PRIMARY KEY,
    organization_id VARCHAR(40)  NOT NULL,
    device_id       VARCHAR(40)  NOT NULL,
    event_type      VARCHAR(32)  NOT NULL,
    summary         VARCHAR(300) NOT NULL,
    actor_user_id   VARCHAR(40)  NULL,
    create_time     TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);

COMMENT ON TABLE  den.den_remote_device_event                 IS '设备活动事件流表（单设备最多保留 200 条）';
COMMENT ON COLUMN den.den_remote_device_event.id              IS '事件主键 ID（ULID，前缀 devt_）';
COMMENT ON COLUMN den.den_remote_device_event.organization_id IS '所属组织 ID';
COMMENT ON COLUMN den.den_remote_device_event.device_id       IS '关联设备 ID（逻辑关联 den.den_remote_device.id）';
COMMENT ON COLUMN den.den_remote_device_event.event_type      IS '事件类型（registered / renamed / access_changed / disconnected / admin_disconnected / restored / relay_connected）';
COMMENT ON COLUMN den.den_remote_device_event.summary         IS '人类可读事件摘要';
COMMENT ON COLUMN den.den_remote_device_event.actor_user_id   IS '触发操作人 ID（系统事件可为空）';
COMMENT ON COLUMN den.den_remote_device_event.create_time     IS '事件发生时间';

CREATE INDEX IF NOT EXISTS idx_den_remote_device_event_dev_time
    ON den.den_remote_device_event (device_id, create_time DESC);

ALTER TABLE den.den_organization
    ADD COLUMN IF NOT EXISTS max_remote_access_mode VARCHAR(16) NOT NULL DEFAULT 'off';

COMMENT ON COLUMN den.den_organization.max_remote_access_mode
    IS '组织允许的最高桌面远程访问级别（off 禁止 / created 仅新任务 / all 全部会话）';

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'chk_den_organization_max_remote_access_mode'
    ) THEN
        ALTER TABLE den.den_organization
            ADD CONSTRAINT chk_den_organization_max_remote_access_mode
            CHECK (max_remote_access_mode IN ('off', 'created', 'all'));
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'openwork_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE den.den_remote_device, den.den_remote_device_event TO openwork_app;
    END IF;
END $$;
