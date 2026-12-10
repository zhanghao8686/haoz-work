package net.lab1024.sa.admin.module.business.openwork.domain.form;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 运营后台邀请新成员加入组织的请求参数。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class AdminMemberInviteForm {

    /**
     * 被邀请员工的工作邮箱
     */
    @NotBlank(message = "员工邮箱不能为空")
    @Email(message = "邮箱格式不正确")
    private String email;

    /**
     * 分配的组织角色：owner 拥有者 / admin 管理员 / member 普通成员（默认 member）
     */
    private String role = "member";
}
