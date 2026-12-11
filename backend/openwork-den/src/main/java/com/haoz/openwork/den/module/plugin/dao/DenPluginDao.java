package com.haoz.openwork.den.module.plugin.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.plugin.domain.entity.DenPluginEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 企业受管插件数据访问接口。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Mapper
public interface DenPluginDao extends BaseMapper<DenPluginEntity> {
}
