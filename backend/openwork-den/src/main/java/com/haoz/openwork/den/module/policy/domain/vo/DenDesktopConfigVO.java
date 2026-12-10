package com.haoz.openwork.den.module.policy.domain.vo;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;
import lombok.Data;

import java.util.Map;

/**
 * 客户端拉取的组织生效桌面安全策略返回对象（GET /v1/me/desktop-config）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DenDesktopConfigVO {

    /**
     * 当前生效的策略版本号（0 表示尚未发布过策略）
     */
    private Integer version;

    /**
     * 是否强制仅允许在沙箱模式运行
     */
    private Boolean sandboxOnly;

    /**
     * 是否允许员工自定义外部模型提供商（false=禁止自填个人 Key）
     */
    private Boolean allowCustomProviders;

    /**
     * 是否允许员工使用本机模型（如 Ollama / LM Studio）
     */
    private Boolean allowLocalModels;

    /**
     * 是否启用云端自动化（首期固定为 false）
     */
    private Boolean cloudAutomationsEnabled;

    /**
     * 是否启用企业控制面连接（固定为 true）
     */
    private Boolean connectEnabled;

    /**
     * 扩展策略字段（序列化时自动平铺到 JSON 根层级，如 brandAppName、agentPermissions）
     */
    @JsonIgnore
    private Map<String, Object> extraAttributes;

    @JsonAnyGetter
    public Map<String, Object> getExtraAttributes() {
        return extraAttributes;
    }
}
