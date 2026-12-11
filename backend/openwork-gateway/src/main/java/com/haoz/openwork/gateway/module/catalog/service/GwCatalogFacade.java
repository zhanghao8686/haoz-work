package com.haoz.openwork.gateway.module.catalog.service;

import com.haoz.openwork.gateway.module.catalog.domain.form.GwModelCatalogForm;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwProviderCreateForm;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwConnectivityTestVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwDiscoveredModelVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwModelCatalogVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;

import java.util.List;

/**
 * 上游模型商与组织模型目录（gwm_*）对外门面接口，供控制面与管理端直接调用。
 *
 * @author haoz
 * @date 2026-12-10
 */
public interface GwCatalogFacade {

    /**
     * 为组织新增上游模型商（上游 API Key 强制 AES-256-GCM 加密落库）。
     */
    GwUpstreamProviderVO createProvider(String organizationId, GwProviderCreateForm form);

    /**
     * 为组织注册模型目录项（gwm_* 同组织唯一）。
     */
    GwModelCatalogVO addModel(String organizationId, GwModelCatalogForm form);

    /**
     * 查询组织的上游模型商及下属模型目录（脱敏视图，零明文密钥）。
     */
    List<GwUpstreamProviderVO> listOrgProviders(String organizationId, boolean onlyEnabled);

    /**
     * 测试上游模型商网络与 API Key 连通性（绝不回显密钥明文）。
     */
    GwConnectivityTestVO testProviderConnectivity(String organizationId, String providerId);

    /**
     * 从上游提供商实时拉取可用模型列表（兼容 OpenAI / OpenAI 兼容 / Anthropic / Gemini）。
     */
    List<GwDiscoveredModelVO> discoverUpstreamModels(String organizationId, String providerId);

    /**
     * 批量将勾选的上游模型导入组织模型目录（已存在的别名自动跳过）。
     */
    List<GwModelCatalogVO> batchAddModels(String organizationId, String providerId, List<GwModelCatalogForm> models);
}
