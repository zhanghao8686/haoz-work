package com.haoz.openwork.gateway.module.catalog.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.gateway.module.catalog.domain.entity.GwModelCatalogEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 组织模型目录 DAO。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface GwModelCatalogDao extends BaseMapper<GwModelCatalogEntity> {
}
