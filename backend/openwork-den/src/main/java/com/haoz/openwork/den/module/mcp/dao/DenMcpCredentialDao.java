package com.haoz.openwork.den.module.mcp.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.mcp.domain.entity.DenMcpCredentialEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * MCP 加密凭据数据访问接口。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Mapper
public interface DenMcpCredentialDao extends BaseMapper<DenMcpCredentialEntity> {
}
