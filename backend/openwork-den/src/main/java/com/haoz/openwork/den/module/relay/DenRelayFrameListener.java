package com.haoz.openwork.den.module.relay;

import java.util.Map;

/**
 * 桌面端经由 WebSocket 上行回传的业务帧监听器。
 * 供 Broker 模块订阅 http_chunk / http_end / http_error / probe_ack 等响应帧。
 *
 * @author haoz
 * @date 2026-12-15
 */
public interface DenRelayFrameListener {

    /**
     * 处理来自指定设备的上行业务帧。
     *
     * @param deviceId 设备 ID
     * @param frame    反序列化后的 JSON 帧
     */
    void onDeviceFrame(String deviceId, Map<String, Object> frame);
}
