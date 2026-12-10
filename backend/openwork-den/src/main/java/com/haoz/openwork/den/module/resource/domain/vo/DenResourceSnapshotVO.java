package com.haoz.openwork.den.module.resource.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 客户端同步组织受管资源快照的返回对象（GET /v1/resources）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenResourceSnapshotVO {

    /**
     * 当前组织 ID
     */
    private String organizationId;

    /**
     * 当前员工在该组织内的成员记录 ID
     */
    private String orgMemberId;

    /**
     * 当前员工所属团队 ID 列表（首期为空列表）
     */
    private List<String> teamIds;

    /**
     * 按类别分组的资源集合
     */
    private ResourceGroupsVO resources;

    /**
     * 全部已启用受管资源的平铺列表
     */
    private List<DenManagedResourceVO> items;

    /**
     * 按资源类型分组的内部结构。
     */
    @Data
    @Builder
    public static class ResourceGroupsVO {

        /**
         * 模型提供商时间戳索引（客户端增量同步兼容字段）
         */
        private Map<String, Object> llmProviders;

        /**
         * 受管市场索引（首期为空）
         */
        private Map<String, Object> marketplaces;

        /**
         * 已启用的企业技能（Skills）列表
         */
        private List<DenManagedResourceVO> skills;

        /**
         * 已启用的企业插件（Plugins）列表
         */
        private List<DenManagedResourceVO> plugins;

        /**
         * 已启用的受管 MCP 连接列表
         */
        private List<DenManagedResourceVO> mcps;

        /**
         * 已启用的企业提示词模板（Prompts）列表
         */
        private List<DenManagedResourceVO> prompts;
    }
}
