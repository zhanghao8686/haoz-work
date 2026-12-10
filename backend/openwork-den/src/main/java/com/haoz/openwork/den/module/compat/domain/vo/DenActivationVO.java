package com.haoz.openwork.den.module.compat.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 客户端激活状态响应视图（GET /v1/me/activation）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenActivationVO {

    private Boolean activated;

    private String userId;

    private String organizationId;

    private Boolean connectEnabled;
}
