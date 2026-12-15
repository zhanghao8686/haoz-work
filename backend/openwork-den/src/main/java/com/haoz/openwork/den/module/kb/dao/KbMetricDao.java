package com.haoz.openwork.den.module.kb.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.kb.domain.entity.KbMetricEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 企业业务指标 DAO（显式 CAST JSONB 字段与原生 BOOLEAN 条件）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface KbMetricDao extends BaseMapper<KbMetricEntity> {

    @Select("""
            INSERT INTO knowledge.kb_metric (
                metric_no, organization_id, kb_id, name, code, domain_name, definition, formula_expr,
                dimensions_json, datasource_id, table_name, column_mapping_json, source_doc_ids_json,
                status, create_user_id, create_user_name, update_user_id, update_user_name, deleted_flag
            ) VALUES (
                #{m.metricNo}, #{m.organizationId}, #{m.kbId}, #{m.name}, #{m.code}, #{m.domainName},
                #{m.definition}, #{m.formulaExpr},
                CAST(#{m.dimensionsJson} AS jsonb), #{m.datasourceId}, #{m.tableName},
                CAST(#{m.columnMappingJson} AS jsonb), CAST(#{m.sourceDocIdsJson} AS jsonb),
                #{m.status}, #{m.createUserId}, #{m.createUserName}, #{m.updateUserId}, #{m.updateUserName}, FALSE
            )
            RETURNING id
            """)
    Long insertMetric(@Param("m") KbMetricEntity metric);

    @Update("""
            UPDATE knowledge.kb_metric
            SET name = #{m.name},
                code = #{m.code},
                domain_name = #{m.domainName},
                definition = #{m.definition},
                formula_expr = #{m.formulaExpr},
                dimensions_json = CAST(#{m.dimensionsJson} AS jsonb),
                datasource_id = #{m.datasourceId},
                table_name = #{m.tableName},
                column_mapping_json = CAST(#{m.columnMappingJson} AS jsonb),
                source_doc_ids_json = CAST(#{m.sourceDocIdsJson} AS jsonb),
                status = #{m.status},
                update_user_id = #{m.updateUserId},
                update_user_name = #{m.updateUserName},
                update_time = CURRENT_TIMESTAMP
            WHERE id = #{m.id}
            """)
    int updateMetric(@Param("m") KbMetricEntity metric);

    @Update("""
            UPDATE knowledge.kb_metric
            SET deleted_flag = TRUE,
                status = 'archived',
                update_user_id = #{actorId},
                update_user_name = #{actorName},
                update_time = CURRENT_TIMESTAMP
            WHERE id = #{id} AND organization_id = #{organizationId}
            """)
    int softDeleteMetric(
            @Param("organizationId") String organizationId,
            @Param("id") Long id,
            @Param("actorId") String actorId,
            @Param("actorName") String actorName);
}
