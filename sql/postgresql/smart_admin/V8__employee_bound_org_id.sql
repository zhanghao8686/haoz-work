-- SmartAdmin 员工表扩展租户组织绑定字段（方案 B：零侵入实现平台超管 + 企业租户管理员双层协同）
-- bound_org_id 为 NULL 表示平台级超管（可管理全平台所有组织）；
-- bound_org_id 非空表示企业租户管理员（登录后台后强制锁定仅可管理绑定的单一组织）。

ALTER TABLE smart_admin.t_employee
    ADD COLUMN IF NOT EXISTS bound_org_id VARCHAR(40) NULL;

COMMENT ON COLUMN smart_admin.t_employee.bound_org_id IS
    '绑定的企业租户组织 ID（逻辑关联 den.den_organization.id，NULL 表示平台超管可管理全部组织，非空表示仅限管理该组织）';

CREATE INDEX IF NOT EXISTS idx_employee_bound_org
    ON smart_admin.t_employee (bound_org_id)
    WHERE bound_org_id IS NOT NULL;
