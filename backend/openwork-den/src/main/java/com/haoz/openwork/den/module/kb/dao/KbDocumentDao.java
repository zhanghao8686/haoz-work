package com.haoz.openwork.den.module.kb.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.kb.domain.entity.KbDocumentEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 知识库文档主表 DAO。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface KbDocumentDao extends BaseMapper<KbDocumentEntity> {
}
