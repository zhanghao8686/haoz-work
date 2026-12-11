package com.haoz.openwork.den.module.sso.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.sso.domain.entity.DenSsoProviderEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 企业 SSO 提供商数据访问接口。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Mapper
public interface DenSsoProviderDao extends BaseMapper<DenSsoProviderEntity> {
}
