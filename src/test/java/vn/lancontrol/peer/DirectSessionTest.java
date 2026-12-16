package vn.lancontrol.peer;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.ProtocolException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.Predicate;

import javax.imageio.ImageIO;
import javax.net.ssl.SSLHandshakeException;

import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import vn.lancontrol.protocol.FrameCodec;
import vn.lancontrol.protocol.FrameCodec.Frame;
import vn.lancontrol.protocol.FrameCodec.Type;
import vn.lancontrol.rendezvous.RendezvousClient;
import vn.lancontrol.rendezvous.RendezvousMain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.lancontrol.protocol.FrameCodec.Direction.CONTROLLER_TO_SHARER;
import static vn.lancontrol.protocol.FrameCodec.Direction.SHARER_TO_CONTROLLER;

class DirectSessionTest {
    private static final Duration TEST_WAIT = Duration.ofSeconds(6);
    private static final String PASSWORD = "local-test-only";
    @TempDir static Path temp;
    private static Inet4Address local;
    private static Path serverKeys;
    private static Path trust;
    private static PeerIdentity hostIdentity;
    private static byte[] jpeg;

    @Test
    @EnabledIfSystemProperty(named = "lancontrol.fxSmoke", matches = "true")
    void javaFxShowsLiveCaptureOnlyAfterConsentAndStopsOnRequest() throws Exception {
        var toolkit = new CompletableFuture<Void>();
        Platform.startup(() -> {
            Platform.setImplicitExit(false);
            toolkit.complete(null);
        });
        try {
            await(toolkit);
            try (var rendezvous = new RendezvousProcess()) {
                Map<String, String> firstConfig;
                Map<String, String> secondConfig;
                try (var first = new ServerSocket(0, 1, local); var second = new ServerSocket(0, 1, local)) {
                    firstConfig = viewerConfig(rendezvous.port, first.getLocalPort(), "5");
                    secondConfig = viewerConfig(rendezvous.port, second.getLocalPort(),
                            System.getProperty("lancontrol.fxReverseFps", "5"));
                }
                var sharer = new PeerApp();
                var viewer = new PeerApp();
                var stages = fx(() -> {
                    var a = new Stage();
                    var b = new Stage();
                    sharer.start(a, firstConfig);
                    viewer.start(b, secondConfig);
                    return java.util.List.of(a, b);
                });
                Stage a = stages.getFirst(), b = stages.getLast();
                try {
                    openFromUi(a, b);
                    Image first = waitForFx(() -> image(b), value -> value != null);
                    assertTrue(first.getWidth() > 0 && first.getWidth() <= 1280);
                    double width = fx(b::getWidth);
                    fx(() -> { b.setWidth(710); return null; });
                    waitForFx(b::getWidth, value -> value < width);
                    waitForFx(() -> image(b), value -> value != null && value != first);
                    String forward = waitForFx(() -> stats(b), value -> value.contains("KiB/ảnh"));
                    System.out.println("Windows loopback A->B: " + forward);
                    String screenshot = System.getProperty("lancontrol.fxScreenshot");
                    if (screenshot != null) {
                        var bar = fx(() -> SwingFXUtils.fromFXImage(b.getScene().lookup(".bar").snapshot(null, null), null));
                        ImageIO.write(bar, "png", Path.of(screenshot).toFile());
                    }
                    fx(() -> { control(a, "Dừng chia sẻ").fire(); return null; });
                    waitForFx(() -> b.getScene().lookup(".text-field"), value -> value != null);
                    String reverseCode = openFromUi(b, a);
                    waitForFx(() -> image(a), value -> value != null);
                    rendezvous.close();
                    assertThrows(IOException.class, () -> rendezvous.client.lookup(reverseCode));
                    Image afterShutdown = fx(() -> image(a));
                    waitForFx(() -> image(a), value -> value != null && value != afterShutdown);
                    String reverse = waitForFx(() -> stats(a), value -> value.contains("KiB/ảnh"));
                    System.out.println("Windows loopback B->A after RMI stops (target "
                            + secondConfig.get("target-fps") + " FPS): " + reverse);
                    fx(() -> { control(a, "Ngắt kết nối").fire(); return null; });
                    waitForFx(() -> b.getScene().lookup(".text-field"), value -> value != null);
                } finally {
                    fx(() -> {
                        sharer.stop();
                        viewer.stop();
                        stages.forEach(Stage::hide);
                        return null;
                    });
                }
            }
        } finally {
            Platform.exit();
        }
    }

