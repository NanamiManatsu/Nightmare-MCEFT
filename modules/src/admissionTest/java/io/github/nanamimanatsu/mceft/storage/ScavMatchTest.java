package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.AdmissionStore;
import io.github.nanamimanatsu.mceft.storage.FieldRun;
import io.github.nanamimanatsu.mceft.storage.Settlement.Grade;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.Scav.*;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Scav.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class ScavMatchTest extends ScavFixture {
    @Test void newLifeSameAccountAndCorpseButNoOldDiscoveriesOrExperience() throws Exception {
        death();
        var original = read(a, pmc);
        var gear = home(a).equipment();
        var pmcReceipt = await(store.result(a, first.plan())).orElseThrow();
        assertEquals(Grade.DEAD, original.grade());
        assertEquals(250, original.experience());
        join();
        assertNotEquals(guest, pmc);
        assertEquals(guest, await(scavs.match(a, id(901), MAP)).orElseThrow().participation());
        rejects(FORBIDDEN, scavs.match(b, id(901), MAP));
        rejects(ALREADY_ACTIVE, scavs.match(a, id(911), MAP));
        assertEquals(pmcReceipt, await(store.result(a, first.plan())).orElseThrow());
        var listener = await(fields.subscribe(a, key));
        at(a, HALL);
        assertTrue(await(fields.accepts(run.stamp(), listener)));
        assertEquals(4, carried(a).entries().size());
        assertTrue(carried(a).entries().stream().noneMatch(e -> e.item().id().equals(SAFE)));
        assertTrue(revealed(a).isEmpty());
        assertFalse(near(a).drops().isEmpty());
        var old = a;
        a = await(store.connect(A));
        rejects(STALE_CONNECTION, scavs.match(old, id(901), MAP));
        assertFalse(await(fields.accepts(run.stamp(), listener)));
        take();
        assertEquals(72, find(carried(a), CELL).item().chargePercent().orElseThrow());
        restart();
        assertEquals(guest, await(fields.presence(a)).orElseThrow().self().participation());
        assertEquals(guest, await(scavs.match(a, id(901), MAP)).orElseThrow().participation());
        assertEquals(6, carried(a).entries().size());
        extract();
        var outcome = await(scavs.result(a, guest)).orElseThrow();
        assertEquals(Grade.RUN_THROUGH, outcome.grade());
        assertEquals(0, outcome.experience());
        assertEquals(16_000, outcome.completedMs());
        assertEquals(NOW + 1_500, outcome.availableSeconds());
        assertEquals(9, panel().remaining().entries().size());
        assertEquals(72, find(panel().remaining(), CELL).item().chargePercent().orElseThrow());
        rejects(FORBIDDEN, scavs.result(b, guest));
        rejects(FORBIDDEN, scavs.result(a, pmc));
        rejects(TRANSFER_REQUIRED, store.view(a));
        rejects(TRANSFER_REQUIRED, scavs.match(a, id(903), MAP));
        assertEquals(original, read(a, pmc));
        confirm(DESTROY_REST);
        assertEquals(gear, home(a).equipment());
        rejects(COOLDOWN, scavs.match(a, id(904), MAP));
        now += 1_500;
        assertTrue(await(scavs.match(a, id(905), MAP)).isEmpty());
        assertEquals(outcome, await(scavs.result(a, guest)).orElseThrow());
    }

    @Test void previousLifeCannotQueueALateSearchOrTakeOnTheSameConnection() throws Exception {
        death();
        join();
        at(a, HALL);
        var visible = bag();
        rejects(FORBIDDEN, loot.begin(a, pmc, visible));
        rejects(FORBIDDEN, loot.begin(a, visible));
        rejects(FORBIDDEN, loot.move(a, pmc, takeB()));
        rejects(FORBIDDEN, loot.move(a, takeB()));
        assertTrue(await(loot.searching(a, key)).isEmpty());
        assertTrue(revealed(a).isEmpty());
        assertEquals(1, near(a).drops().size());
        take();
    }

    @Test void recoveredBagIsAbsentFromThePmcCorpseWhenAnotherSurvivorAlreadyLeft() throws Exception {
        death();
        await(loot.move(b, actor(1), takeB()));
        at(b, EXIT);
        time(13_000);
        assertEquals(72, find(home(b).equipment(), CELL).item().chargePercent().orElseThrow());
        join();
        at(a, HALL);
        assertTrue(near(a).drops().isEmpty());
        rejects(VERSION_CHANGED, loot.move(a, guest, new Loot.Move(id(922), key, Loot.Direction.TAKE, BAG, 2, 1, 1)));
        await(results.earned(run.stamp(), guest, id(951), 200));
        extract();
        var outcome = await(scavs.result(a, guest)).orElseThrow();
        assertEquals(Grade.SURVIVED, outcome.grade());
        assertEquals(1, outcome.standing());
        assertEquals(4, panel().remaining().entries().size());
        assertTrue(panel().remaining().entries().stream().noneMatch(e -> e.item().id().equals(BAG)));
        assertEquals(72, find(home(b).equipment(), CELL).item().chargePercent().orElseThrow());
    }

    @Test void noBackdatingOrPlayerSelectedRaidAndSeparateEntryBoundaries() throws Exception {
        enter();
        rejects(ALREADY_ACTIVE, scavs.match(a, id(901), MAP));
        rejects(WRONG_TEMPLATE, scavs.match(a, id(901), "another-map"));
        pmc = actor(0);
        run = await(fields.sample(run.stamp(), pmc, HALL, 20));
        time(2_999);
        assertTrue(await(scavs.match(a, id(901), MAP)).isEmpty());
        time(3_000);
        await(fields.verify(run.stamp(), false));
        assertTrue(await(scavs.match(a, id(901), MAP)).isEmpty());
        verify(run);
        time(20_000);
        join();
        extract();
        assertEquals(END, await(scavs.result(a, guest)).orElseThrow().completedMs());
        assertEquals(Grade.RUN_THROUGH, await(scavs.result(a, guest)).orElseThrow().grade());
        assertFalse(Scav.DEPOT_TRIAL.allows(20_001, END));
        assertEquals(1_875, Scav.cooldownSeconds(-1));
        assertEquals(1_500, Scav.cooldownSeconds(0));
        assertEquals(600, Scav.cooldownSeconds(600));
    }

    @Test void simultaneousRequestsForTheLastPlaceAdmitJustOne() throws Exception {
        death();
        run = await(fields.sample(run.stamp(), actor(1), HALL, 20));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new CyclicBarrier(2);
            var tickets = new ArrayList<Future<Boolean>>();
            for (var session : List.of(a, b)) {
                tickets.add(pool.submit(() -> {
                    gate.await(5, TimeUnit.SECONDS);
                    return await(scavs.match(session, session == a ? id(916) : id(917), MAP)).isPresent();
                }));
            }
            assertNotEquals(tickets.get(0).get(10, TimeUnit.SECONDS), tickets.get(1).get(10, TimeUnit.SECONDS));
        }
        restart();
        assertEquals(3, run.scene().bodies().size());
        assertNotEquals(await(fields.presence(a)).isPresent(), await(fields.presence(b)).isPresent());
    }

    @Test void scavFailureHasNoTransferAndDisconnectDoesNotProtectTheSecondBody() throws Exception {
        death();
        join();
        take();
        await(store.disconnect(a));
        run = await(fields.sample(run.stamp(), guest, HALL, 20));
        restart();
        assertEquals(Grade.DEAD, await(scavs.result(a, guest)).orElseThrow().grade());
        assertEquals(2, near(b).drops().size());
        assertTrue(await(scavs.pending(a)).isEmpty());
        assertEquals(2, home(a).equipment().entries().size());
        rejects(COOLDOWN, scavs.match(a, id(990), MAP));
    }

    @Test void scavTimeOutPreservesThePmcCaseAndCannotMoveItemsAfterwards() throws Exception {
        death();
        join();
        take();
        time(END);
        restart();
        assertEquals(Grade.MISSING, await(scavs.result(a, guest)).orElseThrow().grade());
        assertTrue(await(scavs.pending(a)).isEmpty());
        assertEquals(2, home(a).equipment().entries().size());
        assertFalse(await(fields.presence(a)).isPresent());
        rejects(FIELD_BUSY, loot.nearby(a, key));
    }
}
