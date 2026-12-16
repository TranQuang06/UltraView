package vn.lancontrol.rendezvous;

import java.net.InetAddress;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

final class PairingDirectory {
    private static final long CODE_TTL = Duration.ofSeconds(120).toNanos();
    private static final long WINDOW_TTL = Duration.ofSeconds(60).toNanos();
    private static final int MAX_CODES = 128;
    private static final int MAX_TRACKED_IPS = 256;
    static final int CODE_SPACE = 100_000_000;

    enum Operation {
        REGISTER(6), LOOKUP(20);

        private final int limit;

        Operation(int limit) {
            this.limit = limit;
        }
    }

    record Target(InetAddress ip, int port, String fingerprint, String ticket) {}
    private record Entry(Target target, long created) {}
    private static final class Window {
        long started;
        int attempts;

        Window(long started) {
            this.started = started;
        }
    }
    private record SourceRate(Window registrations, Window lookups) {
        SourceRate(long now) {
            this(new Window(now), new Window(now));
        }

        Window forOperation(Operation op) {
            return op == Operation.REGISTER ? registrations : lookups;
        }
    }

    private final LongSupplier clock;
    private final IntSupplier codeSource;
    private final Map<String, Entry> entries = new HashMap<>();
    private final Map<InetAddress, SourceRate> rates = new HashMap<>();

    PairingDirectory(LongSupplier clock, IntSupplier codeSource) {
        this.clock = clock;
        this.codeSource = codeSource;
    }

    synchronized boolean admit(InetAddress ip, Operation operation) {
        long now = clock.getAsLong();
        SourceRate rate = rates.get(ip);
        if (rate == null) {
            if (rates.size() == MAX_TRACKED_IPS) {
                rates.values().removeIf(value -> expired(now, value.registrations()) && expired(now, value.lookups()));
                if (rates.size() == MAX_TRACKED_IPS) {
                    return false;
                }
            }
            rate = new SourceRate(now);
            rates.put(ip, rate);
        }
        Window window = rate.forOperation(operation);
        if (expired(now, window)) {
            window.started = now;
            window.attempts = 0;
        }
        if (window.attempts == 0) {
            window.started = now;
        }
        if (window.attempts >= operation.limit) {
            return false;
        }
        window.attempts++;
        return true;
    }

    synchronized String register(Target target) {
        long now = clock.getAsLong();
        entries.values().removeIf(entry -> now - entry.created() >= CODE_TTL);
        if (entries.size() == MAX_CODES) {
            return null;
        }
        String code;
        do {
            String digits = Integer.toString(codeSource.getAsInt());
            code = "0".repeat(8 - digits.length()) + digits;
        } while (entries.containsKey(code));
        entries.put(code, new Entry(target, now));
        return code;
    }

    synchronized Target lookup(String code) {
        Entry entry = entries.get(code);
        if (entry == null) {
            return null;
        }
        if (clock.getAsLong() - entry.created() >= CODE_TTL) {
            entries.remove(code);
            return null;
        }
        return entry.target();
    }

    private static boolean expired(long now, Window window) {
        return now - window.started >= WINDOW_TTL;
    }
}
