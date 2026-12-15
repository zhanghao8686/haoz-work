package com.haoz.openwork.den.module.device.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.device.dao.DenRemoteDeviceDao;
import com.haoz.openwork.den.module.device.dao.DenRemoteDeviceEventDao;
import com.haoz.openwork.den.module.device.domain.entity.DenRemoteDeviceEntity;
import com.haoz.openwork.den.module.device.domain.entity.DenRemoteDeviceEventEntity;
import com.haoz.openwork.den.module.org.dao.DenOrganizationDao;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.dao.DenUserDao;
import com.haoz.openwork.den.module.org.domain.entity.DenUserEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 企业终端设备注册、心跳保活、远程权限仲裁、活动事件流与后台管控核心服务。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Service
@RequiredArgsConstructor
public class DenRemoteDeviceService {

    /**
     * 桌面端在线判定窗口：最近 10 分钟内有心跳视为在线
     */
    public static final long ONLINE_WINDOW_SECONDS = 10 * 60L;

    /**
     * 桌面端默认心跳上报周期（秒）
     */
    public static final int REPORT_AFTER_SECONDS = 5 * 60;

    /**
     * 单设备保留的最大事件条数
     */
    public static final int MAX_EVENTS_PER_DEVICE = 200;

    /**
     * 已被强制断开的桌面端协议错误码（客户端收到 403 + 该错误码后停止重试并提示重登）
     */
    public static final String COMPUTER_DISCONNECTED_ERROR = "computer_disconnected";

    private static final Set<String> VALID_ACCESS_MODES = Set.of("off", "created", "all");
    private static final Set<String> VALID_PLATFORMS = Set.of("darwin", "win32", "linux");

    private final DenRemoteDeviceDao deviceDao;
    private final DenRemoteDeviceEventDao eventDao;
    private final DenOrganizationDao organizationDao;
    private final DenUserDao userDao;
    private final DenAuditLogService auditLogService;

    /**
     * Phase 2 WebSocket 中继可选注册的强退回调（设备被强退时同步踢断在线长连接）
     */
    private final List<Consumer<String>> disconnectListeners = new ArrayList<>();

    public void registerDisconnectListener(Consumer<String> listener) {
        if (listener != null) {
            disconnectListeners.add(listener);
        }
    }

