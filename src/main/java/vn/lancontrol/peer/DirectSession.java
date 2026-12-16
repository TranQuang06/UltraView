package vn.lancontrol.peer;

import java.io.EOFException;
import java.io.IOException;
import java.net.ProtocolException;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import vn.lancontrol.protocol.FrameCodec;
import vn.lancontrol.protocol.FrameCodec.Direction;
import vn.lancontrol.protocol.FrameCodec.Frame;
import vn.lancontrol.protocol.FrameCodec.Type;
import vn.lancontrol.rendezvous.RendezvousClient;

import static vn.lancontrol.protocol.FrameCodec.Direction.CONTROLLER_TO_SHARER;
import static vn.lancontrol.protocol.FrameCodec.Direction.SHARER_TO_CONTROLLER;

/** One authenticated, approved A-B connection. Call receive from one reader, not the UI thread. */
public final class DirectSession implements AutoCloseable {
    public enum Rejection { DECLINED, CONSENT_TIMEOUT, CAPTURE_UNAVAILABLE }

    public static final class JoinRejected extends IOException {
        private final Rejection reason;

        JoinRejected(Rejection reason) {
            super("Direct session rejected: " + reason);
            this.reason = reason;
        }

        public Rejection reason() {
            return reason;
        }
    }

    private final PeerTransport transport;
    private final boolean sharer;
    private final long frameTimeoutNanos;
    private final Object state = new Object();
    private final ScheduledFuture<?> watchdog;
    private boolean closed;
    private boolean timedOut;
    private boolean deadlineArmed;
    private long frameDeadline;
    private long lastSequence;
    private long pendingSequence;
    private boolean inputReady;

    DirectSession(PeerTransport transport, boolean sharer, Duration frameTimeout) {
        this.transport = transport;
        this.sharer = sharer;
        frameTimeoutNanos = frameTimeout.toNanos();
        synchronized (state) {
            if (!sharer) {
                armFrameDeadline();
            }
            long period = Math.min(TimeUnit.MILLISECONDS.toNanos(100), frameTimeoutNanos);
            watchdog = PeerDeadlines.TIMER.scheduleWithFixedDelay(this::expireFrame, period, period,
                    TimeUnit.NANOSECONDS);
        }
    }

    public static DirectSession connect(RendezvousClient.Peer target) throws IOException, GeneralSecurityException {
        return connect(target, PeerDeadlines.ACTIVE_FRAME);
    }

    static DirectSession connect(RendezvousClient.Peer target, Duration frameTimeout)
            throws IOException, GeneralSecurityException {
        var context = PeerIdentity.pinnedContext(target.fingerprint());
        var raw = new Socket();
        boolean accepted = false;
        try {
            raw.connect(target.endpoint(), PeerDeadlines.CONNECT_MILLIS);
            var transport = PeerTransport.establish(raw, context, true, PeerDeadlines.after(PeerDeadlines.STEP));
            PeerDeadlines.until(raw, PeerDeadlines.after(PeerDeadlines.STEP), () -> {
                write(transport, CONTROLLER_TO_SHARER, new Frame(Type.JOIN, target.ticket()));
                return null;
            });
            Frame reply = PeerDeadlines.until(raw, PeerDeadlines.after(PeerDeadlines.VIEWER_CONSENT),
                    () -> FrameCodec.read(transport.in(), SHARER_TO_CONTROLLER, type -> type == Type.JOIN_RESULT));
            if (reply == null) {
                throw new EOFException("Sharing peer closed before admitting the session");
            }
            switch (reply.payload()[0]) {
                case 1 -> throw new JoinRejected(Rejection.DECLINED);
                case 2 -> throw new JoinRejected(Rejection.CONSENT_TIMEOUT);
                case 3 -> throw new JoinRejected(Rejection.CAPTURE_UNAVAILABLE);
                default -> { /* Codec accepts only 0–3. */ }
            }
            var session = new DirectSession(transport, false, frameTimeout);
            accepted = true;
            return session;
        } finally {
            if (!accepted) {
                PeerDeadlines.close(raw);
            }
        }
    }

