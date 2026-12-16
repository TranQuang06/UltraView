package vn.lancontrol.rendezvous;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.lancontrol.rendezvous.PairingDirectory.Operation.LOOKUP;
import static vn.lancontrol.rendezvous.PairingDirectory.Operation.REGISTER;

class PairingDirectoryTest {
    @Test
    void retriesCollisionWithoutReplacingLiveRegistration() {
        var ip = RendezvousWire.ipv4("127.0.0.1");
        var first = new PairingDirectory.Target(ip, 9443, "a".repeat(64), "1".repeat(32));
        var second = new PairingDirectory.Target(ip, 9444, "b".repeat(64), "2".repeat(32));
        int[] codes = {7, 7, 8};
        var index = new AtomicInteger();
        var directory = new PairingDirectory(() -> 0, () -> codes[index.getAndIncrement()]);

        assertEquals("00000007", directory.register(first));
        assertEquals("00000008", directory.register(second));
        assertEquals(first, directory.lookup("00000007"));
        assertEquals(second, directory.lookup("00000008"));
    }

    @Test
    void rejectsCapacityWhileLiveThenReclaimsExpiredSlots() {
        var now = new AtomicLong();
        var sequence = new AtomicInteger();
        var directory = new PairingDirectory(now::get, sequence::getAndIncrement);
        var target = new PairingDirectory.Target(RendezvousWire.ipv4("127.0.0.1"), 9443,
                "a".repeat(64), "1".repeat(32));
        for (int i = 0; i < 128; i++) {
            assertNotNull(directory.register(target));
        }
        now.set(Duration.ofSeconds(120).toNanos() - 1);
        assertNull(directory.register(target));
        assertEquals(target, directory.lookup("00000000"));
        now.incrementAndGet();
        assertEquals("00000128", directory.register(target));
        assertNull(directory.lookup("00000000"));
    }

    @Test
    void keepsLookupAndRegistrationWindowsIndependent() {
        var now = new AtomicLong();
        var directory = new PairingDirectory(now::get, () -> 0);
        var ip = RendezvousWire.ipv4("127.0.0.1");
        for (int i = 0; i < 6; i++) {
            assertTrue(directory.admit(ip, REGISTER));
        }
        now.set(Duration.ofSeconds(30).toNanos());
        for (int i = 0; i < 20; i++) {
            assertTrue(directory.admit(ip, LOOKUP));
        }
        assertFalse(directory.admit(ip, REGISTER));
        assertFalse(directory.admit(ip, LOOKUP));
        now.set(Duration.ofSeconds(60).toNanos());
        assertTrue(directory.admit(ip, REGISTER));
        assertFalse(directory.admit(ip, LOOKUP));
        now.set(Duration.ofSeconds(90).toNanos());
        assertTrue(directory.admit(ip, LOOKUP));
    }

    @Test
    void deniesNewSourcesOnlyUntilTheTrackedWindowsExpire() {
        var now = new AtomicLong();
        var directory = new PairingDirectory(now::get, () -> 0);
        for (int i = 0; i < 256; i++) {
            assertTrue(directory.admit(RendezvousWire.ipv4("10.0.0." + i), LOOKUP));
        }
        var newSource = RendezvousWire.ipv4("10.0.1.1");
        assertFalse(directory.admit(newSource, LOOKUP));
        assertTrue(directory.admit(RendezvousWire.ipv4("10.0.0.1"), LOOKUP));
        now.set(Duration.ofSeconds(60).toNanos());
        assertTrue(directory.admit(newSource, LOOKUP));
    }
}
