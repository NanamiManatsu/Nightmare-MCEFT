package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.Maintenance.*;
import io.github.nanamimanatsu.mceft.storage.Settlement.Grade;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Gate;
import io.github.nanamimanatsu.mceft.storage.Scav.Action;
import org.junit.jupiter.api.Test;

import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Outcome.*;
import static org.junit.jupiter.api.Assertions.*;

class MaintenanceResultTest extends MaintenanceFixture {
    @Test void shortNoticeGivesNeitherAFreeTagNorFictitiousTimeOrExperience() throws Exception {
        enter();
        var found = collect();
        time(25_000);
        announce();
        assertEquals(5_000, run.remainingMs());
        assertTrue(await(maintenance.finish(a, actor(0))).isEmpty());
        await(store.disconnect(a));
        time(END);
        restart();
        var result = read(a, actor(0));
        assertEquals(Grade.SURVIVED, result.grade());
        assertEquals(0, result.experience());
        assertEquals(END, result.completedMs());
        var f = finish(0);
        assertEquals(MAINTENANCE_EXIT, f.reason());
        assertNull(f.exit());
        assertEquals(END, f.elapsedMs());
        assertTrue(find(home(a).equipment(), found).foundInRaid());
        assertFalse(find(home(a).equipment(), BAG).foundInRaid());
        assertEquals(72, find(home(a).equipment(), CELL).item().chargePercent().orElseThrow());
        assertTrue(letters().isEmpty());
        rejects(FORBIDDEN, maintenance.finish(b, actor(0)));
        restart();
        assertEquals(result, read(a, actor(0)));
        assertEquals(f, finish(0));
    }

    @Test void voluntaryExitOnOrBeforeDeadlineGetsOriginalGradeAndNamedGate() throws Exception {
        enter();
        var item = collect();
        announce();
        at(b, EXIT);
        time(10_000);
        var earlier = finish(1);
        time(20_000);
        at(a, EXIT);
        time(END);
        assertEquals(EXTRACTED, earlier.reason());
        assertEquals(earlier, finish(1));
        assertEquals(Gate.EAST, finish(0).exit());
        assertEquals(EXTRACTED, finish(0).reason());
        assertEquals(END, finish(0).elapsedMs());
        assertEquals(Grade.RUN_THROUGH, read(a, actor(0)).grade());
        assertEquals(Grade.RUN_THROUGH, read(b, actor(1)).grade());
        assertFalse(find(home(a).equipment(), item).foundInRaid());
    }

    @Test void lethalDamageOnLastInstantAndOneMillisecondTooShortAtExit() throws Exception {
        enter();
        announce();
        time(20_000);
        at(a, EXIT);
        time(20_001);
        at(b, EXIT);
        run = await(maintenance.advance(run.stamp(), END, Map.of(actor(0), 20), List.of()));
        assertEquals(DEAD, finish(0).reason());
        assertNull(finish(0).exit());
        assertEquals(Grade.DEAD, read(a, actor(0)).grade());
        assertEquals(MAINTENANCE_EXIT, finish(1).reason());
        assertNull(finish(1).exit());
        assertEquals(1, letters().size());
    }

    @Test void noEventAfterTheDeadlineAndNoDamageAfterEarlierExit() throws Exception {
        enter();
        announce();
        at(a, EXIT);
        rejects(STALE_FIELD, maintenance.advance(run.stamp(), END + 1, Map.of(actor(1), 20), List.of()));
        run = await(maintenance.advance(run.stamp(), END, Map.of(actor(0), 20), List.of()));
        assertEquals(EXTRACTED, finish(0).reason());
        assertEquals(10_000, finish(0).elapsedMs());
        assertEquals(MAINTENANCE_EXIT, finish(1).reason());
        rejects(FIELD_BUSY, fields.advance(run.stamp(), END + 1));
    }

