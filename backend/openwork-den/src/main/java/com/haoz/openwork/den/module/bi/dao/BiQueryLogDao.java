package com.haoz.openwork.den.module.bi.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.bi.domain.entity.BiQueryLogEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 智能问数审计日志 DAO（单表写入与查询统一复用 MyBatis-Plus BaseMapper）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface BiQueryLogDao extends BaseMapper<BiQueryLogEntity> {
}
