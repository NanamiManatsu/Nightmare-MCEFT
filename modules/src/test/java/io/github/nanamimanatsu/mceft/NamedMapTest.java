package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Listener;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Progress;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;
import io.github.nanamimanatsu.mceft.environment.MapLibrary;
import io.github.nanamimanatsu.mceft.environment.RouteLayout;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.github.nanamimanatsu.mceft.environment.MapCourse.Gate.*;
import static io.github.nanamimanatsu.mceft.environment.MapCourse.Phase.*;
import static io.github.nanamimanatsu.mceft.environment.MapLayout.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class NamedMapTest implements MapTrial.Players {
    private static final ResourceLocation WORLD = ResourceLocation.parse("mceft:courtyard");
    private static final Listener A = new Listener(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private static final Listener B = new Listener(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private final Map<Listener, MapTrial.Feet> players = new HashMap<>();
    private final Map<Listener, MapChannel.State> delivered = new HashMap<>();
    private final EnvironmentRounds.Update update = new EnvironmentRounds().join(A, 0, 0);
    private final UUID raid = update.round().id();

    private static MapLayout map(long eastHold) {
        return new MapLayout(1, WORLD.toString(), List.of(
                new Zone(SPAWN, "west", new Box(-9, 50, 40, -8, 52, 42), null, null, false, 0),
                new Zone(SPAWN, "east", new Box(9, 50, 40, 10, 52, 42), null, null, false, 0),
                new Zone(EXIT, "west", new Box(-8, 50, 39, -6, 53, 42), null, null, false, 1000),
                new Zone(EXIT, "east", new Box(11, 50, 39, 14, 53, 42), null, null, false, eastHold),
                new Zone(OUTDOOR, "lot", new Box(-12, 49, 30, 16, 60, 50), null, null, false, 0),
                new Zone(INDOOR, "hall", new Box(0, 50, 38, 3, 54, 44), null, null, false, 0),
                new Zone(INDOOR, "hall", new Box(3, 50, 38, 6, 54, 42), null, null, false, 0),
                new Zone(DOOR, "west_gate", new Box(0, 50, 40, 1, 53, 41), "lot", "hall", false, 0),
                new Zone(OPENING, "passage", new Box(5, 50, 40, 6, 53, 41), "hall", "lot", true, 0)));
    }

    @Override public MapTrial.Feet locate(Listener listener) { return players.get(listener); }

    @Override public void send(Listener listener, MapChannel.State state) {
        assertNull(delivered.put(listener, state), "a subscription cannot be on two routes");
    }

    private MapTrial.Feet at(Listener listener, double x) {
        var feet = new MapTrial.Feet(WORLD, x, 50, 40);
        players.put(listener, feet);
        return feet;
    }

    private Progress tick(MapTrials trials, long ms) {
        delivered.clear();
        trials.tick(ms, this);
        assertEquals(MapChannel.Anchor.absolute(map(12000)), delivered.get(A).anchor());
        return delivered.get(A).progress();
    }

    @Test void absoluteMapSeparatesSpawnsAndExitsAndSupportsDifferentTimers(@TempDir Path dir) throws IOException {
        var library = new MapLibrary(dir);
        library.save("yard", map(12000), null);
        var trials = new MapTrials(library);
        trials.join("yard", A, raid, at(A, -8));
        trials.join("yard", B, raid, at(B, 9));
        assertEquals(SEEK_SPAWN, tick(trials, 0).phase());
        assertEquals(EAST, delivered.get(B).progress().spawn());
        at(A, -9);
        assertEquals(WEST, tick(trials, 50).spawn());
        at(A, 9);
        delivered.clear();
        trials.tick(100, this);
        assertTrue(delivered.isEmpty());
        at(A, 11);
        at(B, -7);
        assertEquals(new Progress(COUNTDOWN, WEST, 12000), tick(trials, 200));
        assertEquals(new Progress(COUNTDOWN, EAST, 1000), delivered.get(B).progress());
        assertEquals(11000, tick(trials, 1200).remainingMs());
        assertEquals(EXTRACTED, delivered.get(B).progress().phase());
        assertEquals(EXTRACTED, tick(trials, 12200).phase());
    }

    @Test void reloadChangesOnlyTheNextRoundAndSwitchingMapsCancelsHold(@TempDir Path dir) throws IOException {
        var library = new MapLibrary(dir);
        var trials = new MapTrials(library);
        var old = map(300000);
        library.save("yard", old, null);
        trials.join("yard", A, raid, at(A, -9));
        tick(trials, 0);
        at(A, 12);
        tick(trials, 250);
        library.save("yard", map(1000), old);
        assertNull(trials.join("", A, raid, players.get(A)));
        var next = new Listener(A.player(), A.session(), UUID.randomUUID());
        assertEquals(old, trials.join("yard", next, raid, at(next, 12)).layout());
        trials.leave(A);
        delivered.clear();
        trials.tick(5000, this);
        assertEquals(1, delivered.size());
        assertEquals(new Progress(COUNTDOWN, WEST, 300000), delivered.get(next).progress());
        trials.disconnect(A.player());
        trials.tick(EnvironmentRounds.DURATION_MS, this);
        assertTrue(trials.empty());
        assertEquals(map(1000), trials.join("yard", A, UUID.randomUUID(), at(A, 0)).layout());
    }

    @Test void invalidJoinDoesNotInstallAFallbackOrPinTheWrongDimension(@TempDir Path dir) throws IOException {
        var library = new MapLibrary(dir);
        var trials = new MapTrials(library);
        assertThrows(IOException.class, () -> trials.join("missing", A, raid, at(A, 0)));
        library.save("yard", map(12000), null);
        var other = new MapTrial.Feet(ResourceLocation.parse("mceft:other"), 0, 0, 0);
        assertThrows(IOException.class, () -> trials.join("yard", A, raid, other));
        assertTrue(trials.empty());
        trials.join("yard", A, raid, at(A, -9));
        assertThrows(IOException.class, () -> trials.join("yard", B, raid, other));
        assertEquals(WEST, tick(trials, 10).spawn());
        assertFalse(delivered.containsKey(B));
    }

    private static <T> T copy(T packet, StreamCodec<FriendlyByteBuf, T> codec) {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            codec.encode(buf, packet);
            var decoded = codec.decode(buf);
            assertEquals(packet, decoded);
            assertFalse(buf.isReadable());
            return decoded;
        } finally {
            buf.release();
        }
    }

    @Test void draftPreviewMayBeIncompleteButTrialSnapshotMustValidate() {
        var draft = new MapLayout(1, WORLD.toString(), List.of());
        copy(new EditorChannel.Preview("yard", draft, new BlockPos(-15, -61, 7), null, true), EditorChannel.Preview.CODEC);
        copy(EditorChannel.Preview.HIDDEN, EditorChannel.Preview.CODEC);
        copy(new MapChannel.Join(A.session(), A.subscription(), "yard"), MapChannel.Join.CODEC);
        assertThrows(IllegalArgumentException.class, () -> new MapChannel.Join(A.session(), A.subscription(), "../map"));
        assertThrows(IllegalArgumentException.class, () -> new MapChannel.Layout(A.session(), A.subscription(), raid, "yard", draft));
    }

    @Test void inboxRequiresMatchingSnapshotBeforeProgressAndUsesCustomHud() {
        var inbox = new MapInbox();
        inbox.begin(A.subscription(), "yard");
        var reading = new EnvironmentInbox.Reading(A.subscription(), update.round().timeline(), 0);
        var packet = new MapChannel.Layout(A.session(), A.subscription(), raid, "yard", map(12000));
        var state = MapChannel.State.of(A, raid, 100, MapChannel.Anchor.absolute(packet.layout()), new Progress(TRAVELLING, WEST, 0));
        assertFalse(inbox.accept(A.session(), reading, state));
        assertFalse(inbox.accept(A.session(), reading, new MapChannel.Layout(A.session(), A.subscription(), raid, "wrong", map(1000))));
        assertFalse(inbox.accept(A.session(), reading, new MapChannel.Layout(A.session(), A.subscription(), UUID.randomUUID(), "yard", map(1000))));
        assertTrue(inbox.accept(A.session(), reading, copy(packet, MapChannel.Layout.CODEC)));
        assertFalse(inbox.accept(A.session(), reading, packet));
        assertFalse(inbox.accept(A.session(), reading, MapChannel.State.of(A, raid, 50,
                new MapChannel.Anchor(WORLD, 100, 0, 0), state.progress())));
        assertTrue(inbox.accept(A.session(), reading, state));
        var info = MapHud.describe(inbox.layout(), state, "hall", false, 0, 50, 40);
        assertTrue(info.title().contains("12 秒"));
        assertEquals("X 12   Y 51   Z 40", info.detail());
        var half = MapChannel.State.of(A, raid, 5000, state.anchor(), new Progress(COUNTDOWN, WEST, 6000));
        assertTrue(inbox.accept(A.session(), reading, copy(half, MapChannel.State.CODEC)));
        assertEquals(.5f, MapHud.describe(inbox.layout(), half, "hall", false, 12, 50, 40).filled());
        inbox.begin(UUID.randomUUID(), "yard");
        assertFalse(inbox.accept(A.session(), reading, packet));
        assertNull(inbox.layout());
    }

    @Test void serverQueriesPinnedMarkersButPlayersNeverReceiveThem(@TempDir Path dir) throws IOException {
        var library = new MapLibrary(dir);
        var trials = new MapTrials(library);
        var draft = new MapDraft("yard", WORLD.toString(), map(12000));
        var point = new BlockPos(2, 50, 41);
        draft.select(true, point);
        draft.select(false, point);
        draft.marker("loot", "table", "supplies");
        draft.select(false, point.offset(3, 2, 1));
        draft.marker("ai", "table", "patrol");
        library.save("yard", draft.map(), null);

        assertTrue(trials.markers(raid, "yard", "loot").isEmpty());
        var packet = trials.join("yard", A, raid, at(A, -9));
        assertEquals(map(12000), packet.layout());
        assertEquals(map(12000), copy(packet, MapChannel.Layout.CODEC).layout());
        var preview = new EditorChannel.Preview("yard", draft.map(), point, null, false);
        assertEquals(1, copy(preview, EditorChannel.Preview.CODEC).layout().markers("loot").size());
        assertTrue(trials.markers(raid, "yard", "custom").orElseThrow().isEmpty());
        assertTrue(trials.markers(UUID.randomUUID(), "yard", "ai").isEmpty());
        assertTrue(trials.markers(raid, "other", "ai").isEmpty());
        var loot = trials.markers(raid, "yard", "loot").orElseThrow();
        assertEquals(new MapLayout.Marker("table", new Box(2, 50, 41, 3, 51, 42), "supplies"), loot.getFirst());
        assertEquals("patrol", trials.markers(raid, "yard", "ai").orElseThrow().getFirst().profile());
        assertThrows(UnsupportedOperationException.class, loot::clear);

        library.save("yard", map(12000), draft.map());
        trials.join("yard", B, raid, at(B, 9));
        assertEquals(loot, trials.markers(raid, "yard", "loot").orElseThrow());
        trials.tick(EnvironmentRounds.DURATION_MS, this);
        assertTrue(trials.markers(raid, "yard", "loot").isEmpty());
        var next = UUID.randomUUID();
        trials.join("yard", A, next, at(A, -9));
        assertTrue(trials.markers(next, "yard", "loot").orElseThrow().isEmpty());
    }

    @Test void roomsAreJoinedWithoutFillingCornersOrSharingDoorChanges() {
        var scene = RouteLayout.compile(map(12000)).scene();
        var listener = scene.open(0);
        assertEquals("hall", listener.update(2, 51, 41, 0).roomId());
        assertFalse(listener.update(4, 51, 41, 0).changed());
        assertEquals("lot", listener.update(4, 51, 43, 0).roomId());
        assertTrue(listener.directlyConnected("lot", "hall"));
        assertFalse(listener.isOpen("west_gate"));
        listener.setOpen("west_gate", true);
        assertFalse(scene.open().isOpen("west_gate"));
    }
}
