package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 客户端版本检查返回对象（GET /v1/app-version）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenAppVersionVO {

    /**
     * 服务端当前版本号
     */
    private String version;

    /**
     * 推荐的最新客户端版本号
     */
    private String latestVersion;

    /**
     * 允许正常使用的最低客户端版本号
     */
    private String minimumVersion;

    /**
     * 是否要求客户端必须升级才能使用
     */
    private Boolean updateRequired;
}
