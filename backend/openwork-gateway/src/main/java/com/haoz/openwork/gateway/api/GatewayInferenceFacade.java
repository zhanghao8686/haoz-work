package com.haoz.openwork.gateway.api;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 只接受服务端授权结果，不映射 HTTP 请求，不向调用模块返回凭据。 */
public interface GatewayInferenceFacade {
    enum Purpose {
        INGEST_EMBED, QUERY_EMBED, ADMIN_EMBED, RERANK, ADMIN_RERANK, INGEST_QA, GRAPH, ANSWER;

        /** 能力与路径固定绑定，拒绝业务层传入任意路径。 */
        public String path() {
            return switch (this) {
                case INGEST_EMBED, QUERY_EMBED, ADMIN_EMBED -> "/embeddings";
                case RERANK, ADMIN_RERANK -> "/rerank";
                default -> "/chat/completions";
            };
        }
    }

    record Target(String providerId, String alias, String model, String baseUrl) {}
    record Call(String org, String user, String role, Purpose purpose, String turnId, Instant deadline,
                String dataClass, Target primary, List<Target> backups, Runnable recheck,
                java.util.function.Consumer<Runnable> dispatch) {}
    record Result(String requestId, String model, JsonNode body) {}

    /** 没有获准路由返回空，已尝试但失败用受控异常区分。 */
    Optional<Result> infer(Call call, Map<String, Object> inputs);
}
