package com.haoz.openwork.den.module.plugin.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.plugin.domain.entity.DenPluginEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.util.List;

/**
 * 企业受管插件数据访问接口。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Mapper
public interface DenPluginDao extends BaseMapper<DenPluginEntity> {
    /** 查找配置所属的插件，写入版本时同时锁住插件行。 */
    List<String> componentPlugins(@Param("org") String org, @Param("component") String component, @Param("lock") boolean lock);

    /** 锁定当前组织的插件，防止并发重复授权。 */
    String lockPlugin(@Param("org") String org, @Param("id") String id);
}
