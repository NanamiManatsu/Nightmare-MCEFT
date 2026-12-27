package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.Placement;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import io.github.nanamimanatsu.mceft.storage.Loot.Move;
import io.github.nanamimanatsu.mceft.storage.Settlement.Grade;
import org.junit.jupiter.api.Test;

import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Loot.Direction.*;
import static org.junit.jupiter.api.Assertions.*;

class CampaignTest extends CampaignFixture {
    @Test void samePackMovesAcrossTwoStillAllocatedRaidsAndBackToItsFirstOwner() throws Exception {
        drop();
        var firstA = actor(0);
        var firstB = actor(1);
        var firstKey = key;
        var prior = await(store.result(b, first.plan())).orElseThrow();
        var oldA = a;
        var oldB = b;
        var oldTake = takeB();
        assertEquals(1, bob.inventory.items().size());
        await(loot.begin(b, bag()));
        time(3_000);
        await(loot.move(b, oldTake));
        rejects(VERSION_CHANGED, loot.move(a, takeA()));
        at(b, EXIT);
        assertTrue(await(results.read(b, id(1), firstB)).isEmpty());
        await(store.disconnect(b));
        time(12_999);
        assertEquals(Outcome.ALIVE, run.scene().body(firstB).outcome());
        time(13_500); // An offline survivor leaves at the deadline, not when the host reads it.
        assertEquals(Outcome.EXTRACTED, run.scene().body(firstB).outcome());
        assertTrue(run.scene().body(firstB).recorded());
        b = await(store.connect(B));
        var firstResult = read(b, firstB);
        assertEquals(13_000, firstResult.completedMs());
        assertEquals(Grade.RUN_THROUGH, firstResult.grade());
        assertEquals(firstResult, read(b, firstB));
        assertEquals(firstResult, await(results.read(b, id(988), firstB)).orElseThrow().result());
        rejects(FORBIDDEN, results.read(a, id(1), firstB));
        rejects(STALE_CONNECTION, results.read(oldB, id(1), firstB));
        assertTrue(await(fields.presence(b)).isEmpty());
        assertTrue(await(fields.presence(a)).orElseThrow().controls());
        assertFullAndEquipped(b, AWAY, 4);
        at(a, EXIT);
        time(23_500);
        assertEquals(Grade.RUN_THROUGH, read(a, firstA).grade());
        restart();
        rejects(STALE_CONNECTION, results.read(oldA, id(1), firstA));
        assertEquals(firstResult, read(b, firstB));
        assertEquals(Phase.RUNNING, run.phase());
        assertEquals(2, home(a).equipment().entries().size());
        assertFullAndEquipped(b, AWAY, 4);
        assertEquals(0, await(store.importCopies(List.of(alice, bob))));

        verify(current(FieldTemplate.EAST));
        var plan = new Plan(id(1111), FieldTemplate.DEPOT.map(), Shift.FIRST, new Member(A, 9), new Member(B, 9));
        ready(store, a, b, plan);
        run = start(new Team(a, b, plan));
        key = run.key();
        assertNotEquals(firstKey.raid(), key.raid());
        assertNotEquals(firstKey.dimension(), key.dimension());
        assertNotEquals(firstA, actor(0));
        assertNotEquals(firstB, actor(1));
        var nextB = actor(1);
        assertEquals(5, find(carried(b), BAG).item().version());
        at(a, HALL);
        at(b, HALL);
        await(loot.move(b, new Move(id(1112), key, DROP, BAG, 5, 1, 0)));
        assertEquals(firstResult, read(b, firstB));
        assertEquals(prior, await(store.result(b, first.plan())).orElseThrow());
        assertEquals(firstA, await(store.commit(a, first.plan())).participation());
        rejects(FORBIDDEN, loot.move(b, oldTake));
        rejects(FORBIDDEN, loot.nearby(a, firstKey));
        assertTrue(revealed(a).isEmpty());
        assertTrue(carried(b).entries().isEmpty());
        assertEquals(Phase.RUNNING, current(firstKey.dimension()).phase());
        var secondListener = await(fields.subscribe(b, key));
        var oldEnd = await(fields.advance(current(firstKey.dimension()).stamp(), END));
        var cleaned = await(fields.beginCleanup(oldEnd.stamp()));
        var retired = await(fields.finishCleanup(cleaned.stamp(), true));
        assertTrue(retired.available());
        assertTrue(await(fields.accepts(run.stamp(), secondListener)));
        assertEquals(firstResult, read(b, firstB));
        assertTrue(await(results.read(b, id(1), nextB)).isEmpty());
        assertEquals(6, near(a).drops().getFirst().entry().item().version());
        await(loot.move(a, new Move(id(1113), key, TAKE, BAG, 6, 1, 1)));
        assertEquals(3, carried(a).entries().size()); // Two secure-case entries and the unopened bag.
        at(a, EXIT);
        time(10_000);
        assertFullAndEquipped(a, HOME, 8);
        time(END);
        assertEquals(Grade.MISSING, read(b, nextB).grade());
        restart();
        assertEquals(firstResult, read(b, firstB));
        assertFullAndEquipped(a, HOME, 8);
        assertTrue(home(b).equipment().entries().isEmpty());
        closePool();
        try (var sql = new AdmissionSql(file, false, 4)) {
            assertEquals(4, sql.integer("SELECT count(*) FROM pmc_results"));
            assertEquals(0, sql.integer("SELECT sum(active) FROM participants"));
            assertEquals(2, sql.integer("SELECT count(*) FROM pmc_items WHERE item=? AND fate='CARRIED_OUT'", BAG.value()));
            assertEquals(2, sql.integer("SELECT count(*) FROM pmc_items WHERE item=? AND fate='CARRIED_OUT'", CELL.value()));
            assertEquals(1, sql.integer("SELECT count(*) FROM items WHERE id=? AND parent=? AND charge=72",
                    CELL.value(), BAG.value()));
            assertEquals(9, sql.integer("SELECT count(*) FROM items"));
        }
    }

