package com.haoz.openwork.den.api;

import java.util.Set;

/** 授权变更事务内通知轮次服务，仅含真正失去最后一项授权的用户。 */
public record WorkResourceRevoked(String org, String resourceId, Set<String> users) {}
