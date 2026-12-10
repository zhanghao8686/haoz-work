package com.haoz.openwork.den.module.compat.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.Map;

/**
 * 客户端功能开关查询响应视图（GET /v1/features）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenFeaturesVO {

    private Map<String, Boolean> features;
}