    /**
     * 桌面端自动注册与 5 分钟心跳上报（按 orgId + userId + installId 幂等 upsert）。
     * 若设备已被管理员强制断开（disconnectedAt != null），直接返回 403 computer_disconnected 阻止自动复活。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> reportThisComputer(String organizationId, String userId, Map<String, Object> payload) {
        String installId = trimToNull(asString(payload.get("installId")));
        if (installId == null || installId.length() < 8) {
            throw DenApiException.badRequest("invalid_install_id", "installId 长度不能小于 8 位");
        }
        String label = trimToNull(asString(payload.get("label")));
        if (label == null) {
            label = "桌面电脑";
        }
        if (label.length() > 80) {
            label = label.substring(0, 80);
        }
        String platform = normalizePlatform(asString(payload.get("platform")));
        String appVersion = trimToNull(asString(payload.get("appVersion")));
        String osVersion = trimToNull(asString(payload.get("osVersion")));
        String arch = trimToNull(asString(payload.get("arch")));

        DenRemoteDeviceEntity existing = deviceDao.selectOne(
                new LambdaQueryWrapper<DenRemoteDeviceEntity>()
                        .eq(DenRemoteDeviceEntity::getOrganizationId, organizationId)
                        .eq(DenRemoteDeviceEntity::getUserId, userId)
                        .eq(DenRemoteDeviceEntity::getInstallId, installId)
                        .last("LIMIT 1"));

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        if (existing != null && existing.getDisconnectedAt() != null) {
            throw new DenApiException(
                    403,
                    COMPUTER_DISCONNECTED_ERROR,
                    "该设备已被管理员强制断开，请联系管理员恢复或重新登录授权");
        }

        if (existing == null) {
            DenRemoteDeviceEntity created = new DenRemoteDeviceEntity();
            created.setId(UlidGenerator.nextId("dev_"));
            created.setOrganizationId(organizationId);
            created.setUserId(userId);
            created.setInstallId(installId);
            created.setKind("desktop");
            created.setProvider("openwork_desktop");
            created.setSource("desktop_app");
            created.setPlatform(platform);
            created.setLabel(label);
            created.setState("ready");
            created.setAppVersion(appVersion != null ? appVersion : "unknown");
            created.setOsVersion(osVersion);
            created.setArch(arch);
            created.setRemoteAccessMode("off");
            created.setRemoteAccessChosen(false);
            created.setLastSeenAt(now);
            created.setCreateTime(now);
            created.setUpdateTime(now);
            deviceDao.insert(created);

            appendEvent(organizationId, created.getId(), "registered",
                    "桌面端自动注册上线（" + formatPlatformLabel(platform) + " · " + created.getAppVersion() + "）",
                    userId);
            existing = created;
        } else {
            boolean versionChanged = appVersion != null && !appVersion.equals(existing.getAppVersion());
            existing.setPlatform(platform != null ? platform : existing.getPlatform());
            if (appVersion != null) {
                existing.setAppVersion(appVersion);
            }
            if (osVersion != null) {
                existing.setOsVersion(osVersion);
            }
            if (arch != null) {
                existing.setArch(arch);
            }
            existing.setState("ready");
            existing.setLastSeenAt(now);
            existing.setUpdateTime(now);
            deviceDao.updateById(existing);

            if (versionChanged) {
                appendEvent(organizationId, existing.getId(), "app_updated",
                        "客户端版本更新至 " + appVersion, userId);
            }
        }

        String orgMaxMode = getOrgMaxRemoteAccessMode(organizationId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("device", toClientRemoteDevice(existing, orgMaxMode, now));
        result.put("reportAfterSeconds", REPORT_AFTER_SECONDS);
        return result;
    }

    /**
     * 查询当前成员在组织内可见的设备列表（按最近活跃时间倒序）。
     */
    public List<Map<String, Object>> listMemberDevices(String organizationId, String userId) {
        List<DenRemoteDeviceEntity> list = deviceDao.selectList(
                new LambdaQueryWrapper<DenRemoteDeviceEntity>()
                        .eq(DenRemoteDeviceEntity::getOrganizationId, organizationId)
                        .eq(DenRemoteDeviceEntity::getUserId, userId)
                        .orderByDesc(DenRemoteDeviceEntity::getLastSeenAt)
                        .orderByDesc(DenRemoteDeviceEntity::getCreateTime));
        String orgMaxMode = getOrgMaxRemoteAccessMode(organizationId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        return list.stream().map(d -> toClientRemoteDevice(d, orgMaxMode, now)).toList();
    }

    /**
     * 查询当前成员单台设备详情与最近 200 条活动事件流。
     */
    public Map<String, Object> getMemberDeviceDetail(String organizationId, String userId, String deviceId) {
        DenRemoteDeviceEntity device = requireMemberDevice(organizationId, userId, deviceId);
        String orgMaxMode = getOrgMaxRemoteAccessMode(organizationId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        List<Map<String, Object>> events = listDeviceEvents(device.getId());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("device", toClientRemoteDevice(device, orgMaxMode, now));
        res.put("events", events);
        return res;
    }

    /**
     * 协议兼容：手动登记远程主机（前端 UI 已精简不展示，后端保留兼容防 404）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> registerManualDevice(String organizationId, String userId, Map<String, Object> payload) {
        String label = trimToNull(asString(payload.get("label")));
        if (label == null || label.length() > 80) {
            throw DenApiException.badRequest("invalid_label", "设备名称不能为空且不超过 80 字");
        }
        String provider = trimToNull(asString(payload.get("provider")));
        if (provider == null) {
            provider = "other";
        }
        String platform = normalizePlatform(asString(payload.get("platform")));
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        DenRemoteDeviceEntity entity = new DenRemoteDeviceEntity();
        entity.setId(UlidGenerator.nextId("dev_"));
        entity.setOrganizationId(organizationId);
        entity.setUserId(userId);
        entity.setKind("vm");
        entity.setProvider(provider);
        entity.setSource("manual");
        entity.setPlatform(platform);
        entity.setLabel(label);
        entity.setState("ready");
        entity.setRemoteAccessMode("off");
        entity.setRemoteAccessChosen(false);
        entity.setLastSeenAt(now);
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        deviceDao.insert(entity);

        appendEvent(organizationId, entity.getId(), "registered", "手动登记设备：" + label, userId);
        return toClientRemoteDevice(entity, getOrgMaxRemoteAccessMode(organizationId), now);
    }

    /**
     * 成员重命名自己的设备。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> renameMemberDevice(String organizationId, String userId, String deviceId, String newLabel) {
        String trimmed = trimToNull(newLabel);
        if (trimmed == null || trimmed.length() > 80) {
            throw DenApiException.badRequest("invalid_label", "设备名称不能为空且不超过 80 字");
        }
        DenRemoteDeviceEntity device = requireMemberDevice(organizationId, userId, deviceId);
        String oldLabel = device.getLabel();
        device.setLabel(trimmed);
        device.setUpdateTime(OffsetDateTime.now(ZoneOffset.UTC));
        deviceDao.updateById(device);

        appendEvent(organizationId, device.getId(), "renamed",
                "设备名称由「" + oldLabel + "」修改为「" + trimmed + "」", userId);
        return toClientRemoteDevice(device, getOrgMaxRemoteAccessMode(organizationId), OffsetDateTime.now(ZoneOffset.UTC));
    }

    /**
     * 成员主动断开设备连接。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> disconnectMemberDevice(String organizationId, String userId, String deviceId) {
        DenRemoteDeviceEntity device = requireMemberDevice(organizationId, userId, deviceId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        device.setDisconnectedAt(now);
        device.setStatusDetail("成员主动断开连接");
        device.setUpdateTime(now);
        deviceDao.updateById(device);

        appendEvent(organizationId, device.getId(), "disconnected", "成员主动断开该设备连接", userId);
        notifyDisconnected(device.getId());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("device", toClientRemoteDevice(device, getOrgMaxRemoteAccessMode(organizationId), now));
        res.put("disconnected", true);
        return res;
    }

    /**
     * 成员移除自己的设备记录。
     */
    @Transactional(rollbackFor = Exception.class)
    public void removeMemberDevice(String organizationId, String userId, String deviceId) {
        DenRemoteDeviceEntity device = requireMemberDevice(organizationId, userId, deviceId);
        eventDao.delete(new LambdaQueryWrapper<DenRemoteDeviceEventEntity>()
                .eq(DenRemoteDeviceEventEntity::getDeviceId, device.getId()));
        deviceDao.deleteById(device.getId());
        notifyDisconnected(device.getId());
    }

    /**
     * 列出当前成员的电脑列表（对齐 /v1/computers 的 ListedComputer Zod 契约）。
     */
    public List<Map<String, Object>> listMemberComputers(String organizationId, String userId) {
        List<DenRemoteDeviceEntity> list = deviceDao.selectList(
                new LambdaQueryWrapper<DenRemoteDeviceEntity>()
                        .eq(DenRemoteDeviceEntity::getOrganizationId, organizationId)
                        .eq(DenRemoteDeviceEntity::getUserId, userId)
                        .orderByDesc(DenRemoteDeviceEntity::getLastSeenAt));
        String orgMaxMode = getOrgMaxRemoteAccessMode(organizationId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        return list.stream().map(d -> toListedComputer(d, orgMaxMode, now)).toList();
    }

    /**
     * 更新成员本机远程访问权限档位（支持 off / created / all 以及 choice=allow|off 兼容格式）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updateMemberComputerAccess(
            String organizationId, String userId, String deviceId, Map<String, Object> payload) {
        DenRemoteDeviceEntity device = requireMemberDevice(organizationId, userId, deviceId);
        String requestedMode = trimToNull(asString(payload.get("mode")));
        if (requestedMode == null) {
            String choice = trimToNull(asString(payload.get("choice")));
            requestedMode = "allow".equalsIgnoreCase(choice) ? "created" : "off";
        }
        if (!VALID_ACCESS_MODES.contains(requestedMode)) {
            throw DenApiException.badRequest("invalid_access_mode", "远程访问权限仅支持 off / created / all");
        }

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        device.setRemoteAccessMode(requestedMode);
        device.setRemoteAccessChosen(true);
        device.setUpdateTime(now);
        deviceDao.updateById(device);

        String orgMaxMode = getOrgMaxRemoteAccessMode(organizationId);
        String effective = computeEffectiveMode(requestedMode, orgMaxMode);
        appendEvent(organizationId, device.getId(), "state_changed",
                "本机远程访问权限调整为「" + formatModeLabel(requestedMode) + "」（实际生效：" + formatModeLabel(effective) + "）",
                userId);
        if ("off".equals(effective)) {
            notifyDisconnected(device.getId());
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("computer", toListedComputer(device, orgMaxMode, now));
        res.put("device", toClientRemoteDevice(device, orgMaxMode, now));
        res.put("accessState", toRemoteSessionAccessState(device, orgMaxMode));
        return res;
    }

    /**
     * 查询当前成员指定设备的远程会话访问状态（对齐客户端 RemoteSessionAccessState）。
     */
    public Map<String, Object> getMemberComputerAccessState(String organizationId, String userId, String deviceId) {
        DenRemoteDeviceEntity device = requireMemberDevice(organizationId, userId, deviceId);
        String orgMaxMode = getOrgMaxRemoteAccessMode(organizationId);
        return toRemoteSessionAccessState(device, orgMaxMode);
    }

    private Map<String, Object> toRemoteSessionAccessState(DenRemoteDeviceEntity device, String orgMaxMode) {
        String chosenMode = VALID_ACCESS_MODES.contains(device.getRemoteAccessMode()) ? device.getRemoteAccessMode() : "off";
        String effective = device.getDisconnectedAt() != null ? "off" : computeEffectiveMode(chosenMode, orgMaxMode);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("connected", device.getDisconnectedAt() == null);
        state.put("supported", true);
        state.put("optIn", !Boolean.TRUE.equals(device.getRemoteAccessChosen()));
        state.put("mode", Boolean.TRUE.equals(device.getRemoteAccessChosen()) ? chosenMode : null);
        state.put("effective", effective);
        state.put("ceiling", orgMaxMode);
        return state;
    }

    // ===================== 管理后台企业管控方法 =====================

    /**
     * 管理后台查询全组织设备台账与状态汇总（支持按成员、状态、关键词筛选）。
     */
    public Map<String, Object> listOrgDevicesForAdmin(
            String organizationId, String keyword, String statusFilter, String userIdFilter) {
        LambdaQueryWrapper<DenRemoteDeviceEntity> wrapper = new LambdaQueryWrapper<DenRemoteDeviceEntity>()
                .eq(DenRemoteDeviceEntity::getOrganizationId, organizationId)
                .orderByDesc(DenRemoteDeviceEntity::getLastSeenAt)
                .orderByDesc(DenRemoteDeviceEntity::getCreateTime);
        if (StringUtils.hasText(userIdFilter)) {
            wrapper.eq(DenRemoteDeviceEntity::getUserId, userIdFilter.trim());
        }
        List<DenRemoteDeviceEntity> all = deviceDao.selectList(wrapper);

        Map<String, DenUserEntity> userMap = new HashMap<>();
        List<String> userIds = all.stream().map(DenRemoteDeviceEntity::getUserId).distinct().toList();
        if (!userIds.isEmpty()) {
            for (DenUserEntity u : userDao.selectBatchIds(userIds)) {
                userMap.put(u.getId(), u);
            }
        }

        String orgMaxMode = getOrgMaxRemoteAccessMode(organizationId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String kw = StringUtils.hasText(keyword) ? keyword.trim().toLowerCase() : null;
        String sf = StringUtils.hasText(statusFilter) ? statusFilter.trim().toLowerCase() : null;

        int totalCount = all.size();
        int onlineCount = 0;
        int offlineCount = 0;
        int disconnectedCount = 0;

        List<Map<String, Object>> rows = new ArrayList<>();
        for (DenRemoteDeviceEntity d : all) {
            String adminStatus = computeAdminStatus(d, now);
            if ("disconnected".equals(adminStatus)) {
                disconnectedCount++;
            } else if ("online".equals(adminStatus)) {
                onlineCount++;
            } else {
                offlineCount++;
            }

            if (sf != null && !"all".equals(sf) && !sf.equals(adminStatus)) {
                continue;
            }
            DenUserEntity owner = userMap.get(d.getUserId());
            String ownerEmail = owner != null ? owner.getEmail() : d.getUserId();
            String ownerName = owner != null && StringUtils.hasText(owner.getDisplayName()) ? owner.getDisplayName() : ownerEmail;
            if (kw != null) {
                boolean match = (d.getLabel() != null && d.getLabel().toLowerCase().contains(kw))
                        || (ownerEmail != null && ownerEmail.toLowerCase().contains(kw))
                        || (ownerName != null && ownerName.toLowerCase().contains(kw))
                        || d.getId().toLowerCase().contains(kw);
                if (!match) {
                    continue;
                }
            }

            Map<String, Object> row = toAdminDeviceRow(d, ownerName, ownerEmail, orgMaxMode, now);
            rows.add(row);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", totalCount);
        summary.put("online", onlineCount);
        summary.put("offline", offlineCount);
        summary.put("disconnected", disconnectedCount);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("summary", summary);
        result.put("maxRemoteAccessMode", orgMaxMode);
        result.put("devices", rows);
        return result;
    }

    /**
     * 管理后台查看单台设备详情与最近 200 条活动事件。
     */
    public Map<String, Object> getOrgDeviceDetailForAdmin(String organizationId, String deviceId) {
        DenRemoteDeviceEntity device = requireOrgDevice(organizationId, deviceId);
        DenUserEntity owner = userDao.selectById(device.getUserId());
        String ownerEmail = owner != null ? owner.getEmail() : device.getUserId();
        String ownerName = owner != null && StringUtils.hasText(owner.getDisplayName()) ? owner.getDisplayName() : ownerEmail;
        String orgMaxMode = getOrgMaxRemoteAccessMode(organizationId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("device", toAdminDeviceRow(device, ownerName, ownerEmail, orgMaxMode, now));
        res.put("events", listDeviceEvents(device.getId()));
        return res;
    }

    /**
     * 管理员强制下线指定设备，写入事件流与安全审计日志，并通知 WebSocket 强退监听器。
     */
    @Transactional(rollbackFor = Exception.class)
    public void adminDisconnectDevice(String organizationId, String deviceId, String actorId, String reason) {
        DenRemoteDeviceEntity device = requireOrgDevice(organizationId, deviceId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String safeReason = StringUtils.hasText(reason) ? reason.trim() : "管理员手动强制下线";
        device.setDisconnectedAt(now);
        device.setStatusDetail(safeReason);
        device.setUpdateTime(now);
        deviceDao.updateById(device);

        appendEvent(organizationId, device.getId(), "disconnected",
                "管理员强制下线该设备（原因：" + safeReason + "）", actorId);
        auditLogService.record(organizationId, actorId, "device.admin_disconnect", "remote_device", device.getId(),
                Map.of("label", device.getLabel(), "userId", device.getUserId(), "reason", safeReason));
        notifyDisconnected(device.getId());
    }

    /**
     * 管理员恢复已断开设备的连接许可（防误操作），清空 disconnectedAt 并记入审计日志。
     */
    @Transactional(rollbackFor = Exception.class)
    public void adminRestoreDevice(String organizationId, String deviceId, String actorId) {
        DenRemoteDeviceEntity device = requireOrgDevice(organizationId, deviceId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        deviceDao.update(null, new LambdaUpdateWrapper<DenRemoteDeviceEntity>()
                .eq(DenRemoteDeviceEntity::getId, device.getId())
                .set(DenRemoteDeviceEntity::getDisconnectedAt, null)
                .set(DenRemoteDeviceEntity::getStatusDetail, null)
                .set(DenRemoteDeviceEntity::getUpdateTime, now));

        appendEvent(organizationId, device.getId(), "restored", "管理员恢复允许该设备连接", actorId);
        auditLogService.record(organizationId, actorId, "device.admin_restore", "remote_device", device.getId(),
                Map.of("label", device.getLabel(), "userId", device.getUserId()));
    }

    /**
     * 管理员移除退役或异常设备记录并记入审计日志。
     */
    @Transactional(rollbackFor = Exception.class)
    public void adminRemoveDevice(String organizationId, String deviceId, String actorId) {
        DenRemoteDeviceEntity device = requireOrgDevice(organizationId, deviceId);
        eventDao.delete(new LambdaQueryWrapper<DenRemoteDeviceEventEntity>()
                .eq(DenRemoteDeviceEventEntity::getDeviceId, device.getId()));
        deviceDao.deleteById(device.getId());
        auditLogService.record(organizationId, actorId, "device.admin_remove", "remote_device", device.getId(),
                Map.of("label", device.getLabel(), "userId", device.getUserId()));
        notifyDisconnected(device.getId());
    }

    /**
     * 查询组织允许的最高远程访问级别（默认 off）。
     */
    public String getOrgMaxRemoteAccessMode(String organizationId) {
        DenOrganizationEntity org = organizationDao.selectById(organizationId);
        if (org == null || !VALID_ACCESS_MODES.contains(org.getMaxRemoteAccessMode())) {
            return "off";
        }
        return org.getMaxRemoteAccessMode();
    }

    /**
     * 修改组织允许的最高远程访问级别并记入审计日志。
     */
    @Transactional(rollbackFor = Exception.class)
    public String updateOrgMaxRemoteAccessMode(String organizationId, String mode, String actorId) {
        if (!VALID_ACCESS_MODES.contains(mode)) {
            throw DenApiException.badRequest("invalid_access_mode", "组织最高远程访问级别仅支持 off / created / all");
        }
        DenOrganizationEntity org = organizationDao.selectById(organizationId);
        if (org == null) {
            throw DenApiException.notFound("组织不存在");
        }
        String previous = org.getMaxRemoteAccessMode();
        org.setMaxRemoteAccessMode(mode);
        organizationDao.updateById(org);

        auditLogService.record(organizationId, actorId, "device.org_policy_update", "organization", organizationId,
                Map.of("previous", previous != null ? previous : "off", "maxRemoteAccessMode", mode));
        return mode;
    }

    /**
     * 校验设备是否允许建立或使用 WebSocket 中继连接（供 Phase 2 Relay 模块调用）。
     */
    public DenRemoteDeviceEntity requireRelayAuthorizedDevice(String organizationId, String userId, String deviceId) {
        DenRemoteDeviceEntity device = requireMemberDevice(organizationId, userId, deviceId);
        if (device.getDisconnectedAt() != null) {
            throw new DenApiException(403, COMPUTER_DISCONNECTED_ERROR, "该设备已被断开，无法建立中继连接");
        }
        String effective = computeEffectiveMode(device.getRemoteAccessMode(), getOrgMaxRemoteAccessMode(organizationId));
        if ("off".equals(effective)) {
            throw DenApiException.forbidden("当前设备或组织策略未开放远程访问权限");
        }
        return device;
    }

    /**
     * 记录一条设备活动事件并自动裁剪超出 200 条的历史记录。
     */
    public void appendEvent(String organizationId, String deviceId, String eventType, String summary, String actorUserId) {
        DenRemoteDeviceEventEntity evt = new DenRemoteDeviceEventEntity();
        evt.setId(UlidGenerator.nextId("devt_"));
        evt.setOrganizationId(organizationId);
        evt.setDeviceId(deviceId);
        evt.setEventType(eventType);
        evt.setSummary(summary != null && summary.length() > 300 ? summary.substring(0, 300) : summary);
        evt.setActorUserId(actorUserId);
        evt.setCreateTime(OffsetDateTime.now(ZoneOffset.UTC));
        eventDao.insert(evt);
        eventDao.trimExcessEvents(deviceId, MAX_EVENTS_PER_DEVICE);
    }

    /**
     * 更新设备活跃心跳时间戳（供 Phase 2 WebSocket 建连与心跳调用）。
     */
    public void touchLastSeen(String deviceId) {
        DenRemoteDeviceEntity device = deviceDao.selectById(deviceId);
        if (device != null && device.getDisconnectedAt() == null) {
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            device.setLastSeenAt(now);
            device.setUpdateTime(now);
            deviceDao.updateById(device);
        }
    }

    /**
     * 校验设备是否满足 WebSocket 反向中继建连条件：
     * 1. 设备存在且归属于指定组织与成员；
     * 2. 设备未被断开（disconnectedAt == null）；
     * 3. 结合组织最高远程访问策略后的生效模式不为 off。
     *
     * @return 生效的远程访问模式（created / all）
     */
    public String verifyDeviceForRelay(String organizationId, String userId, String deviceId) {
        DenRemoteDeviceEntity device = deviceDao.selectById(deviceId);
        if (device == null || !organizationId.equals(device.getOrganizationId()) || !userId.equals(device.getUserId())) {
            throw DenApiException.notFound("设备不存在或无权建立中继连接");
        }
        if (device.getDisconnectedAt() != null) {
            throw new DenApiException(403, COMPUTER_DISCONNECTED_ERROR, "该设备已被管理员强制断开，禁止建立中继连接");
        }
        String orgMaxMode = getOrgMaxRemoteAccessMode(organizationId);
        String chosenMode = VALID_ACCESS_MODES.contains(device.getRemoteAccessMode()) ? device.getRemoteAccessMode() : "off";
        String effective = computeEffectiveMode(chosenMode, orgMaxMode);
        if ("off".equals(effective)) {
            String reason = "off".equals(orgMaxMode)
                    ? "组织策略已禁止远程访问，拒绝建立中继通道"
                    : "本机未开启远程访问，拒绝建立中继通道";
            throw new DenApiException(403, "remote_access_disabled", reason);
        }
        return effective;
    }

    /**
     * 校验指定组织下的设备存在（供管理员 Ping 探测或中继校验使用）。
     */
    public DenRemoteDeviceEntity requireDeviceInOrg(String organizationId, String deviceId) {
        return requireOrgDevice(organizationId, deviceId);
    }

    // ===================== 内部辅助与序列化对齐 =====================

    private List<Map<String, Object>> listDeviceEvents(String deviceId) {
        List<DenRemoteDeviceEventEntity> events = eventDao.selectList(
                new LambdaQueryWrapper<DenRemoteDeviceEventEntity>()
                        .eq(DenRemoteDeviceEventEntity::getDeviceId, deviceId)
                        .orderByDesc(DenRemoteDeviceEventEntity::getCreateTime)
                        .orderByDesc(DenRemoteDeviceEventEntity::getId)
                        .last("LIMIT " + MAX_EVENTS_PER_DEVICE));
        return events.stream().map(e -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", e.getId());
            item.put("type", mapZodEventType(e.getEventType()));
            item.put("level", "disconnected".equals(e.getEventType()) ? "warning" : "info");
            item.put("message", e.getSummary());
            item.put("actor", StringUtils.hasText(e.getActorUserId()) ? "member" : "system");
            item.put("createdAt", toIso(e.getCreateTime()));
            return item;
        }).toList();
    }

    private DenRemoteDeviceEntity requireMemberDevice(String organizationId, String userId, String deviceId) {
        DenRemoteDeviceEntity device = deviceDao.selectById(deviceId);
        if (device == null || !organizationId.equals(device.getOrganizationId()) || !userId.equals(device.getUserId())) {
            throw DenApiException.notFound("设备不存在或无权操作");
        }
        return device;
    }

    private DenRemoteDeviceEntity requireOrgDevice(String organizationId, String deviceId) {
        DenRemoteDeviceEntity device = deviceDao.selectById(deviceId);
        if (device == null || !organizationId.equals(device.getOrganizationId())) {
            throw DenApiException.notFound("设备不存在");
        }
        return device;
    }

    private Map<String, Object> toClientRemoteDevice(DenRemoteDeviceEntity d, String orgMaxMode, OffsetDateTime now) {
        String availability = computeAvailability(d, now);
        String chosenMode = VALID_ACCESS_MODES.contains(d.getRemoteAccessMode()) ? d.getRemoteAccessMode() : "off";
        String effective = computeEffectiveMode(chosenMode, orgMaxMode);
        boolean cappedByOrg = modeRank(chosenMode) > modeRank(orgMaxMode) || "off".equals(orgMaxMode);
        String reason = cappedByOrg && !"all".equals(orgMaxMode)
                ? "organization"
                : (Boolean.TRUE.equals(d.getRemoteAccessChosen()) ? null : "not_chosen");

        Map<String, Object> remoteAccess = new LinkedHashMap<>();
        remoteAccess.put("effective", effective);
        remoteAccess.put("chosen", Boolean.TRUE.equals(d.getRemoteAccessChosen()));
        remoteAccess.put("reason", reason);

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", d.getId());
        map.put("kind", d.getKind() != null ? d.getKind() : "desktop");
        map.put("provider", d.getProvider() != null ? d.getProvider() : "openwork_desktop");
        map.put("source", d.getSource() != null ? d.getSource() : "desktop_app");
        map.put("platform", d.getPlatform());
        map.put("label", d.getLabel());
        map.put("access", "mine");
        map.put("availability", availability);
        map.put("state", d.getDisconnectedAt() != null ? "unavailable" : (d.getState() != null ? d.getState() : "ready"));
        map.put("statusDetail", d.getStatusDetail());
        map.put("lastSeenAt", toIso(d.getLastSeenAt()));
        map.put("createdAt", toIso(d.getCreateTime() != null ? d.getCreateTime() : now));
        map.put("appVersion", d.getAppVersion());
        map.put("computerId", d.getId());
        map.put("workbotChat", null);
        map.put("workingSince", null);
        map.put("canRename", true);
        map.put("canRemove", true);
        map.put("disconnectedAt", toIso(d.getDisconnectedAt()));
        map.put("canDisconnect", d.getDisconnectedAt() == null);
        map.put("remoteAccess", remoteAccess);
        return map;
    }

    private Map<String, Object> toListedComputer(DenRemoteDeviceEntity d, String orgMaxMode, OffsetDateTime now) {
        String availability = computeAvailability(d, now);
        String chosenMode = VALID_ACCESS_MODES.contains(d.getRemoteAccessMode()) ? d.getRemoteAccessMode() : "off";
        String effective = computeEffectiveMode(chosenMode, orgMaxMode);

        Map<String, Object> access = new LinkedHashMap<>();
        access.put("choice", "off".equals(chosenMode) ? "off" : "allow");
        access.put("folders", List.of());

        Map<String, Object> reach = new LinkedHashMap<>();
        if ("off".equals(effective)) {
            reach.put("outcome", "refuse");
            reach.put("layer", "off".equals(orgMaxMode) ? "organization" : "computer");
            reach.put("code", "off".equals(orgMaxMode) ? "organization_off" : "computer_not_allowed");
            reach.put("message", "off".equals(orgMaxMode) ? "组织管理员已关闭远程访问" : "本机未开启远程访问");
            reach.put("changeableBy", "off".equals(orgMaxMode) ? "organization_admin" : "computer_owner");
        } else {
            reach.put("outcome", "allow");
            reach.put("route", "direct");
            reach.put("scope", null);
        }

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", d.getId());
        map.put("kind", "desktop".equals(d.getKind()) ? "member_machine" : "registered_vm");
        map.put("provider", d.getProvider() != null ? d.getProvider() : "openwork_desktop");
        map.put("label", d.getLabel());
        map.put("ownerMemberId", d.getUserId());
        map.put("availability", availability);
        map.put("state", "online".equals(availability) ? "online" : "offline");
        map.put("lastSeenAt", toIso(d.getLastSeenAt()));
        map.put("access", access);
        map.put("reach", reach);
        return map;
    }

    private Map<String, Object> toAdminDeviceRow(
            DenRemoteDeviceEntity d, String ownerName, String ownerEmail, String orgMaxMode, OffsetDateTime now) {
        String chosenMode = VALID_ACCESS_MODES.contains(d.getRemoteAccessMode()) ? d.getRemoteAccessMode() : "off";
        String effective = computeEffectiveMode(chosenMode, orgMaxMode);
        String adminStatus = computeAdminStatus(d, now);

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", d.getId());
        row.put("label", d.getLabel());
        row.put("kind", d.getKind());
        row.put("platform", d.getPlatform());
        row.put("osVersion", d.getOsVersion());
        row.put("arch", d.getArch());
        row.put("appVersion", d.getAppVersion());
        row.put("userId", d.getUserId());
        row.put("ownerName", ownerName);
        row.put("ownerEmail", ownerEmail);
        row.put("status", adminStatus);
        row.put("statusDetail", d.getStatusDetail());
        row.put("chosenRemoteAccessMode", chosenMode);
        row.put("effectiveRemoteAccessMode", effective);
        row.put("cappedByOrganization", modeRank(chosenMode) > modeRank(orgMaxMode));
        row.put("lastSeenAt", toIso(d.getLastSeenAt()));
        row.put("disconnectedAt", toIso(d.getDisconnectedAt()));
        row.put("createTime", toIso(d.getCreateTime()));
        return row;
    }

    public String computeAvailability(DenRemoteDeviceEntity d, OffsetDateTime now) {
        if (d.getDisconnectedAt() != null) {
            return "offline";
        }
        if (d.getLastSeenAt() == null) {
            return "offline";
        }
        long elapsed = Duration.between(d.getLastSeenAt(), now).getSeconds();
        if (elapsed <= ONLINE_WINDOW_SECONDS) {
            return "setup_required".equals(d.getState()) ? "needs_setup" : "online";
        }
        return "offline";
    }

    private String computeAdminStatus(DenRemoteDeviceEntity d, OffsetDateTime now) {
        if (d.getDisconnectedAt() != null) {
            return "disconnected";
        }
        return "online".equals(computeAvailability(d, now)) ? "online" : "offline";
    }

    public String computeEffectiveMode(String chosenMode, String orgMaxMode) {
        String safeChosen = VALID_ACCESS_MODES.contains(chosenMode) ? chosenMode : "off";
        String safeOrg = VALID_ACCESS_MODES.contains(orgMaxMode) ? orgMaxMode : "off";
        return modeRank(safeChosen) <= modeRank(safeOrg) ? safeChosen : safeOrg;
    }

    private int modeRank(String mode) {
        if ("all".equals(mode)) {
            return 2;
        }
        if ("created".equals(mode)) {
            return 1;
        }
        return 0;
    }

    private String mapZodEventType(String type) {
        if (type == null) {
            return "state_changed";
        }
        return switch (type) {
            case "registered", "renamed", "removed", "restored", "disconnected", "state_changed", "app_updated" -> type;
            default -> "state_changed";
        };
    }

    private String formatModeLabel(String mode) {
        return switch (mode) {
            case "all" -> "允许接管全部会话";
            case "created" -> "仅允许发起新任务";
            default -> "不允许远程访问";
        };
    }

    private String formatPlatformLabel(String platform) {
        if ("darwin".equals(platform)) {
            return "macOS";
        }
        if ("win32".equals(platform)) {
            return "Windows";
        }
        if ("linux".equals(platform)) {
            return "Linux";
        }
        return "Desktop";
    }

    private String normalizePlatform(String platform) {
        String p = trimToNull(platform);
        return (p != null && VALID_PLATFORMS.contains(p)) ? p : "darwin";
    }

    private String toIso(OffsetDateTime time) {
        return time != null ? time.toInstant().toString() : null;
    }

    private String asString(Object val) {
        return val == null ? null : String.valueOf(val);
    }

    private String trimToNull(String val) {
        if (val == null) {
            return null;
        }
        String t = val.trim();
        return t.isEmpty() ? null : t;
    }

    private void notifyDisconnected(String deviceId) {
        for (Consumer<String> listener : disconnectListeners) {
            try {
                listener.accept(deviceId);
            } catch (Exception ignored) {
                // 不阻塞主事务
            }
        }
    }
}
