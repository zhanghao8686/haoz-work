package com.haoz.openwork.gateway.module.quota.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.gateway.module.quota.domain.entity.GwUsageLimitPolicyEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 组织与成员额度策略 DAO。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface GwUsageLimitPolicyDao extends BaseMapper<GwUsageLimitPolicyEntity> {
}
