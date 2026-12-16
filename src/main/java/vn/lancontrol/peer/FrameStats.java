package vn.lancontrol.peer;

import java.util.Locale;

/** Samples the frames put into ImageView, not captured frames or monitor refreshes. */
final class FrameStats {
    private static final long WINDOW_NANOS = 2_000_000_000L;
    private long start;
    private int frames;
    private long bytes;
    private boolean started;

    String presented(long now, int jpegBytes) {
        if (!started) {
            started = true;
            start = now;
            return null;
        }
        frames++;
        bytes += jpegBytes;
        long elapsed = now - start;
        if (elapsed < WINDOW_NANOS) {
            return null;
        }
        String result = String.format(Locale.ROOT, "%.1f FPS | %.1f KiB/ảnh",
                frames * (1_000_000_000.0 / elapsed), bytes / (1024.0 * frames));
        start = now;
        frames = 0;
        bytes = 0;
        return result;
    }
}