    public Frame receive() throws IOException {
        try {
            Frame frame = FrameCodec.read(transport.in(), direction(!sharer), type -> allows(type, !sharer));
            if (frame == null) {
                if (hasTimedOut()) {
                    throw frameTimeout();
                }
                close();
                return null;
            }
            transition(frame, !sharer);
            return frame;
        } catch (IOException failure) {
            throw endWith(failure);
        }
    }

    /** Call ACK only after presenting the matching SCREEN; all sends serialize on one writer. */
    public void send(Frame frame) throws IOException {
        synchronized (transport.out()) {
            try {
                transition(frame, sharer);
                write(transport, direction(sharer), frame);
            } catch (IOException failure) {
                throw endWith(failure);
            }
        }
    }

    public boolean isClosed() {
        synchronized (state) {
            return closed;
        }
    }

    @Override
    public void close() {
        stop(false);
    }

    static void write(PeerTransport transport, Direction direction, Frame frame) throws IOException {
        FrameCodec.write(transport.out(), direction, frame);
        transport.out().flush();
    }

    private static Direction direction(boolean screenFlow) {
        return screenFlow ? SHARER_TO_CONTROLLER : CONTROLLER_TO_SHARER;
    }

    private boolean allows(Type type, boolean screenFlow) {
        synchronized (state) {
            return !closed && allowsLocked(type, screenFlow);
        }
    }

    private boolean allowsLocked(Type type, boolean screenFlow) {
        if (screenFlow) {
            return type == Type.SCREEN && pendingSequence == 0;
        }
        return switch (type) {
            case FRAME_ACK -> pendingSequence != 0;
            case POINTER_MOVE, POINTER_BUTTON, WHEEL, KEY, RELEASE_ALL -> inputReady;
            default -> false;
        };
    }

    private void transition(Frame frame, boolean screenFlow) throws IOException {
        synchronized (state) {
            if (closed) {
                throw timedOut ? frameTimeout() : new SocketException("Direct session is closed");
            }
            if (deadlineArmed && PeerDeadlines.remaining(frameDeadline) <= 0) {
                throw frameTimeout();
            }
            if (!allowsLocked(frame.type(), screenFlow)) {
                throw new ProtocolException("Unexpected active session frame: " + frame.type());
            }
            if (frame.type() == Type.SCREEN) {
                long sequence = sequence(frame);
                if (sequence != lastSequence + 1) {
                    throw new ProtocolException("SCREEN is not the next sequence");
                }
                pendingSequence = lastSequence = sequence;
                if (sharer) {
                    armFrameDeadline();
                }
            } else if (frame.type() == Type.FRAME_ACK) {
                if (sequence(frame) != pendingSequence) {
                    throw new ProtocolException("ACK does not match the pending SCREEN");
                }
                pendingSequence = 0;
                inputReady = true;
                if (sharer) {
                    deadlineArmed = false;
                } else {
                    armFrameDeadline();
                }
            }
        }
    }

    private static long sequence(Frame frame) throws ProtocolException {
        byte[] bytes = frame.payload();
        if (bytes.length < 4) {
            throw new ProtocolException("Frame is missing its sequence");
        }
        return ((long) (bytes[0] & 255) << 24) | ((long) (bytes[1] & 255) << 16)
                | ((long) (bytes[2] & 255) << 8) | (bytes[3] & 255);
    }

    private void armFrameDeadline() {
        deadlineArmed = true;
        frameDeadline = System.nanoTime() + frameTimeoutNanos;
    }

    private void expireFrame() {
        stop(true);
    }

    private void stop(boolean onDeadline) {
        synchronized (state) {
            if (closed || (onDeadline && (!deadlineArmed || PeerDeadlines.remaining(frameDeadline) > 0))) {
                return;
            }
            closed = true;
            timedOut = onDeadline;
        }
        watchdog.cancel(false);
        transport.close();
    }

    private boolean hasTimedOut() {
        synchronized (state) {
            return timedOut;
        }
    }

    private IOException endWith(IOException failure) {
        close();
        return hasTimedOut() && !(failure instanceof SocketTimeoutException) ? frameTimeout() : failure;
    }

    private SocketTimeoutException frameTimeout() {
        return new SocketTimeoutException(sharer ? "Timed out waiting for SCREEN ACK" : "Timed out waiting for SCREEN presentation");
    }
}
