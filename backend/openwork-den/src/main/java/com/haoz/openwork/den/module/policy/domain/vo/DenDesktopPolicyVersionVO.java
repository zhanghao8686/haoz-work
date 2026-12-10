package com.haoz.openwork.den.module.policy.domain.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 单条桌面安全策略版本记录返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DenDesktopPolicyVersionVO {

    /**
     * 策略记录唯一 ID（pol_ 开头）
     */
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 策略版本号（同组织内从 1 开始递增）
     */
    private Integer version;

    /**
     * 是否是当前正在生效的版本（同组织有且仅有一个为 true）
     */
    private Boolean active;

    /**
     * 是否强制仅允许沙箱模式
     */
    private Boolean sandboxOnly;

    /**
     * 是否允许员工自填个人模型 Key
     */
    private Boolean allowLocalProviderKeys;

    /**
     * 策略发布时间
     */
    private LocalDateTime publishedAt;
}
