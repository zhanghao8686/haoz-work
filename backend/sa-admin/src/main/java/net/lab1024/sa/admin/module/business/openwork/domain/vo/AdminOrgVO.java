package net.lab1024.sa.admin.module.business.openwork.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 运营后台企业组织列表项返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class AdminOrgVO {

    /**
     * 组织唯一 ID（org_ 开头）
     */
    private String id;

    /**
     * 组织短标识（唯一）
     */
    private String slug;

    /**
     * 组织展示名称
     */
    private String name;

    /**
     * 组织状态：active 正常 / suspended 已停用 / archived 已归档
     */
    private String status;

    /**
     * 允许最大成员席位数
     */
    private Integer seatLimit;

    /**
     * 当前已占用的有效成员数
     */
    private Long activeMemberCount;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;
}
