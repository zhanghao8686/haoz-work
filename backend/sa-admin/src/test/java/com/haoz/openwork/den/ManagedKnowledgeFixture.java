package com.haoz.openwork.den;

import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * 两个测试组织使用同名制度和员工，刻意让无权资料的金额不同以识别错误召回。
 *
 * @author haoz
 * @date 2026-12-20
 */
record ManagedKnowledgeFixture(String org, String secondOrg, String employee, String other, String namesake,
                               String sharedUser, String admin, long library, long document, List<String> sessions) {
    static final String POLICY = "第 4 条 城市 A 住宿每晚限额 400 元。\n第 5 条 报销须提供行程单。";
    static final String REPLACEMENT = POLICY.replace("400 元", "450 元");
    static final String CONFLICT = POLICY.replace("400 元", "550 元");
    static final String MISSING_TERM = "餐饮补贴";

    /** 独立入库和图谱测试也用存在的组织，保证策略锁有真实归属。 */
    static String organization(DenOrganizationService orgs) {
        String suffix = UUID.randomUUID().toString().substring(0, 12);
        return orgs.createOrganization("kb-" + suffix, "入库验证", 5, "kb-" + suffix + "@example.test",
                "测试", UUID.randomUUID().toString(), 1L).getId();
    }

    /** 调用业务入口创建测试资料，调用者在测试事务中使用，不留明文终端令牌。 */
    static ManagedKnowledgeFixture create(DenOrganizationService orgs, DenAuthService auth,
                                          KbBaseService libraries, KbIngestionService documents) {
        String suffix = UUID.randomUUID().toString().substring(0, 10);
        String domain = "-" + suffix + "@example.test";
        String password = UUID.randomUUID().toString();
        String a = orgs.createOrganization("a-" + suffix, "甲", 10, "a" + domain, "甲负责人", password, 1L).getId();
        String b = orgs.createOrganization("b-" + suffix, "乙", 10, "b" + domain, "乙负责人", password, 1L).getId();
        String user = invite(orgs, a, "first" + domain, "甲一", "member", password);
        String other = invite(orgs, a, "other" + domain, "甲二", "member", password);
        String namesake = invite(orgs, b, "namesake" + domain, "甲一", "member", password);
        String shared = invite(orgs, a, "shared" + domain, "跨组织", "member", password);
        invite(orgs, b, "shared" + domain, "跨组织", "member", password);
        String admin = invite(orgs, a, "admin" + domain, "甲管理员", "admin", password);
        long library = createLibrary(libraries, a, user, "公司制度库");
        long document = upload(documents, a, library, POLICY);
        upload(documents, a, createLibrary(libraries, a, shared, "专用库"), POLICY.replace("400 元", "900 元"));
        upload(documents, b, createLibrary(libraries, b, namesake, "公司制度库"), POLICY.replace("400 元", "800 元"));
        // 在线、离线和旧版由后续用例分别控制传输和协议，不伪造应用回执。
        List<String> sessions = IntStream.range(0, 3)
                .mapToObj(i -> auth.resolve(auth.issueSession(user, a, "desktop"), a).orElseThrow().getSessionId())
                .toList();
        return new ManagedKnowledgeFixture(a, b, user, other, namesake, shared, admin, library, document, sessions);
    }

    /** 以不同组织的有效邀请建立真实成员关系。 */
    private static String invite(DenOrganizationService orgs, String org, String mail, String name,
                                 String role, String password) {
        String token = orgs.inviteMember(org, mail, role, "fixture");
        return orgs.acceptInvite(token, name, password).getUserId();
    }

    /** 通过原授权接口创建受限制度库。 */
    private static long createLibrary(KbBaseService libraries, String org, String user, String name) {
        var kb = libraries.createKb(org, Map.of("name", name,
                "visibility", "restricted", "memberIds", List.of(user)), "admin:1", "知识负责人");
        return Long.parseLong(kb.get("id").toString());
    }

    /** 通过实际解析和入库流程生成原件与分块。 */
    private static long upload(KbIngestionService documents, String org, long library, String policy) {
        var doc = documents.uploadAndProcessDocument(org, library, "差旅报销管理办法.txt",
                policy.getBytes(StandardCharsets.UTF_8), "direct", 300, 40, null, false, "admin:1", "知识负责人");
        return Long.parseLong(doc.get("id").toString());
    }
}
