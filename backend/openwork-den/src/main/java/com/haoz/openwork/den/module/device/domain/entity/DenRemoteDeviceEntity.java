package com.haoz.openwork.den.module.device.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import org.apache.ibatis.type.BooleanTypeHandler;

import java.time.OffsetDateTime;

/**
 * 企业终端设备注册表实体（对应 den.den_remote_device）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Data
@TableName("den.den_remote_device")
public class DenRemoteDeviceEntity {

    /**
     * 设备主键 ID（ULID，前缀 dev_）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 所属组织 ID（逻辑关联 den.den_organization.id）
     */
    private String organizationId;

    /**
     * 设备归属成员 ID（逻辑关联 den.den_user.id）
     */
    private String userId;

    /**
     * 客户端本地安装唯一标识（对齐 RemoteDeviceDesktopReport.installId）
     */
    private String installId;

    /**
     * 操作系统版本号（如 macOS 15.2 / Windows 11）
     */
    private String osVersion;

    /**
     * CPU 架构（如 arm64 / x64）
     */
    private String arch;

    /**
     * 设备类型（desktop 桌面端 / vm 远程主机）
     */
    private String kind;

    /**
     * 设备提供方（openwork_desktop / mac_host / other 等）
     */
    private String provider;

    /**
     * 登记来源（desktop_app 自动上报 / manual 手动登记）
     */
    private String source;

    /**
     * 操作系统平台（darwin / win32 / linux）
     */
    private String platform;

    /**
     * 设备展示名称
     */
    private String label;

    /**
     * 最近上报状态（ready / paused / setup_required / unavailable / unknown）
     */
    private String state;

    /**
     * 状态补充说明或管理员断开原因
     */
    private String statusDetail;

    /**
     * OpenWork 客户端版本号
     */
    private String appVersion;

    /**
     * 员工本机选择的远程访问档位（off / created / all）
     */
    private String remoteAccessMode;

    /**
     * 员工是否显式选择过远程访问档位
     */
    @TableField(typeHandler = BooleanTypeHandler.class)
    private Boolean remoteAccessChosen;

    /**
     * 最近一次心跳或长连接活跃时间
     */
    private OffsetDateTime lastSeenAt;

    /**
     * 主动断开或管理员强制下线时间（NULL 表示未断开）
     */
    private OffsetDateTime disconnectedAt;

    /**
     * 首次注册时间
     */
    private OffsetDateTime createTime;

    /**
     * 最近更新时间
     */
    private OffsetDateTime updateTime;
}
