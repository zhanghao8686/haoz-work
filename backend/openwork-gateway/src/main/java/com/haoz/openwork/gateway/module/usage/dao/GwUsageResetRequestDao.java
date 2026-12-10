package com.haoz.openwork.gateway.module.usage.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.gateway.module.usage.domain.entity.GwUsageResetRequestEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 成员额度重置与提额审批申请 DAO。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface GwUsageResetRequestDao extends BaseMapper<GwUsageResetRequestEntity> {
}
