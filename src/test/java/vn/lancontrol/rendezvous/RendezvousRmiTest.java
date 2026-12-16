package vn.lancontrol.rendezvous;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.InvalidClassException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.security.KeyStore;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import javax.net.ssl.SSLHandshakeException;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.lancontrol.rendezvous.RendezvousRemote.Status.BAD_REQUEST;
import static vn.lancontrol.rendezvous.RendezvousRemote.Status.NOT_FOUND;
import static vn.lancontrol.rendezvous.RendezvousRemote.Status.RATE_LIMIT;

class RendezvousRmiTest {
    private static final java.net.Inet4Address LOCAL = RendezvousWire.ipv4("127.0.0.1");
    private static final String TEST_PASSWORD = "local-test-only";
    private static final byte[] FINGERPRINT = RendezvousWire.HEX.parseHex("a5".repeat(32));
    private static final byte[] TICKET = RendezvousWire.HEX.parseHex("17".repeat(16));
    @TempDir static Path temp;
    private static Path keys;
    private static Path trust;
    private static Path otherTrust;

    @BeforeAll
    static void certificates() throws Exception {
        keys = temp.resolve("server.p12");
        trust = temp.resolve("trust.p12");
        otherTrust = temp.resolve("other-trust.p12");
        createCertificate(keys, trust);
        createCertificate(temp.resolve("other.p12"), otherTrust);
    }

    @Test
    void roundTripPreservesLeadingZeroAndExpiresAtExactTtl() throws Exception {
        var now = new AtomicLong();
        int port = freePort();
        try (var server = start(port, now)) {
            var sharer = client(port);
            var viewer = client(port);
            String code = sharer.register(LOCAL, 9443, FINGERPRINT, TICKET);
            assertEquals("00000007", code);
            var target = viewer.lookup(code);
            assertEquals(new InetSocketAddress(LOCAL, 9443), target.endpoint());
            assertArrayEquals(FINGERPRINT, target.fingerprint());
            assertArrayEquals(TICKET, target.ticket());
            now.set(Duration.ofSeconds(120).toNanos() - 1);
            assertEquals(target.endpoint(), viewer.lookup(code).endpoint());
            now.incrementAndGet();
            assertEquals(NOT_FOUND, assertThrows(RendezvousClient.RequestFailed.class,
                    () -> viewer.lookup(code)).status());
        }
    }

    @Test
    void rejectsWrongCertificateAndMismatchedRegistrationAddress() throws Exception {
        int port = freePort();
        try (var server = start(port, new AtomicLong())) {
            var trusted = client(port);
            var wrongPin = assertThrows(RemoteException.class,
                    () -> new RendezvousClient(LOCAL, port, otherTrust, password()));
            assertTrue(hasCause(wrongPin, SSLHandshakeException.class), wrongPin::toString);
            assertThrows(java.net.ProtocolException.class, () -> trusted.register(RendezvousWire.ipv4("127.0.0.2"),
                    9443, FINGERPRINT, TICKET));
            assertThrows(java.security.KeyStoreException.class,
                    () -> RendezvousTls.server(keys, password(), RendezvousWire.ipv4("127.0.0.2")));
        }
    }

    @Test
    void enforcesBusinessStatusesOverRemoteCalls() throws Exception {
        var port = freePort();
        try (var server = start(port, new AtomicLong())) {
            var direct = remote(port);
            assertEquals(BAD_REQUEST, direct.register(0, FINGERPRINT, TICKET).status());
            assertEquals(BAD_REQUEST, direct.register(9443, new byte[31], TICKET).status());
            assertEquals(BAD_REQUEST, direct.lookup("0000000a".getBytes(US_ASCII)).status());
            for (int i = 0; i < 19; i++) {
                assertEquals(NOT_FOUND, direct.lookup("00000000".getBytes(US_ASCII)).status());
            }
            assertEquals(RATE_LIMIT, direct.lookup("00000000".getBytes(US_ASCII)).status());
        }
    }

