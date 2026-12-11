package com.haoz.openwork.den.module.mcp.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.mcp.domain.entity.DenMcpConnectionEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 企业受管 MCP 连接数据访问接口。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Mapper
public interface DenMcpConnectionDao extends BaseMapper<DenMcpConnectionEntity> {
}
