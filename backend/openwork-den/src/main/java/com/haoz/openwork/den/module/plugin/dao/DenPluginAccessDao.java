package com.haoz.openwork.den.module.plugin.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.plugin.domain.entity.DenPluginAccessEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 企业插件细粒度授权数据访问接口。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Mapper
public interface DenPluginAccessDao extends BaseMapper<DenPluginAccessEntity> {
}
