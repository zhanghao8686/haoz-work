package com.haoz.openwork.gateway.module.catalog.domain.form;

import lombok.Data;

import java.util.Map;

/**
 * 创建上游模型商配置入参。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class GwProviderCreateForm {

    private String name;

    private String protocolFamily;

    private String baseUrl;

    private String apiKey;

    private Map<String, String> extraHeaders;

    private Integer timeoutMs = 120000;

    private Boolean enabled = Boolean.TRUE;
}
