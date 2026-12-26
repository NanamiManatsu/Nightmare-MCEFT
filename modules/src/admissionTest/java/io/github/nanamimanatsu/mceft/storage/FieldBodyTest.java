package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Outcome.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Phase.*;
import static io.github.nanamimanatsu.mceft.storage.FieldTemplate.*;
import static org.junit.jupiter.api.Assertions.*;

class FieldBodyTest extends FieldFixture {
    @Test void sameCoordinatesDoNotShareDoorsLootWeatherTimeOrListeners() throws Exception {
        startPool();
        var t = team(1);
        var west = start(t);
        var s = team(2);
        var east = start(s);
        assertEquals(west.scene().bodies().getFirst().position(), east.scene().bodies().getFirst().position());
        assertNotEquals(west.scene().loot(), east.scene().loot());
        assertNotEquals(west.scene().sentry(), east.scene().sentry());
        rejects(FORBIDDEN, fields.move(s.leader(), west.stamp(), HALL));
        rejects(FORBIDDEN, fields.sample(west.stamp(), east.scene().bodies().getFirst().participation(), HALL, 2));
        var take = fields.environment(west.stamp(), Weather.RAIN, true, true, true);
        var sameTick = fields.environment(west.stamp(), Weather.CLEAR, false, false, true);
        var changed = await(take);
        rejects(STALE_FIELD, sameTick);
        rejects(FIELD_BUSY, fields.environment(changed.stamp(), Weather.CLEAR, false, false, true));
        var later = await(fields.advance(changed.stamp(), 3000));
        rejects(STALE_FIELD, fields.advance(later.stamp(), 2999));
        assertEquals(east, current(EAST));
        rejects(FORBIDDEN, fields.subscribe(s.leader(), west.key()));
        var left = await(fields.subscribe(t.leader(), west.key()));
        var right = await(fields.subscribe(s.leader(), east.key()));
        assertEquals(List.of(left), await(fields.listeners(west.key())));
        assertFalse(await(fields.accepts(later.stamp(), right)));
        assertTrue(await(fields.accepts(later.stamp(), left)));
        assertEquals(List.of(right), await(fields.listeners(east.key())));
        var view = await(fields.presence(t.partner())).orElseThrow();
        var live = view.live().orElseThrow();
        assertTrue(live.map().markers("ai").isEmpty());
        assertTrue(live.map().markers("loot").isEmpty());
        assertEquals(WEST, live.map().dimension());
        assertEquals(Weather.RAIN, live.weather());
        assertEquals(3000, view.elapsedMs());
        closePool();
        openPool();
        assertEquals(later, current(WEST));
        assertEquals(east, current(EAST));
    }

    @Test void reconnectReturnsOneBodyAndRejectsStaleInputAndDelayedSound() throws Exception {
        startPool();
        var t = team(1);
        var first = start(t);
        var id = first.scene().bodies().getFirst().participation();
        var original = await(fields.subscribe(t.leader(), first.key()));
        var partner = await(fields.subscribe(t.partner(), first.key()));
        var moved = await(fields.move(t.leader(), first.stamp(), HALL));
        await(store.disconnect(t.leader()));
        assertEquals(List.of(partner), await(fields.listeners(first.key())));
        var hurt = await(fields.sample(moved.stamp(), id, HALL, 6));
        var second = await(store.connect(A));
        var view = await(fields.presence(second)).orElseThrow();
        assertEquals(14, view.self().health());
        assertEquals(id, view.self().participation());
        assertEquals(HALL, view.self().position());
        assertEquals(hurt.stamp(), view.stamp());
        assertTrue(view.controls());
        assertFalse(await(fields.accepts(hurt.stamp(), original)));
        rejects(STALE_CONNECTION, fields.move(t.leader(), hurt.stamp(), EXIT));
        var third = await(store.connect(A));
        rejects(STALE_CONNECTION, fields.move(second, hurt.stamp(), EXIT));
        rejects(STALE_CONNECTION, store.disconnect(second));
        assertEquals(view, await(fields.presence(third)).orElseThrow());
        var active = await(fields.subscribe(third, first.key()));
        assertEquals(List.of(active, partner), await(fields.listeners(first.key())));
        closePool();
        openPool();
        rejects(STALE_CONNECTION, fields.presence(third));
        var fourth = await(store.connect(A));
        rejects(FIELD_UNVERIFIED, fields.presence(fourth));
        rejects(FIELD_UNVERIFIED, fields.move(fourth, hurt.stamp(), EXIT));
        assertTrue(await(fields.listeners(first.key())).isEmpty());
        verify(hurt);
        assertEquals(view, await(fields.presence(fourth)).orElseThrow());
        assertEquals(2, current(WEST).scene().bodies().size());
    }

