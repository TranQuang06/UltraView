package vn.lancontrol.peer;

import java.util.ArrayDeque;

import javafx.geometry.Bounds;
import javafx.scene.input.KeyCode;
import vn.lancontrol.protocol.FrameCodec.Frame;
import vn.lancontrol.protocol.FrameCodec.Type;

final class ViewerInput {
    private static final int CAPACITY = 64;
    private final ArrayDeque<Frame> frames = new ArrayDeque<>(CAPACITY);
    private boolean closed;

    record Position(int x, int y) {}

    synchronized boolean offer(Frame frame) {
        if (closed) {
            return false;
        }
        if (frame.type() == Type.POINTER_MOVE) {
            Frame last = frames.peekLast();
            if (last != null && last.type() == Type.POINTER_MOVE) {
                frames.removeLast();
            } else if (frames.size() == CAPACITY) {
                return true; // Motion alone can be dropped without leaving a key or button pressed.
            }
        }
        if (frames.size() == CAPACITY) {
            return false;
        }
        frames.addLast(frame);
        notifyAll();
        return true;
    }

    synchronized Frame take() throws InterruptedException {
        while (!closed && frames.isEmpty()) {
            wait();
        }
        return closed ? null : frames.removeFirst();
    }

    synchronized void close() {
        closed = true;
        frames.clear();
        notifyAll();
    }

    static Position position(Bounds image, double x, double y) {
        double width = image.getWidth(), height = image.getHeight();
        double relativeX = x - image.getMinX(), relativeY = y - image.getMinY();
        if (relativeX < 0 || relativeX >= width || relativeY < 0 || relativeY >= height) {
            return null;
        }
        return new Position(normalize(relativeX, width), normalize(relativeY, height));
    }

    private static int normalize(double position, double size) {
        return size <= 1 ? 0 : (int) Math.round(65535 * Math.min(1, position / (size - 1)));
    }

    static Frame move(Position p) {
        return new Frame(Type.POINTER_MOVE, pointer(p, 4));
    }

    static Frame button(Position p, int button, boolean down) {
        byte[] payload = pointer(p, 6);
        payload[4] = (byte) button;
        payload[5] = (byte) (down ? 1 : 0);
        return new Frame(Type.POINTER_BUTTON, payload);
    }

    static Frame wheel(Position p, int steps) {
        byte[] payload = pointer(p, 5);
        payload[4] = (byte) steps;
        return new Frame(Type.WHEEL, payload);
    }

    private static byte[] pointer(Position p, int length) {
        byte[] bytes = new byte[length];
        bytes[0] = (byte) (p.x() >>> 8);
        bytes[1] = (byte) p.x();
        bytes[2] = (byte) (p.y() >>> 8);
        bytes[3] = (byte) p.y();
        return bytes;
    }

    static int key(KeyCode code) {
        if (code.isLetterKey() && code.name().length() == 1 && code.name().charAt(0) <= 'Z') {
            return code.name().charAt(0);
        }
        return switch (code) {
            case DIGIT0 -> '0';
            case DIGIT1 -> '1';
            case DIGIT2 -> '2';
            case DIGIT3 -> '3';
            case DIGIT4 -> '4';
            case DIGIT5 -> '5';
            case DIGIT6 -> '6';
            case DIGIT7 -> '7';
            case DIGIT8 -> '8';
            case DIGIT9 -> '9';
            case SPACE -> 0x20;
            case BACK_SPACE -> 0x08;
            case ENTER -> 0x0d;
            case SHIFT -> 0x80;
            case LEFT -> 0x81;
            case UP -> 0x82;
            case RIGHT -> 0x83;
            case DOWN -> 0x84;
            default -> -1;
        };
    }
}
