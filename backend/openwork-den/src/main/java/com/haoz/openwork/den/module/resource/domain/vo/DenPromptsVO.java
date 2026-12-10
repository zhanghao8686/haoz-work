package com.haoz.openwork.den.module.resource.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 组织 Prompt 模板列表响应视图（GET /v1/me/prompts）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenPromptsVO {

    private List<DenManagedResourceVO> prompts;
}
