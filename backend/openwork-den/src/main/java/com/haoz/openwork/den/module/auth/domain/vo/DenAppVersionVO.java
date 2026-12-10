package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 客户端版本检查响应视图（GET /v1/app-version）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenAppVersionVO {

    private String version;

    private String latestVersion;

    private String minimumVersion;

    private Boolean updateRequired;
}
