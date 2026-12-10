package com.haoz.openwork.den.module.compat.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.Map;

/**
 * 客户端功能开关查询返回对象（GET /v1/features）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenFeaturesVO {

    /**
     * 各项功能的开关状态（true=已开启，false=未开启/隐藏入口）
     */
    private Map<String, Boolean> features;
}
