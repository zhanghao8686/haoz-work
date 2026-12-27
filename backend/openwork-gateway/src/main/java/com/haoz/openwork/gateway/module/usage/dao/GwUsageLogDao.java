package com.haoz.openwork.gateway.module.usage.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.gateway.module.usage.domain.entity.GwUsageLogEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;

/**
 * AI 网关 Token 计量明细 DAO。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface GwUsageLogDao extends BaseMapper<GwUsageLogEntity> {

    /**
     * 按 request_id 幂等写入计量明细：同请求 ID 重复投递时返回 0，不会重复记账。
     */
    int insertIdempotent(GwUsageLogEntity entity);

    /** 条件更新不允许跨用户或跨用途覆盖原账。 */
    int finish(GwUsageLogEntity entity);

    /** 跨周期未决占用独立统计，重置只作用于已结账。 */
    Budget budget(@Param("org") String organizationId, @Param("user") String userId);

    /** 用量未知不能用零替代，硬限额判断须同时读缺失标志。 */
    record Budget(long dayTokens, long monthTokens, BigDecimal dayCost, BigDecimal monthCost,
                  boolean pendingWithoutLimit, boolean monthPriceMissing, boolean dayPriceMissing) {}
}
