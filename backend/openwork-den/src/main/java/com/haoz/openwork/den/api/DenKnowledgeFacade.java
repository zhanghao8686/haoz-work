package com.haoz.openwork.den.api;

import java.util.Map;

/**
 * 后台资源分发复用知识库权限，不复制资源记录。
 *
 * @author haoz
 * @date 2026-12-20
 */
public interface DenKnowledgeFacade {
    /** 只返回预期影响人数，不返回成员明细。 */
    Map<String, Object> previewAccess(String organizationId, Map<String, Object> request);
}
