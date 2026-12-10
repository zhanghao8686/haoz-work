package com.haoz.openwork.den.module.compat.domain.vo;

import com.haoz.openwork.den.module.resource.domain.vo.DenManagedResourceVO;
import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 组织已启用 MCP 连接列表返回对象（GET /v1/mcp-connections）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenMcpConnectionsVO {

    /**
     * 当前组织已启用的受管 MCP 连接列表
     */
    private List<DenManagedResourceVO> connections;
}
