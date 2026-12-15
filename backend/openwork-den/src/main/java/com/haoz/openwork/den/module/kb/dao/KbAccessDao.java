package com.haoz.openwork.den.module.kb.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.kb.domain.entity.KbAccessEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 知识库访问授权规则 DAO。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface KbAccessDao extends BaseMapper<KbAccessEntity> {
}
