package com.haoz.openwork.den.module.org.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.org.domain.entity.DenUserEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 终端用户表 Dao。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface DenUserDao extends BaseMapper<DenUserEntity> {
}
