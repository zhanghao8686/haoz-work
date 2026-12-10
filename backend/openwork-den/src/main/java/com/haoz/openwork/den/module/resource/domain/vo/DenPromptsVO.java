package com.haoz.openwork.den.module.resource.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 企业提示词模板列表返回对象（GET /v1/me/prompts）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenPromptsVO {

    /**
     * 当前组织已启用的提示词模板列表
     */
    private List<DenManagedResourceVO> prompts;
}
