package com.haoz.openwork.common.context;

import com.haoz.openwork.common.exception.DenApiException;

/**
 * 控制面请求上下文 ThreadLocal 持有器。
 *
 * @author haoz
 * @date 2026-12-10
 */
public final class DenRequestContextHolder {

    private static final ThreadLocal<DenRequestContext> HOLDER = new ThreadLocal<>();

    private DenRequestContextHolder() {
    }

    public static void set(DenRequestContext context) {
        HOLDER.set(context);
    }

    public static DenRequestContext get() {
        return HOLDER.get();
    }

    public static DenRequestContext require() {
        DenRequestContext ctx = HOLDER.get();
        if (ctx == null) {
            throw DenApiException.unauthorized("未认证的请求");
        }
        return ctx;
    }

    public static void clear() {
        HOLDER.remove();
    }
}
