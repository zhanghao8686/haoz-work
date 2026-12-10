package com.haoz.openwork.den.module.compat.domain.vo;

import com.haoz.openwork.den.module.resource.domain.vo.DenManagedResourceVO;
import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 组织已启用 MCP 连接列表响应视图（GET /v1/mcp-connections）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenMcpConnectionsVO {

    private List<DenManagedResourceVO> connections;
}
