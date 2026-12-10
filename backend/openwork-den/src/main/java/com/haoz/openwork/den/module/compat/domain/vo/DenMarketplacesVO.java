package com.haoz.openwork.den.module.compat.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 组织受管市场列表响应视图（GET /v1/marketplaces）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenMarketplacesVO {

    private List<Object> marketplaces;
}
