package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.MapChannel.Anchor;
import io.github.nanamimanatsu.mceft.MapChannel.State;
import io.github.nanamimanatsu.mceft.MapTrial.Feet;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Listener;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Progress;
import io.github.nanamimanatsu.mceft.environment.RouteLayout;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.DURATION_MS;
import static io.github.nanamimanatsu.mceft.environment.MapCourse.Gate.*;
import static io.github.nanamimanatsu.mceft.environment.MapCourse.Phase.*;
import static org.junit.jupiter.api.Assertions.*;

class MapTrialTest implements MapTrial.Players {
    private static final ResourceLocation WORLD = ResourceLocation.fromNamespaceAndPath("mceft", "trial");
    private static final Feet LEFT = new Feet(WORLD, -8.125, 67.25, -3.01);
    private static final Feet RIGHT = new Feet(WORLD, 4.5, 67.25, -3.01);
    private static final Feet MIDDLE = new Feet(WORLD, -2.5, 67.25, -3.01);
    private static final Listener A = new Listener(new UUID(1, 1), new UUID(1, 2), new UUID(1, 3));
    private static final Listener B = new Listener(new UUID(2, 1), new UUID(2, 2), new UUID(2, 3));
    private final MapTrial trial = new MapTrial(UUID.randomUUID(), LEFT);
    private final Map<Listener, Feet> positions = new HashMap<>();
    private final Map<Listener, State> delivered = new HashMap<>();

    @Override public Feet locate(Listener listener) { return positions.get(listener); }

    @Override public void send(Listener listener, State state) {
        assertEquals(listener.session(), state.session());
        assertEquals(listener.subscription(), state.subscription());
        assertNull(delivered.put(listener, state), "At most one update per listener per tick");
    }

    private void tick(long elapsedMs, Listener... recipients) {
        delivered.clear();
        trial.tick(elapsedMs, this);
        assertEquals(Set.of(recipients), delivered.keySet());
        for (var state : delivered.values()) {
            assertEquals(trial.raid(), state.raid());
            assertEquals(elapsedMs, state.elapsedMs());
        }
    }

    private void join(Listener listener, Feet position) {
        trial.join(listener);
        positions.put(listener, position);
    }

    @Test void sharedOriginUsesFlooredCoordinatesButEachPlayerGetsTheirOwnExit() {
        join(A, LEFT);
        join(B, RIGHT);
        tick(0, A, B);
        var anchor = new Anchor(WORLD, -6, 67, -4);
        assertEquals(anchor, delivered.get(A).anchor());
        assertEquals(anchor, delivered.get(B).anchor());
        var route = RouteLayout.demo();
        assertEquals(4, anchor.center(route.gate(delivered.get(A).progress().exit()).exit()).x());
        assertEquals(-9, anchor.center(route.gate(delivered.get(B).progress().exit()).exit()).x());
        positions.put(A, RIGHT);
        tick(1000, A);
        positions.put(B, LEFT);
        tick(2000, A, B);
        assertEquals(new Progress(COUNTDOWN, WEST, 7000), delivered.get(A).progress());
        assertEquals(new Progress(COUNTDOWN, EAST, 8000), delivered.get(B).progress());
        tick(9000, A, B);
        assertEquals(EXTRACTED, delivered.get(A).progress().phase());
        assertEquals(1000, delivered.get(B).progress().remainingMs());
        tick(10_000, B);
        assertEquals(EXTRACTED, delivered.get(B).progress().phase());
        tick(10_001);
    }

    @Test void sendOnlyWhenPhaseOrDisplayedTenthChangesButSampleEveryTick() {
        join(A, MIDDLE);
        tick(0, A);
        assertEquals(SEEK_SPAWN, delivered.get(A).progress().phase());
        tick(50);
        positions.put(A, LEFT);
        tick(100, A);
        tick(140);
        positions.put(A, RIGHT);
        tick(200, A);
        tick(250);
        tick(299);
        tick(300, A);
        assertEquals(7900, delivered.get(A).progress().remainingMs());
        // A brief departure within one displayed tenth still cancels the hold.
        positions.put(A, MIDDLE);
        tick(340, A);
        assertEquals(TRAVELLING, delivered.get(A).progress().phase());
        positions.put(A, RIGHT);
        tick(380, A);
        assertEquals(8000, delivered.get(A).progress().remainingMs());
        tick(8380, A);
        assertTrue(delivered.get(A).ended());
        tick(8400);
    }

    @Test void subscriptionRefreshKeepsHoldButNewSessionAndDisconnectResetIt() {
        join(A, LEFT);
        tick(0, A);
        positions.put(A, RIGHT);
        tick(1000, A);
        var refresh = new Listener(A.player(), A.session(), UUID.randomUUID());
        join(refresh, RIGHT);
        trial.leave(A);
        tick(2000, refresh);
        assertEquals(7000, delivered.get(refresh).progress().remainingMs());
        var replacement = new Listener(A.player(), UUID.randomUUID(), UUID.randomUUID());
        join(replacement, RIGHT);
        trial.leave(refresh);
        tick(3000, replacement);
        assertEquals(new Progress(COUNTDOWN, WEST, 8000), delivered.get(replacement).progress());
        trial.disconnect(A.player());
        tick(9000);
        var reconnect = new Listener(A.player(), UUID.randomUUID(), UUID.randomUUID());
        join(reconnect, RIGHT);
        tick(12_000, reconnect);
        assertEquals(new Progress(COUNTDOWN, WEST, 8000), delivered.get(reconnect).progress());
        trial.leave(reconnect);
        tick(25_000);
    }

    @Test void changingDimensionOrLosingThePlayerAbortsOnlyThatListener() {
        join(A, LEFT);
        join(B, LEFT);
        tick(0, A, B);
        positions.put(A, RIGHT);
        positions.put(B, RIGHT);
        tick(1000, A, B);
        positions.put(A, new Feet(ResourceLocation.fromNamespaceAndPath("mceft", "other"), 4.5, 67.25, -3.01));
        tick(2000, A, B);
        assertTrue(delivered.get(A).ended());
        assertNull(delivered.get(A).anchor());
        assertNull(delivered.get(A).progress());
        assertEquals(7000, delivered.get(B).progress().remainingMs());
        positions.remove(B);
        tick(3000, B);
        assertTrue(delivered.get(B).ended());
        tick(8000);
        join(A, RIGHT);
        tick(9000, A);
        assertEquals(new Progress(COUNTDOWN, WEST, 8000), delivered.get(A).progress());
    }

    @Test void delayedRoundEndDeliversTheExactDeadlineOnceToBothPlayers() {
        var rounds = new EnvironmentRounds();
        rounds.join(A, 0, 0);
        rounds.join(B, 0, 0);
        join(A, LEFT);
        join(B, LEFT);
        tick(0, A, B);
        positions.put(A, RIGHT);
        tick(DURATION_MS - 8000, A);
        positions.put(B, RIGHT);
        tick(DURATION_MS - 7999, B);
        rounds.tick(DURATION_MS + 250);
        tick(rounds.elapsedMs(), A, B);
        assertEquals(DURATION_MS, delivered.get(A).elapsedMs());
        assertEquals(EXTRACTED, delivered.get(A).progress().phase());
        assertEquals(EXPIRED, delivered.get(B).progress().phase());
        tick(rounds.elapsedMs());
    }
}
