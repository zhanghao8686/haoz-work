package com.haoz.openwork.den.module.policy.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 桌面安全策略版本历史列表视图（GET /v1/org/desktop-policy/versions）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenDesktopPolicyVersionsVO {

    private List<DenDesktopPolicyVersionVO> versions;
}
