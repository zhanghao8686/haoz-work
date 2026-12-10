package com.haoz.openwork.den.module.auth.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.auth.domain.entity.DenClientSessionEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 客户端会话令牌表 Dao。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface DenClientSessionDao extends BaseMapper<DenClientSessionEntity> {
}