    @Test void disconnectReconnectCanStillDieDuringCountdown() throws Exception {
        enter();
        announce();
        await(store.disconnect(a));
        time(3_000);
        a = await(store.connect(A));
        assertEquals(actor(0), await(fields.presence(a)).orElseThrow().self().participation());
        run = await(fields.sample(run.stamp(), actor(0), HALL, 20));
        var death = read(a, actor(0));
        rejects(MAINTENANCE, scavs.match(a, id(984), MAP));
        assertTrue(letters().isEmpty());
        time(END);
        assertEquals(death, read(a, actor(0)));
        assertEquals(DEAD, finish(0).reason());
        assertEquals(3_000, finish(0).elapsedMs());
        assertEquals(1, letters().size());
    }

    @Test void cancellationConnectionSwapAndWrongOwnerCannotAbandon() throws Exception {
        enter();
        var old = warn();
        rejects(FORBIDDEN, maintenance.abandon(run.stamp(), new Confirm(b, old.warning())));
        await(maintenance.cancel(a, old.warning()));
        rejects(CONFIRM_REQUIRED, maintenance.abandon(run.stamp(), old));
        var second = warn();
        reconnect();
        rejects(STALE_CONNECTION, maintenance.abandon(run.stamp(), second));
        rejects(CONFIRM_REQUIRED, maintenance.abandon(run.stamp(), new Confirm(a, second.warning())));
        assertTrue(await(maintenance.finish(a, actor(0))).isEmpty());
        var valid = warn();
        var before = run.stamp();
        run = await(maintenance.abandon(before, valid));
        rejects(STALE_FIELD, maintenance.abandon(before, valid));
        announce();
        time(END);
        restart();
        assertEquals(ABANDONED, finish(0).reason());
        assertEquals(Grade.MISSING, read(a, actor(0)).grade());
        assertEquals(2, home(a).equipment().entries().size());
        assertTrue(letters().isEmpty());
    }

    @Test void explicitAbandonmentAtTheDeadlineKeepsEarlierDropEligible() throws Exception {
        drop();
        announce();
        var leave = warn();
        run = await(maintenance.advance(run.stamp(), END, Map.of(), List.of(leave)));
        assertEquals(ABANDONED, finish(0).reason());
        assertEquals(Grade.MISSING, read(a, actor(0)).grade());
        assertEquals(2, letters().getFirst().pieces().size());
        assertEquals(MAINTENANCE_EXIT, finish(1).reason());
    }

    @Test void searchInProgressDoesNotTakeTheBagAtAutoExit() throws Exception {
        death();
        announce();
        time(END - 1);
        await(loot.begin(b, actor(1), bag()));
        time(END);
        restart();
        assertTrue(home(b).equipment().entries().isEmpty());
        assertEquals(2, letters().getFirst().pieces().size());
        assertEquals(MAINTENANCE_EXIT, finish(1).reason());
    }

    @Test void disconnectedScavAutoExitPreservesPmcResultTrayAndCooldown() throws Exception {
        death();
        join();
        take();
        var old = read(a, pmc);
        announce();
        await(store.disconnect(a));
        time(END);
        restart();
        var outcome = await(scavs.result(a, guest)).orElseThrow();
        assertEquals(MAINTENANCE_EXIT, finish(2).reason());
        assertNull(finish(2).exit());
        assertEquals(Grade.SURVIVED, outcome.grade());
        assertEquals(1, outcome.standing());
        assertEquals(NOW + 1500, outcome.availableSeconds());
        assertEquals(72, find(panel().remaining(), CELL).item().chargePercent().orElseThrow());
        assertEquals(old, read(a, pmc));
        apply(Action.TRANSFER, BAG);
        restart();
        assertEquals(outcome, await(scavs.result(a, guest)).orElseThrow());
        assertEquals(72, find(panel().tray(), CELL).item().chargePercent().orElseThrow());
        confirm(Action.DESTROY_TRAY, BAG);
        confirm(Action.SELL_REST);
        assertTrue(letters().isEmpty());
        assertEquals(0, draws);
    }
}
