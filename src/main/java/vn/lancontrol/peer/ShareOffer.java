package vn.lancontrol.peer;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import vn.lancontrol.protocol.FrameCodec;
import vn.lancontrol.protocol.FrameCodec.Frame;
import vn.lancontrol.protocol.FrameCodec.Type;
import vn.lancontrol.rendezvous.RendezvousClient;

import static vn.lancontrol.peer.DirectSession.Rejection.CAPTURE_UNAVAILABLE;
import static vn.lancontrol.peer.DirectSession.Rejection.CONSENT_TIMEOUT;
import static vn.lancontrol.peer.DirectSession.Rejection.DECLINED;
import static vn.lancontrol.protocol.FrameCodec.Direction.CONTROLLER_TO_SHARER;
import static vn.lancontrol.protocol.FrameCodec.Direction.SHARER_TO_CONTROLLER;

/** Owns one published offer and, if admitted, its single sharing session. */
public final class ShareOffer implements AutoCloseable {
    private static final SecureRandom RANDOM = new SecureRandom();

    @FunctionalInterface
    public interface Consent {
        CompletableFuture<Boolean> request(Inet4Address viewer);
    }

    @FunctionalInterface
    public interface PrepareCapture {
        void prepare() throws IOException;
    }

    private final PeerIdentity identity;
    private final ServerSocket listener;
    private final String code;
    private final byte[] ticket;
    private final long expiresAt;
    private final Duration consentTimeout;
    private final Duration frameTimeout;
    private final ScheduledFuture<?> expiration;
    private boolean waiting;
    private boolean admitted;
    private boolean closed;
    private Socket candidate;
    private CompletableFuture<Boolean> prompt;
    private DirectSession active;

    private ShareOffer(PeerIdentity identity, ServerSocket listener, String code, byte[] ticket, long expiresAt,
                       Duration consentTimeout, Duration frameTimeout) {
        this.identity = identity;
        this.listener = listener;
        this.code = code;
        this.ticket = ticket;
        this.expiresAt = expiresAt;
        this.consentTimeout = consentTimeout;
        this.frameTimeout = frameTimeout;
        synchronized (this) {
            expiration = PeerDeadlines.TIMER.schedule(() -> stop(true), PeerDeadlines.remaining(expiresAt),
                    TimeUnit.NANOSECONDS);
        }
    }

    public static ShareOffer publish(RendezvousClient rendezvous, Inet4Address bind, int port, PeerIdentity identity)
            throws IOException {
        return publish(rendezvous, bind, port, identity, PeerDeadlines.OFFER, PeerDeadlines.CONSENT,
                PeerDeadlines.ACTIVE_FRAME);
    }

    static ShareOffer publish(RendezvousClient rendezvous, Inet4Address bind, int port, PeerIdentity identity,
                              Duration offerTimeout, Duration consentTimeout, Duration frameTimeout) throws IOException {
        var listener = new ServerSocket();
        boolean published = false;
        try {
            listener.bind(new InetSocketAddress(bind, port), 16);
            byte[] ticket = new byte[16];
            RANDOM.nextBytes(ticket);
            long expiresAt = PeerDeadlines.after(offerTimeout);
            String code = rendezvous.register(bind, listener.getLocalPort(), identity.fingerprint(), ticket);
            if (PeerDeadlines.remaining(expiresAt) <= 0) {
                throw new SocketTimeoutException("Share offer expired during registration");
            }
            var offer = new ShareOffer(identity, listener, code, ticket, expiresAt, consentTimeout, frameTimeout);
            published = true;
            return offer;
        } finally {
            if (!published) {
                PeerDeadlines.close(listener);
            }
        }
    }

    public String code() {
        return code;
    }

    public DirectSession await(Consent consent, PrepareCapture prepare) throws IOException, InterruptedException {
        synchronized (this) {
            if (waiting) {
                throw new IllegalStateException("A share offer can be awaited only once");
            }
            waiting = true;
        }
        boolean accepted = false;
        try {
            PeerTransport transport = acceptTicket();
            if (!waitForConsent(consent, (Inet4Address) transport.raw().getInetAddress(), transport)) {
                throw reject(transport, 1, DECLINED);
            }
            try {
                prepare.prepare();
            } catch (IOException unavailable) {
                var failure = reject(transport, 3, CAPTURE_UNAVAILABLE);
                failure.initCause(unavailable);
                throw failure;
            }
            sendResult(transport, 0);
            synchronized (this) {
                requireOpen();
                active = new DirectSession(transport, true, frameTimeout);
                accepted = true;
                return active;
            }
        } finally {
            if (!accepted) {
                close();
            }
        }
    }

