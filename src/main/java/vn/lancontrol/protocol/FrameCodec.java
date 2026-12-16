package vn.lancontrol.protocol;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ProtocolException;
import java.util.function.Predicate;

/** Binary framing only; the session owns ordering, consent and frame acknowledgments. */
public final class FrameCodec {
    private static final int MAGIC = 0x5253;
    private static final int VERSION = 1;
    private static final int MAX_SCREEN_PAYLOAD = 2 * 1024 * 1024;

    public enum Direction { CONTROLLER_TO_SHARER, SHARER_TO_CONTROLLER }

    public enum Type {
        JOIN(0x01, Direction.CONTROLLER_TO_SHARER, 16),
        JOIN_RESULT(0x02, Direction.SHARER_TO_CONTROLLER, 1),
        SCREEN(0x10, Direction.SHARER_TO_CONTROLLER, 9, MAX_SCREEN_PAYLOAD),
        FRAME_ACK(0x11, Direction.CONTROLLER_TO_SHARER, 4),
        POINTER_MOVE(0x20, Direction.CONTROLLER_TO_SHARER, 4),
        POINTER_BUTTON(0x21, Direction.CONTROLLER_TO_SHARER, 6),
        WHEEL(0x22, Direction.CONTROLLER_TO_SHARER, 5),
        KEY(0x23, Direction.CONTROLLER_TO_SHARER, 2),
        RELEASE_ALL(0x24, Direction.CONTROLLER_TO_SHARER, 0);

        private static final Type[] BY_ID = new Type[256];
        static {
            for (Type type : values()) {
                BY_ID[type.id] = type;
            }
        }

        private final int id;
        private final Direction direction;
        private final int minLength;
        private final int maxLength;

        Type(int id, Direction direction, int length) {
            this(id, direction, length, length);
        }

        Type(int id, Direction direction, int minLength, int maxLength) {
            this.id = id;
            this.direction = direction;
            this.minLength = minLength;
            this.maxLength = maxLength;
        }
    }

    /** The payload is owned by the caller; a writer must not see concurrent mutations. */
    public record Frame(Type type, byte[] payload) {}

    private FrameCodec() {}

    /**
     * Returns null only for EOF before the first header byte. Truncated frames throw.
     * The session supplies which types its current state accepts before any payload is read.
     */
    public static Frame read(DataInputStream in, Direction direction, Predicate<Type> allowed) throws IOException {
        int first = in.read();
        if (first == -1) {
            return null;
        }
        int magic = (first << 8) | in.readUnsignedByte();
        int version = in.readUnsignedByte();
        Type type = Type.BY_ID[in.readUnsignedByte()];
        int length = in.readInt();
        if (magic != MAGIC || version != VERSION || type == null) {
            throw new ProtocolException("Invalid frame magic, version or type");
        }
        checkHeader(type, direction, length);
        if (!allowed.test(type)) {
            throw new ProtocolException("Unexpected frame in current session state: " + type);
        }
        byte[] payload = new byte[length];
        in.readFully(payload);
        checkPayload(type, payload);
        return new Frame(type, payload);
    }

    /** Validates the frame before writing; the socket writer owns flushing and serialization. */
    public static void write(DataOutputStream out, Direction direction, Frame frame) throws IOException {
        Type type = frame.type();
        byte[] payload = frame.payload();
        checkHeader(type, direction, payload.length);
        checkPayload(type, payload);
        out.writeShort(MAGIC);
        out.writeByte(VERSION);
        out.writeByte(type.id);
        out.writeInt(payload.length);
        out.write(payload);
    }

    private static void checkHeader(Type type, Direction direction, int length) throws ProtocolException {
        if (type.direction != direction) {
            throw new ProtocolException("Unexpected frame direction: " + type);
        }
        if (length < type.minLength || length > type.maxLength) {
            throw new ProtocolException("Invalid payload length for " + type);
        }
    }

    private static void checkPayload(Type type, byte[] payload) throws ProtocolException {
        boolean valid = switch (type) {
            case JOIN_RESULT -> unsigned(payload[0]) <= 3;
            case SCREEN -> nonzeroSequence(payload)
                    && inRange(u16(payload, 4), 1, 1280) && inRange(u16(payload, 6), 1, 720);
            case FRAME_ACK -> nonzeroSequence(payload);
            case POINTER_BUTTON -> inRange(unsigned(payload[4]), 1, 2) && unsigned(payload[5]) <= 1;
            case WHEEL -> payload[4] != 0 && inRange(payload[4], -3, 3);
            case KEY -> allowedKey(unsigned(payload[0])) && unsigned(payload[1]) <= 1;
            case JOIN, POINTER_MOVE, RELEASE_ALL -> true;
        };
        if (!valid) {
            throw new ProtocolException("Invalid payload fields for " + type);
        }
    }

    private static boolean nonzeroSequence(byte[] payload) {
        return (payload[0] | payload[1] | payload[2] | payload[3]) != 0;
    }

    private static int u16(byte[] bytes, int offset) {
        return (unsigned(bytes[offset]) << 8) | unsigned(bytes[offset + 1]);
    }

    private static int unsigned(byte value) {
        return Byte.toUnsignedInt(value);
    }

    private static boolean allowedKey(int key) {
        return inRange(key, 'A', 'Z') || inRange(key, '0', '9') || inRange(key, 0x80, 0x84)
                || key == 0x20 || key == 0x08 || key == 0x0D;
    }

    private static boolean inRange(int value, int min, int max) {
        return value >= min && value <= max;
    }
}
