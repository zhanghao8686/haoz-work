package com.haoz.openwork.den.module.compat.domain.vo;

import com.haoz.openwork.den.module.resource.domain.vo.DenManagedResourceVO;
import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 组织已解析受管插件列表响应视图（GET /v1/resolved-plugins）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenResolvedPluginsVO {

    private List<DenManagedResourceVO> plugins;
}
