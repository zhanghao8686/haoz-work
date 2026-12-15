package com.haoz.openwork.den.module.device.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 设备活动事件流实体（对应 den.den_remote_device_event，单设备最多保留 200 条）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Data
@TableName("den.den_remote_device_event")
public class DenRemoteDeviceEventEntity {

    /**
     * 事件主键 ID（ULID，前缀 devt_）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 关联设备 ID（逻辑关联 den.den_remote_device.id）
     */
    private String deviceId;

    /**
     * 事件类型（registered / renamed / state_changed / disconnected / restored / app_updated 等）
     */
    private String eventType;

    /**
     * 人类可读事件摘要
     */
    private String summary;

    /**
     * 触发人 ID（系统事件可为空）
     */
    private String actorUserId;

    /**
     * 事件发生时间
     */
    private OffsetDateTime createTime;
}
