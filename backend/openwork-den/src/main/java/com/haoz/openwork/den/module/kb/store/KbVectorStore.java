package com.haoz.openwork.den.module.kb.store;

import java.util.List;
import java.util.Map;

/**
 * 知识库向量与关键词存储抽象接口。
 * 默认由 PostgreSQL (pgvector + pg_trgm) 实现，保留未来平滑切换 Milvus / Qdrant 的演进边界。
 *
 * @author haoz
 * @date 2026-12-15
 */
public interface KbVectorStore {

    /**
     * 更新单条分块的向量表示。
     */
    void upsertEmbedding(Long chunkId, float[] vector);

    /**
     * 清空指定知识库下的全部向量（用于更换 Embedding 模型前重置）。
     */
    void clearKbEmbeddings(Long kbId);

    /**
     * 权限预过滤后的向量余弦检索。
     */
    List<Map<String, Object>> searchByVector(
            String organizationId, List<Long> authorizedKbIds, List<Long> documentIds, float[] queryVector, int limit);

    /**
     * 权限预过滤后的中文关键词检索（无向量时独立兜底）。
     */
    List<Map<String, Object>> searchByKeyword(
            String organizationId, List<Long> authorizedKbIds, List<Long> documentIds, String query, List<String> terms, int limit);
}
