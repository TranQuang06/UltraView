package vn.lancontrol.desktop;

import java.awt.Rectangle;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.net.ProtocolException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import vn.lancontrol.protocol.FrameCodec.Frame;
import vn.lancontrol.protocol.FrameCodec.Type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DesktopPipelineTest {
    @Test
    void downsizesAndDecodesWithoutChangingAspectRatioOrAckSequence() throws Exception {
        var capture = new BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB);
        var encoded = ScreenJpeg.encode(0x80010203L, capture);
        var decoded = ScreenJpeg.decode(encoded);
        assertEquals(1280, decoded.getWidth());
        assertEquals(720, decoded.getHeight());
        assertArrayEquals(new byte[]{(byte) 0x80, 1, 2, 3}, ScreenJpeg.acknowledgment(encoded).payload());
        var small = ScreenJpeg.encode(1, new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB));
        assertEquals(40, ScreenJpeg.decode(small).getWidth(), "do not enlarge an already small display");
    }

    @Test
    void rejectsJpegThatDoesNotMatchWireDimensions() throws Exception {
        var encoded = ScreenJpeg.encode(1, new BufferedImage(24, 18, BufferedImage.TYPE_INT_RGB));
        encoded.payload()[5] = 25;
        assertThrows(ProtocolException.class, () -> ScreenJpeg.decode(encoded));
    }

    @Test
    void releaseAllAndCloseReleaseHeldStateAndBlockFurtherInput() {
        var calls = new ArrayList<String>();
        var input = new DesktopInput(new Rectangle(-100, 40, 201, 101), new DesktopInput.Device() {
            @Override public void move(int x, int y) { calls.add("move " + x + " " + y); }
            @Override public void pressButton(int mask) { calls.add("down " + mask); }
            @Override public void releaseButton(int mask) { calls.add("up " + mask); }
            @Override public void wheel(int steps) { calls.add("wheel " + steps); }
            @Override public void pressKey(int key) { calls.add("keydown " + key); }
            @Override public void releaseKey(int key) { calls.add("keyup " + key); }
        });
        var button = new Frame(Type.POINTER_BUTTON, new byte[]{(byte) 0xff, (byte) 0xff, 0, 0, 1, 1});
        var letter = new Frame(Type.KEY, new byte[]{'A', 1});
        input.apply(button);
        input.apply(button);
        input.apply(letter);
        input.apply(new Frame(Type.RELEASE_ALL, new byte[0]));
        input.apply(letter);
        input.close();
        input.apply(letter);
        int left = InputEvent.BUTTON1_DOWN_MASK;
        assertEquals(List.of("move 100 40", "down " + left, "keydown " + KeyEvent.VK_A, "up " + left,
                "keyup " + KeyEvent.VK_A, "keydown " + KeyEvent.VK_A, "keyup " + KeyEvent.VK_A), calls);
    }
}
