package com.haoz.openwork.gateway.module.access.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.gateway.module.access.domain.entity.GwModelAccessEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 模型细粒度访问权限表 Mapper。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Mapper
public interface GwModelAccessDao extends BaseMapper<GwModelAccessEntity> {
}
