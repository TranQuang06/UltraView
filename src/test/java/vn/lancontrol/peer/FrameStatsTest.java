package vn.lancontrol.peer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class FrameStatsTest {
    @Test
    void reportsObservedRateAndJpegSizeWithoutMixingWindows() {
        var stats = new FrameStats();
        long start = -1_000_000_000L;
        assertNull(stats.presented(start, 300_000));
        for (int i = 1; i < 10; i++) {
            assertNull(stats.presented(start + 200_000_000L * i, 2048));
        }
        long boundary = start + 2_000_000_000L;
        assertEquals("5.0 FPS | 2.0 KiB/ảnh", stats.presented(boundary, 2048));
        assertNull(stats.presented(boundary + 800_000_000L, 3072));
        assertEquals("0.8 FPS | 4.0 KiB/ảnh", stats.presented(boundary + 2_500_000_000L, 5120));
    }
}