    private PeerTransport acceptTicket() throws IOException {
        for (;;) {
            Socket raw;
            try {
                raw = listener.accept();
            } catch (SocketException closedListener) {
                if (PeerDeadlines.remaining(expiresAt) <= 0) {
                    throw new SocketTimeoutException("Share offer expired before JOIN");
                }
                throw closedListener;
            }
            PeerTransport transport = null;
            boolean selected = false;
            try {
                synchronized (this) {
                    requireOpen();
                    candidate = raw;
                }
                if (!(raw.getInetAddress() instanceof Inet4Address ip)
                        || !(ip.isLoopbackAddress() || ip.isSiteLocalAddress())) {
                    continue;
                }
                transport = PeerTransport.establish(raw, identity.serverContext(), false, candidateDeadline());
                var channel = transport;
                Frame join = PeerDeadlines.until(raw, candidateDeadline(), () -> FrameCodec.read(channel.in(),
                        CONTROLLER_TO_SHARER, type -> type == Type.JOIN));
                if (join == null || !MessageDigest.isEqual(ticket, join.payload())) {
                    continue;
                }
                synchronized (this) {
                    requireOpen();
                    if (PeerDeadlines.remaining(expiresAt) <= 0) {
                        throw new SocketTimeoutException("Share offer expired before JOIN");
                    }
                    admitted = selected = true;
                    expiration.cancel(false);
                }
                PeerDeadlines.close(listener);
                return transport;
            } catch (IOException failedCandidate) {
                synchronized (this) {
                    if (closed || selected) {
                        throw failedCandidate;
                    }
                }
            } finally {
                if (!selected) {
                    PeerDeadlines.close(transport == null ? raw : transport);
                    synchronized (this) {
                        candidate = null;
                    }
                }
            }
        }
    }

    private long candidateDeadline() {
        long stepDeadline = PeerDeadlines.after(PeerDeadlines.STEP);
        return stepDeadline - expiresAt > 0 ? expiresAt : stepDeadline;
    }

    private boolean waitForConsent(Consent consent, Inet4Address viewer, PeerTransport transport)
            throws IOException, InterruptedException {
        long deadline = PeerDeadlines.after(consentTimeout);
        var decision = consent.request(viewer);
        try {
            synchronized (this) {
                requireOpen();
                prompt = decision;
            }
            boolean approved = decision.get(Math.max(0, PeerDeadlines.remaining(deadline)), TimeUnit.NANOSECONDS);
            if (PeerDeadlines.remaining(deadline) <= 0) {
                throw reject(transport, 2, CONSENT_TIMEOUT);
            }
            return approved;
        } catch (TimeoutException timeout) {
            throw reject(transport, 2, CONSENT_TIMEOUT);
        } catch (CancellationException | ExecutionException canceled) {
            throw new IOException("Local consent was canceled", canceled);
        } finally {
            decision.cancel(false);
            synchronized (this) {
                prompt = null;
            }
        }
    }

    private static DirectSession.JoinRejected reject(PeerTransport transport, int code, DirectSession.Rejection reason)
            throws IOException {
        sendResult(transport, code);
        return new DirectSession.JoinRejected(reason);
    }

    private static void sendResult(PeerTransport transport, int code) throws IOException {
        PeerDeadlines.until(transport.raw(), PeerDeadlines.after(PeerDeadlines.STEP), () -> {
            DirectSession.write(transport, SHARER_TO_CONTROLLER, new Frame(Type.JOIN_RESULT, new byte[]{(byte) code}));
            return null;
        });
    }

    private void requireOpen() throws SocketException {
        if (closed) {
            throw new SocketException("Share offer is closed");
        }
    }

    @Override
    public void close() {
        stop(false);
    }

    private void stop(boolean onExpiry) {
        Socket raw;
        CompletableFuture<Boolean> decision;
        DirectSession session;
        synchronized (this) {
            if (closed || (onExpiry && admitted)) {
                return;
            }
            closed = true;
            raw = candidate;
            decision = prompt;
            session = active;
        }
        expiration.cancel(false);
        PeerDeadlines.close(listener);
        if (session != null) {
            session.close();
        } else if (raw != null) {
            PeerDeadlines.close(raw);
        }
        if (decision != null) {
            decision.cancel(false);
        }
    }
}
