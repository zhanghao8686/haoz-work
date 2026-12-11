package com.haoz.openwork.gateway.module.access.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 模型细粒度访问权限返回对象。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class GwModelAccessVO {

    /**
     * 权限规则唯一 ID
     */
    private String id;

    /**
     * 关联模型目录 ID
     */
    private String modelId;

    /**
     * 主体类型：org_all / role / user
     */
    private String subjectType;

    /**
     * 主体标识
     */
    private String subjectId;

    /**
     * 是否允许可见与调用
     */
    private Boolean allowFlag;
}
