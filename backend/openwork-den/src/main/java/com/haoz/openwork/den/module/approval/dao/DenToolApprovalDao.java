package com.haoz.openwork.den.module.approval.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.approval.domain.entity.DenToolApprovalEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 高危工具审批数据访问接口。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Mapper
public interface DenToolApprovalDao extends BaseMapper<DenToolApprovalEntity> {
}
