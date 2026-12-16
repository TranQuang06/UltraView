package vn.lancontrol.peer;

import java.io.Closeable;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

final class PeerDeadlines {
    static final int CONNECT_MILLIS = 5_000;
    static final Duration STEP = Duration.ofMillis(CONNECT_MILLIS);
    static final Duration OFFER = Duration.ofSeconds(120);
    static final Duration CONSENT = Duration.ofSeconds(30);
    static final Duration VIEWER_CONSENT = Duration.ofSeconds(35);
    static final Duration ACTIVE_FRAME = Duration.ofSeconds(10);
    static final ScheduledThreadPoolExecutor TIMER = new ScheduledThreadPoolExecutor(1,
            Thread.ofPlatform().daemon().name("peer-deadlines").factory());

    static {
        TIMER.setRemoveOnCancelPolicy(true);
    }

    private PeerDeadlines() {}

    @FunctionalInterface
    interface IoStep<T> {
        T run() throws IOException;
    }

    static long after(Duration duration) {
        return System.nanoTime() + duration.toNanos();
    }

    static long remaining(long deadline) {
        return deadline - System.nanoTime();
    }

    static <T> T until(Closeable socket, long deadline, IoStep<T> step) throws IOException {
        long delay = remaining(deadline);
        if (delay <= 0) {
            throw new SocketTimeoutException("Direct peer step timed out");
        }
        var finished = new AtomicBoolean();
        var timer = TIMER.schedule(() -> {
            if (finished.compareAndSet(false, true)) {
                close(socket);
            }
        }, delay, TimeUnit.NANOSECONDS);
        try {
            T result = step.run();
            if (!finished.compareAndSet(false, true) || remaining(deadline) <= 0) {
                throw new SocketTimeoutException("Direct peer step timed out");
            }
            return result;
        } catch (IOException failure) {
            if (!(failure instanceof SocketTimeoutException) && (finished.get() || remaining(deadline) <= 0)) {
                var timeout = new SocketTimeoutException("Direct peer step timed out");
                timeout.initCause(failure);
                throw timeout;
            }
            throw failure;
        } finally {
            finished.set(true);
            timer.cancel(false);
        }
    }

    static void close(Closeable socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Teardown is best effort after the connection has already ended.
        }
    }
}
