package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Listener;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;
import io.github.nanamimanatsu.mceft.environment.MapLibrary;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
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

class BagChannelTest implements MapTrial.Players {
    private static final ResourceLocation WORLD = ResourceLocation.parse("minecraft:overworld");
    private final Listener a = player(), b = player();
    private final EnvironmentRounds.Round round = new EnvironmentRounds().join(a, 0, 0).round();
    private final UUID raid = round.id();
    private final Map<Listener, MapTrial.Feet> positions = new HashMap<>();
    private final Map<Listener, MapChannel.State> states = new HashMap<>();
    private final Map<Listener, List<BagChannel.Sound>> sent = new HashMap<>();
    private final MapTrial trial = new MapTrial(raid, at(a, -3));

    private static Listener player() {
        return new Listener(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    }

    private MapTrial.Feet at(Listener listener, double x) {
        var feet = new MapTrial.Feet(WORLD, x, 60, 0);
        positions.put(listener, feet);
        return feet;
    }

    @Override public MapTrial.Feet locate(Listener listener) { return positions.get(listener); }
    @Override public void send(Listener listener, MapChannel.State state) { states.put(listener, state); }
    @Override public void send(Listener listener, BagChannel.Sound sound) {
        assertEquals(listener.session(), sound.session());
        assertEquals(listener.subscription(), sound.subscription());
        assertEquals(raid, sound.raid());
        sent.computeIfAbsent(listener, ignored -> new ArrayList<>()).add(sound);
    }

    private List<BagChannel.Sound> heard(Listener listener) { return sent.getOrDefault(listener, List.of()); }

    private BagChannel.State state(long sequence, boolean open) {
        return new BagChannel.State(a.session(), a.subscription(), raid, sequence, open);
    }

    private BagChannel.Sound sound(long ms, long sequence) {
        return new BagChannel.Sound(a.session(), a.subscription(), raid, ms, sequence, 1, true);
    }

    @Test void onlyStateAndRecipientAudioCrossTheWire() {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (boolean open : new boolean[]{true, false}) {
                BagChannel.State.CODEC.encode(buf, state(1, open));
                assertEquals(50, buf.readableBytes());
                assertEquals(state(1, open), BagChannel.State.CODEC.decode(buf));
            }
            BagChannel.Sound.CODEC.encode(buf, sound(0, 1));
            assertEquals(55, buf.readableBytes());
            assertEquals(sound(0, 1), BagChannel.Sound.CODEC.decode(buf));
            assertFalse(buf.isReadable());
        } finally {
            buf.release();
        }
        assertThrows(IllegalArgumentException.class, () -> state(0, true));
        assertThrows(IllegalArgumentException.class, () -> sound(0, -1));
        assertThrows(IllegalArgumentException.class, () -> sound(EnvironmentRounds.DURATION_MS + 1, 1));
        for (float bad : new float[]{Float.NaN, 0, 1.1f}) assertThrows(IllegalArgumentException.class,
                () -> new BagChannel.Sound(a.session(), a.subscription(), raid, 0, 1, bad, false));
        assertThrows(IllegalArgumentException.class,
                () -> new BagChannel.Sound(a.session(), a.subscription(), raid, 0, 1, .5f, true));
    }

    @Test void openEdgesAreCoalescedAndCloseIsSilentEvenWithRepeatedOrReorderedMessages() {
        trial.join(a);
        trial.bagState(a.player(), state(1, true));
        trial.tick(0, this);
        assertTrue(sent.isEmpty());
        trial.bagState(a.player(), state(1, true));
        trial.bagState(a.player(), state(2, false));
        trial.bagState(a.player(), state(3, true));
        trial.tick(50, this);
        trial.join(a);
        trial.bagState(a.player(), state(2, false));
        trial.bagState(a.player(), state(4, true));
        trial.tick(100, this);
        trial.bagState(a.player(), state(5, false));
        trial.bagState(a.player(), state(5, true));
        trial.tick(150, this);
        trial.bagState(a.player(), state(6, true));
        trial.bagState(a.player(), state(7, false));
        trial.tick(200, this);
        trial.tick(250, this);
        assertEquals(List.of(sound(50, 1), sound(200, 2)), heard(a));
    }

    @Test void currentServerPositionAndRoomDetermineRemoteDelivery() {
        trial.join(a);
        trial.join(b);
        at(b, -11);
        trial.tick(0, this);
        trial.bagState(a.player(), state(1, true));
        trial.tick(50, this);
        trial.bagState(a.player(), state(2, false));
        trial.bagState(a.player(), state(3, true));
        at(b, 5); // Same distance, now inside the cabin.
        trial.tick(100, this);
        trial.bagState(a.player(), state(4, false));
        trial.bagState(a.player(), state(5, true));
        at(b, -35);
        trial.tick(150, this);
        assertEquals(List.of(sound(50, 1), sound(100, 2), sound(150, 3)), heard(a));
        assertEquals(2, heard(b).size());
        assertFalse(heard(b).getFirst().own());
        assertEquals(.5f, heard(b).getFirst().gain(), 1e-6);
        assertTrue(heard(b).getLast().gain() < .5f);
    }

