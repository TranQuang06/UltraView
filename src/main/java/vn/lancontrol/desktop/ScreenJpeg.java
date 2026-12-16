package vn.lancontrol.desktop;

import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ProtocolException;
import java.nio.ByteBuffer;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import vn.lancontrol.protocol.FrameCodec.Frame;
import vn.lancontrol.protocol.FrameCodec.Type;

public final class ScreenJpeg {
    private static final int MAX_WIDTH = 1280;
    private static final int MAX_HEIGHT = 720;
    private static final int MAX_PAYLOAD = 2 * 1024 * 1024;
    private static final int HEADER = 8;

    private ScreenJpeg() {}

    public static Frame encode(long sequence, BufferedImage capture) throws IOException {
        if (sequence < 1 || sequence > 0xffff_ffffL) {
            throw new ProtocolException("Invalid SCREEN sequence");
        }
        var image = fit(capture);
        var payload = new ByteArrayOutputStream();
        var header = new DataOutputStream(payload);
        header.writeInt((int) sequence);
        header.writeShort(image.getWidth());
        header.writeShort(image.getHeight());
        var writer = ImageIO.getImageWritersByFormatName("JPEG").next();
        try (var output = new MemoryCacheImageOutputStream(payload)) {
            writer.setOutput(output);
            var params = writer.getDefaultWriteParam();
            params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            params.setCompressionQuality(0.65f);
            writer.write(null, new IIOImage(image, null, null), params);
        } finally {
            writer.dispose();
        }
        if (payload.size() > MAX_PAYLOAD) {
            throw new ProtocolException("JPEG exceeds the SCREEN payload limit");
        }
        return new Frame(Type.SCREEN, payload.toByteArray());
    }

    public static BufferedImage decode(Frame frame) throws IOException {
        byte[] bytes = frame.payload();
        int width = u16(bytes, 4), height = u16(bytes, 6);
        if (width < 1 || width > MAX_WIDTH || height < 1 || height > MAX_HEIGHT) {
            throw new ProtocolException("Invalid SCREEN dimensions");
        }
        var reader = ImageIO.getImageReadersByFormatName("JPEG").next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes, HEADER, bytes.length - HEADER))) {
            reader.setInput(input, true, true);
            if (reader.getWidth(0) != width || reader.getHeight(0) != height) {
                throw new ProtocolException("JPEG dimensions do not match the SCREEN header");
            }
            return reader.read(0);
        } finally {
            reader.dispose();
        }
    }

    public static int jpegBytes(Frame screen) {
        return screen.payload().length - HEADER;
    }

    public static Frame acknowledgment(Frame screen) {
        byte[] bytes = screen.payload();
        return new Frame(Type.FRAME_ACK, new byte[]{bytes[0], bytes[1], bytes[2], bytes[3]});
    }

    public static int u16(byte[] bytes, int offset) {
        return ((bytes[offset] & 255) << 8) | (bytes[offset + 1] & 255);
    }

    private static BufferedImage fit(BufferedImage input) {
        double scale = Math.min(1, Math.min((double) MAX_WIDTH / input.getWidth(),
                (double) MAX_HEIGHT / input.getHeight()));
        if (scale == 1 && input.getType() == BufferedImage.TYPE_INT_RGB) {
            return input;
        }
        int width = Math.max(1, (int) Math.round(input.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(input.getHeight() * scale));
        var output = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var painter = output.createGraphics();
        try {
            painter.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            painter.drawImage(input, 0, 0, width, height, null);
        } finally {
            painter.dispose();
        }
        return output;
    }
}
