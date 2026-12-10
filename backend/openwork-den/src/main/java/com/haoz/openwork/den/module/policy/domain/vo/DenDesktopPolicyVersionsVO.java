package com.haoz.openwork.den.module.policy.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 桌面安全策略版本历史列表返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenDesktopPolicyVersionsVO {

    /**
     * 按版本号从新到旧排列的策略历史列表
     */
    private List<DenDesktopPolicyVersionVO> versions;
}
