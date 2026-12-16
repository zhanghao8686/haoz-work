-- 企业知识库、图谱与智能问数 V2.1 增量迁移脚本（100% 幂等，零跨 schema 外键）
-- 1. knowledge.kb_document 新增异步入库进度字段（total_chunks / processed_chunks）
-- 2. knowledge.bi_datasource 新增允许问数的白名单表列表（allowed_tables_json）

ALTER TABLE knowledge.kb_document
    DROP CONSTRAINT IF EXISTS chk_kb_doc_ext;

ALTER TABLE knowledge.kb_document
    ADD COLUMN IF NOT EXISTS total_chunks INTEGER NOT NULL DEFAULT 0;

ALTER TABLE knowledge.kb_document
    ADD COLUMN IF NOT EXISTS processed_chunks INTEGER NOT NULL DEFAULT 0;

COMMENT ON COLUMN knowledge.kb_document.total_chunks     IS '本次解析预计总分块数（用于异步入库进度展示）';
COMMENT ON COLUMN knowledge.kb_document.processed_chunks IS '已完成入库/向量化的分块数（用于异步入库进度展示）';

ALTER TABLE knowledge.bi_datasource
    ADD COLUMN IF NOT EXISTS allowed_tables_json JSONB NOT NULL DEFAULT '[]'::jsonb;

COMMENT ON COLUMN knowledge.bi_datasource.allowed_tables_json IS '允许智能问数的白名单表名数组（JSONB；空数组表示暂未限制，非空时 Prompt 与 SQL AST 均强制仅放行白名单表）';
