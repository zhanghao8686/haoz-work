package com.haoz.openwork.den.api;

/** 同一事务内通知已启用资源仅变更了使用范围，供仍有权限的在途轮次连续核对修订。 */
public record WorkResourceAccessChanged(String org, String resourceId, long revision) {}
