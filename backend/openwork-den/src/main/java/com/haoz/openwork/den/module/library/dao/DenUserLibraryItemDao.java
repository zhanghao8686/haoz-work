package com.haoz.openwork.den.module.library.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.library.domain.entity.DenUserLibraryItemEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 员工个人资料库数据访问接口。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Mapper
public interface DenUserLibraryItemDao extends BaseMapper<DenUserLibraryItemEntity> {
}
