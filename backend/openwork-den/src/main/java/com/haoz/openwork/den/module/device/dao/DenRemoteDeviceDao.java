package com.haoz.openwork.den.module.device.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.device.domain.entity.DenRemoteDeviceEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 企业终端设备注册表 DAO。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface DenRemoteDeviceDao extends BaseMapper<DenRemoteDeviceEntity> {
}
