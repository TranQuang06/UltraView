package vn.lancontrol.rendezvous;

import java.io.IOException;
import java.net.Inet4Address;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.KeyStore.PrivateKeyEntry;
import java.security.KeyStoreException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateParsingException;
import java.security.cert.X509Certificate;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

final class RendezvousTls {
    record ServerIdentity(SSLContext context, String fingerprint) {}

    private RendezvousTls() {}

    static ServerIdentity server(Path path, char[] password, Inet4Address bind)
            throws IOException, GeneralSecurityException {
        KeyStore store = load(path, password);
        var aliases = store.aliases();
        String serverAlias = null;
        while (aliases.hasMoreElements()) {
            String alias = aliases.nextElement();
            if (store.entryInstanceOf(alias, PrivateKeyEntry.class)) {
                if (serverAlias != null) {
                    throw new KeyStoreException("Rendezvous keystore must have exactly one private key");
                }
                serverAlias = alias;
            }
        }
        if (serverAlias == null || !(store.getCertificate(serverAlias) instanceof X509Certificate certificate)) {
            throw new KeyStoreException("Rendezvous keystore needs an X.509 private key entry");
        }
        certificate.checkValidity();
        requireIp(certificate, bind);
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, password);
        SSLContext tls = SSLContext.getInstance("TLSv1.3");
        tls.init(keys.getKeyManagers(), null, null);
        return new ServerIdentity(tls, fingerprint(certificate));
    }

    static String clientPin(Path path, char[] password, Inet4Address address)
            throws IOException, GeneralSecurityException {
        KeyStore store = load(path, password);
        var aliases = store.aliases();
        if (!aliases.hasMoreElements()) {
            throw new KeyStoreException("Rendezvous truststore is empty");
        }
        String alias = aliases.nextElement();
        if (aliases.hasMoreElements() || !store.isCertificateEntry(alias)
                || !(store.getCertificate(alias) instanceof X509Certificate certificate)) {
            throw new KeyStoreException("Rendezvous truststore must have exactly one trusted certificate");
        }
        certificate.checkValidity();
        requireIp(certificate, address);
        return fingerprint(certificate);
    }

    static String fingerprint(X509Certificate certificate) throws CertificateEncodingException {
        try {
            return RendezvousWire.HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible); // SHA-256 is required by the JDK.
        }
    }

    static boolean hasIp(X509Certificate certificate, String ip) throws CertificateParsingException {
        var names = certificate.getSubjectAlternativeNames();
        return names != null && names.stream().anyMatch(name -> Integer.valueOf(7).equals(name.getFirst())
                && ip.equals(name.get(1)));
    }

    private static void requireIp(X509Certificate certificate, Inet4Address address)
            throws GeneralSecurityException {
        if (!hasIp(certificate, address.getHostAddress())) {
            throw new KeyStoreException("Rendezvous certificate SAN must contain IP " + address.getHostAddress());
        }
    }

    private static KeyStore load(Path path, char[] password) throws IOException, GeneralSecurityException {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (var in = Files.newInputStream(path)) {
            store.load(in, password);
        }
        return store;
    }
}
