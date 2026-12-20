package com.haoz.openwork.den.api;

import java.util.Map;

/** 各模块统一通过控制面审计边界记录事件。 */
public interface DenAuditFacade {
    /** 与业务写入使用同一事务，调用方只传脱敏摘要。 */
    void record(String organizationId, String actorId, String action, String targetType, String targetId,
                Map<String, Object> summary);
}