    private static Map<String, String> viewerConfig(int serverPort, int sharePort, String fps) {
        return Map.of("server-port", Integer.toString(serverPort), "share-port", Integer.toString(sharePort),
                "truststore", trust.toString(), "keystore", temp.resolve("peer.p12").toString(),
                "target-fps", fps);
    }

    private static String openFromUi(Stage host, Stage viewer) throws Exception {
        fx(() -> { control(host, "Chia sẻ màn hình").fire(); return null; });
        String code = waitForFx(() -> {
            var label = (Label) host.getScene().lookup(".code");
            return label == null ? null : label.getText();
        }, value -> value != null);
        fx(() -> {
            ((TextField) viewer.getScene().lookup(".text-field")).setText(code);
            control(viewer, "Kết nối").fire();
            return null;
        });
        waitForFx(() -> control(host, "Chấp nhận"), value -> value != null);
        assertEquals(null, fx(() -> viewer.getScene().lookup(".viewport")));
        fx(() -> { control(host, "Chấp nhận").fire(); return null; });
        return code;
    }

    private static String stats(Stage stage) {
        var label = (Label) stage.getScene().lookup(".stream-metrics");
        return label == null ? "" : label.getText();
    }

    private static Image image(Stage stage) {
        var pane = (ViewerSurface) stage.getScene().lookup(".viewport");
        return pane == null ? null : ((ImageView) pane.getChildren().getFirst()).getImage();
    }

    private static Button control(Stage stage, String label) {
        return stage.getScene().getRoot().lookupAll(".button").stream().map(Button.class::cast)
                .filter(button -> label.equals(button.getText())).findFirst().orElse(null);
    }