    @Test void offlineDeathAndExitCountdownSurviveServerRestartAndAiOnlyDoesNotReleaseEarly() throws Exception {
        startPool();
        var t = team(1);
        var run = start(t);
        var a = run.scene().bodies().getFirst().participation();
        var b = run.scene().bodies().getLast().participation();
        run = await(fields.move(t.leader(), run.stamp(), EXIT));
        run = await(fields.advance(run.stamp(), 5_000));
        await(store.disconnect(t.leader()));
        await(store.disconnect(t.partner()));
        run = await(fields.sample(run.stamp(), b, HALL, 20));
        closePool();
        openPool();
        verify(run);
        run = await(fields.advance(run.stamp(), 9_999));
        assertEquals(ALIVE, run.scene().body(a).outcome());
        run = await(fields.advance(run.stamp(), 10_000));
        assertEquals(EXTRACTED, run.scene().body(a).outcome());
        assertEquals(DEAD, run.scene().body(b).outcome());
        assertEquals(RUNNING, run.phase());
        var rejoined = await(store.connect(B));
        assertFalse(await(fields.presence(rejoined)).orElseThrow().controls());
        rejects(FORBIDDEN, fields.move(rejoined, run.stamp(), EXIT));
        rejects(FORBIDDEN, fields.sample(run.stamp(), a, HALL, 1));
        assertTrue(await(fields.listeners(run.key())).isEmpty());
        run = await(fields.advance(run.stamp(), END - 1));
        rejects(FIELD_BUSY, fields.beginCleanup(run.stamp()));
        var clean = drain(run);
        await(fields.finishCleanup(clean.stamp(), true));
        var fresh = start(team(2));
        rejects(FORBIDDEN, fields.subscribe(rejoined, fresh.key()));
        rejects(STALE_FIELD, fields.subscribe(rejoined, run.key()));
        assertTrue(await(fields.listeners(run.key())).isEmpty());
        var result = await(fields.presence(await(store.connect(A)))).orElseThrow();
        assertEquals(EXTRACTED, result.self().outcome());
        assertNotEquals(fresh.key(), result.stamp().key());
        assertFalse(result.controls());
    }

    @Test void displacementResetsHoldAndCompletionAtDeadlineWinsOverTimeout() throws Exception {
        startPool();
        var t = team(1);
        var run = start(t);
        var a = run.scene().bodies().getFirst().participation();
        var b = run.scene().bodies().getLast().participation();
        run = await(fields.move(t.leader(), run.stamp(), EXIT));
        await(store.disconnect(t.leader()));
        run = await(fields.advance(run.stamp(), 9_999));
        run = await(fields.sample(run.stamp(), a, HALL, 0));
        assertEquals(-1, run.scene().body(a).enteredMs());
        run = await(fields.advance(run.stamp(), END - 10_000));
        run = await(fields.sample(run.stamp(), a, EXIT, 0));
        run = await(fields.advance(run.stamp(), END - 9_999));
        run = await(fields.sample(run.stamp(), b, EXIT, 0));
        run = await(fields.advance(run.stamp(), END + 1000));
        assertEquals(END, run.scene().elapsedMs());
        assertEquals(SEALED, run.phase());
        assertEquals(EXTRACTED, run.scene().body(a).outcome());
        assertEquals(MISSING, run.scene().body(b).outcome());
        rejects(FIELD_BUSY, fields.advance(run.stamp(), END));
    }

    @Test void newerSubscriptionAndWorldCheckInvalidateQueuedMessages() throws Exception {
        startPool();
        var t = team(1);
        var initial = start(t);
        var a = await(fields.subscribe(t.leader(), initial.key()));
        var b = await(fields.subscribe(t.leader(), initial.key()));
        assertEquals(a.connection(), b.connection());
        assertNotEquals(a.subscription(), b.subscription());
        assertFalse(await(fields.accepts(initial.stamp(), a)));
        assertTrue(await(fields.accepts(initial.stamp(), b)));
        var moved = await(fields.advance(initial.stamp(), 250));
        assertFalse(await(fields.accepts(initial.stamp(), b)));
        await(fields.verify(moved.stamp(), false));
        assertFalse(await(fields.accepts(moved.stamp(), b)));
        rejects(FIELD_UNVERIFIED, fields.subscribe(t.leader(), initial.key()));
        verify(moved);
        assertTrue(await(fields.listeners(initial.key())).isEmpty());
    }

    @Test void reverseRouteUsesItsOwnExitAndHold() throws Exception {
        startPool();
        var t = team(1);
        await(store.cancel(t.leader(), t.plan()));
        var other = new Plan(id(400), DEPOT.map(), Shift.SECOND, t.plan().leader(), t.plan().partner());
        ready(store, t.leader(), t.partner(), other);
        var run = start(new Team(t.leader(), t.partner(), other));
        var id = run.scene().bodies().getFirst().participation();
        assertTrue(run.scene().body(id).position().x() > 11);
        run = await(fields.move(t.leader(), run.stamp(), new Point(1.5, 64, 7.5)));
        run = await(fields.advance(run.stamp(), 3_999));
        assertEquals(ALIVE, run.scene().body(id).outcome());
        run = await(fields.advance(run.stamp(), 4_000));
        assertEquals(EXTRACTED, run.scene().body(id).outcome());
    }
}
