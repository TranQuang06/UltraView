package vn.lancontrol.peer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

public final class PeerIdentity {
    private final SSLContext serverContext;
    private final byte[] fingerprint;

    private PeerIdentity(SSLContext serverContext, byte[] fingerprint) {
        this.serverContext = serverContext;
        this.fingerprint = fingerprint;
    }

    public static PeerIdentity load(Path path, char[] password) throws IOException, GeneralSecurityException {
        var store = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(path)) {
            store.load(input, password);
        }
        X509Certificate certificate = null;
        var aliases = store.aliases();
        while (aliases.hasMoreElements()) {
            String alias = aliases.nextElement();
            if (store.entryInstanceOf(alias, KeyStore.PrivateKeyEntry.class)) {
                if (certificate != null || !(store.getCertificate(alias) instanceof X509Certificate x509)) {
                    throw new KeyStoreException("Expected exactly one X.509 private key in the peer keystore");
                }
                certificate = x509;
            }
        }
        if (certificate == null) {
            throw new KeyStoreException("Peer keystore has no private key");
        }
        certificate.checkValidity();
        var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, password);
        var context = SSLContext.getInstance("TLSv1.3");
        context.init(keys.getKeyManagers(), null, null);
        return new PeerIdentity(context, sha256(certificate));
    }

    SSLContext serverContext() {
        return serverContext;
    }

    byte[] fingerprint() {
        return fingerprint;
    }

    static SSLContext pinnedContext(byte[] fingerprint) throws GeneralSecurityException {
        var context = SSLContext.getInstance("TLSv1.3");
        context.init(null, new TrustManager[]{new Pin(fingerprint.clone())}, null);
        return context;
    }

    private static byte[] sha256(X509Certificate certificate) throws CertificateEncodingException {
        try {
            return MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded());
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible); // Required by the JDK.
        }
    }

    private record Pin(byte[] fingerprint) implements X509TrustManager {
        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            if (chain.length == 0 || !MessageDigest.isEqual(fingerprint, sha256(chain[0]))) {
                throw new CertificateException("Sharing peer certificate does not match rendezvous fingerprint");
            }
            chain[0].checkValidity();
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            throw new CertificateException("Direct peer TLS does not use a client certificate");
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
