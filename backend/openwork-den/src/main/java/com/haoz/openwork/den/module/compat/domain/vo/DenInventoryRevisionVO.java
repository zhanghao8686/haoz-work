package com.haoz.openwork.den.module.compat.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 组织资产版本号返回对象（GET /v1/org/inventory-revision，客户端用于判断要不要重新拉取资源）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenInventoryRevisionVO {

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 当前资产修订版本号（变化时客户端会触发刷新）
     */
    private String revision;
}
