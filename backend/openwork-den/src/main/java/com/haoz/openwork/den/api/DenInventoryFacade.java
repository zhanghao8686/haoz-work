package com.haoz.openwork.den.api;

import java.util.List;

/** 受管调用按清单服务的同一快照检查修订和授权来源。 */
public interface DenInventoryFacade {
    record Authorization(String memberId, String joinedAt, String revision, List<DenKnowledgeFacade.Grant> grants) {}

    /** 校验当前员工身份，不从终端接收授权信息。 */
    Authorization authorize(String org, String user);
}
