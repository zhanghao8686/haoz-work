package com.haoz.openwork.den.module.audit.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.audit.domain.entity.DenAuditLogEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 控制面审计日志 DAO。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface DenAuditLogDao extends BaseMapper<DenAuditLogEntity> {
}
