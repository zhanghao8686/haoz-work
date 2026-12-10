package com.haoz.openwork.den.module.resource.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 受管资源安全视图（绝不包含明文或密文凭据）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenManagedResourceVO {

    private String id;

    private String organizationId;

    private String resourceType;

    private String resourceKey;

    private String name;

    private String version;

    private Map<String, Object> payload;

    private Boolean hasSecret;

    private Boolean enabled;

    private LocalDateTime updatedAt;
}
