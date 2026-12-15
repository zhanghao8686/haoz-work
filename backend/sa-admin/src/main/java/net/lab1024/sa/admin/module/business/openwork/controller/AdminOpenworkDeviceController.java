package net.lab1024.sa.admin.module.business.openwork.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.haoz.openwork.den.module.device.service.DenRemoteDeviceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import net.lab1024.sa.base.common.domain.ResponseDTO;
import net.lab1024.sa.base.common.util.SmartRequestUtil;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 企业运营后台：终端设备台账、远程访问上限策略与强制下线/恢复接口。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Tag(name = "OpenWork 运营后台-设备管理")
@RestController
@RequestMapping("/admin/openwork/den/org/{orgId}/devices")
@RequiredArgsConstructor
public class AdminOpenworkDeviceController {

    private final DenRemoteDeviceService deviceService;

    /**
     * 查询组织内全部终端设备台账与状态汇总（支持按成员、状态、关键词筛选）。
     */
    @Operation(summary = "查询组织设备台账")
    @GetMapping
    @SaCheckPermission("openwork:device:query")
    public ResponseDTO<Map<String, Object>> listDevices(
            @PathVariable("orgId") String orgId,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "userId", required = false) String userId) {
        return ResponseDTO.ok(deviceService.listOrgDevicesForAdmin(orgId, keyword, status, userId));
    }

    /**
     * 查询单台设备详情与最近 200 条活动事件流。
     */
    @Operation(summary = "查询设备详情与事件流")
    @GetMapping("/{deviceId}")
    @SaCheckPermission("openwork:device:query")
    public ResponseDTO<Map<String, Object>> getDeviceDetail(
            @PathVariable("orgId") String orgId,
            @PathVariable("deviceId") String deviceId) {
        return ResponseDTO.ok(deviceService.getOrgDeviceDetailForAdmin(orgId, deviceId));
    }

    /**
     * 管理员强制下线指定设备（被强退设备下次心跳将收到 403 computer_disconnected）。
     */
    @Operation(summary = "强制下线设备")
    @PostMapping("/{deviceId}/disconnect")
    @SaCheckPermission("openwork:device:manage")
    public ResponseDTO<String> disconnectDevice(
            @PathVariable("orgId") String orgId,
            @PathVariable("deviceId") String deviceId,
            @RequestBody(required = false) Map<String, Object> body) {
        String reason = body != null && body.get("reason") != null ? String.valueOf(body.get("reason")) : null;
        deviceService.adminDisconnectDevice(orgId, deviceId, currentAdminActor(), reason);
        return ResponseDTO.ok();
    }

    /**
     * 管理员恢复已断开设备的连接许可。
     */
    @Operation(summary = "恢复设备连接许可")
    @PostMapping("/{deviceId}/restore")
    @SaCheckPermission("openwork:device:manage")
    public ResponseDTO<String> restoreDevice(
            @PathVariable("orgId") String orgId,
            @PathVariable("deviceId") String deviceId) {
        deviceService.adminRestoreDevice(orgId, deviceId, currentAdminActor());
        return ResponseDTO.ok();
    }

    /**
     * 管理员移除退役或异常设备记录（同时支持 DELETE 与 POST /remove 兼容 admin-web 请求工具）。
     */
    @Operation(summary = "移除设备记录")
    @DeleteMapping("/{deviceId}")
    @SaCheckPermission("openwork:device:manage")
    public ResponseDTO<String> removeDevice(
            @PathVariable("orgId") String orgId,
            @PathVariable("deviceId") String deviceId) {
        deviceService.adminRemoveDevice(orgId, deviceId, currentAdminActor());
        return ResponseDTO.ok();
    }

    @Operation(summary = "移除设备记录（POST 兼容）")
    @PostMapping("/{deviceId}/remove")
    @SaCheckPermission("openwork:device:manage")
    public ResponseDTO<String> removeDevicePost(
            @PathVariable("orgId") String orgId,
            @PathVariable("deviceId") String deviceId) {
        deviceService.adminRemoveDevice(orgId, deviceId, currentAdminActor());
        return ResponseDTO.ok();
    }

    /**
     * 查询组织最高允许的桌面远程访问级别。
     */
    @Operation(summary = "查询组织远程访问上限")
    @GetMapping("/policy")
    @SaCheckPermission("openwork:device:query")
    public ResponseDTO<Map<String, Object>> getDevicePolicy(@PathVariable("orgId") String orgId) {
        return ResponseDTO.ok(Map.of("maxRemoteAccessMode", deviceService.getOrgMaxRemoteAccessMode(orgId)));
    }

    /**
     * 保存组织最高允许的桌面远程访问级别。
     */
    @Operation(summary = "保存组织远程访问上限")
    @PostMapping("/policy")
    @SaCheckPermission("openwork:device:manage")
    public ResponseDTO<Map<String, Object>> saveDevicePolicy(
            @PathVariable("orgId") String orgId,
            @RequestBody Map<String, Object> body) {
        String mode = body != null && body.get("maxRemoteAccessMode") != null
                ? String.valueOf(body.get("maxRemoteAccessMode"))
                : "off";
        String saved = deviceService.updateOrgMaxRemoteAccessMode(orgId, mode, currentAdminActor());
        return ResponseDTO.ok(Map.of("maxRemoteAccessMode", saved));
    }

    private String currentAdminActor() {
        Long adminId = SmartRequestUtil.getRequestUserId();
        return adminId != null ? "admin:" + adminId : "admin";
    }
}
