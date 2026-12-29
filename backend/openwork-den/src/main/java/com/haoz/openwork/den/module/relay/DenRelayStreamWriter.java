package com.haoz.openwork.den.module.relay;

import org.springframework.scheduling.concurrent.CustomizableThreadFactory;
import org.springframework.stereotype.Component;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

/**
 * 中继流按请求分配到固定的写线程，避免慢响应占用 Redis 订阅线程。
 *
 * @author haoz
 * @date 2026-12-29
 */
@Component
class DenRelayStreamWriter implements AutoCloseable {

    static final int QUEUE_CAPACITY = 256;
    private static final int WRITER_COUNT = 4;

    private final ThreadPoolExecutor[] writers = IntStream.range(0, WRITER_COUNT)
            .mapToObj(index -> new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(QUEUE_CAPACITY), new CustomizableThreadFactory("relay-sse-" + index + "-")))
            .toArray(ThreadPoolExecutor[]::new);

    /** 同一请求始终进入同一队列，满载时明确拒绝，禁止调用方插队执行。 */
    void execute(String requestId, Runnable write) {
        writers[Math.floorMod(requestId.hashCode(), writers.length)].execute(write);
    }

    /** 随 Spring 容器关闭停止接收新分片，按序写完已入队的分片。 */
    @Override
    public void close() {
        for (ThreadPoolExecutor writer : writers) {
            writer.shutdown();
        }
    }
}
