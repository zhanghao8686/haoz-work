package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 终端用户基础信息视图。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenUserVO {

    private String id;

    private String email;

    private String name;

    private String displayName;
}
