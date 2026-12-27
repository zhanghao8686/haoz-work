package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.module.device.dao.DenRemoteDeviceEventDao;
import com.haoz.openwork.den.module.device.domain.entity.DenRemoteDeviceEventEntity;
import com.haoz.openwork.den.module.device.service.DenRemoteDeviceService;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T2.1 / T2.2 / T2.3 企业设备管理全链路集成测试：
 * 覆盖桌面端自动上报、重命名、组织权限上限仲裁、管理员强制下线（403 computer_disconnected 防复活）、恢复连接与移除。
 *
 * @author haoz
 * @date 2026-12-15
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
class DenRemoteDeviceControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DenOrganizationService orgService;

    @Autowired
    private DenRemoteDeviceService deviceService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DenRemoteDeviceEventDao eventDao;

    /** 同时刻的事件按主键保留最新记录，裁剪不得影响另一台设备。 */
    @Test
    @Transactional
    void trimsOnlySelectedDeviceAndUsesStableTieBreak() {
        String prefix = UUID.randomUUID().toString();
        var time = OffsetDateTime.now();
        for (int i = 0; i < 4; i++) {
            var event = new DenRemoteDeviceEventEntity();
            event.setId(prefix + i);
            event.setDeviceId(i == 3 ? prefix + "b" : prefix);
            event.setOrganizationId(prefix);
            event.setEventType("registered");
            event.setSummary("设备裁剪回归");
            event.setCreateTime(time);
            eventDao.insert(event);
        }
        assertEquals(2, eventDao.trimExcessEvents(prefix, 1));
        assertEquals(0, eventDao.trimExcessEvents(prefix, 1));
        assertNotNull(eventDao.selectById(prefix + "2"));
        assertNotNull(eventDao.selectById(prefix + "3"));
    }

    @Test
    void shouldCompleteFullDeviceLifecycleAndEnforceOrgMaxPolicyAndAdminDisconnect() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String ownerEmail = "dev-owner-" + suffix + "@haoz.test";
        DenOrganizationEntity org = orgService.createOrganization(
                "dev-org-" + suffix, "Device Org " + suffix, 10, ownerEmail, "Device Owner", "Pass123456!", 1L);

        // 通过真实登录接口签发客户端会话 Token
        MvcResult loginRes = mockMvc.perform(post("/api/auth/sign-in/email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", ownerEmail,
                                "password", "Pass123456!"))))
                .andExpect(status().isOk())
                .andReturn();
        String token = objectMapper.readTree(loginRes.getResponse().getContentAsString()).path("token").asText();
        assertNotNull(token);

        String installId = "inst-" + suffix + "-macbook";

        // 1. 桌面端自动注册与心跳上报
        MvcResult reportRes = mockMvc.perform(put("/v1/remote-devices/this-computer")
                        .header("Authorization", "Bearer " + token)
                        .header("X-OpenWork-Org-Id", org.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "installId", installId,
                                "label", "公司 MacBook Pro",
                                "platform", "darwin",
                                "appVersion", "0.11.240",
                                "osVersion", "15.2",
                                "arch", "arm64"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reportAfterSeconds").value(300))
                .andExpect(jsonPath("$.device.availability").value("online"))
                .andExpect(jsonPath("$.device.remoteAccess.effective").value("off"))
                .andReturn();

        JsonNode reportJson = objectMapper.readTree(reportRes.getResponse().getContentAsString());
        String deviceId = reportJson.path("device").path("id").asText();
        assertNotNull(deviceId);

        // 2. 客户端重命名并查看详情事件流
        mockMvc.perform(patch("/v1/remote-devices/" + deviceId)
                        .header("Authorization", "Bearer " + token)
                        .header("X-OpenWork-Org-Id", org.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("label", "研发主力 Mac"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.device.label").value("研发主力 Mac"));

        mockMvc.perform(get("/v1/remote-devices/" + deviceId)
                        .header("Authorization", "Bearer " + token)
                        .header("X-OpenWork-Org-Id", org.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events.length()").value(2));

        // 3. 员工开启 all 权限，但组织默认上限为 off -> 被封顶为 off 且 reason=organization
        mockMvc.perform(put("/v1/computers/" + deviceId + "/access")
                        .header("Authorization", "Bearer " + token)
                        .header("X-OpenWork-Org-Id", org.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("mode", "all"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.device.remoteAccess.effective").value("off"))
                .andExpect(jsonPath("$.device.remoteAccess.reason").value("organization"));

        // 4. 管理员将组织上限调整为 created -> 客户端列表立即生效为 created
        deviceService.updateOrgMaxRemoteAccessMode(org.getId(), "created", "admin:1");
        mockMvc.perform(get("/v1/remote-devices")
                        .header("Authorization", "Bearer " + token)
                        .header("X-OpenWork-Org-Id", org.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.devices[0].remoteAccess.effective").value("created"));

        // 5. 管理员强制下线 -> 下次心跳必须返回 403 computer_disconnected（防自动复活）
        deviceService.adminDisconnectDevice(org.getId(), deviceId, "admin:1", "安全演练强制下线");
        mockMvc.perform(put("/v1/remote-devices/this-computer")
                        .header("Authorization", "Bearer " + token)
                        .header("X-OpenWork-Org-Id", org.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "installId", installId,
                                "label", "研发主力 Mac",
                                "platform", "darwin",
                                "appVersion", "0.11.240"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("computer_disconnected"));

        // 6. 管理员恢复连接许可 -> 心跳恢复 200 OK
        deviceService.adminRestoreDevice(org.getId(), deviceId, "admin:1");
        mockMvc.perform(put("/v1/remote-devices/this-computer")
                        .header("Authorization", "Bearer " + token)
                        .header("X-OpenWork-Org-Id", org.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "installId", installId,
                                "label", "研发主力 Mac",
                                "platform", "darwin",
                                "appVersion", "0.11.240"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.device.availability").value("online"));

        // 7. 管理后台汇总查询与移除清理
        Map<String, Object> adminList = deviceService.listOrgDevicesForAdmin(org.getId(), null, null, null);
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) adminList.get("summary");
        assertEquals(1, summary.get("total"));
        assertEquals(1, summary.get("online"));

        mockMvc.perform(delete("/v1/remote-devices/" + deviceId)
                        .header("Authorization", "Bearer " + token)
                        .header("X-OpenWork-Org-Id", org.getId()))
                .andExpect(status().isNoContent());
    }
}
