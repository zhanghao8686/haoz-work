package com.haoz.openwork.den.module.kb.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.kb.domain.entity.KbMetricEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 企业业务指标 DAO（单表 CRUD 统一复用 MyBatis-Plus BaseMapper）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface KbMetricDao extends BaseMapper<KbMetricEntity> {
}
