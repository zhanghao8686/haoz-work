package com.haoz.openwork.den.module.kb.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.kb.domain.entity.KbBaseEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 企业知识库主表 DAO。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface KbBaseDao extends BaseMapper<KbBaseEntity> {
}