    @Test void otherMapAndOtherSendersCannotCauseOrReceiveAnOpening(@TempDir Path dir) throws IOException {
        var library = new MapLibrary(dir);
        var west = new Box(-4, 60, 0, -2, 63, 2);
        var east = new Box(9, 60, 0, 11, 63, 2);
        library.save("other", new MapLayout(1, WORLD.toString(), List.of(
                new Zone(SPAWN, "west", west, null, null, false, 0),
                new Zone(EXIT, "west", west, null, null, false, 1000),
                new Zone(SPAWN, "east", east, null, null, false, 0),
                new Zone(EXIT, "east", east, null, null, false, 1000))), null);
        var trials = new MapTrials(library);
        trials.join("", a, raid, at(a, -3));
        trials.join("other", b, raid, at(b, -3));
        trials.tick(0, this);
        trials.bagState(b.player(), state(1, true));
        trials.bagState(a.player(), new BagChannel.State(b.session(), a.subscription(), raid, 1, true));
        trials.bagState(a.player(), new BagChannel.State(a.session(), b.subscription(), raid, 1, true));
        trials.bagState(a.player(), new BagChannel.State(a.session(), a.subscription(), UUID.randomUUID(), 1, true));
        trials.tick(50, this);
        assertTrue(sent.isEmpty());
        trials.bagState(a.player(), state(1, true));
        trials.tick(100, this);
        assertEquals(List.of(sound(100, 1)), heard(a));
        assertTrue(heard(b).isEmpty());
    }

    @Test void replacingAVisitOrLosingTheActorDropsPendingOpenings() {
        trial.join(a);
        trial.join(b);
        at(b, -2);
        trial.tick(0, this);
        trial.bagState(a.player(), state(1, true));
        var next = new Listener(a.player(), a.session(), UUID.randomUUID());
        trial.join(next);
        at(next, -3);
        trial.tick(50, this);
        trial.bagState(a.player(), state(2, true));
        trial.tick(100, this);
        trial.bagState(a.player(), new BagChannel.State(next.session(), next.subscription(), raid, 1, true));
        positions.remove(next);
        trial.tick(150, this);
        assertTrue(sent.isEmpty());
        assertTrue(states.get(next).ended());
    }

    @Test void clientTracksOnlyActualScreenTransitionsAndDoesNotReplayAfterExit() {
        var inbox = new MapInbox();
        var clock = new EnvironmentInbox.Reading(a.subscription(), round.timeline(), 1000);
        inbox.begin(a.subscription());
        assertNull(inbox.bagState(true));
        trial.join(a);
        trial.tick(0, this);
        assertTrue(inbox.accept(a.session(), clock, states.get(a)));
        assertNull(inbox.bagState(false));
        assertEquals(state(1, true), inbox.bagState(true));
        assertNull(inbox.bagState(true));
        assertEquals(state(2, false), inbox.bagState(false));
        assertTrue(inbox.accept(a.session(), clock, sound(1000, 1)));
        positions.remove(a);
        trial.tick(1000, this);
        assertTrue(inbox.accept(a.session(), clock, states.get(a)));
        assertNull(inbox.bagState(true));
        assertNull(inbox.pollBag(1000));
        assertFalse(inbox.accept(a.session(), clock, sound(1000, 2)));
    }

    @Test void clientQueuesBoundedFreshSoundsIndependentlyOfSteps() {
        var inbox = new MapInbox();
        var clock = new EnvironmentInbox.Reading(a.subscription(), round.timeline(), 1000);
        inbox.begin(a.subscription());
        trial.join(a);
        trial.tick(0, this);
        assertTrue(inbox.accept(a.session(), clock, states.get(a)));
        assertFalse(inbox.accept(a.session(), null, sound(1000, 1)));
        assertFalse(inbox.accept(b.session(), clock, sound(1000, 1)));
        assertFalse(inbox.accept(a.session(), clock, sound(2501, 1)));
        assertFalse(inbox.accept(a.session(), clock, sound(649, 1)));
        assertFalse(inbox.accept(a.session(), clock, sound(1000, 1)));
        for (int seq = 2; seq <= 34; seq++) assertTrue(inbox.accept(a.session(), clock, sound(1000, seq)));
        assertFalse(inbox.accept(a.session(), clock, sound(1000, 34)));
        inbox.bindSteps(a.player());
        var step = new StepChannel(a.session(), a.subscription(), raid, 1000, 1, Surface.WOOD, Gait.WALK, 1, true);
        assertTrue(inbox.accept(a.session(), clock, step));
        assertEquals(sound(1000, 3), inbox.pollBag(1350));
        assertEquals(step, inbox.pollStep(1350));
        assertNull(inbox.pollBag(1351));
        assertTrue(inbox.accept(a.session(), clock, sound(1000, 35)));
        inbox.begin(b.subscription());
        assertNull(inbox.pollBag(1000));
        assertFalse(inbox.accept(a.session(), clock, sound(1000, 36)));
    }
}
