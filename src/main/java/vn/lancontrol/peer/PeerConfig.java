package vn.lancontrol.peer;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.util.Map;

record PeerConfig(Inet4Address server, int serverPort, Inet4Address bind, int sharePort, Path truststore,
                  Path keystore, int targetFps) {
    static PeerConfig parse(Map<String, String> args) {
        return new PeerConfig(ip(args.getOrDefault("server", "127.0.0.1")),
                integer(args.getOrDefault("server-port", "8443"), 65535, "server-port"),
                ip(args.getOrDefault("bind", "127.0.0.1")),
                integer(args.getOrDefault("share-port", "9443"), 65535, "share-port"),
                Path.of(required(args, "truststore")), Path.of(required(args, "keystore")),
                integer(args.getOrDefault("target-fps", "5"), 1000, "target-fps"));
    }

    private static String required(Map<String, String> args, String key) {
        String value = args.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Thiếu --" + key + "=<đường dẫn>");
        }
        return value;
    }

    private static Inet4Address ip(String value) {
        try {
            if (value.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}")
                    && InetAddress.getByName(value) instanceof Inet4Address ipv4
                    && ipv4.getHostAddress().equals(value) && (ipv4.isLoopbackAddress() || ipv4.isSiteLocalAddress())) {
                return ipv4;
            }
        } catch (UnknownHostException invalid) {
            // Report the same configuration message below.
        }
        throw new IllegalArgumentException("Cần địa chỉ IPv4 riêng hoặc loopback: " + value);
    }

    private static int integer(String value, int max, String name) {
        try {
            int number = Integer.parseInt(value);
            if (number >= 1 && number <= max) {
                return number;
            }
        } catch (NumberFormatException invalid) {
            // Report the name and accepted range below.
        }
        throw new IllegalArgumentException("--" + name + " phải từ 1 đến " + max);
    }
}
