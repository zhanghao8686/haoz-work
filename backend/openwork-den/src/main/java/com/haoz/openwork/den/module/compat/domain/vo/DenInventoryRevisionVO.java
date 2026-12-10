package com.haoz.openwork.den.module.compat.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 组织受管资产修订号响应视图（GET /v1/org/inventory-revision）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenInventoryRevisionVO {

    private String organizationId;

    private String revision;
}
