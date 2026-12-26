-- 仅扩展已有资源。历史载荷不能作为授权依据，由管理员核准后单独赋予范围。
ALTER TABLE den.den_managed_resource
    ADD COLUMN IF NOT EXISTS revision bigint NOT NULL DEFAULT 1 CHECK (revision > 0),
    ADD COLUMN IF NOT EXISTS access_scope jsonb;
COMMENT ON COLUMN den.den_managed_resource.revision IS '受管资源内容、范围或状态的技术修订号，从 1 开始递增';
COMMENT ON COLUMN den.den_managed_resource.access_scope IS '经核准的提示词或技能使用范围，空值表示待核准，不允许员工使用';
