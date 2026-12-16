package com.haoz.openwork.den.module.bi.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.bi.domain.entity.BiDatasourceEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 企业只读业务数据源 DAO（单表 CRUD 统一复用 MyBatis-Plus BaseMapper）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface BiDatasourceDao extends BaseMapper<BiDatasourceEntity> {
}
