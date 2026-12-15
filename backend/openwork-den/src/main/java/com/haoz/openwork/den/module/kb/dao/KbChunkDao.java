package com.haoz.openwork.den.module.kb.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.kb.domain.entity.KbChunkEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/**
 * 知识库分块与向量检索 DAO（支持 pgvector 动态维度与 pg_trgm 中文关键词混合召回）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface KbChunkDao extends BaseMapper<KbChunkEntity> {

    /**
     * 更新单条分块的 pgvector 向量与维度（显式 CAST 为 vector 类型）。
     */
    @Update("""
            UPDATE knowledge.kb_chunk
            SET embedding = CAST(#{embeddingLiteral} AS public.vector),
                embedding_dim = #{embeddingDim},
                update_time = CURRENT_TIMESTAMP
            WHERE id = #{chunkId}
            """)
    int updateEmbedding(
            @Param("chunkId") Long chunkId,
            @Param("embeddingLiteral") String embeddingLiteral,
            @Param("embeddingDim") Integer embeddingDim);

    /**
     * 清空某知识库全部分块向量（用于更换 Embedding 模型前重置）。
     */
    @Update("""
            UPDATE knowledge.kb_chunk
            SET embedding = NULL,
                embedding_dim = NULL,
                update_time = CURRENT_TIMESTAMP
            WHERE kb_id = #{kbId}
            """)
    int clearEmbeddingsByKb(@Param("kbId") Long kbId);

    /**
     * 权限预过滤后的 pgvector 余弦相似度检索（严格限定 organizationId、authorizedKbIds 与相同维度）。
     */
    @Select("""
            <script>
            SELECT c.id,
                   c.kb_id AS "kbId",
                   c.document_id AS "documentId",
                   c.chunk_index AS "chunkIndex",
                   c.chunk_type AS "chunkType",
                   c.section_title AS "sectionTitle",
                   c.page_number AS "pageNumber",
                   c.question,
                   c.content,
                   d.file_name AS "fileName",
                   k.name AS "kbName",
                   GREATEST(0.0, 1.0 - (c.embedding OPERATOR(public.&lt;=&gt;) CAST(#{queryVectorLiteral} AS public.vector))) AS "vectorScore"
            FROM knowledge.kb_chunk c
            INNER JOIN knowledge.kb_document d ON d.id = c.document_id AND d.deleted_flag = FALSE
            INNER JOIN knowledge.kb_base k ON k.id = c.kb_id AND k.deleted_flag = FALSE
            WHERE c.organization_id = #{organizationId}
              AND c.enabled = TRUE
              AND c.embedding IS NOT NULL
              AND c.embedding_dim = #{queryDim}
              AND c.kb_id IN
              <foreach collection="kbIds" item="kid" open="(" separator="," close=")">
                  #{kid}
              </foreach>
            ORDER BY c.embedding OPERATOR(public.&lt;=&gt;) CAST(#{queryVectorLiteral} AS public.vector) ASC
            LIMIT #{limit}
            </script>
            """)
    List<Map<String, Object>> searchByVector(
            @Param("organizationId") String organizationId,
            @Param("kbIds") List<Long> kbIds,
            @Param("queryVectorLiteral") String queryVectorLiteral,
            @Param("queryDim") Integer queryDim,
            @Param("limit") int limit);

    /**
     * 权限预过滤后的中文关键词检索（pg_trgm word_similarity + 多词项命中综合打分，无向量时可独立兜底）。
     */
    @Select("""
            <script>
            SELECT c.id,
                   c.kb_id AS "kbId",
                   c.document_id AS "documentId",
                   c.chunk_index AS "chunkIndex",
                   c.chunk_type AS "chunkType",
                   c.section_title AS "sectionTitle",
                   c.page_number AS "pageNumber",
                   c.question,
                   c.content,
                   d.file_name AS "fileName",
                   k.name AS "kbName",
                   (
                       COALESCE(public.word_similarity(CAST(#{query} AS text), c.search_text), 0.0) * 0.65
                       + COALESCE(public.similarity(CAST(#{query} AS text), c.search_text), 0.0) * 0.35
                       <if test="terms != null and terms.size() > 0">
                       + (
                           <foreach collection="terms" item="term" separator=" + ">
                               CASE WHEN c.search_text ILIKE CONCAT('%', #{term}, '%') THEN 0.25 ELSE 0.0 END
                           </foreach>
                       )
                       </if>
                   ) AS "keywordScore"
            FROM knowledge.kb_chunk c
            INNER JOIN knowledge.kb_document d ON d.id = c.document_id AND d.deleted_flag = FALSE
            INNER JOIN knowledge.kb_base k ON k.id = c.kb_id AND k.deleted_flag = FALSE
            WHERE c.organization_id = #{organizationId}
              AND c.enabled = TRUE
              AND c.kb_id IN
              <foreach collection="kbIds" item="kid" open="(" separator="," close=")">
                  #{kid}
              </foreach>
              AND (
                  public.word_similarity(CAST(#{query} AS text), c.search_text) &gt; 0.08
                  OR c.search_text ILIKE CONCAT('%', #{query}, '%')
                  <if test="terms != null and terms.size() > 0">
                      <foreach collection="terms" item="term">
                          OR c.search_text ILIKE CONCAT('%', #{term}, '%')
                      </foreach>
                  </if>
              )
            ORDER BY "keywordScore" DESC, c.id ASC
            LIMIT #{limit}
            </script>
            """)
    List<Map<String, Object>> searchByKeyword(
            @Param("organizationId") String organizationId,
            @Param("kbIds") List<Long> kbIds,
            @Param("query") String query,
            @Param("terms") List<String> terms,
            @Param("limit") int limit);
}
