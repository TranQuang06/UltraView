package vn.lancontrol.rendezvous;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;

public final class RendezvousMain {
    private RendezvousMain() {}

    public static void main(String[] args) throws Exception {
        String password = System.getenv("RENDEZVOUS_KEYSTORE_PASSWORD");
        if (args.length != 3 || password == null || password.isEmpty()) {
            System.err.println("Usage: RendezvousMain <bind IPv4> <port> <keystore.p12>");
            System.err.println("Set RENDEZVOUS_KEYSTORE_PASSWORD in the environment.");
            System.exit(2);
        }
        var bind = RendezvousWire.ipv4(args[0]);
        int port = RendezvousWire.port(args[1]);
        var address = new InetSocketAddress(bind, port);
        var credentials = password.toCharArray();
        RendezvousServer server;
        try {
            var tls = RendezvousTls.server(Path.of(args[2]), credentials, bind);
            var random = new SecureRandom();
            var directory = new PairingDirectory(System::nanoTime, () -> random.nextInt(PairingDirectory.CODE_SPACE));
            server = new RendezvousServer(address, tls, directory);
        } finally {
            Arrays.fill(credentials, '\0');
        }
        Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().unstarted(server::close));
        System.out.println("Rendezvous RMI/TLS listening on " + address + " as " + RendezvousRemote.NAME);
    }
}
