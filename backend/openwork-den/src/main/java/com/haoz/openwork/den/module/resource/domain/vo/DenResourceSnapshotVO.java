package com.haoz.openwork.den.module.resource.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 组织受管资源快照响应视图（GET /v1/resources），对齐 MIT 客户端 normalizeDenResourceSnapshot。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenResourceSnapshotVO {

    private String organizationId;

    private String orgMemberId;

    private List<String> teamIds;

    private ResourceGroupsVO resources;

    private List<DenManagedResourceVO> items;

    @Data
    @Builder
    public static class ResourceGroupsVO {

        private Map<String, Object> llmProviders;

        private Map<String, Object> marketplaces;

        private List<DenManagedResourceVO> skills;

        private List<DenManagedResourceVO> plugins;

        private List<DenManagedResourceVO> mcps;

        private List<DenManagedResourceVO> prompts;
    }
}
