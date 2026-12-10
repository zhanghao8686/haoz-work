package net.lab1024.sa.admin.module.business.openwork.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 运营后台控制面审计日志返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class AdminAuditLogVO {

    /**
     * 审计日志自增 ID
     */
    private Long id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 操作人 ID
     */
    private String actorId;

    /**
     * 操作动作代码（如 policy.publish、resource.create）
     */
    private String action;

    /**
     * 操作对象类型（如 desktop_policy、plugin、prompt）
     */
    private String targetType;

    /**
     * 操作对象 ID
     */
    private String targetId;

    /**
     * 脱敏后的变更摘要 JSON 字符串
     */
    private String summaryJson;

    /**
     * 操作时间
     */
    private LocalDateTime createTime;
}
