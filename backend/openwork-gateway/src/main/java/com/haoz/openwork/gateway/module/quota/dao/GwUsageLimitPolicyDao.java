package com.haoz.openwork.gateway.module.quota.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.gateway.module.quota.domain.entity.GwUsageLimitPolicyEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/**
 * 组织与成员额度策略 DAO。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface GwUsageLimitPolicyDao extends BaseMapper<GwUsageLimitPolicyEntity> {
    /** 修改组织默认规则时阻止同组织的新预占读取旧规则。 */
    @Select("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(#{org},1))")
    int lockPolicy(String org);

    /** 各成员共享策略读锁，不把组织默认额度串成共享总预算。 */
    @Select("SELECT 1 FROM pg_advisory_xact_lock_shared(hashtextextended(#{org},1))")
    int readPolicy(String org);

    /** 同一组织成员的预占、提额、核对、结算使用同一事务锁。 */
    @Select("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(#{scope},2))")
    int lockMember(String scope);
}
