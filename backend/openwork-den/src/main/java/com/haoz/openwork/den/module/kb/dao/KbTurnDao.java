package com.haoz.openwork.den.module.kb.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.kb.domain.entity.KbTurnEntity;
import org.apache.ibatis.annotations.Mapper;

/** 受管轮次持久化。 */
@Mapper
public interface KbTurnDao extends BaseMapper<KbTurnEntity> {
    /** 唯一约束冲突仅查原轮次，不重写正文。 */
    int reserve(KbTurnEntity turn);

    /** 多实例清理跳过其他事务持有的行。 */
    int purgeExpired();

    /** 保留期届满后删除已擦除的防重占位。 */
    int forgetPurged();
}
