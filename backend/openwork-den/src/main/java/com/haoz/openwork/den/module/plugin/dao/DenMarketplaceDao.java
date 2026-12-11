package com.haoz.openwork.den.module.plugin.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.plugin.domain.entity.DenMarketplaceEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 企业内部插件市场数据访问接口。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Mapper
public interface DenMarketplaceDao extends BaseMapper<DenMarketplaceEntity> {
}
