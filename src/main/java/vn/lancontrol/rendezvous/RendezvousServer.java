package vn.lancontrol.rendezvous;

import java.io.IOException;
import java.io.ObjectInputFilter;
import java.net.InetSocketAddress;
import java.rmi.NoSuchObjectException;
import java.rmi.Remote;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.RMIServerSocketFactory;
import java.rmi.server.RemoteServer;
import java.rmi.server.ServerNotActiveException;
import java.rmi.server.UnicastRemoteObject;

import javax.net.ssl.SSLServerSocket;

import static java.io.ObjectInputFilter.Status.ALLOWED;
import static java.io.ObjectInputFilter.Status.REJECTED;
import static java.io.ObjectInputFilter.Status.UNDECIDED;
import static java.nio.charset.StandardCharsets.US_ASCII;

final class RendezvousServer implements AutoCloseable {
    private final Service service;
    private final Registry registry;

    RendezvousServer(InetSocketAddress bind, RendezvousTls.ServerIdentity identity, PairingDirectory directory)
            throws RemoteException {
        String ip = bind.getAddress().getHostAddress();
        System.setProperty("java.rmi.server.hostname", ip);
        System.setProperty("sun.rmi.transport.tcp.readTimeout", "5000");
        var clients = new RmiTlsSockets(ip, identity.fingerprint());
        RMIServerSocketFactory serverSockets = port -> {
            var socket = (SSLServerSocket) identity.context().getServerSocketFactory().createServerSocket();
            try {
                socket.setEnabledProtocols(new String[]{"TLSv1.3"});
                socket.bind(new InetSocketAddress(bind.getAddress(), port));
                return socket;
            } catch (IOException failure) {
                socket.close();
                throw failure;
            }
        };
        service = new Service(directory);
        registry = LocateRegistry.createRegistry(bind.getPort(), clients, serverSockets);
        try {
            var stub = UnicastRemoteObject.exportObject(service, bind.getPort(), clients, serverSockets,
                    RendezvousServer::filter);
            registry.rebind(RendezvousRemote.NAME, stub);
        } catch (RemoteException failure) {
            close();
            throw failure;
        }
    }

    @Override
    public void close() {
        unexport(service);
        unexport(registry);
    }

    private static void unexport(Remote object) {
        try {
            UnicastRemoteObject.unexportObject(object, true);
        } catch (NoSuchObjectException alreadyClosed) {
            // Startup can fail before exporting the service; close remains idempotent.
        }
    }

    private static ObjectInputFilter.Status filter(ObjectInputFilter.FilterInfo info) {
        if (info.depth() > 2 || info.references() > 8 || info.streamBytes() > 256 || info.arrayLength() > 32) {
            return REJECTED;
        }
        Class<?> type = info.serialClass();
        return type == null ? UNDECIDED : type == byte[].class ? ALLOWED : REJECTED;
    }

    private record Service(PairingDirectory directory) implements RendezvousRemote {
        @Override
        public Registration register(int port, byte[] fingerprint, byte[] ticket) throws RemoteException {
            var source = source();
            if (source == null) {
                return new Registration(Status.BAD_REQUEST, null, null);
            }
            if (!directory.admit(source, PairingDirectory.Operation.REGISTER)) {
                return new Registration(Status.RATE_LIMIT, null, null);
            }
            if (port < 1 || port > 65535 || fingerprint == null || fingerprint.length != 32
                    || ticket == null || ticket.length != 16) {
                return new Registration(Status.BAD_REQUEST, null, null);
            }
            var target = new PairingDirectory.Target(source, port, RendezvousWire.HEX.formatHex(fingerprint),
                    RendezvousWire.HEX.formatHex(ticket));
            String code = directory.register(target);
            return code == null ? new Registration(Status.CAPACITY, null, null)
                    : new Registration(Status.OK, code, source.getHostAddress());
        }

        @Override
        public Lookup lookup(byte[] codeBytes) throws RemoteException {
            var source = source();
            if (source == null) {
                return lookupFailure(Status.BAD_REQUEST);
            }
            if (!directory.admit(source, PairingDirectory.Operation.LOOKUP)) {
                return lookupFailure(Status.RATE_LIMIT);
            }
            String code = codeBytes == null || codeBytes.length != 8 ? null : new String(codeBytes, US_ASCII);
            if (!RendezvousWire.validCode(code)) {
                return lookupFailure(Status.BAD_REQUEST);
            }
            var target = directory.lookup(code);
            if (target == null) {
                return lookupFailure(Status.NOT_FOUND);
            }
            return new Lookup(Status.OK, target.ip().getHostAddress(), target.port(),
                    RendezvousWire.HEX.parseHex(target.fingerprint()), RendezvousWire.HEX.parseHex(target.ticket()));
        }

        private static Lookup lookupFailure(Status status) {
            return new Lookup(status, null, 0, null, null);
        }

        private static java.net.Inet4Address source() throws RemoteException {
            try {
                return RendezvousWire.ipv4(RemoteServer.getClientHost());
            } catch (IllegalArgumentException outsideLan) {
                return null;
            } catch (ServerNotActiveException outsideCall) {
                throw new RemoteException("Expected an active RMI invocation", outsideCall);
            }
        }
    }
}
