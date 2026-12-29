package com.haoz.openwork.den.module.relay;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 在首帧写入受阻时验证排队次序和满载行为。
 *
 * @author haoz
 * @date 2026-12-29
 */
class DenRelayStreamWriterTest {

    /** 写慢时不能让后续帧插队，也不能退回 Redis 订阅线程代写。 */
    @Test
    void shouldRejectOverflowAndKeepQueuedFramesInOrder() throws Exception {
        var writer = new DenRelayStreamWriter();
        var started = new CountDownLatch(1);
        var release = new CompletableFuture<Void>();
        var written = new AtomicInteger();
        var finished = new CountDownLatch(DenRelayStreamWriter.QUEUE_CAPACITY);
        try {
            writer.execute("slow", () -> {
                started.countDown();
                release.join();
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            for (int i = 0; i < DenRelayStreamWriter.QUEUE_CAPACITY; i++) {
                int sequence = i;
                writer.execute("slow", () -> {
                    written.compareAndSet(sequence, sequence + 1);
                    finished.countDown();
                });
            }
            assertThrows(RejectedExecutionException.class, () -> writer.execute("slow", written::incrementAndGet));
            assertEquals(0, written.get());
            release.complete(null);
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            assertEquals(DenRelayStreamWriter.QUEUE_CAPACITY, written.get());
        } finally {
            release.complete(null);
            writer.close();
        }
        assertThrows(RejectedExecutionException.class, () -> writer.execute("slow", written::incrementAndGet));
    }
}
