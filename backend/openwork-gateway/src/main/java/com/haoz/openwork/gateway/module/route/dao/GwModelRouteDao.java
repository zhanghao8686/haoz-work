package com.haoz.openwork.gateway.module.route.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.gateway.module.route.domain.entity.GwModelRouteEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 多上游主备 Fallback 路由表 Mapper。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Mapper
public interface GwModelRouteDao extends BaseMapper<GwModelRouteEntity> {
}
