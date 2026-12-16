package vn.lancontrol.peer;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

record PeerTransport(Socket raw, SSLSocket tls, DataInputStream in, DataOutputStream out) implements Closeable {
    static PeerTransport establish(Socket raw, SSLContext context, boolean client, long deadline) throws IOException {
        var tls = (SSLSocket) context.getSocketFactory().createSocket(raw, raw.getInetAddress().getHostAddress(),
                raw.getPort(), true);
        try {
            tls.setUseClientMode(client);
            tls.setEnabledProtocols(new String[]{"TLSv1.3"});
            return PeerDeadlines.until(raw, deadline, () -> {
                tls.startHandshake();
                return new PeerTransport(raw, tls,
                        new DataInputStream(new BufferedInputStream(tls.getInputStream())),
                        new DataOutputStream(new BufferedOutputStream(tls.getOutputStream())));
            });
        } catch (IOException failure) {
            PeerDeadlines.close(raw);
            PeerDeadlines.close(tls);
            throw failure;
        }
    }

    @Override
    public void close() {
        // Close TCP first: don't wait on TLS close_notify or on an in-flight write.
        PeerDeadlines.close(raw);
        PeerDeadlines.close(tls);
    }
}
