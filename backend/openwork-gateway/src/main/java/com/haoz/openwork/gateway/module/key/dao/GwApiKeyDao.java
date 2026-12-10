package com.haoz.openwork.gateway.module.key.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.gateway.module.key.domain.entity.GwApiKeyEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 成员受控网关密钥 DAO。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface GwApiKeyDao extends BaseMapper<GwApiKeyEntity> {
}
