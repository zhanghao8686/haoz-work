ALTER TABLE knowledge.kb_base ADD COLUMN IF NOT EXISTS revision bigint NOT NULL DEFAULT 1;
COMMENT ON COLUMN knowledge.kb_base.revision IS '知识库内容或访问规则修订号';

ALTER TABLE knowledge.kb_document ADD COLUMN IF NOT EXISTS replaces_document_id bigint;
COMMENT ON COLUMN knowledge.kb_document.replaces_document_id IS '本次成功后拟替换的文档，空为普通上传';
