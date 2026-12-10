package com.haoz.openwork.gateway.module.catalog.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.gateway.module.catalog.domain.entity.GwUpstreamProviderEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 上游模型商 DAO。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface GwUpstreamProviderDao extends BaseMapper<GwUpstreamProviderEntity> {
}
