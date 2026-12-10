package com.haoz.openwork.den.module.resource.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.resource.domain.entity.DenManagedResourceEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 组织受管资源 DAO。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface DenManagedResourceDao extends BaseMapper<DenManagedResourceEntity> {
}
