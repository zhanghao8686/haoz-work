package com.haoz.openwork.gateway.module.catalog.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 上游大模型提供商连通性探测结果返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class GwConnectivityTestVO {

    /**
     * 是否连通成功（上游返回 2xx 表示连通且密钥有效）
     */
    private Boolean reachable;

    /**
     * 上游实际返回的 HTTP 状态码（网络不可达时为 0）
     */
    private Integer httpStatus;

    /**
     * 本次探测耗时（毫秒）
     */
    private Long latencyMs;

    /**
     * 通俗中文探测结果说明（绝不包含 API Key 明文）
     */
    private String message;
}
