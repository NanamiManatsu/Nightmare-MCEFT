package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Outcome.*;
import static io.github.nanamimanatsu.mceft.storage.FieldTemplate.*;
import static org.junit.jupiter.api.Assertions.*;

class FieldMotionTest extends FieldFixture {
    @Test void simultaneousMovesShareOneRevisionAndOneClock() throws Exception {
        startPool();
        var pair = team(1);
        var run = start(pair);
        var poses = new HashMap<Session, Point>();
        poses.put(pair.leader(), EXIT);
        poses.put(pair.partner(), HALL);
        var pending = fields.drive(run.stamp(), poses);
        poses.clear();
        var tick = await(pending);
        assertEquals(run.stamp().sequence() + 1, tick.stamp().sequence());
        assertEquals(50, tick.scene().elapsedMs());
        var a = tick.scene().bodies().getFirst();
        assertEquals(EXIT, a.position());
        assertEquals(50, a.enteredMs());
        assertEquals(HALL, tick.scene().bodies().getLast().position());
        rejects(STALE_FIELD, fields.drive(run.stamp(), Map.of(pair.partner(), EXIT)));
        assertEquals(tick, current(WEST));
        closePool();
        openPool();
        assertEquals(tick, verify(current(WEST)));
    }

    @Test void invalidParticipantRejectsWholeBatchAndKeepsBothSites() throws Exception {
        startPool();
        var west = team(1);
        var east = team(2);
        var a = start(west);
        var b = start(east);
        rejects(FORBIDDEN, fields.drive(a.stamp(), Map.of(west.leader(), EXIT, east.partner(), HALL)));
        await(store.connect(B));
        rejects(STALE_CONNECTION, fields.drive(a.stamp(), Map.of(west.leader(), EXIT, west.partner(), EXIT)));
        assertEquals(a, current(WEST));
        assertEquals(b, current(EAST));
    }

    @Test void twoWritersCannotStepTheClockTwice() throws Exception {
        startPool();
        var pair = team(1);
        var run = start(pair);
        var p = fields.drive(run.stamp(), Map.of(pair.leader(), EXIT));
        var q = fields.drive(run.stamp(), Map.of(pair.partner(), EXIT));
        var applied = await(p);
        rejects(STALE_FIELD, q);
        assertEquals(50, applied.scene().elapsedMs());
        assertEquals(run.scene().bodies().getLast(), applied.scene().bodies().getLast());
        assertEquals(applied, current(WEST));
    }

    @Test void offlineBodyKeepsExitWhileOnlinePlayerLeavesTheZone() throws Exception {
        startPool();
        var pair = team(1);
        var run = start(pair);
        var entered = await(fields.drive(run.stamp(), Map.of(pair.leader(), EXIT, pair.partner(), EXIT)));
        await(store.disconnect(pair.partner()));
        var before = await(fields.advance(entered.stamp(), 10_000));
        var next = await(fields.drive(before.stamp(), Map.of(pair.leader(), HALL)));
        assertEquals(10_050, next.scene().elapsedMs());
        assertEquals(ALIVE, next.scene().bodies().getFirst().outcome());
        assertEquals(-1, next.scene().bodies().getFirst().enteredMs());
        assertEquals(EXTRACTED, next.scene().bodies().getLast().outcome());
        var late = await(store.connect(B));
        rejects(FORBIDDEN, fields.drive(next.stamp(), Map.of(late, HALL)));
        assertEquals(next, current(WEST));
    }

    @Test void lastTickCannotStretchDeadline() throws Exception {
        startPool();
        var pair = team(1);
        var begin = start(pair);
        var almost = await(fields.advance(begin.stamp(), END - 1));
        var end = await(fields.drive(almost.stamp(), Map.of()));
        assertEquals(END, end.scene().elapsedMs());
        assertEquals(Phase.SEALED, end.phase());
        assertTrue(end.scene().bodies().stream().allMatch(b -> b.outcome() == MISSING));
        rejects(FIELD_BUSY, fields.drive(end.stamp(), Map.of()));
    }
}
