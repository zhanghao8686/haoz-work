package com.haoz.openwork.den;

import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import net.lab1024.sa.admin.AdminApplication;
import net.lab1024.sa.base.module.support.serialnumber.constant.SerialNumberIdEnum;
import net.lab1024.sa.base.module.support.serialnumber.service.SerialNumberService;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证制度问答的隔离样例，不把样例结果当作模型输出。
 *
 * @author haoz
 * @date 2026-12-20
 */
@SpringBootTest(classes = AdminApplication.class)
@Transactional
class ManagedKnowledgeFixtureTest {
    @Autowired private DenOrganizationService orgs;
    @Autowired private DenAuthService auth;
    @Autowired private KbBaseService libraries;
    @Autowired private KbIngestionService documents;
    @Autowired private SerialNumberService numbers;
    @Autowired private AutowireCapableBeanFactory factory;

    /** 两个独立初始化的服务实例交替申请编号，不能发出相同的库号或文档号。 */
    @Test
    void independentInstancesShareNumberProgress() {
        var second = (SerialNumberService) factory.createBean(AopUtils.getTargetClass(numbers));
        for (var type : List.of(SerialNumberIdEnum.KB_NO, SerialNumberIdEnum.KB_DOC_NO)) {
            var firstBatch = numbers.generate(type, 5);
            var secondBatch = second.generate(type, 5);
            assertThat(firstBatch).hasSize(5).doesNotHaveDuplicates();
            assertThat(secondBatch).hasSize(5).doesNotHaveDuplicates().doesNotContainAnyElementsOf(firstBatch);
            assertThat(numbers.generate(type)).isNotIn(secondBatch);
        }
    }

    /** 每次从独立组织构造样例，核对跨组织成员、授权、会话和原件。 */
    @RepeatedTest(2)
    void buildsIndependentSamples() {
        var sample = ManagedKnowledgeFixture.create(orgs, auth, libraries, documents);
        assertThat(orgs.listActiveOrganizationsForUser(sample.sharedUser())).hasSize(2);
        assertThat(sample.employee()).isNotEqualTo(sample.namesake());
        assertThat(sample.sessions()).hasSize(3).doesNotHaveDuplicates();
        assertThat(libraries.resolveAuthorizedKbIds(sample.org(), sample.employee(), "member", null, false))
                .containsExactly(sample.library());
        assertThat(libraries.resolveAuthorizedKbIds(sample.org(), sample.other(), "member", null, false)).isEmpty();
        assertThat(libraries.resolveAuthorizedKbIds(sample.secondOrg(), sample.namesake(), "member",
                List.of(sample.library()), false)).isEmpty();
        assertThat(sample.document()).isPositive();
        assertThat(ManagedKnowledgeFixture.POLICY).contains("第 4 条", "400 元", "行程单");
        assertThat(ManagedKnowledgeFixture.REPLACEMENT).contains("450 元").doesNotContain("400 元");
        assertThat(ManagedKnowledgeFixture.CONFLICT).isNotEqualTo(ManagedKnowledgeFixture.POLICY);
        assertThat(ManagedKnowledgeFixture.POLICY).doesNotContain(ManagedKnowledgeFixture.MISSING_TERM);
    }
}
