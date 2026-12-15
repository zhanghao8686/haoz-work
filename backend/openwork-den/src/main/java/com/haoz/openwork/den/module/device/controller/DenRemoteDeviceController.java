package com.haoz.openwork.den.module.device.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.den.module.device.service.DenRemoteDeviceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * OpenWork 客户端设备管理协议接口（完整对齐 /v1/remote-devices 与 /v1/computers 契约）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
public class DenRemoteDeviceController {

    private final DenRemoteDeviceService deviceService;

    /**
     * 桌面端启动与定时（5 分钟）心跳上报本机状态。
     */
    @PutMapping("/remote-devices/this-computer")
    public Map<String, Object> reportThisComputer(@RequestBody Map<String, Object> body) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return deviceService.reportThisComputer(ctx.getOrganizationId(), ctx.getUserId(), body);
    }

    /**
     * 获取当前员工可见的设备列表。
     */
    @GetMapping("/remote-devices")
    public Map<String, Object> listRemoteDevices() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return Map.of("devices", deviceService.listMemberDevices(ctx.getOrganizationId(), ctx.getUserId()));
    }

    /**
     * 获取单台设备详情与最近 200 条活动事件流。
     */
    @GetMapping("/remote-devices/{deviceId}")
    public Map<String, Object> getRemoteDevice(@PathVariable("deviceId") String deviceId) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return deviceService.getMemberDeviceDetail(ctx.getOrganizationId(), ctx.getUserId(), deviceId);
    }

    /**
     * 手动登记远程主机（协议兼容接口）。
     */
    @PostMapping("/remote-devices")
    public Map<String, Object> registerRemoteDevice(@RequestBody Map<String, Object> body) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return Map.of("device", deviceService.registerManualDevice(ctx.getOrganizationId(), ctx.getUserId(), body));
    }

    /**
     * 重命名设备。
     */
    @PatchMapping("/remote-devices/{deviceId}")
    public Map<String, Object> renameRemoteDevice(
            @PathVariable("deviceId") String deviceId,
            @RequestBody Map<String, Object> body) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        String label = body != null && body.get("label") != null ? String.valueOf(body.get("label")) : null;
        return Map.of("device", deviceService.renameMemberDevice(ctx.getOrganizationId(), ctx.getUserId(), deviceId, label));
    }

    /**
     * 成员主动断开设备连接。
     */
    @PostMapping("/remote-devices/{deviceId}/disconnect")
    public Map<String, Object> disconnectRemoteDevice(@PathVariable("deviceId") String deviceId) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return deviceService.disconnectMemberDevice(ctx.getOrganizationId(), ctx.getUserId(), deviceId);
    }

    /**
     * 移除设备记录。
     */
    @DeleteMapping("/remote-devices/{deviceId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeRemoteDevice(@PathVariable("deviceId") String deviceId) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        deviceService.removeMemberDevice(ctx.getOrganizationId(), ctx.getUserId(), deviceId);
    }

    /**
     * 获取当前员工的电脑远程访问状态列表（对齐 /v1/computers）。
     */
    @GetMapping("/computers")
    public Map<String, Object> listComputers() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return Map.of("computers", deviceService.listMemberComputers(ctx.getOrganizationId(), ctx.getUserId()));
    }

    /**
     * 查询本机远程访问权限实时状态（含组织上限与生效档位）。
     */
    @GetMapping("/computers/{computerId}/access")
    public Map<String, Object> getComputerAccess(@PathVariable("computerId") String computerId) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return deviceService.getMemberComputerAccessState(ctx.getOrganizationId(), ctx.getUserId(), computerId);
    }

    /**
     * 更新本机远程访问权限档位（off / created / all，受组织上限约束）。
     */
    @PutMapping("/computers/{computerId}/access")
    public Map<String, Object> setComputerAccess(
            @PathVariable("computerId") String computerId,
            @RequestBody Map<String, Object> body) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return deviceService.updateMemberComputerAccess(ctx.getOrganizationId(), ctx.getUserId(), computerId, body);
    }
}
