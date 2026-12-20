package com.haoz.openwork.den.api;

import java.util.List;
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

    /** 仅限已验权的组织服务调用，按成员记录 ID 返回可见库及其有效来源。 */
    Map<String, List<Grant>> inventory(String organizationId, List<DenOrganizationFacade.MemberDetail> members);

    /** 授权来源仅用于服务端核验和摘要，不直接序列化给员工。 */
    record Grant(String id, String name, String revision, List<String> sources) {}

    /** 核对组织和知识库归属后读取应分发的版本，归档时仍能核对撤权。 */
    String revision(String organizationId, long kbId);
}
