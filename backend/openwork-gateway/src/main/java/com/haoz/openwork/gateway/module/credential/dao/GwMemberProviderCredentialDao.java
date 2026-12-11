package com.haoz.openwork.gateway.module.credential.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.gateway.module.credential.domain.entity.GwMemberProviderCredentialEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 成员个人 OAuth 上游凭据表 Mapper。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Mapper
public interface GwMemberProviderCredentialDao extends BaseMapper<GwMemberProviderCredentialEntity> {
}
