package com.haoz.openwork.den.module.policy.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.policy.domain.entity.DenDesktopPolicyEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 组织桌面安全策略 DAO。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface DenDesktopPolicyDao extends BaseMapper<DenDesktopPolicyEntity> {

    /**
     * 查询组织当前最大版本号（无历史记录返回 0）。
     */
    @Select("SELECT COALESCE(MAX(version), 0) FROM den.den_desktop_policy WHERE organization_id = #{organizationId}")
    int findMaxVersion(@Param("organizationId") String organizationId);

    /**
     * 将组织当前生效策略置为失活，确保发布新版本时不触发部分唯一索引冲突。
     */
    @Update("UPDATE den.den_desktop_policy SET active_flag = 0 WHERE organization_id = #{organizationId} AND active_flag = 1")
    int deactivateCurrentActive(@Param("organizationId") String organizationId);
}
