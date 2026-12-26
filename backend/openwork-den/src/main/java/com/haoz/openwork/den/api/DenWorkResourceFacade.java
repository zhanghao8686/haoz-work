package com.haoz.openwork.den.api;

import java.util.List;
import java.util.Map;

/** 受管问答只按当前成员、资源标识和精确修订取原件，不接受外部正文。 */
public interface DenWorkResourceFacade {
    /** 回看时复核当前有效授权，保留仍有其他来源的历史。 */
    boolean authorized(String org, String user, String id, String kind);

    /** 加载有效的模板或无脚本技能，先验权限后比较版本。 */
    Map<String, Object> resolve(String org, String user, String id, String revision);

    /** 用服务端权威模板渲染本次实际输入。 */
    String render(String org, String user, String id, String revision, Map<String, Object> values);

    /** 已生效的企业指令按优先级、资源标识排序，每条只应用一次。 */
    List<Map<String, Object>> instructions(String org, String user);
}
