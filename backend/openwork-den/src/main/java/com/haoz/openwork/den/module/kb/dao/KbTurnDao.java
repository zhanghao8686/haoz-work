package com.haoz.openwork.den.module.kb.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.kb.domain.entity.KbTurnEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.util.List;

/** 受管轮次持久化。 */
@Mapper
public interface KbTurnDao extends BaseMapper<KbTurnEntity> {
    /** 唯一约束冲突仅查原轮次，不重写正文。 */
    int reserve(KbTurnEntity turn);

    /** 失去授权的依赖及其后代同事务标记，返回实际变更编号用于审计。 */
    List<String> revoke(@Param("org") String org, @Param("kb") String kb, @Param("resource") String resource,
                        @Param("users") List<String> users, @Param("actor") String actor);

    /** 只延续相邻的纯权限变更，不跨越内容或配置更新。 */
    int retain(@Param("org") String org, @Param("kb") String kb, @Param("revision") long revision);

    /** 仅为仍在处理且依赖上一相邻修订的受管轮次续记资源权限版本。 */
    int retainResourceAccess(@Param("org") String org, @Param("resource") String resource, @Param("revision") long revision);

    /** 多实例清理跳过其他事务持有的行。 */
    int purgeExpired();

    /** 保留期届满后删除已擦除的防重占位。 */
    int forgetPurged();
}
