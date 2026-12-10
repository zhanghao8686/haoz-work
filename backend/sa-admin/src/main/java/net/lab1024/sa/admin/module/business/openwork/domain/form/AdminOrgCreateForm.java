package net.lab1024.sa.admin.module.business.openwork.domain.form;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 运营后台新建企业组织的请求参数。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class AdminOrgCreateForm {

    /**
     * 组织短标识（英文/数字/中划线，全平台唯一，如 acme-corp）
     */
    @NotBlank(message = "组织短标识不能为空")
    private String slug;

    /**
     * 组织展示名称（如“某某科技有限公司”）
     */
    @NotBlank(message = "组织名称不能为空")
    private String name;

    /**
     * 最大允许成员席位数（默认 50）
     */
    @Min(value = 1, message = "席位数至少为 1")
    private Integer seatLimit = 50;

    /**
     * 首位组织所有者的工作邮箱
     */
    @NotBlank(message = "所有者邮箱不能为空")
    @Email(message = "邮箱格式不正确")
    private String ownerEmail;

    /**
     * 首位组织所有者的姓名
     */
    @NotBlank(message = "所有者姓名不能为空")
    private String ownerDisplayName;

    /**
     * 首位组织所有者的初始登录密码（至少 6 位）
     */
    @NotBlank(message = "初始密码不能为空")
    private String ownerPassword;
}
