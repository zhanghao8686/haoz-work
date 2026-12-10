package com.haoz.openwork.den.module.org.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 组织成员关系表 Dao。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface DenOrganizationMemberDao extends BaseMapper<DenOrganizationMemberEntity> {
}
