package vn.lancontrol.rendezvous;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.ProtocolException;
import java.nio.file.Path;
import java.rmi.NotBoundException;
import java.rmi.registry.LocateRegistry;
import java.security.GeneralSecurityException;

import static java.nio.charset.StandardCharsets.US_ASCII;

public final class RendezvousClient {
    public record Peer(InetSocketAddress endpoint, byte[] fingerprint, byte[] ticket) {}

    public static final class RequestFailed extends IOException {
        private final RendezvousRemote.Status status;

        private RequestFailed(RendezvousRemote.Status status) {
            super("Rendezvous rejected the request: " + status);
            this.status = status;
        }

        public RendezvousRemote.Status status() {
            return status;
        }
    }

    private final RendezvousRemote remote;

    public RendezvousClient(Inet4Address address, int port, Path truststore, char[] password)
            throws IOException, GeneralSecurityException {
        if (!RendezvousWire.isLan(address) || port < 1 || port > 65535) {
            throw new IllegalArgumentException("Expected a loopback or private IPv4 endpoint and nonzero port");
        }
        String ip = address.getHostAddress();
        var sockets = new RmiTlsSockets(ip, RendezvousTls.clientPin(truststore, password, address));
        try {
            var registry = LocateRegistry.getRegistry(ip, port, sockets);
            if (!(registry.lookup(RendezvousRemote.NAME) instanceof RendezvousRemote service)) {
                throw new ProtocolException("Unexpected RMI rendezvous service");
            }
            remote = service;
        } catch (NotBoundException absent) {
            throw new IOException("RMI rendezvous service is not registered", absent);
        }
    }

    public String register(Inet4Address listener, int port, byte[] fingerprint, byte[] ticket) throws IOException {
        if (!RendezvousWire.isLan(listener)) {
            throw new IllegalArgumentException("Listener must be a loopback or private IPv4 address");
        }
        var result = remote.register(port, fingerprint, ticket);
        requireOk(result.status());
        if (!RendezvousWire.validCode(result.code())) {
            throw new ProtocolException("Invalid rendezvous pairing code");
        }
        if (!listener.getHostAddress().equals(result.observedIp())) {
            throw new ProtocolException("Rendezvous observed a different IPv4 address than the listener");
        }
        return result.code();
    }

    public Peer lookup(String code) throws IOException {
        if (!RendezvousWire.validCode(code)) {
            throw new IllegalArgumentException("Expected an eight-digit pairing code");
        }
        var result = remote.lookup(code.getBytes(US_ASCII));
        requireOk(result.status());
        try {
            var endpoint = new InetSocketAddress(RendezvousWire.ipv4(result.ip()), result.port());
            if (result.port() == 0 || result.fingerprint().length != 32 || result.ticket().length != 16) {
                throw new ProtocolException("Invalid RMI rendezvous target");
            }
            return new Peer(endpoint, result.fingerprint(), result.ticket());
        } catch (IllegalArgumentException invalid) {
            throw new ProtocolException("Invalid RMI rendezvous endpoint");
        }
    }

    private static void requireOk(RendezvousRemote.Status status) throws RequestFailed {
        if (status != RendezvousRemote.Status.OK) {
            throw new RequestFailed(status);
        }
    }
}
