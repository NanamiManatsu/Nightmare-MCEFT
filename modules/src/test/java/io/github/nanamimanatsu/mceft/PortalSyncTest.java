package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Listener;
import io.github.nanamimanatsu.mceft.environment.MapCourse;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.github.nanamimanatsu.mceft.environment.MapLayout.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class PortalSyncTest implements MapTrial.Players {
    private static final ResourceLocation WORLD = ResourceLocation.parse("minecraft:overworld");
    private static final Box WEST = new Box(0, 60, 0, 2, 63, 2);
    private static final Box EAST = new Box(12, 60, 0, 14, 63, 2);
    private static final MapLayout MAP = new MapLayout(1, WORLD.toString(), List.of(
            new Zone(SPAWN, "west", WEST, null, null, false, 0),
            new Zone(EXIT, "west", WEST, null, null, false, 1000),
            new Zone(SPAWN, "east", EAST, null, null, false, 0),
            new Zone(EXIT, "east", EAST, null, null, false, 1000),
            new Zone(OUTDOOR, "yard", new Box(0, 60, 0, 14, 65, 6), null, null, false, 0),
            new Zone(INDOOR, "hall", new Box(2, 60, 0, 12, 64, 4), null, null, false, 0),
            new Zone(DOOR, "front", new Box(2, 60, 1, 3, 62, 2), "yard", "hall", true, 0),
            new Zone(OPENING, "arch", new Box(11, 60, 1, 12, 62, 2), "hall", "yard", true, 0)));

    private static Listener player() { return new Listener(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()); }
    private final Listener a = player(), b = player();
    private final EnvironmentRounds.Update round = new EnvironmentRounds().join(a, 0, 0);
    private final UUID raid = round.round().id();
    private final MapTrial trial = new MapTrial(raid, MAP);
    private final List<MapChannel.Portals> sent = new ArrayList<>();
    private final EnvironmentInbox.Reading weather = new EnvironmentInbox.Reading(a.subscription(), round.round().timeline(), 0);
    private int scans;
    private boolean open;

    @Override public MapTrial.Feet locate(Listener listener) { return new MapTrial.Feet(WORLD, 3, 61, 1); }
    @Override public void send(Listener listener, MapChannel.State state) {}
    @Override public void send(Listener listener, MapChannel.Portals packet) {
        assertEquals(listener.subscription(), packet.subscription());
        assertEquals(listener.session(), packet.session());
        sent.add(packet);
    }

    @Override public Map<String, Integer> sample(Listener listener, PortalSensors sensors) {
        scans++;
        return sensors.sampleBlocks((x, y, z) -> open ? PortalSensors.Cell.OPEN_DOOR : PortalSensors.Cell.CLOSED_DOOR);
    }

    @Test void sampleOnceForAllVisitorsAndResendOnlyOnChangeOrRejoin() {
        trial.tick(0, this);
        assertEquals(0, scans);
        trial.join(a);
        trial.join(b);
        trial.tick(1, this);
        assertEquals(1, scans);
        assertEquals(2, sent.size());
        assertEquals(Map.of("arch", 100, "front", 0), sent.getFirst().openness());
        trial.tick(251, this);
        assertEquals(2, scans);
        open = true;
        trial.tick(500, this);
        assertEquals(2, sent.size());
        trial.tick(501, this);
        assertEquals(4, sent.size());
        assertEquals(2, sent.getLast().revision());
        assertEquals(100, sent.getLast().openness().get("front"));
        var next = new Listener(a.player(), a.session(), UUID.randomUUID());
        trial.join(next);
        trial.leave(a);
        trial.tick(502, this);
        assertEquals(5, sent.size());
        assertEquals(next.subscription(), sent.getLast().subscription());
        assertEquals(2, sent.getLast().revision());
        trial.disconnect(a.player());
        trial.disconnect(b.player());
        trial.tick(900, this);
        assertEquals(3, scans);
    }

    private MapChannel.Portals snapshot(int revision, int front) {
        return new MapChannel.Portals(a.session(), a.subscription(), raid, revision, Map.of("front", front, "arch", 100));
    }

    @Test void acceptOnlyCompleteNewerSamplesForTheCurrentNamedRoute() {
        var inbox = new MapInbox();
        var packet = snapshot(1, 0);
        inbox.begin(a.subscription(), "test");
        assertFalse(inbox.accept(a.session(), weather, packet));
        assertTrue(inbox.accept(a.session(), weather, new MapChannel.Layout(a.session(), a.subscription(), raid, "test", MAP)));
        double opened = inbox.exposure("hall", 3, 61, 1);
        assertFalse(inbox.accept(b.session(), weather, packet));
        assertFalse(inbox.accept(a.session(), weather, new MapChannel.Portals(a.session(), b.subscription(), raid, 2, packet.openness())));
        assertFalse(inbox.accept(a.session(), weather, new MapChannel.Portals(a.session(), a.subscription(), UUID.randomUUID(), 2, packet.openness())));
        assertFalse(inbox.accept(a.session(), weather, new MapChannel.Portals(a.session(), a.subscription(), raid, 2, Map.of("front", 0))));
        assertFalse(inbox.accept(a.session(), weather, new MapChannel.Portals(a.session(), a.subscription(), raid, 2, Map.of("front", 0, "arch", 0))));
        assertTrue(inbox.accept(a.session(), weather, packet));
        double closed = inbox.exposure("hall", 3, 61, 1);
        assertTrue(closed > 0 && closed < opened);
        assertTrue(inbox.accept(a.session(), weather, snapshot(3, 100)));
        assertFalse(inbox.accept(a.session(), weather, snapshot(2, 0)));
        assertFalse(inbox.accept(a.session(), weather, snapshot(3, 0)));
        assertEquals(opened, inbox.exposure("hall", 3, 61, 1));
        var done = new MapCourse.Progress(MapCourse.Phase.EXTRACTED, MapCourse.Gate.WEST, 0);
        assertTrue(inbox.accept(a.session(), weather, MapChannel.State.of(a, raid, 1200, MapChannel.Anchor.absolute(MAP), done)));
        assertFalse(inbox.accept(a.session(), weather, snapshot(4, 0)));
        inbox.clear();
        assertTrue(inbox.openness().isEmpty());
        assertEquals(0, inbox.exposure("hall", 3, 61, 1));
    }

    @Test void wireFormatIsBoundedAndRejectsDuplicates() {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var packet = snapshot(1, 50);
            MapChannel.Portals.CODEC.encode(buf, packet);
            assertEquals(packet, MapChannel.Portals.CODEC.decode(buf));
            assertFalse(buf.isReadable());
            assertThrows(IllegalArgumentException.class, () -> snapshot(0, 50));
            assertThrows(IllegalArgumentException.class, () -> snapshot(1, 101));
            for (int count : new int[]{2, 129, -1}) {
                buf.clear();
                buf.writeUUID(a.session());
                buf.writeUUID(a.subscription());
                buf.writeUUID(raid);
                buf.writeVarInt(1);
                buf.writeVarInt(count);
                for (int i = 0; i < 2; i++) {
                    buf.writeUtf("front");
                    buf.writeByte(50);
                }
                assertThrows(IllegalArgumentException.class, () -> MapChannel.Portals.CODEC.decode(buf));
            }
        } finally {
            buf.release();
        }
    }
}
