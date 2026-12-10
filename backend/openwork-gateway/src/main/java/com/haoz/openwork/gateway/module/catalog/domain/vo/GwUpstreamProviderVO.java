package com.haoz.openwork.gateway.module.catalog.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 上游模型商脱敏视图（绝不包含明文或密文 API Key）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class GwUpstreamProviderVO {

    private String id;

    private String organizationId;

    private String name;

    private String protocolFamily;

    private String baseUrl;

    private Boolean hasApiKey;

    private Integer keyVersion;

    private Integer timeoutMs;

    private Boolean enabled;

    private List<GwModelCatalogVO> models;
}
