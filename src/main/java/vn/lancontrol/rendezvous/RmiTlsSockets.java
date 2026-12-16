package vn.lancontrol.rendezvous;

import java.io.IOException;
import java.io.Serializable;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.rmi.server.RMIClientSocketFactory;
import java.security.GeneralSecurityException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** Contains only the public certificate pin and address; the service stub carries this factory. */
record RmiTlsSockets(String ip, String fingerprint) implements RMIClientSocketFactory, Serializable {
    private static final int TIMEOUT_MS = 5_000;

    static {
        // JRMP can configure its own read timeout after the transport handshake.
        System.setProperty("sun.rmi.transport.tcp.responseTimeout", Integer.toString(TIMEOUT_MS));
        System.setProperty("sun.rmi.transport.tcp.handshakeTimeout", Integer.toString(TIMEOUT_MS));
        System.setProperty("java.rmi.server.useCodebaseOnly", "true");
    }

    @Override
    public Socket createSocket(String host, int port) throws IOException {
        if (!ip.equals(host)) {
            throw new SSLHandshakeException("RMI endpoint differs from the certificate address");
        }
        SSLContext context;
        try {
            context = SSLContext.getInstance("TLSv1.3");
            context.init(null, new TrustManager[]{new PinnedCertificate(ip, fingerprint)}, null);
        } catch (GeneralSecurityException e) {
            throw new IOException("Cannot initialize RMI TLS", e);
        }
        var socket = (SSLSocket) context.getSocketFactory().createSocket();
        boolean connected = false;
        try {
            socket.setEnabledProtocols(new String[]{"TLSv1.3"});
            socket.connect(new InetSocketAddress(RendezvousWire.ipv4(ip), port), TIMEOUT_MS);
            socket.setSoTimeout(TIMEOUT_MS);
            socket.startHandshake();
            connected = true;
            return socket;
        } finally {
            if (!connected) {
                socket.close();
            }
        }
    }

    private record PinnedCertificate(String ip, String fingerprint) implements X509TrustManager {
        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            if (chain.length == 0 || !fingerprint.equals(RendezvousTls.fingerprint(chain[0]))
                    || !RendezvousTls.hasIp(chain[0], ip)) {
                throw new CertificateException("Rendezvous certificate or IP SAN does not match");
            }
            chain[0].checkValidity();
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            throw new CertificateException("Rendezvous does not use client certificates");
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
