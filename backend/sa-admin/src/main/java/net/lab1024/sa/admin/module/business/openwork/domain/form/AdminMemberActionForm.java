package net.lab1024.sa.admin.module.business.openwork.domain.form;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 运营后台调整成员角色、重置密码或撤权的请求参数。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class AdminMemberActionForm {

    /**
     * 目标成员的用户 ID（usr_ 开头）
     */
    @NotBlank(message = "成员用户 ID 不能为空")
    private String userId;

    /**
     * 目标角色（仅修改角色接口使用：owner / admin / member）
     */
    private String role;

    /**
     * 新密码（仅重置密码接口使用，至少 6 位）
     */
    private String newPassword;
}
