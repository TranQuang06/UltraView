package vn.lancontrol.desktop;

import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.BitSet;

import vn.lancontrol.protocol.FrameCodec.Frame;

final class DesktopInput implements AutoCloseable {
    interface Device {
        void move(int x, int y);
        void pressButton(int mask);
        void releaseButton(int mask);
        void wheel(int steps);
        void pressKey(int key);
        void releaseKey(int key);
    }

    private final Rectangle bounds;
    private final Device device;
    private final BitSet keys = new BitSet();
    private int buttons;
    private boolean closed;

    DesktopInput(Rectangle bounds, Device device) {
        this.bounds = bounds;
        this.device = device;
    }

    synchronized void apply(Frame frame) {
        if (closed) {
            return;
        }
        byte[] data = frame.payload();
        switch (frame.type()) {
            case POINTER_MOVE -> move(data);
            case POINTER_BUTTON -> {
                int mask = data[4] == 1 ? InputEvent.BUTTON1_DOWN_MASK : InputEvent.BUTTON3_DOWN_MASK;
                boolean held = (buttons & mask) != 0;
                boolean down = data[5] == 1;
                if (held != down) {
                    move(data);
                    if (down) {
                        device.pressButton(mask);
                        buttons |= mask;
                    } else {
                        device.releaseButton(mask);
                        buttons &= ~mask;
                    }
                }
            }
            case WHEEL -> {
                move(data);
                device.wheel(data[4]);
            }
            case KEY -> {
                int key = awtKey(data[0] & 255);
                boolean down = data[1] == 1;
                if (keys.get(key) != down) {
                    if (down) {
                        device.pressKey(key);
                    } else {
                        device.releaseKey(key);
                    }
                    keys.set(key, down);
                }
            }
            case RELEASE_ALL -> release();
            default -> throw new IllegalArgumentException("Expected a desktop input frame");
        }
    }

    private void move(byte[] data) {
        device.move(toDesktop(ScreenJpeg.u16(data, 0), bounds.x, bounds.width),
                toDesktop(ScreenJpeg.u16(data, 2), bounds.y, bounds.height));
    }

    static int toDesktop(int normalized, int origin, int size) {
        return origin + (int) ((normalized * (long) (size - 1) + 32767) / 65535);
    }

    private static int awtKey(int code) {
        return switch (code) {
            case 0x0d -> KeyEvent.VK_ENTER;
            case 0x80 -> KeyEvent.VK_SHIFT;
            case 0x81 -> KeyEvent.VK_LEFT;
            case 0x82 -> KeyEvent.VK_UP;
            case 0x83 -> KeyEvent.VK_RIGHT;
            case 0x84 -> KeyEvent.VK_DOWN;
            default -> code; // ASCII letters, digits, space and backspace match the AWT constants.
        };
    }

    private void release() {
        if (buttons != 0) {
            device.releaseButton(buttons);
            buttons = 0;
        }
        for (int key = keys.nextSetBit(0); key >= 0; key = keys.nextSetBit(key + 1)) {
            device.releaseKey(key);
        }
        keys.clear();
    }

    @Override
    public synchronized void close() {
        closed = true;
        release();
    }

    record RobotDevice(Robot robot) implements Device {
        @Override public void move(int x, int y) { robot.mouseMove(x, y); }
        @Override public void pressButton(int mask) { robot.mousePress(mask); }
        @Override public void releaseButton(int mask) { robot.mouseRelease(mask); }
        @Override public void wheel(int steps) { robot.mouseWheel(steps); }
        @Override public void pressKey(int key) { robot.keyPress(key); }
        @Override public void releaseKey(int key) { robot.keyRelease(key); }
    }
}
