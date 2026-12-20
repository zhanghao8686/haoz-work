package com.haoz.openwork.den.module.kb.store;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.haoz.openwork.den.module.kb.dao.KbChunkDao;
import com.haoz.openwork.den.module.kb.domain.entity.KbChunkEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/**
 * 基于 PostgreSQL 17 (pgvector + pg_trgm) 的知识库默认存储实现。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Component
@RequiredArgsConstructor
public class PgVectorKbStore implements KbVectorStore {

    private final KbChunkDao chunkDao;

    @Override
    public void upsertEmbedding(Long chunkId, float[] vector) {
        if (chunkId == null || vector == null || vector.length == 0) {
            return;
        }
        chunkDao.updateEmbedding(chunkId, toPgVectorLiteral(vector), vector.length);
    }

    @Override
    public void clearKbEmbeddings(Long kbId) {
        if (kbId != null) {
            chunkDao.update(null, new LambdaUpdateWrapper<KbChunkEntity>()
                    .eq(KbChunkEntity::getKbId, kbId)
                    .setSql("embedding = NULL")
                    .set(KbChunkEntity::getEmbeddingDim, null)
                    .set(KbChunkEntity::getUpdateTime, OffsetDateTime.now(ZoneOffset.UTC)));
        }
    }

    @Override
    public List<Map<String, Object>> searchByVector(
            String organizationId, List<Long> authorizedKbIds, List<Long> documentIds, float[] queryVector, int limit) {
        if (authorizedKbIds == null || authorizedKbIds.isEmpty() || queryVector == null || queryVector.length == 0) {
            return List.of();
        }
        return chunkDao.searchByVector(organizationId, authorizedKbIds, documentIds, toPgVectorLiteral(queryVector), queryVector.length, limit);
    }

    @Override
    public List<Map<String, Object>> searchByKeyword(
            String organizationId, List<Long> authorizedKbIds, List<Long> documentIds, String query, List<String> terms, int limit) {
        if (authorizedKbIds == null || authorizedKbIds.isEmpty() || query == null || query.isBlank()) {
            return List.of();
        }
        return chunkDao.searchByKeyword(organizationId, authorizedKbIds, documentIds, query.trim(), terms, limit);
    }

    /**
     * 将 float[] 转换为 pgvector 标准字面量 "[0.123,-0.456,...]"。
     */
    public static String toPgVectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 10 + 2);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        sb.append(']');
        return sb.toString();
    }
}
