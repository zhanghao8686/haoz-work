package com.haoz.openwork.den.module.device.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.device.domain.entity.DenRemoteDeviceEventEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 设备活动事件流 DAO。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface DenRemoteDeviceEventDao extends BaseMapper<DenRemoteDeviceEventEntity> {

    /**
     * 裁剪指定设备超出上限（默认 200 条）的最早历史事件，避免表无限增长。
     */
    int trimExcessEvents(@Param("deviceId") String deviceId, @Param("keepLimit") int keepLimit);
}
