package vn.lancontrol.desktop;

import java.awt.AWTException;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.Robot;
import java.io.IOException;

import vn.lancontrol.protocol.FrameCodec.Frame;

/** Created only after the local user explicitly accepts a share. */
public final class DesktopShare implements AutoCloseable {
    private final GraphicsDevice screen;
    private final Rectangle bounds;
    private final Robot capture;
    private final DesktopInput input;
    private BufferedImage firstCapture;

    public DesktopShare() throws IOException {
        if (GraphicsEnvironment.isHeadless()) {
            throw new IOException("Cần mở khóa phiên Windows trước khi chia sẻ màn hình.");
        }
        screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice();
        bounds = screen.getDefaultConfiguration().getBounds();
        try {
            capture = new Robot(screen);
            input = new DesktopInput(bounds, new DesktopInput.RobotDevice(new Robot(screen)));
            // Confirm capture is available before returning a successful JOIN_RESULT.
            firstCapture = capture.createScreenCapture(bounds);
        } catch (AWTException | SecurityException unavailable) {
            throw new IOException("Windows không cho phép chụp hoặc điều khiển màn hình này.", unavailable);
        }
    }

    public Frame capture(long sequence) throws IOException {
        if (!bounds.equals(screen.getDefaultConfiguration().getBounds())
                || screen != GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice()) {
            throw new IOException("Cấu hình màn hình đã đổi. Hãy mở phiên chia sẻ mới.");
        }
        try {
            var first = firstCapture;
            firstCapture = null;
            return ScreenJpeg.encode(sequence, first == null ? capture.createScreenCapture(bounds) : first);
        } catch (SecurityException unavailable) {
            throw new IOException("Không còn quyền chụp màn hình.", unavailable);
        }
    }

    public void apply(Frame frame) {
        input.apply(frame);
    }

    @Override
    public void close() {
        input.close();
    }
}
