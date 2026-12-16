package com.haoz.openwork.den.module.bi.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.bi.domain.entity.BiGoldenSqlEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * ChatBI 黄金 SQL 示例库 DAO（knowledge.bi_golden_sql）。
 * 简单 CRUD 全走 BaseMapper/LambdaWrapper；仅 pg_trgm 相似度检索与原子计数定义在 XML。
 *
 * @author haoz
 * @date 2026-12-16
 */
@Mapper
public interface BiGoldenSqlDao extends BaseMapper<BiGoldenSqlEntity> {

    /**
     * 基于 PostgreSQL pg_trgm 相似度检索同数据源已启用的候选黄金 SQL。
     */
    List<BiGoldenSqlEntity> searchSimilarGoldenSql(
            @Param("organizationId") String organizationId,
            @Param("datasourceId") Long datasourceId,
            @Param("query") String query,
            @Param("limit") int limit);

    /**
     * 原子累加命中次数（use_count = use_count + 1）。
     */
    int incrementUseCount(@Param("ids") List<Long> ids);
}
