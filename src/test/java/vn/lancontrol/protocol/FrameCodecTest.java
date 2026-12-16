package vn.lancontrol.protocol;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.ProtocolException;
import java.util.HexFormat;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static vn.lancontrol.protocol.FrameCodec.Direction.CONTROLLER_TO_SHARER;
import static vn.lancontrol.protocol.FrameCodec.Direction.SHARER_TO_CONTROLLER;
import static vn.lancontrol.protocol.FrameCodec.Type.KEY;
import static vn.lancontrol.protocol.FrameCodec.Type.POINTER_BUTTON;
import static vn.lancontrol.protocol.FrameCodec.Type.RELEASE_ALL;

class FrameCodecTest {
    @Test
    void readsBackToBackFramesWhenPayloadReadsAreFragmented() throws IOException {
        byte[] wire = hex("5253012100000006ffff800002015253012400000000");
        var stream = new ByteArrayInputStream(wire) {
            @Override
            public synchronized int read(byte[] dest, int off, int len) {
                return super.read(dest, off, Math.min(len, 1));
            }
        };
        try (var in = new DataInputStream(stream)) {
            var first = Objects.requireNonNull(FrameCodec.read(in, CONTROLLER_TO_SHARER, type -> true));
            assertEquals(POINTER_BUTTON, first.type());
            assertArrayEquals(hex("ffff80000201"), first.payload());
            var second = Objects.requireNonNull(FrameCodec.read(in, CONTROLLER_TO_SHARER, type -> true));
            assertEquals(RELEASE_ALL, second.type());
            assertArrayEquals(new byte[0], second.payload());
            assertNull(FrameCodec.read(in, CONTROLLER_TO_SHARER, type -> true));
        }
    }

    @Test
    void writesTheSpecifiedBigEndianWireBytes() throws IOException {
        var wire = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(wire)) {
            FrameCodec.write(out, CONTROLLER_TO_SHARER, new FrameCodec.Frame(KEY, hex("4101")));
        }
        assertArrayEquals(hex("52530123000000024101"), wire.toByteArray());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "0053012300000002", // magic
            "5253022300000002", // version
            "525301ff00000002", // type
            "5253012300000002", // direction
            "5253011000200001", // 2 MiB + 1
            "52530110ffffffff", // unsigned 32-bit length too large
            "5253011000000008"  // screen payload too short
    })
    void rejectsBadHeadersWithoutReadingPayload(String header) {
        assertThrows(ProtocolException.class,
                () -> FrameCodec.read(input(header), SHARER_TO_CONTROLLER, type -> true));
    }

    @Test
    void rejectsScreenBeforeApprovalWithoutReadingPayload() {
        assertThrows(ProtocolException.class,
                () -> FrameCodec.read(input("5253011000000009"), SHARER_TO_CONTROLLER,
                        type -> type == FrameCodec.Type.JOIN_RESULT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"52", "52530123000000", "525301230000000241"})
    void rejectsTruncatedFramesRatherThanReportingCleanEof(String wire) {
        assertThrows(EOFException.class, () -> FrameCodec.read(input(wire), CONTROLLER_TO_SHARER, type -> true));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "525301110000000400000000", // ACK zero
            "5253012100000006000000000301", // unsupported button
            "52530122000000050000000000", // zero scroll
            "52530123000000021201", // unsupported key (Alt)
            "52530123000000024102" // invalid down flag
    })
    void rejectsPayloadFieldsOutsideTheirWireDomain(String wire) {
        assertThrows(ProtocolException.class,
                () -> FrameCodec.read(input(wire), CONTROLLER_TO_SHARER, type -> true));
    }

    @Test
    void writesNothingForInvalidOutgoingPayload() {
        var wire = new ByteArrayOutputStream();
        var out = new DataOutputStream(wire);
        assertThrows(ProtocolException.class,
                () -> FrameCodec.write(out, CONTROLLER_TO_SHARER, new FrameCodec.Frame(KEY, hex("4102"))));
        assertEquals(0, wire.size());
    }

    private static DataInputStream input(String wire) {
        return new DataInputStream(new ByteArrayInputStream(hex(wire)));
    }

    private static byte[] hex(String value) {
        return HexFormat.of().parseHex(value);
    }
}
