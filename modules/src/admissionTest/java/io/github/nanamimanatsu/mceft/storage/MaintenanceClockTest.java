package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.Maintenance.*;
import io.github.nanamimanatsu.mceft.storage.Settlement.Grade;
import org.junit.jupiter.api.Test;

import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Outcome.*;
import static org.junit.jupiter.api.Assertions.*;

class MaintenanceClockTest extends MaintenanceFixture {
    private void boundary(long left, long expected) throws Exception {
        duration = FORTY;
        enter();
        long elapsed = FORTY - left;
        time(elapsed);
        var scene = run.scene();
        var old = run.stamp();
        var w = announce();
        assertEquals(elapsed, run.scene().elapsedMs());
        assertEquals(scene.startUnixSeconds(), run.scene().startUnixSeconds());
        assertEquals(List.of(new Target(key.raid(), elapsed, elapsed + expected)), w.targets());
        assertEquals(expected, run.remainingMs());
        rejects(STALE_FIELD, fields.advance(old, elapsed + 1));
        time(run.deadlineMs() - 1);
        assertEquals(1, run.remainingMs());
        assertEquals(w, await(maintenance.announce(NOTICE)));
        rejects(MAINTENANCE, maintenance.announce(id(551)));
        restart();
        assertEquals(1, run.remainingMs());
        assertEquals(w, await(maintenance.active()).orElseThrow());
        rejects(FIELD_BUSY, maintenance.reopen(NOTICE));
        time(FORTY + 1000);
        assertEquals(elapsed + expected, run.scene().elapsedMs());
        assertEquals(MAINTENANCE_EXIT, finish(0).reason());
        assertEquals(elapsed + expected, finish(0).elapsedMs());
        assertTrue(await(maintenance.reopen(NOTICE)).lifted());
        assertTrue(await(maintenance.announce(NOTICE)).lifted());
        assertTrue(await(maintenance.active()).isEmpty());
    }

    @Test void sixHundredAndOneSeconds() throws Exception { boundary(601_000, 600_000); }
    @Test void exactlyTenMinutes() throws Exception { boundary(600_000, 600_000); }
    @Test void shorterThanTenMinutes() throws Exception { boundary(599_000, 599_000); }
    @Test void atMinuteEighteenOfForty() throws Exception { boundary(22 * 60_000, 10 * 60_000); }
    @Test void atMinuteThirtyFourOfForty() throws Exception { boundary(6 * 60_000, 6 * 60_000); }

    @Test void interruptionNeverAdvancesTheSimulationClock() throws Exception {
        duration = FORTY;
        enter();
        time(24 * 60_000);
        now += 1200;
        restart();
        assertFalse(run.maintenance());
        assertEquals(16 * 60_000, run.remainingMs());
        assertTrue(await(maintenance.active()).isEmpty());
        time(FORTY);
        assertEquals(MISSING, finish(0).reason());
        var late = await(maintenance.announce(NOTICE));
        assertTrue(late.targets().isEmpty());
        assertEquals(Grade.MISSING, read(a, actor(0)).grade());
    }

    @Test void savedThreeMinutesRemainThreeMinutesEvenAcrossAnotherNotice() throws Exception {
        duration = FORTY;
        enter();
        time(24 * 60_000);
        var w = announce();
        time(31 * 60_000);
        now += 86_400;
        restart();
        assertEquals(180_000, run.remainingMs());
        assertEquals(w, await(maintenance.announce(NOTICE)));
        rejects(WRONG_TEMPLATE, maintenance.configure(END));
        assertEquals(180_000, current(key.dimension()).remainingMs());
    }

    @Test void activeScenesKeepTheirOwnElapsedTimeAndFutureQueueIsCancelled() throws Exception {
        duration = FORTY;
        enter();
        time(150_000);
        var other = start(team(2));
        other = await(fields.advance(other.stamp(), FORTY - 12_000));
        var waiting = team(3);
        assertTrue(await(fields.reserve(waiting.leader(), waiting.plan())).isEmpty());
        var w = announce();
        assertEquals(2, w.targets().size());
        assertEquals(600_000, run.remainingMs());
        var shortOne = current(other.key().dimension());
        assertEquals(12_000, shortOne.remainingMs());
        rejects(CANCELLED, store.result(waiting.leader(), waiting.plan()));
        rejects(MAINTENANCE, fields.reserve(waiting.leader(), waiting.plan()));
        time(FORTY);
        rejects(FIELD_BUSY, maintenance.reopen(NOTICE));
        await(fields.advance(shortOne.stamp(), FORTY));
        assertTrue(await(maintenance.reopen(NOTICE)).lifted());
        assertTrue(await(maintenance.active()).isEmpty());
    }

    @Test void preparingAndHalfReadyTeamsCannotTurnIntoRealEntries() throws Exception {
        enter();
        var pending = team(2);
        var held = verify(reserve(pending));
        var waiting = team(3);
        assertTrue(await(fields.reserve(waiting.leader(), waiting.plan())).isEmpty());
        var w = announce();
        assertEquals(1, w.targets().size());
        assertEquals(FieldRun.Phase.CLEANING, current(held.key().dimension()).phase());
        rejects(CANCELLED, fields.commit(pending.leader(), pending.plan(), held.stamp()));
        assertInstanceOf(Preparation.class, await(store.view(pending.leader())));
        assertInstanceOf(Preparation.class, await(store.view(waiting.partner())));
        var newer = new Plan(id(945), MAP, Shift.FIRST, waiting.plan().leader(), waiting.plan().partner());
        rejects(MAINTENANCE, store.ready(waiting.leader(), newer));
        restart();
        assertEquals(w, await(maintenance.active()).orElseThrow());
        assertEquals(FieldRun.Phase.CLEANING, current(held.key().dimension()).phase());
        time(END);
        await(maintenance.reopen(NOTICE));
        var leader = await(store.connect(newer.leader().player()));
        await(store.ready(leader, newer));
    }
}
