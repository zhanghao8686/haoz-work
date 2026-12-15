package com.haoz.openwork.den.module.bi.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.bi.domain.entity.BiQueryLogEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 智能问数审计日志 DAO。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface BiQueryLogDao extends BaseMapper<BiQueryLogEntity> {

    @Select("""
            INSERT INTO knowledge.bi_query_log (
                organization_id, datasource_id, question, matched_metrics_json, generated_sql,
                chart_type, row_count, duration_ms, status, error_message, create_user_id, update_user_id
            ) VALUES (
                #{l.organizationId}, #{l.datasourceId}, #{l.question}, CAST(#{l.matchedMetricsJson} AS jsonb),
                #{l.generatedSql}, #{l.chartType}, #{l.rowCount}, #{l.durationMs}, #{l.status},
                #{l.errorMessage}, #{l.createUserId}, #{l.updateUserId}
            )
            RETURNING id
            """)
    Long insertLog(@Param("l") BiQueryLogEntity logEntity);
}
