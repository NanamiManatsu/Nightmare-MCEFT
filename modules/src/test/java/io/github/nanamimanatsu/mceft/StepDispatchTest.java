package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.StepCadence;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Listener;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;
import io.github.nanamimanatsu.mceft.environment.MapLibrary;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.github.nanamimanatsu.mceft.environment.MapLayout.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class StepDispatchTest implements MapTrial.Players {
    private static final ResourceLocation WORLD = ResourceLocation.parse("minecraft:overworld");
    private static final Box WEST = new Box(-20, 60, 0, -18, 63, 2);
    private static final Box EAST = new Box(18, 60, 0, 20, 63, 2);
    private static final MapLayout MAP = new MapLayout(1, WORLD.toString(), List.of(
            new Zone(SPAWN, "west", WEST, null, null, false, 0),
            new Zone(EXIT, "west", WEST, null, null, false, 1_000),
            new Zone(SPAWN, "east", EAST, null, null, false, 0),
            new Zone(EXIT, "east", EAST, null, null, false, 1_000),
            new Zone(OUTDOOR, "yard", new Box(-40, 60, 0, 40, 65, 6), null, null, false, 0),
            new Zone(INDOOR, "hall", new Box(2, 60, 0, 8, 64, 4), null, null, false, 0),
            new Zone(INDOOR, "sealed", new Box(10, 60, 0, 16, 64, 4), null, null, false, 0),
            new Zone(DOOR, "front", new Box(2, 60, 0, 3, 63, 2), "yard", "hall", true, 0)));

    private final UUID raid = UUID.randomUUID();
    private final Listener a = player(), b = player();
    private final Map<Listener, MapTrial.Feet> positions = new HashMap<>();
    private final Map<Listener, List<StepChannel>> sent = new HashMap<>();
    private MapTrials trials;
    private boolean closed, missingFloor, prone;
    private int surfaceQueries;

    private static Listener player() {
        return new Listener(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    }

    @BeforeEach void start(@TempDir Path dir) throws IOException {
        var library = new MapLibrary(dir);
        library.save("yard", MAP, null);
        library.save("copy", MAP, null);
        trials = new MapTrials(library);
        trials.join("yard", a, raid, at(a, -1.5));
        trials.join("yard", b, raid, at(b, -4));
    }

    private MapTrial.Feet at(Listener listener, double x) {
        var feet = new MapTrial.Feet(WORLD, x, 61, 1);
        positions.put(listener, feet);
        return feet;
    }

    @Override public MapTrial.Feet locate(Listener listener) { return positions.get(listener); }
    @Override public void send(Listener listener, MapChannel.State state) {}

    @Override public StepCadence.Sample motion(Listener listener, MapTrial.Feet feet) {
        if (prone && listener.equals(a)) return new StepCadence.Sample(feet.x(), feet.y(), feet.z(), 0,
                true, false, StepCadence.Posture.PRONE);
        return new StepCadence.Sample(feet.x(), feet.y(), feet.z(), 0, true, false, false, false);
    }

    @Override public Surface surface(Listener listener, List<MapLayout.Marker> overrides) {
        surfaceQueries++;
        if (missingFloor) return null;
        return listener.player().equals(a.player()) ? Surface.WOOD : Surface.METAL;
    }

    @Override public Map<String, Integer> sample(Listener listener, PortalSensors sensors) {
        return Map.of("front", closed ? 0 : 100);
    }

    @Override public void send(Listener listener, StepChannel step) {
        assertEquals(listener.session(), step.session());
        assertEquals(listener.subscription(), step.subscription());
        assertEquals(raid, step.raid());
        sent.computeIfAbsent(listener, ignored -> new ArrayList<>()).add(step);
    }

    private List<StepChannel> heard(Listener listener) { return sent.getOrDefault(listener, List.of()); }

    private void walk(Listener source, long start) {
        for (int i = 0; i <= 2; i++) {
            at(source, -1.5 + i * .75);
            trials.tick(start + i * 150L, this);
        }
    }

    @Test void listenersReceiveTheSameCrawlWithSeparateGainsAndNoDuplicateStep() {
        prone = true;
        walk(a, 0);
        trials.tick(300, this);
        for (var listener : List.of(a, b)) {
            assertEquals(1, heard(listener).size());
            var step = heard(listener).getFirst();
            assertEquals(Gait.CRAWL, step.gait());
            assertEquals(Surface.WOOD, step.surface());
            assertEquals(listener == a, step.own());
            assertEquals(listener == a ? 1 : Math.sqrt(.5), step.gain(), 1e-6);
        }
    }

    @Test void simultaneousContactsReachBothPlayersExactlyOnceRegardlessOfIterationOrder() {
        for (int i = 0; i <= 2; i++) {
            at(a, -1.5 + i * .75);
            at(b, -3.5 + i * .75);
            trials.tick(i * 150L, this);
        }
        trials.tick(300, this);
        trials.tick(350, this);
        assertEquals(2, surfaceQueries);
        for (var listener : List.of(a, b)) {
            var packets = heard(listener);
            assertEquals(List.of(1L, 2L), packets.stream().map(StepChannel::sequence).toList());
            assertEquals(1, packets.stream().filter(StepChannel::own).count());
            for (var packet : packets) {
                assertEquals(300, packet.elapsedMs());
                assertEquals(Gait.WALK, packet.gait());
                assertEquals(packet.own() ? 1 : Math.pow(.5, 2.0 / 8), packet.gain(), 1e-6);
                assertEquals(packet.own() == listener.equals(a) ? Surface.WOOD : Surface.METAL, packet.surface());
            }
        }
    }

    @Test void distanceRoomAndLiveDoorStateAffectOnlyRemotePackets() {
        walk(a, 0);
        at(b, -16);
        walk(a, 1_000);
        at(b, 4);
        walk(a, 2_000);
        closed = true;
        walk(a, 3_000);
        assertEquals(4, heard(a).size());
        assertTrue(heard(a).stream().allMatch(p -> p.own() && p.gain() == 1));
        var remote = heard(b);
        assertEquals(4, remote.size());
        assertTrue(remote.stream().noneMatch(StepChannel::own));
        assertEquals(Math.pow(.5, .5), remote.get(0).gain(), 1e-6);
        assertEquals(.25, remote.get(1).gain(), 1e-6);
        assertEquals(.8 * Math.pow(.5, 3.0 / 8), remote.get(2).gain(), 1e-6);
        assertEquals(.1 * remote.get(2).gain(), remote.get(3).gain(), 1e-6);
    }

    @Test void noDeliveryAtRangeInAnUnconnectedRoomOrOnAnotherCopyOfTheMap() throws IOException {
        var other = player();
        trials.join("copy", other, raid, at(other, 0));
        at(b, -32);
        walk(a, 0);
        at(b, 11);
        walk(a, 1_000);
        assertEquals(2, heard(a).size());
        assertTrue(heard(b).isEmpty());
        assertTrue(heard(other).isEmpty());
    }

    @Test void replacementDropsPartialStridesAndStaleLeaveCannotRemoveNewVisit() throws IOException {
        trials.tick(0, this);
        at(a, -.75);
        trials.tick(150, this);
        var next = new Listener(a.player(), a.session(), UUID.randomUUID());
        trials.join("yard", next, raid, at(next, 0));
        trials.leave(a);
        trials.tick(300, this);
        assertTrue(sent.isEmpty());
        at(next, .75);
        trials.tick(450, this);
        at(next, 1.5);
        trials.tick(600, this);
        assertTrue(heard(a).isEmpty());
        assertEquals(1, heard(next).size());
        assertEquals(1, heard(b).size());
        assertEquals(600, heard(b).getFirst().elapsedMs());
        assertEquals(1, heard(next).getFirst().sequence());
    }

    @Test void leaveReconnectAndMapSwitchNeverReplayOrLeakOldContacts() throws IOException {
        walk(a, 0);
        trials.leave(b);
        walk(a, 1_000);
        var next = new Listener(b.player(), UUID.randomUUID(), UUID.randomUUID());
        trials.join("yard", next, raid, at(next, -4));
        trials.tick(1_350, this);
        assertTrue(heard(next).isEmpty());
        walk(a, 2_000);
        var copy = new Listener(b.player(), next.session(), UUID.randomUUID());
        trials.join("copy", copy, raid, at(copy, -4));
        walk(a, 3_000);
        assertEquals(4, heard(a).size());
        assertEquals(1, heard(b).size());
        assertEquals(1, heard(next).size());
        assertEquals(2_300, heard(next).getFirst().elapsedMs());
        assertEquals(1, heard(next).getFirst().sequence());
        assertTrue(heard(copy).isEmpty());
    }

    @Test void missingSupportConsumesTheContactWithoutSendingOrReplayingIt() {
        missingFloor = true;
        walk(a, 0);
        assertEquals(1, surfaceQueries);
        missingFloor = false;
        trials.tick(400, this);
        assertTrue(sent.isEmpty());
        walk(a, 1_000);
        for (var listener : List.of(a, b)) {
            assertEquals(1, heard(listener).size());
            assertEquals(1_300, heard(listener).getFirst().elapsedMs());
            assertEquals(1, heard(listener).getFirst().sequence());
        }
    }
}
