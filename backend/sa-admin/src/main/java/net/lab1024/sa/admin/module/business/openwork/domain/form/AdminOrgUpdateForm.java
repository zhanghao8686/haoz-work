package net.lab1024.sa.admin.module.business.openwork.domain.form;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 运营后台修改企业组织信息（名称、状态或席位上限）的请求参数。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class AdminOrgUpdateForm {

    /**
     * 目标组织 ID
     */
    @NotBlank(message = "组织 ID 不能为空")
    private String organizationId;

    /**
     * 新的组织名称（可选）
     */
    private String name;

    /**
     * 新的组织状态：active 正常 / suspended 停用 / archived 归档（可选）
     */
    private String status;

    /**
     * 新的最大席位数（可选）
     */
    private Integer seatLimit;
}
