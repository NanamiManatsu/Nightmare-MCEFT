package io.github.nanamimanatsu.mceft.environment;

import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Listener;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Round;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Update;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment.Keyframe;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.DURATION_MS;
import static org.junit.jupiter.api.Assertions.*;

class EnvironmentRoundsTest {
    private static final Listener A = new Listener(new UUID(1, 1), new UUID(1, 2), new UUID(1, 3));
    private static final Listener B = new Listener(new UUID(2, 1), new UUID(2, 2), new UUID(2, 3));
    private final EnvironmentRounds rounds = new EnvironmentRounds();

    @Test void lateJoinUsesTheOriginalClockAndOnlyOneUpdatePerRoundSecond() {
        long start = 147;
        var first = rounds.join(A, start, 3600);
        assertEquals(0, first.elapsedMs());
        assertFalse(first.ended());
        assertTrue(rounds.tick(start + 999).isEmpty());
        assertEquals(List.of(new Update(A, first.round(), 1000)), rounds.tick(start + 1000));
        var second = rounds.join(B, start + 1540, 45_000);
        assertEquals(first.round(), second.round());
        assertEquals(1540, second.elapsedMs());
        assertTrue(rounds.tick(start + 1999).isEmpty());
        var updates = rounds.tick(start + 2000);
        assertEquals(List.of(new Update(A, first.round(), 2000), new Update(B, first.round(), 2000)), updates);
        assertEquals(10 * 3600 + 14, second.round().timeline().at(2).secondOfDay());
        assertTrue(rounds.tick(start + 2000).isEmpty());
        assertTrue(rounds.tick(start + 500).isEmpty());
        var delayed = rounds.tick(start + 9567);
        assertEquals(2, delayed.size());
        assertTrue(delayed.stream().allMatch(update -> update.elapsedMs() == 9567));
    }

    @Test void disconnectAndEmptyRoundDoNotRestartWeather() {
        var initial = rounds.join(A, 500, 100);
        var forecast = initial.round().timeline();
        assertEquals(0, forecast.at(0).rain());
        assertTrue(forecast.at(35).rain() > .7);
        assertTrue(forecast.at(35).wind() > forecast.at(0).wind());
        assertEquals(0, forecast.at(55).rain());
        assertTrue(forecast.at(600).rain() > 0);
        rounds.disconnect(A.player());
        assertTrue(rounds.tick(10_000).isEmpty());
        var reconnect = new Listener(A.player(), UUID.randomUUID(), UUID.randomUUID());
        var resumed = rounds.join(reconnect, 35_500, 135);
        assertEquals(initial.round(), resumed.round());
        assertEquals(35_000, resumed.elapsedMs());
        rounds.leave(reconnect);
        assertTrue(rounds.tick(36_500).isEmpty());
        assertEquals(initial.round(), rounds.join(B, 55_500, 155).round());
    }

    @Test void leaveMustMatchPlayerSessionAndSubscription() {
        var round = rounds.join(A, 0, 0).round();
        rounds.join(B, 0, 0);
        var replacement = new Listener(A.player(), A.session(), UUID.randomUUID());
        rounds.join(replacement, 1, 1);
        rounds.leave(A);
        rounds.leave(new Listener(B.player(), replacement.session(), replacement.subscription()));
        rounds.leave(new Listener(A.player(), B.session(), replacement.subscription()));
        assertEquals(List.of(new Update(replacement, round, 1000), new Update(B, round, 1000)), rounds.tick(1000));
        rounds.disconnect(B.player());
        assertEquals(List.of(new Update(replacement, round, 2000)), rounds.tick(2000));
        rounds.leave(replacement);
        assertTrue(rounds.tick(3000).isEmpty());
    }

    @Test void deadlineNotifiesOnceAndCannotBeOverwrittenByAnEarlyJoin() {
        var prior = rounds.join(A, 1234, 0).round();
        rounds.join(B, 1234, 0);
        long end = 1234 + DURATION_MS;
        assertFalse(rounds.tick(end - 1).getFirst().ended());
        assertThrows(IllegalStateException.class, () -> rounds.join(A, end, 1800));
        var terminal = rounds.tick(end);
        assertEquals(List.of(new Update(A, prior, DURATION_MS), new Update(B, prior, DURATION_MS)), terminal);
        assertTrue(terminal.stream().allMatch(Update::ended));
        assertTrue(rounds.tick(end).isEmpty());
        var fresh = rounds.join(A, end, 1800);
        assertEquals(0, fresh.elapsedMs());
        assertNotEquals(prior.id(), fresh.round().id());
        assertEquals(1800, fresh.round().unixSeconds());
        assertEquals(List.of(new Update(A, fresh.round(), DURATION_MS)), rounds.tick(end + DURATION_MS + 55));
    }

    @Test void separateServersAndExpiredEmptyRoundsNeverShareIdsOrListeners() {
        var other = new EnvironmentRounds();
        var first = rounds.join(A, 0, 0).round();
        var independent = other.join(A, 0, 0).round();
        assertNotEquals(first.id(), independent.id());
        rounds.disconnect(A.player());
        assertTrue(rounds.tick(DURATION_MS).isEmpty());
        assertNotEquals(first.id(), rounds.join(B, DURATION_MS, 1800).round().id());
        assertEquals(List.of(new Update(A, independent, 1500)), other.tick(1500));
    }

    @Test void roundsValidateForecastAndUpdateBoundsBeforePublication() {
        var frames = new ArrayList<Keyframe>();
        for (int i = 0; i < 64; i++) frames.add(new Keyframe(i, 0, 0, 0));
        var round = new Round(A.player(), 0, frames);
        frames.add(new Keyframe(64, 0, 0, 0));
        assertEquals(64, round.forecast().size());
        assertThrows(UnsupportedOperationException.class, () -> round.forecast().clear());
        assertThrows(IllegalArgumentException.class, () -> new Round(A.player(), 0, frames));
        assertThrows(IllegalArgumentException.class, () -> new Round(A.player(), 0, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Round(A.player(), 0, List.of(frames.get(1))));
        assertThrows(IllegalArgumentException.class, () ->
                new Round(A.player(), 0, List.of(frames.getFirst(), frames.getFirst())));
        assertThrows(NullPointerException.class, () -> new Listener(A.player(), A.session(), null));
        assertThrows(NullPointerException.class, () -> new Update(null, round, 0));
        assertThrows(NullPointerException.class, () -> new Update(A, null, 0));
        assertThrows(IllegalArgumentException.class, () -> new Update(A, round, -1));
        assertThrows(IllegalArgumentException.class, () -> new Update(A, round, DURATION_MS + 1));
    }
}