    private static <T> T waitForFx(Callable<T> read, Predicate<T> ready) throws Exception {
        long deadline = System.nanoTime() + TEST_WAIT.toNanos();
        do {
            T value = fx(read);
            if (ready.test(value)) {
                return value;
            }
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Timed out waiting for the expected JavaFX state");
    }

    private static <T> T fx(Callable<T> action) throws Exception {
        var task = new java.util.concurrent.FutureTask<>(action);
        Platform.runLater(task);
        return await(task);
    }

    @BeforeAll
    static void setup() throws Exception {
        local = (Inet4Address) InetAddress.getByName("127.0.0.1");
        serverKeys = temp.resolve("rendezvous.p12");
        trust = temp.resolve("trust.p12");
        Path peerKeys = temp.resolve("peer.p12");
        keygen(serverKeys, true);
        keygen(peerKeys, false);
        var anchors = KeyStore.getInstance("PKCS12");
        anchors.load(null, password());
        anchors.setCertificateEntry("rendezvous", KeyStore.getInstance(serverKeys.toFile(), password())
                .getCertificate("test"));
        try (var out = Files.newOutputStream(trust)) {
            anchors.store(out, password());
        }
        hostIdentity = PeerIdentity.load(peerKeys, password());
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB), "jpeg", bytes);
        jpeg = bytes.toByteArray();
    }

    @Test
    void approvalGatesSessionAndMediaContinuesAfterRendezvousStops() throws Exception {
        var visiblePrompt = new CompletableFuture<Inet4Address>();
        var decision = new CompletableFuture<Boolean>();
        var prepares = new AtomicInteger();
        try (var rendezvous = new RendezvousProcess(); var threads = Executors.newVirtualThreadPerTaskExecutor();
             var offer = rendezvous.publish()) {
            var host = threads.submit(() -> offer.await(ip -> {
                visiblePrompt.complete(ip);
                return decision;
            }, prepares::incrementAndGet));
            var target = rendezvous.client.lookup(offer.code());
            var viewer = threads.submit(() -> DirectSession.connect(target));
            try {
                assertEquals(local, await(visiblePrompt));
                assertFalse(viewer.isDone(), "A JOIN must not activate before local consent");
                assertEquals(0, prepares.get());
                decision.complete(true);
                try (var a = await(host); var b = await(viewer)) {
                    assertEquals(1, prepares.get());
                    rendezvous.close();
                    assertThrows(IOException.class, () -> rendezvous.client.lookup(offer.code()));
                    a.send(screen(1));
                    assertArrayEquals(screen(1).payload(), b.receive().payload());
                    b.send(ack(1));
                    assertEquals(Type.FRAME_ACK, a.receive().type());
                    b.send(key());
                    assertEquals(Type.KEY, a.receive().type());
                    a.send(screen(2));
                    assertArrayEquals(screen(2).payload(), b.receive().payload());
                    offer.close();
                    assertTrue(a.isClosed());
                }
            } finally {
                offer.close();
            }
        }
    }

    @Test
    void wrongPinAndTicketDoNotShowPromptOrConsumeOffer() throws Exception {
        var prompts = new AtomicInteger();
        try (var rendezvous = new RendezvousProcess(); var threads = Executors.newVirtualThreadPerTaskExecutor();
             var offer = rendezvous.publish()) {
            var host = threads.submit(() -> offer.await(ip -> {
                prompts.incrementAndGet();
                return CompletableFuture.completedFuture(true);
            }, () -> {}));
            var target = rendezvous.client.lookup(offer.code());
            byte[] pin = target.fingerprint().clone();
            pin[0] ^= 1;
            byte[] ticket = target.ticket().clone();
            ticket[0] ^= 1;
            assertThrows(SSLHandshakeException.class, () -> DirectSession.connect(
                    new RendezvousClient.Peer(target.endpoint(), pin, target.ticket())));
            assertThrows(IOException.class, () -> DirectSession.connect(
                    new RendezvousClient.Peer(target.endpoint(), target.fingerprint(), ticket)));
            assertEquals(0, prompts.get());
            try (var b = DirectSession.connect(target); var a = await(host)) {
                assertEquals(1, prompts.get());
                assertThrows(IOException.class, () -> DirectSession.connect(target));
            }
        }
    }

    @Test
    void declineAndConsentTimeoutDoNotPrepareCapture() throws Exception {
        var prepares = new AtomicInteger();
        try (var rendezvous = new RendezvousProcess(); var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            try (var offer = rendezvous.publish()) {
                var target = rendezvous.client.lookup(offer.code());
                var host = threads.submit(() -> offer.await(ip -> CompletableFuture.completedFuture(false),
                        prepares::incrementAndGet));
                assertEquals(DirectSession.Rejection.DECLINED, assertThrows(DirectSession.JoinRejected.class,
                        () -> DirectSession.connect(target)).reason());
                assertEquals(DirectSession.Rejection.DECLINED, rejected(host));
            }
            try (var offer = rendezvous.publish(Duration.ofSeconds(120), Duration.ofMillis(180), TEST_WAIT)) {
                var target = rendezvous.client.lookup(offer.code());
                var never = new CompletableFuture<Boolean>();
                var host = threads.submit(() -> offer.await(ip -> never, prepares::incrementAndGet));
                assertEquals(DirectSession.Rejection.CONSENT_TIMEOUT, assertThrows(DirectSession.JoinRejected.class,
                        () -> DirectSession.connect(target)).reason());
                assertEquals(DirectSession.Rejection.CONSENT_TIMEOUT, rejected(host));
                assertTrue(never.isCancelled());
            }
            assertEquals(0, prepares.get());
        }
    }

    @Test
    void captureInitializationFailureIsReportedAndEndsOffer() throws Exception {
        try (var rendezvous = new RendezvousProcess(); var threads = Executors.newVirtualThreadPerTaskExecutor();
             var offer = rendezvous.publish()) {
            var target = rendezvous.client.lookup(offer.code());
            var host = threads.submit(() -> offer.await(ip -> CompletableFuture.completedFuture(true), () -> {
                throw new IOException("Capture unavailable");
            }));
            assertEquals(DirectSession.Rejection.CAPTURE_UNAVAILABLE, assertThrows(DirectSession.JoinRejected.class,
                    () -> DirectSession.connect(target)).reason());
            assertEquals(DirectSession.Rejection.CAPTURE_UNAVAILABLE, rejected(host));
        }
    }

    @Test
    void cancelWhileConsentIsPendingUnblocksBothSidesWithoutPreparingCapture() throws Exception {
        var requested = new CompletableFuture<Inet4Address>();
        var decision = new CompletableFuture<Boolean>();
        var prepares = new AtomicInteger();
        try (var rendezvous = new RendezvousProcess(); var threads = Executors.newVirtualThreadPerTaskExecutor();
             var offer = rendezvous.publish()) {
            var target = rendezvous.client.lookup(offer.code());
            var host = threads.submit(() -> offer.await(ip -> {
                requested.complete(ip);
                return decision;
            }, prepares::incrementAndGet));
            var viewer = threads.submit(() -> DirectSession.connect(target));
            await(requested);
            offer.close();
            assertInstanceOf(IOException.class, assertThrows(ExecutionException.class, () -> await(viewer)).getCause());
            assertInstanceOf(IOException.class, assertThrows(ExecutionException.class, () -> await(host)).getCause());
            assertTrue(decision.isCancelled());
            assertEquals(0, prepares.get());
        }
    }

    @Test
    void unclaimedOfferExpiresAndClosesListener() throws Exception {
        try (var rendezvous = new RendezvousProcess();
             var offer = rendezvous.publish(Duration.ofSeconds(1), TEST_WAIT, TEST_WAIT)) {
            var target = rendezvous.client.lookup(offer.code());
            assertThrows(SocketTimeoutException.class,
                    () -> offer.await(ip -> { throw new AssertionError("no JOIN was sent"); }, () -> {}));
            assertThrows(IOException.class, () -> DirectSession.connect(target));
        }
    }

    @Test
    void hostRejectsInputBeforeAckAndRejectsWrongAckSequence() throws Exception {
        try (var rendezvous = new RendezvousProcess(); var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Frame unexpected : new Frame[]{key(), ack(2)}) {
                try (var offer = rendezvous.publish()) {
                    var target = rendezvous.client.lookup(offer.code());
                    var host = threads.submit(() -> approve(offer));
                    try (var transport = wireJoin(target); var a = await(host)) {
                        a.send(screen(1));
                        assertEquals(Type.SCREEN, FrameCodec.read(transport.in(), SHARER_TO_CONTROLLER,
                                type -> type == Type.SCREEN).type());
                        DirectSession.write(transport, CONTROLLER_TO_SHARER, unexpected);
                        assertThrows(ProtocolException.class, a::receive);
                        assertTrue(a.isClosed());
                    }
                }
            }
        }
    }

    @Test
    void frameWatchdogBreaksWriteWhenReceiverStopsDrainingTcp() throws Exception {
        try (var threads = Executors.newVirtualThreadPerTaskExecutor();
             var listener = new ServerSocket(0, 1, local); var viewerRaw = new Socket()) {
            viewerRaw.setReceiveBufferSize(1024);
            viewerRaw.connect(new java.net.InetSocketAddress(local, listener.getLocalPort()));
            try (var sharerRaw = listener.accept()) {
                sharerRaw.setSendBufferSize(1024);
                var host = threads.submit(() -> PeerTransport.establish(sharerRaw, hostIdentity.serverContext(),
                        false, PeerDeadlines.after(TEST_WAIT)));
                try (var viewer = PeerTransport.establish(viewerRaw, PeerIdentity.pinnedContext(hostIdentity.fingerprint()),
                             true, PeerDeadlines.after(TEST_WAIT));
                     var a = new DirectSession(await(host), true, Duration.ofMillis(600))) {
                    var screen = ByteBuffer.allocate(2 * 1024 * 1024);
                    screen.putInt(1).putShort((short) 1).putShort((short) 1).put(jpeg);
                    var entered = new CountDownLatch(1);
                    var writer = threads.submit(() -> {
                        entered.countDown();
                        a.send(new Frame(Type.SCREEN, screen.array()));
                        return null;
                    });
                    assertTrue(entered.await(5, TimeUnit.SECONDS));
                    assertThrows(TimeoutException.class, () -> writer.get(100, TimeUnit.MILLISECONDS));
                    assertInstanceOf(SocketTimeoutException.class,
                            assertThrows(ExecutionException.class, () -> await(writer)).getCause());
                    assertTrue(a.isClosed());
                }
            }
        }
    }

    @Test
    void frameWatchdogsCloseBlockedReadersOnBothSides() throws Exception {
        try (var rendezvous = new RendezvousProcess(); var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            try (var offer = rendezvous.publish(Duration.ofSeconds(120), TEST_WAIT, Duration.ofMillis(220))) {
                var host = threads.submit(() -> approve(offer));
                try (var b = DirectSession.connect(rendezvous.client.lookup(offer.code())); var a = await(host)) {
                    a.send(screen(1));
                    assertEquals(Type.SCREEN, b.receive().type());
                    assertThrows(SocketTimeoutException.class, a::receive);
                    assertTrue(a.isClosed());
                }
            }
            try (var offer = rendezvous.publish()) {
                var host = threads.submit(() -> approve(offer));
                try (var b = DirectSession.connect(rendezvous.client.lookup(offer.code()), Duration.ofMillis(220));
                     var a = await(host)) {
                    assertThrows(SocketTimeoutException.class, b::receive);
                    assertTrue(b.isClosed());
                }
            }
        }
    }

    private static DirectSession approve(ShareOffer offer) throws Exception {
        return offer.await(ip -> CompletableFuture.completedFuture(true), () -> {});
    }

    private static PeerTransport wireJoin(RendezvousClient.Peer target) throws Exception {
        var raw = new Socket();
        boolean joined = false;
        try {
            raw.connect(target.endpoint(), PeerDeadlines.CONNECT_MILLIS);
            raw.setSoTimeout((int) TEST_WAIT.toMillis());
            var transport = PeerTransport.establish(raw, PeerIdentity.pinnedContext(target.fingerprint()), true,
                    PeerDeadlines.after(TEST_WAIT));
            DirectSession.write(transport, CONTROLLER_TO_SHARER, new Frame(Type.JOIN, target.ticket()));
            assertArrayEquals(new byte[]{0}, FrameCodec.read(transport.in(), SHARER_TO_CONTROLLER,
                    type -> type == Type.JOIN_RESULT).payload());
            joined = true;
            return transport;
        } finally {
            if (!joined) {
                raw.close();
            }
        }
    }

    private static Frame screen(int sequence) {
        var bytes = ByteBuffer.allocate(8 + jpeg.length);
        return new Frame(Type.SCREEN, bytes.putInt(sequence).putShort((short) 1).putShort((short) 1).put(jpeg).array());
    }

    private static Frame ack(int sequence) {
        return new Frame(Type.FRAME_ACK, ByteBuffer.allocate(4).putInt(sequence).array());
    }

    private static Frame key() {
        return new Frame(Type.KEY, new byte[]{'A', 1});
    }

    private static DirectSession.Rejection rejected(Future<DirectSession> host) {
        var error = assertThrows(ExecutionException.class, () -> await(host));
        return assertInstanceOf(DirectSession.JoinRejected.class, error.getCause()).reason();
    }

    private static <T> T await(Future<T> future) throws Exception {
        return future.get(TEST_WAIT.toMillis(), TimeUnit.MILLISECONDS);
    }

    private static void keygen(Path path, boolean san) throws Exception {
        var args = new java.util.ArrayList<>(java.util.List.of(jdkTool("keytool"), "-genkeypair", "-alias", "test",
                "-keyalg", "EC", "-groupname", "secp256r1", "-validity", "2", "-dname", "CN=Session Test",
                "-storetype", "PKCS12", "-keystore", path.toString(), "-storepass", PASSWORD));
        if (san) {
            args.addAll(java.util.List.of("-ext", "SAN=IP:127.0.0.1"));
        }
        var process = new ProcessBuilder(args).redirectErrorStream(true).start();
        if (!process.waitFor(8, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IOException("keytool timed out");
        }
        assertEquals(0, process.exitValue(), new String(process.getInputStream().readAllBytes()));
    }

    private static String jdkTool(String name) {
        Path bin = Path.of(System.getProperty("java.home"), "bin");
        Path windows = bin.resolve(name + ".exe");
        return (Files.exists(windows) ? windows : bin.resolve(name)).toString();
    }

    private static char[] password() {
        return PASSWORD.toCharArray();
    }

    private static final class RendezvousProcess implements AutoCloseable {
        private final Process process;
        private final RendezvousClient client;
        private final int port;

        RendezvousProcess() throws Exception {
            try (var socket = new ServerSocket(0, 1, local)) {
                port = socket.getLocalPort();
            }
            var classes = Path.of(RendezvousMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            var command = new ProcessBuilder(jdkTool("java"), "-cp", classes.toString(), RendezvousMain.class.getName(),
                    local.getHostAddress(), Integer.toString(port), serverKeys.toString()).redirectErrorStream(true);
            command.environment().put("RENDEZVOUS_KEYSTORE_PASSWORD", PASSWORD);
            process = command.start();
            try (var reader = Executors.newVirtualThreadPerTaskExecutor()) {
                try {
                    var output = new BufferedReader(new InputStreamReader(process.getInputStream()));
                    String ready = await(reader.submit(output::readLine));
                    assertTrue(ready != null && ready.contains("Rendezvous RMI/TLS listening"), () -> String.valueOf(ready));
                    client = new RendezvousClient(local, port, trust, password());
                } catch (Exception | AssertionError failure) {
                    close();
                    throw failure;
                }
            }
        }

        ShareOffer publish() throws IOException {
            return ShareOffer.publish(client, local, 0, hostIdentity);
        }

        ShareOffer publish(Duration valid, Duration consent, Duration frame) throws IOException {
            return ShareOffer.publish(client, local, 0, hostIdentity, valid, consent, frame);
        }

        @Override
        public void close() throws InterruptedException {
            process.destroyForcibly();
            assertTrue(process.waitFor(5, TimeUnit.SECONDS), "RMI process did not stop");
        }
    }
}
