package com.haoz.openwork.den.module.policy.domain.vo;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;
import lombok.Data;

import java.util.Map;

/**
 * 组织生效桌面安全策略响应视图（GET /v1/me/desktop-config），对齐 MIT 客户端 desktopConfigSchema。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DenDesktopConfigVO {

    private Integer version;

    private Boolean sandboxOnly;

    private Boolean allowCustomProviders;

    private Boolean allowLocalModels;

    private Boolean cloudAutomationsEnabled;

    private Boolean connectEnabled;

    @JsonIgnore
    private Map<String, Object> extraAttributes;

    @JsonAnyGetter
    public Map<String, Object> getExtraAttributes() {
        return extraAttributes;
    }
}