    private void assertFullAndEquipped(Session who, ItemId homeItem,
                                       long bagVersion) {
        var prep = home(who);
        assertEquals(7, prep.stash().version());
        assertEquals(1, prep.stash().entries().size());
        assertTrue(find(prep.stash(), homeItem).foundInRaid());
        var bag = find(prep.equipment(), BAG);
        assertEquals(bagVersion, bag.item().version());
        assertEquals(new Placement.Slot("bag"), bag.placement().position());
        var cell = find(prep.equipment(), CELL);
        assertEquals(BAG, cell.placement().parent());
        assertEquals(grid("main", 0), cell.placement().position());
        assertEquals(72, cell.item().chargePercent().orElseThrow());
        assertEquals(1, cell.item().version());
    }

    @Test void experienceBoundaryAndExactlyOnTimeExit() throws Exception {
        for (long seconds : List.of(419L, 420L, 421L)) for (int xp : List.of(199, 200, 201)) {
            var expected = seconds == 419 && xp == 199 ? Grade.RUN_THROUGH : Grade.SURVIVED;
            assertEquals(expected, Settlement.grade(Outcome.EXTRACTED, seconds * 1_000, xp));
            assertEquals(Grade.DEAD, Settlement.grade(Outcome.DEAD, seconds * 1_000, xp));
            assertEquals(Grade.MISSING, Settlement.grade(Outcome.MISSING, seconds * 1_000, xp));
        }
        enter();
        var item = collect();
        var one = actor(0);
        assertEquals(199, await(results.earned(run.stamp(), one, id(88), 199)));
        assertEquals(199, await(results.earned(run.stamp(), one, id(88), 199)));
        rejects(REQUEST_CONFLICT, results.earned(run.stamp(), one, id(88), 200));
        rejects(REQUEST_CONFLICT, results.earned(run.stamp(), actor(1), id(88), 199));
        assertEquals(200, await(results.earned(run.stamp(), one, id(89), 1)));
        time(20_000);
        at(a, EXIT);
        time(20_001);
        at(b, EXIT);
        time(END);
        assertEquals(Grade.SURVIVED, read(a, one).grade());
        assertEquals(200, read(a, one).experience());
        assertTrue(find(home(a).equipment(), item).foundInRaid());
        assertEquals(Grade.MISSING, read(b, actor(1)).grade());
        rejects(FIELD_BUSY, results.earned(run.stamp(), one, id(90), 1));
        restart();
        assertTrue(find(home(a).equipment(), item).foundInRaid());
        assertEquals(END, read(a, one).completedMs());
    }
}