    @Test
    void filtersOversizedArrayBeforeCallingService() throws Exception {
        var port = freePort();
        try (var server = start(port, new AtomicLong())) {
            var direct = remote(port);
            var failure = assertThrows(RemoteException.class, () -> direct.register(9443, new byte[33], TICKET));
            assertTrue(hasCause(failure, InvalidClassException.class), failure::toString);
            var client = client(port);
            String code = client.register(LOCAL, 9443, FINGERPRINT, TICKET);
            assertEquals(9443, client.lookup(code).endpoint().getPort());
        }
    }

    @Test
    void standaloneRegistryAndServiceAreReachableOnOnePort() throws Exception {
        int port = freePort();
        var classes = Path.of(RendezvousMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var command = new ProcessBuilder(jdkTool("java"), "-cp", classes.toString(), RendezvousMain.class.getName(),
                LOCAL.getHostAddress(), Integer.toString(port), keys.toString()).redirectErrorStream(true);
        command.environment().put("RENDEZVOUS_KEYSTORE_PASSWORD", TEST_PASSWORD);
        var process = command.start();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var output = new BufferedReader(new InputStreamReader(process.getInputStream()));
            try {
                String ready = executor.submit(output::readLine).get(8, TimeUnit.SECONDS);
                assertNotNull(ready);
                assertTrue(ready.contains(RendezvousRemote.NAME), ready);
                var client = client(port);
                String code = client.register(LOCAL, 9443, FINGERPRINT, TICKET);
                assertArrayEquals(TICKET, client.lookup(code).ticket());
            } finally {
                process.destroyForcibly();
                assertTrue(process.waitFor(5, TimeUnit.SECONDS), "RMI subprocess did not stop");
            }
        }
    }

    private static RendezvousClient client(int port) throws Exception {
        return new RendezvousClient(LOCAL, port, trust, password());
    }

    private static RendezvousRemote remote(int port) throws Exception {
        var sockets = new RmiTlsSockets(LOCAL.getHostAddress(), RendezvousTls.clientPin(trust, password(), LOCAL));
        var registry = LocateRegistry.getRegistry(LOCAL.getHostAddress(), port, sockets);
        return (RendezvousRemote) registry.lookup(RendezvousRemote.NAME);
    }

    private static RendezvousServer start(int port, AtomicLong now) throws Exception {
        var codes = new AtomicInteger(7);
        return new RendezvousServer(new InetSocketAddress(LOCAL, port), RendezvousTls.server(keys, password(), LOCAL),
                new PairingDirectory(now::get, codes::getAndIncrement));
    }

    private static int freePort() throws Exception {
        try (var socket = new ServerSocket(0, 1, LOCAL)) {
            return socket.getLocalPort();
        }
    }

    private static boolean hasCause(Throwable error, Class<? extends Throwable> type) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (type.isInstance(current)) {
                return true;
            }
        }
        return false;
    }

    private static void createCertificate(Path keys, Path trust) throws Exception {
        var keygen = new ProcessBuilder(jdkTool("keytool"), "-genkeypair", "-alias", "rendezvous",
                "-keyalg", "EC", "-groupname", "secp256r1", "-validity", "2", "-dname", "CN=Test Rendezvous",
                "-ext", "SAN=IP:127.0.0.1", "-keystore", keys.toString(), "-storetype", "PKCS12",
                "-storepass", TEST_PASSWORD).redirectErrorStream(true).start();
        if (!keygen.waitFor(8, TimeUnit.SECONDS)) {
            keygen.destroyForcibly();
            throw new IllegalStateException("keytool did not finish");
        }
        assertEquals(0, keygen.exitValue(), new String(keygen.getInputStream().readAllBytes()));
        var source = KeyStore.getInstance(keys.toFile(), password());
        var anchors = KeyStore.getInstance("PKCS12");
        anchors.load(null, password());
        anchors.setCertificateEntry("rendezvous", source.getCertificate("rendezvous"));
        try (var out = Files.newOutputStream(trust)) {
            anchors.store(out, password());
        }
    }

    private static String jdkTool(String name) {
        var bin = Path.of(System.getProperty("java.home"), "bin");
        var windows = bin.resolve(name + ".exe");
        return (Files.exists(windows) ? windows : bin.resolve(name)).toString();
    }

    private static char[] password() {
        return TEST_PASSWORD.toCharArray();
    }
}
