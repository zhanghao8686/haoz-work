package com.haoz.openwork.den.module.approval.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.approval.domain.entity.DenToolApprovalEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.util.List;

/**
 * 高危工具审批数据访问接口。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Mapper
public interface DenToolApprovalDao extends BaseMapper<DenToolApprovalEntity> {
    /** 仅首个处理未过期申请的管理员能更新成功。 */
    int decidePending(@Param("org") String org, @Param("id") String id, @Param("reviewer") String reviewer,
                      @Param("decision") String decision, @Param("note") String note);

    /** 在申请人和原请求都一致时核销一次。 */
    int consumeOnce(@Param("org") String org, @Param("id") String id, @Param("user") String user,
                    @Param("session") String session, @Param("tool") String tool, @Param("arguments") String arguments);

    /** 返回本次真正到期的审批单编号。 */
    List<String> expire(@Param("org") String org, @Param("id") String id, @Param("user") String user);
}
