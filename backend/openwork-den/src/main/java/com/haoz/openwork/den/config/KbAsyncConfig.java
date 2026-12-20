package com.haoz.openwork.den.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 企业知识库异步文档解析与向量化专用线程池配置（零外部 MQ 依赖，优雅停机防丢任务）。
 *
 * @author haoz
 * @date 2026-12-16
 */
@Configuration
public class KbAsyncConfig {

    public static final String KB_INGESTION_EXECUTOR = "kbIngestionExecutor";

    /** 交互问答与长文档入库隔离；满载直接拒绝，不在请求线程无限等待。 */
    @Bean
    public ThreadPoolTaskExecutor kbAnswerExecutor() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(12);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("kb-answer-");
        return executor;
    }

    @Bean(name = KB_INGESTION_EXECUTOR)
    public Executor kbIngestionExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("kb-ingest-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        return executor;
    }
}
