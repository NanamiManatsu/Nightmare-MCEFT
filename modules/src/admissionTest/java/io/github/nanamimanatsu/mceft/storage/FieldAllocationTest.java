package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Phase.*;
import static io.github.nanamimanatsu.mceft.storage.FieldTemplate.*;
import static org.junit.jupiter.api.Assertions.*;

class FieldAllocationTest extends FieldFixture {
    @Test void allocationsRequireWorldChecksAndCannotBypassAtomicTeamCommit() throws Exception {
        openPool();
        var t = team(1);
        assertTrue(await(fields.reserve(t.leader(), t.plan())).isEmpty());
        var empty = verify(current(WEST));
        rejects(FORBIDDEN, fields.reserve(t.partner(), t.plan()));
        var first = reserve(t);
        assertEquals(1, first.key().batch());
        assertEquals(first, reserve(t));
        rejects(STALE_FIELD, fields.verify(empty.stamp(), true));
        rejects(FIELD_UNVERIFIED, store.commit(t.leader(), t.plan()));
        rejects(FIELD_UNVERIFIED, fields.commit(t.leader(), t.plan(), first.stamp()));
        assertPrepared(store, t.leader(), t.partner());
        verify(first);
        var one = fields.commit(t.leader(), t.plan(), first.stamp());
        var two = fields.commit(t.leader(), t.plan(), first.stamp());
        assertEquals(await(one), await(two));
        assertEquals(await(one).raid(), reserve(t).key().raid());
        var forged = new Stamp(new Key(EAST, 1, first.key().raid()), 0);
        rejects(STALE_FIELD, fields.commit(t.leader(), t.plan(), forged));
        assertEquals(RUNNING, current(WEST).phase());
        assertEquals(FREE, current(EAST).phase());
        assertInstanceOf(InRaid.class, await(store.view(t.partner())));
    }

    @Test void twoSitesFullPreservesFifoAndDuplicateRetryNeverEvictsAnOfflineTeam() throws Exception {
        startPool();
        var t = team(1);
        var west = start(t);
        await(store.disconnect(t.leader()));
        await(store.disconnect(t.partner()));
        var east = start(team(2));
        var next = team(3);
        var last = team(4);
        for (var waiting : java.util.List.of(next, next, last)) {
            assertTrue(await(fields.reserve(waiting.leader(), waiting.plan())).isEmpty());
            assertInstanceOf(Preparation.class, await(store.view(waiting.partner())));
        }
        assertEquals(west, current(WEST));
        assertNotEquals(west.key().raid(), east.key().raid());
        var clean = drain(west);
        var retired = await(fields.finishCleanup(clean.stamp(), true));
        assertTrue(await(fields.reserve(last.leader(), last.plan())).isEmpty());
        var replacement = reserve(next);
        assertEquals(WEST, replacement.key().dimension());
        assertEquals(2, replacement.key().batch());
        assertEquals(west.key(), reserve(newLogin(t)).key());
        assertEquals(east, current(EAST));
        rejects(STALE_FIELD, fields.finishCleanup(clean.stamp(), true));
        rejects(STALE_FIELD, fields.verify(retired.stamp(), true));
        rejects(STALE_FIELD, fields.advance(west.stamp(), 1));
        assertEquals(replacement, current(WEST));
    }

    private Team newLogin(Team old) {
        return new Team(await(store.connect(A)), await(store.connect(B)), old.plan());
    }

    @Test void cancellationAndLostConnectionsReleaseQueueAndFencePartialWorldSetup() throws Exception {
        startPool();
        var first = team(1);
        var half = reserve(first);
        var east = start(team(2));
        var waiting = team(3);
        var last = team(4);
        assertTrue(await(fields.reserve(waiting.leader(), waiting.plan())).isEmpty());
        assertTrue(await(fields.reserve(last.leader(), last.plan())).isEmpty());
        await(store.cancel(waiting.partner(), waiting.plan()));
        rejects(CANCELLED, fields.reserve(waiting.leader(), waiting.plan()));
        await(store.disconnect(first.partner()));
        assertEquals(CLEANING, current(WEST).phase());
        rejects(CANCELLED, fields.commit(first.leader(), first.plan(), half.stamp()));
        assertInstanceOf(Preparation.class, await(store.view(first.leader())));
        assertTrue(await(fields.reserve(last.leader(), last.plan())).isEmpty());
        await(fields.finishCleanup(current(WEST).stamp(), true));
        assertEquals(2, reserve(last).key().batch());
        assertEquals(east, current(EAST));
    }

