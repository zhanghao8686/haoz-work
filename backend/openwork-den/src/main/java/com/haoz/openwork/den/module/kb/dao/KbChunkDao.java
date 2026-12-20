package com.haoz.openwork.den.module.kb.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.kb.domain.entity.KbChunkEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * 知识库分块与混合检索 DAO（单表操作复用 BaseMapper，pgvector 与 pg_trgm 复杂检索定义在 KbChunkMapper.xml）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface KbChunkDao extends BaseMapper<KbChunkEntity> {

    /**
     * 更新单条分块的 pgvector 向量与维度（对应 KbChunkMapper.xml）。
     */
    int updateEmbedding(
            @Param("chunkId") Long chunkId,
            @Param("embeddingLiteral") String embeddingLiteral,
            @Param("embeddingDim") Integer embeddingDim);

    /**
     * 权限预过滤后的 pgvector 余弦相似度检索（对应 KbChunkMapper.xml）。
     */
    List<Map<String, Object>> searchByVector(
            @Param("organizationId") String organizationId,
            @Param("kbIds") List<Long> kbIds,
            @Param("documentIds") List<Long> documentIds,
            @Param("queryVectorLiteral") String queryVectorLiteral,
            @Param("queryDim") Integer queryDim,
            @Param("limit") int limit);

    /**
     * 权限预过滤后的中文关键词检索（pg_trgm + 多词项打分，对应 KbChunkMapper.xml）。
     */
    List<Map<String, Object>> searchByKeyword(
            @Param("organizationId") String organizationId,
            @Param("kbIds") List<Long> kbIds,
            @Param("documentIds") List<Long> documentIds,
            @Param("query") String query,
            @Param("terms") List<String> terms,
            @Param("limit") int limit);
}
