package vn.lancontrol.peer;

import javafx.geometry.BoundingBox;
import javafx.scene.input.KeyCode;
import org.junit.jupiter.api.Test;

import vn.lancontrol.protocol.FrameCodec.Frame;
import vn.lancontrol.protocol.FrameCodec.Type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ViewerInputTest {
    @Test
    void mapsImageNotLetterboxBeforeAndAfterResize() {
        var image = new BoundingBox(80, 30, 641, 361);
        assertNull(ViewerInput.position(image, 75, 35));
        assertNull(ViewerInput.position(image, 80, 29));
        assertEquals(new ViewerInput.Position(0, 0), ViewerInput.position(image, 80, 30));
        assertEquals(new ViewerInput.Position(65535, 65535), ViewerInput.position(image, 720, 390));
        assertEquals(new ViewerInput.Position(32768, 32768), ViewerInput.position(image, 400, 210));
        var resized = new BoundingBox(5, 55, 321, 181);
        assertEquals(new ViewerInput.Position(32768, 32768), ViewerInput.position(resized, 165, 145));
    }

    @Test
    void coalescesOnlyAdjacentMotionAndPreservesMouseRelease() throws Exception {
        var out = new ViewerInput();
        var start = new ViewerInput.Position(10, 15);
        var end = new ViewerInput.Position(20, 25);
        var first = ViewerInput.move(start);
        var latest = ViewerInput.move(end);
        var press = ViewerInput.button(end, 1, true);
        var release = ViewerInput.button(end, 1, false);
        out.offer(first);
        out.offer(latest);
        out.offer(press);
        out.offer(first);
        out.offer(release);
        assertEquals(latest, out.take());
        assertEquals(press, out.take());
        assertEquals(first, out.take());
        assertEquals(release, out.take());
    }

    @Test
    void rejectsOverflowRatherThanSilentlyDroppingKeyRelease() throws Exception {
        var out = new ViewerInput();
        var key = new Frame(Type.KEY, new byte[]{'A', 1});
        for (int i = 0; i < 64; i++) {
            assertTrue(out.offer(key));
        }
        assertFalse(out.offer(new Frame(Type.KEY, new byte[]{'A', 0})));
        out.close();
        assertNull(out.take());
    }

    @Test
    void mapsOnlySupportedKeysToTheWireContract() {
        assertEquals('A', ViewerInput.key(KeyCode.A));
        assertEquals('9', ViewerInput.key(KeyCode.DIGIT9));
        assertEquals(0x80, ViewerInput.key(KeyCode.SHIFT));
        assertEquals(0x84, ViewerInput.key(KeyCode.DOWN));
        assertEquals(-1, ViewerInput.key(KeyCode.ALT));
    }
}
