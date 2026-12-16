package vn.lancontrol.rendezvous;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.HexFormat;
import java.util.regex.Pattern;

final class RendezvousWire {
    static final HexFormat HEX = HexFormat.of();

    private static final Pattern CODE = Pattern.compile("[0-9]{8}");
    private static final Pattern PORT = Pattern.compile("[1-9][0-9]{0,4}");
    private static final Pattern OCTET = Pattern.compile("0|[1-9][0-9]{0,2}");

    private RendezvousWire() {}

    static boolean validCode(String value) {
        return value != null && CODE.matcher(value).matches();
    }

    static int port(String value) {
        if (!PORT.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid port");
        }
        int port = Integer.parseInt(value);
        if (port > 65535) {
            throw new IllegalArgumentException("Invalid port");
        }
        return port;
    }

    static Inet4Address ipv4(String value) {
        String[] octets = value.split("\\.", -1);
        if (octets.length != 4) {
            throw new IllegalArgumentException("Expected loopback or private IPv4 address");
        }
        byte[] raw = new byte[4];
        for (int i = 0; i < raw.length; i++) {
            if (!OCTET.matcher(octets[i]).matches()) {
                throw new IllegalArgumentException("Invalid IPv4 octet");
            }
            int octet = Integer.parseInt(octets[i]);
            if (octet > 255) {
                throw new IllegalArgumentException("Invalid IPv4 octet");
            }
            raw[i] = (byte) octet;
        }
        try {
            Inet4Address address = (Inet4Address) InetAddress.getByAddress(raw);
            if (isLan(address)) {
                return address;
            }
        } catch (UnknownHostException impossible) {
            throw new AssertionError(impossible); // Exactly four bytes.
        }
        throw new IllegalArgumentException("Expected loopback or private IPv4 address");
    }

    static boolean isLan(InetAddress address) {
        return address instanceof Inet4Address && (address.isLoopbackAddress() || address.isSiteLocalAddress());
    }
}
