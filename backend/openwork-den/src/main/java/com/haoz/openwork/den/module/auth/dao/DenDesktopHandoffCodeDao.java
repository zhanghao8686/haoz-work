package com.haoz.openwork.den.module.auth.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.auth.domain.entity.DenDesktopHandoffCodeEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 桌面登录一次性授权码表 Dao。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface DenDesktopHandoffCodeDao extends BaseMapper<DenDesktopHandoffCodeEntity> {
}
