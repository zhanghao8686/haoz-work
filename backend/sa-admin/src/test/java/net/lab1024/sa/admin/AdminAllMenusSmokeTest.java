package net.lab1024.sa.admin;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 全量菜单页面后端接口回归冒烟测试。
 * 逐一调用管理后台首页组件、系统管理 5 页、系统运维 10 页与企业工作台核心接口，
 * 防止存在缺表、PostgreSQL 语法不兼容或类型转换异常。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class AdminAllMenusSmokeTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void everyAdminMenuEndpointReturnsOk() throws Exception {
        String token = StpUtil.createLoginSession("1:1");
        String pageBody = "{\"pageNum\":1,\"pageSize\":10}";

        // 1. 首页与全局公共组件
        assertGetOk(token, "/login/getLoginInfo");
        assertGetOk(token, "/support/message/getUnreadCount");
        assertGetOk(token, "/support/tableColumn/getColumns/10001");
        assertGetOk(token, "/support/helpDoc/user/queryAllHelpDocList");
        assertPostOk(token, "/support/feedback/query", pageBody);
        assertPostOk(token, "/support/changeLog/queryPage", pageBody);

        // 2. 系统管理（5 个菜单）
        assertPostOk(token, "/employee/query", pageBody);
        assertGetOk(token, "/department/treeList");
        assertGetOk(token, "/department/listAll");
        assertPostOk(token, "/position/queryPage", pageBody);
        assertGetOk(token, "/role/getAll");
        assertGetOk(token, "/menu/query");

        // 3. 系统运维（10 个菜单）
        assertPostOk(token, "/support/config/query", pageBody);
        assertPostOk(token, "/support/dict/queryPage", pageBody);
        assertGetOk(token, "/support/dict/getAllDictData");
        assertPostOk(token, "/support/loginLog/page/query", pageBody);
        assertPostOk(token, "/support/operateLog/page/query", pageBody);
        assertPostOk(token, "/support/protect/loginFail/queryPage", pageBody);
        assertGetOk(token, "/support/protect/level3protect/getConfig");
        assertPostOk(token, "/support/job/query", pageBody);
        assertPostOk(token, "/support/file/queryPage", pageBody);
        assertPostOk(token, "/message/query", pageBody);
        assertPostOk(token, "/support/message/queryMyMessage", pageBody);

        // 4. 企业 AI 工作台（组织列表）
        assertGetOk(token, "/admin/openwork/den/org/list");
    }

    private void assertGetOk(String token, String url) throws Exception {
        MvcResult result = mockMvc.perform(get(url)
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        assertOkResponse("GET " + url, result);
    }

    private void assertPostOk(String token, String url, String jsonBody) throws Exception {
        MvcResult result = mockMvc.perform(post(url)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonBody))
                .andReturn();
        assertOkResponse("POST " + url, result);
    }

    private void assertOkResponse(String label, MvcResult result) throws Exception {
        int status = result.getResponse().getStatus();
        String body = result.getResponse().getContentAsString();
        assertThat(status)
                .as("%s HTTP 状态码应为 200，实际响应：%s", label, body)
                .isEqualTo(200);
        JsonNode root = objectMapper.readTree(body);
        assertThat(root.path("ok").asBoolean(false))
                .as("%s 返回 ok=false，完整响应：%s", label, body)
                .isTrue();
    }
}
