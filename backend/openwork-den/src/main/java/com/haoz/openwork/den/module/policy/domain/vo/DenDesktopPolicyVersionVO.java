package com.haoz.openwork.den.module.policy.domain.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 桌面安全策略版本记录视图。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DenDesktopPolicyVersionVO {

    private String id;

    private String organizationId;

    private Integer version;

    private Boolean active;

    private Boolean sandboxOnly;

    private Boolean allowLocalProviderKeys;

    private LocalDateTime publishedAt;
}
