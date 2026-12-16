package vn.lancontrol.peer;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;

import vn.lancontrol.desktop.DesktopShare;
import vn.lancontrol.protocol.FrameCodec.Frame;
import vn.lancontrol.protocol.FrameCodec.Type;

final class PeerStreams {
    private PeerStreams() {}

    static void share(DirectSession session, DesktopShare desktop, int fps) throws IOException, InterruptedException {
        var next = new Semaphore(1);
        var failure = new AtomicReference<IOException>();
        long interval = (1_000_000_000L + fps - 1) / fps;
        Thread capture = Thread.ofVirtual().start(() -> {
            try {
                long previousSend = System.nanoTime() - interval;
                long preparationNanos = 0;
                for (long sequence = 1; sequence <= 0xffff_ffffL; sequence++) {
                    next.acquire();
                    long sendAt = previousSend + interval;
                    // Estimate when to start capture so the frame spends less time waiting to be sent.
                    waitUntil(sendAt - Math.min(preparationNanos, interval));
                    long started = System.nanoTime();
                    Frame screen = desktop.capture(sequence);
                    preparationNanos = System.nanoTime() - started;
                    waitUntil(sendAt);
                    previousSend = System.nanoTime();
                    session.send(screen);
                }
                next.acquire(); // Let the viewer acknowledge the final legal sequence before ending.
            } catch (InterruptedException canceled) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                failure.set(e);
            } finally {
                session.close();
            }
        });
        try {
            Frame frame;
            while ((frame = session.receive()) != null) {
                if (frame.type() == Type.FRAME_ACK) {
                    next.release();
                } else {
                    desktop.apply(frame);
                }
            }
        } catch (IOException stopped) {
            if (failure.get() == null) {
                throw stopped;
            }
        } finally {
            desktop.close();
            session.close();
            capture.interrupt();
            capture.join();
        }
        if (failure.get() != null) {
            throw failure.get();
        }
    }

    private static void waitUntil(long deadline) throws InterruptedException {
        long remaining;
        while ((remaining = deadline - System.nanoTime()) > 0) {
            Thread.sleep(Duration.ofNanos(remaining));
        }
    }
}
