package com.haoz.openwork.den.module.org.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 组织表 Dao。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface DenOrganizationDao extends BaseMapper<DenOrganizationEntity> {
}
