-- 在旧节点停写后以自动提交方式执行；并发索引不可放入事务块。
ALTER TABLE gateway.gw_usage_log
    ADD COLUMN IF NOT EXISTS turn_id varchar(40),
    ADD COLUMN IF NOT EXISTS usage_purpose varchar(32) NOT NULL DEFAULT 'external',
    ADD COLUMN IF NOT EXISTS cost_state varchar(24) NOT NULL DEFAULT 'unverified',
    ADD COLUMN IF NOT EXISTS attempt_state varchar(16) NOT NULL DEFAULT 'settled',
    ADD COLUMN IF NOT EXISTS reserved_tokens bigint NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS reserved_cost numeric(12,6) NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS settled_cost numeric(12,6),
    ADD COLUMN IF NOT EXISTS settlement_ref varchar(128);

COMMENT ON COLUMN gateway.gw_usage_log.turn_id IS '归属企业轮次 ID，入库和历史记录可空';
COMMENT ON COLUMN gateway.gw_usage_log.usage_purpose IS '调用用途，如外部、受管生成、向量化或重排';
COMMENT ON COLUMN gateway.gw_usage_log.cost_state IS '费用口径：未核实、未计量、未定价、估算、已对账或确认免费';
COMMENT ON COLUMN gateway.gw_usage_log.attempt_state IS '调用状态：已预占、已结算、已释放或待核实，历史已落账记录默认已结算';
COMMENT ON COLUMN gateway.gw_usage_log.reserved_tokens IS '本次预占的最大 Token 数，非实际使用量';
COMMENT ON COLUMN gateway.gw_usage_log.reserved_cost IS '按组织结算币种预占的费用上限，精确至小数点后六位';
COMMENT ON COLUMN gateway.gw_usage_log.settled_cost IS '按组织结算币种核对的实付金额，精确至小数点后六位，空为无凭据';
COMMENT ON COLUMN gateway.gw_usage_log.settlement_ref IS '费用核对的非敏感依据编号';
COMMENT ON COLUMN gateway.gw_usage_log.http_status IS '上游状态码，内部值 0 仅表示尚无响应码';

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_gw_usage_turn
    ON gateway.gw_usage_log (organization_id, turn_id, create_time) WHERE turn_id IS NOT NULL;
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_gw_usage_pending
    ON gateway.gw_usage_log (organization_id, user_id, create_time)
    WHERE attempt_state IN ('reserved','unknown');

-- 兼容读和外部 Key 校验上线后才可放开内部无 Key 记录。
ALTER TABLE gateway.gw_usage_log ALTER COLUMN api_key_id DROP NOT NULL;
COMMENT ON COLUMN gateway.gw_usage_log.api_key_id IS '外部调用的网关密钥 ID；仅受信内部调用允许为空';
