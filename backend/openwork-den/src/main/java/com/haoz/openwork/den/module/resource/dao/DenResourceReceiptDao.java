package com.haoz.openwork.den.module.resource.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.resource.domain.entity.DenResourceReceiptEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 登录终端快照回执读写。
 *
 * @author haoz
 * @date 2026-12-20
 */
@Mapper
public interface DenResourceReceiptDao extends BaseMapper<DenResourceReceiptEntity> {
}