    @Test void onlyTheCurrentCleanupAttemptCanReleaseAfterRestart() throws Exception {
        startPool();
        var running = start(team(1));
        rejects(FIELD_BUSY, fields.beginCleanup(running.stamp()));
        var sealed = await(fields.advance(running.stamp(), END));
        rejects(FIELD_BUSY, fields.beginCleanup(sealed.stamp()));
        var a = sealed.scene().bodies().getFirst().participation();
        var b = sealed.scene().bodies().getLast().participation();
        var half = await(fields.acknowledge(sealed.stamp(), a));
        assertEquals(half, await(fields.acknowledge(half.stamp(), a)));
        rejects(FIELD_BUSY, fields.beginCleanup(half.stamp()));
        var all = await(fields.acknowledge(half.stamp(), b));
        var attempt = await(fields.beginCleanup(all.stamp()));
        closePool();
        openPool();
        assertEquals(attempt, current(WEST));
        var dirty = await(fields.finishCleanup(attempt.stamp(), false));
        assertEquals(ISOLATED, current(WEST).phase());
        var retry = await(fields.beginCleanup(dirty.stamp()));
        rejects(STALE_FIELD, fields.finishCleanup(attempt.stamp(), true));
        var retired = await(fields.finishCleanup(retry.stamp(), true));
        closePool();
        openPool();
        assertEquals(retired, current(WEST));
        var next = team(2);
        assertTrue(await(fields.reserve(next.leader(), next.plan())).isEmpty());
        verify(retired);
        assertEquals(2, reserve(next).key().batch());
    }

    @Test void losingEvenAnAbortedBatchCannotResetThePersistentCounter() throws Exception {
        startPool();
        var t = team(1);
        reserve(t);
        await(store.cancel(t.partner(), t.plan()));
        await(fields.finishCleanup(current(WEST).stamp(), true));
        closePool();
        try (var sql = new AdmissionSql(file, false, true)) {
            assertEquals(1, sql.update("DELETE FROM field_runs WHERE site=?", WEST));
        }
        assertThrows(SQLException.class, this::openPool);
    }

    @Test void oldSchemaCannotOpenFieldsAndRevisionDriftFailsClosed() throws Exception {
        startPool();
        start(team(1));
        closePool();
        assertThrows(SQLException.class, () -> AdmissionStore.open(file, catalog, 4));
        try (var sql = new AdmissionSql(file, false, true)) {
            assertEquals(1, sql.update("UPDATE field_template SET definition=json_set(definition,'$.revision',2)"));
        }
        assertThrows(SQLException.class, this::openPool);
    }

    @Test void wrongMapAndUnloadedSiteCannotBlockFreshAllocations() throws Exception {
        openPool();
        var a = await(store.connect(A));
        rejects(WRONG_TEMPLATE, store.ready(a, PLAN));
        var team = team(1);
        verify(current(EAST));
        var east = reserve(team);
        assertEquals(EAST, east.key().dimension());
        await(fields.verify(east.stamp(), false));
        rejects(FIELD_UNVERIFIED, fields.commit(team.leader(), team.plan(), east.stamp()));
        await(store.cancel(team.partner(), team.plan()));
        assertEquals(CLEANING, current(EAST).phase());
        assertPrepared(store, team.leader(), team.partner());
    }

    @Test void recoverableCommitFailureAbortsTheReservationWithoutRestart() throws Exception {
        var once = new java.util.concurrent.atomic.AtomicBoolean(true);
        store = new AdmissionStore(file, catalog, 8, true, cut -> {
            if (cut == AdmissionLedger.Cut.BEFORE_COMMIT && once.getAndSet(false)) {
                throw new IllegalStateException("Simulated write failure");
            }
        }, true);
        fields = store.fields();
        seed(store);
        verify(current(WEST));
        var t = team(1);
        var prepared = verify(reserve(t));
        assertInstanceOf(IllegalStateException.class, failure(fields.commit(t.leader(), t.plan(), prepared.stamp())));
        assertPrepared(store, t.leader(), t.partner());
        rejects(CANCELLED, store.result(t.leader(), t.plan()));
        var obligation = current(WEST);
        assertEquals(CLEANING, obligation.phase());
        await(fields.finishCleanup(obligation.stamp(), true));
        assertEquals(2, start(team(2)).key().batch());
    }

    @Test void failedResponseAfterCommitNeverAbortsAnActiveField() throws Exception {
        store = new AdmissionStore(file, catalog, 8, true, cut -> {
            if (cut == AdmissionLedger.Cut.AFTER_COMMIT) throw new IllegalStateException("Lost response");
        }, true);
        fields = store.fields();
        seed(store);
        verify(current(WEST));
        var t = team(1);
        var r = verify(reserve(t));
        assertInstanceOf(IllegalStateException.class, failure(fields.commit(t.leader(), t.plan(), r.stamp())));
        assertEquals(r.key().raid(), await(fields.commit(t.leader(), t.plan(), r.stamp())).raid());
        assertEquals(RUNNING, current(WEST).phase());
        assertInstanceOf(InRaid.class, await(store.view(t.leader())));
    }

    @Test void restartDuringPreparationRetainsWorldObligationButSpendsNothing() throws Exception {
        startPool();
        var t = team(1);
        var half = reserve(t);
        closePool();
        openPool();
        var cleanup = current(WEST);
        assertEquals(CLEANING, cleanup.phase());
        assertEquals(half.key(), cleanup.key());
        var a = await(store.connect(A));
        rejects(CANCELLED, store.result(a, t.plan()));
        assertPrepared(store, a, await(store.connect(B)));
    }
}
