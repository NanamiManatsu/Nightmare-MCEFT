package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.EnvironmentChannel.Request;
import io.github.nanamimanatsu.mceft.EnvironmentChannel.Sync;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Listener;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Round;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.DURATION_MS;
import static org.junit.jupiter.api.Assertions.*;

class EnvironmentInboxTest {
    private final EnvironmentInbox inbox = new EnvironmentInbox();
    private final UUID session = UUID.randomUUID();
    private final Request request = inbox.join(session, 0);
    private final EnvironmentRounds server = new EnvironmentRounds();
    private final Listener listener = new Listener(UUID.randomUUID(), session, request.subscription());
    private final Sync first = Sync.of(server.join(listener, 0, 12345), true);

    private static Sync roundTrip(Sync packet) {
        var bytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            Sync.CODEC.encode(bytes, packet);
            assertTrue(bytes.readableBytes() <= (packet.initial() == null ? 53 : 2110));
            var decoded = Sync.CODEC.decode(bytes);
            assertEquals(0, bytes.readableBytes());
            assertEquals(packet, decoded);
            return decoded;
        } finally {
            bytes.release();
        }
    }

    @Test void joinAndLeaveContainNoClockWeatherOrPlayerIdentity() {
        var bytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (var command : new Request[]{request, inbox.leave()}) {
                Request.CODEC.encode(bytes, command);
                assertEquals(33, bytes.readableBytes());
                var decoded = Request.CODEC.decode(bytes);
                assertEquals(command, decoded);
                assertEquals(0, bytes.readableBytes());
                assertEquals(session, decoded.session());
                assertEquals(request.subscription(), decoded.subscription());
            }
            assertNull(inbox.leave());
        } finally {
            bytes.release();
        }
    }

    @Test void twoClientsWithDifferentLocalClocksShareTheSameWeather() {
        var other = new EnvironmentInbox();
        var second = other.join(UUID.randomUUID(), 85_000);
        assertTrue(inbox.accept(session, roundTrip(first), 30));
        var peer = new Listener(UUID.randomUUID(), second.session(), second.subscription());
        for (int i = 1; i <= 34; i++) {
            var pulse = Sync.of(server.tick(i * 1000L).getFirst(), false);
            assertTrue(inbox.accept(session, roundTrip(pulse), i * 1000L + 30));
        }
        var late = Sync.of(server.join(peer, 34_000, 99999), true);
        assertTrue(other.accept(second.session(), roundTrip(late), 85_010));
        assertEquals(34_000, other.read(second.session(), 85_010).elapsedMs());
        var updates = server.tick(35_000);
        assertTrue(inbox.accept(session, roundTrip(Sync.of(updates.getFirst(), false)), 35_030));
        assertTrue(other.accept(second.session(), roundTrip(Sync.of(updates.getLast(), false)), 86_010));
        var a = inbox.read(session, 35_030);
        var b = other.read(second.session(), 86_010);
        assertEquals(a.weather(), b.weather());
        assertEquals(.9, a.weather().rain());
        assertEquals(35_000, a.elapsedMs());
        assertNotEquals(a.subscription(), b.subscription());
    }

    @Test void lateRepliesDoNotReopenOldSessionsOrReplaceTheForecast() {
        var pulse = Sync.of(server.tick(1200).getFirst(), false);
        assertFalse(inbox.accept(session, pulse, 50));
        assertFalse(inbox.accept(UUID.randomUUID(), first, 50));
        assertTrue(inbox.accept(session, first, 80));
        assertFalse(inbox.accept(session, first, 90));
        assertFalse(inbox.accept(session, new Sync(session, request.subscription(), UUID.randomUUID(), 1000, null), 200));
        assertTrue(inbox.accept(session, pulse, 1100));
        assertFalse(inbox.accept(session, new Sync(session, request.subscription(), first.raid(), 1000, null), 1300));
        assertFalse(inbox.accept(session, new Sync(session, request.subscription(), first.raid(), 1400, first.initial()), 1450));
        var old = inbox.leave();
        assertFalse(inbox.accept(session, pulse, 1451));
        var next = inbox.join(session, 1500);
        assertNotEquals(old.subscription(), next.subscription());
        assertFalse(inbox.accept(session, first, 1501));
        assertNull(inbox.read(session, 1502));
        inbox.clear();
        assertFalse(inbox.active());
    }

    @Test void projectionIsBoundedNeverRewindsAndTimesOutWithoutPulses() {
        assertTrue(inbox.accept(session, first, 0));
        assertEquals(1500, inbox.read(session, 1800).elapsedMs());
        var delayed = Sync.of(server.tick(1100).getFirst(), false);
        assertTrue(inbox.accept(session, delayed, 1900));
        assertEquals(1500, inbox.read(session, 1900).elapsedMs());
        assertEquals(1600, inbox.read(session, 2400).elapsedMs());
        assertEquals(2600, inbox.read(session, 6899).elapsedMs());
        assertNull(inbox.read(session, 6900));
        assertTrue(inbox.expired(6900));
        assertFalse(inbox.accept(session, Sync.of(server.tick(6900).getFirst(), false), 6900));
    }

    @Test void terminalPulseEndsPlaybackAndCannotAttachToANewJoin() {
        assertTrue(inbox.accept(session, first, 0));
        var end = roundTrip(Sync.of(server.tick(DURATION_MS).getFirst(), false));
        assertTrue(inbox.accept(session, end, 1000));
        assertEquals(0, inbox.read(session, 1000).remainingMs());
        inbox.join(session, 1001);
        assertFalse(inbox.accept(session, end, 1002));
        assertNull(inbox.read(session, 1003));
    }

    @Test void malformedSnapshotsAreRejectedBeforeReadingPayloadData() {
        var bytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            bytes.writeUUID(session);
            bytes.writeUUID(request.subscription());
            bytes.writeUUID(first.raid());
            bytes.writeVarLong(1);
            bytes.writeBoolean(true);
            bytes.writeLong(0);
            bytes.writeVarInt(EnvironmentRounds.MAX_FRAMES + 1);
            assertThrows(IllegalArgumentException.class, () -> Sync.CODEC.decode(bytes));
        } finally {
            bytes.release();
        }
        var wrong = new Round(UUID.randomUUID(), 0, first.initial().forecast());
        assertThrows(IllegalArgumentException.class, () -> new Sync(session, request.subscription(), first.raid(), 0, wrong));
        assertThrows(IllegalArgumentException.class, () -> new Sync(session, request.subscription(), first.raid(), -1, null));
        assertThrows(IllegalArgumentException.class, () -> new Sync(session, request.subscription(), first.raid(), DURATION_MS + 1, null));
    }
}
