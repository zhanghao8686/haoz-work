package com.haoz.openwork.den.module.compat.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 组织受管市场列表返回对象（GET /v1/marketplaces，首期返回空列表）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenMarketplacesVO {

    /**
     * 受管扩展市场列表（首期为空）
     */
    private List<Object> marketplaces;
}
